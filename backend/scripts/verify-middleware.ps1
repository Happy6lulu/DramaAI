param(
    [string]$BaseUrl = 'http://127.0.0.1:8080',
    [string]$Topic = 'dramaai-media',
    [string]$Docker = 'docker',
    [int]$TimeoutSeconds = 90
)

$ErrorActionPreference = 'Stop'
$api = $BaseUrl.TrimEnd('/') + '/api'
$compose = Join-Path (Split-Path (Split-Path $PSScriptRoot -Parent) -Parent) 'docker-compose.yml'

function Assert-Check([bool]$Condition, [string]$Message) {
    if (-not $Condition) { throw $Message }
}

function Invoke-Api([string]$Path, [string]$Method = 'GET', $Body = $null) {
    $arguments = @{ Uri = "$api/$Path"; Method = $Method; TimeoutSec = 8 }
    if ($null -ne $Body) {
        $arguments.ContentType = 'application/json'
        $arguments.Body = ConvertTo-Json -InputObject $Body -Compress
    }
    $response = Invoke-RestMethod @arguments
    Assert-Check ($response.code -eq 0) "API request failed for $Path"
    return $response.data
}

function Invoke-Compose([string[]]$Arguments) {
    $output = & $Docker compose -f $compose @Arguments
    Assert-Check ($LASTEXITCODE -eq 0) "docker compose $($Arguments -join ' ') failed"
    return $output
}

function New-Project {
    $item = Invoke-Api 'projects' POST @{
        title = "Middleware $marker"
        novel_text = "The same test narration $marker."
        style_anchor = "Mock storyboard $marker"
        character_anchor = 'A traveler'
    }
    $null = Invoke-Api "projects/$($item.id)/storyboard/generate" POST
    return $item.id
}

function Read-202($Response) {
    try {
        Assert-Check ([int]$Response.StatusCode -eq 202) "Expected HTTP 202, got $([int]$Response.StatusCode)"
        $data = $Response.Content.ReadAsStringAsync().GetAwaiter().GetResult() | ConvertFrom-Json
        Assert-Check ($data.code -eq 0 -and $data.data.task_id) 'Expected task_id in HTTP 202 response'
        return $data.data.task_id
    } finally {
        $Response.Dispose()
    }
}

function Wait-State([string]$Id, [string]$Task, [string]$Expected, [int]$Seconds) {
    $deadline = [DateTime]::UtcNow.AddSeconds($Seconds)
    do {
        $snapshot = Invoke-Api "projects/$Id/progress?taskId=$Task"
        if ($snapshot.status -eq $Expected) { return $snapshot }
        if ($snapshot.status -in 'DONE', 'FAILED') {
            throw "Expected $Expected, got $($snapshot.status): $($snapshot.error)"
        }
        Start-Sleep -Milliseconds 250
    } while ([DateTime]::UtcNow -lt $deadline)
    throw "Timed out waiting for $Expected (task $Task, last state $($snapshot.status))"
}

$health = Invoke-Api 'health'
Assert-Check ($health.llm_provider -eq 'mock' -and $health.media_provider -eq 'mock') 'Start the backend in Mock LLM and media modes.'
Assert-Check ($health.async_enabled -eq 'true' -and $health.redis_enabled -eq 'true') 'Enable dramaai.async and dramaai.redis.'
$null = Invoke-Compose @('exec', '-T', 'redis', 'redis-cli', 'PING')

Add-Type -AssemblyName System.Net.Http
$handler = [System.Net.Http.HttpClientHandler]::new()
$handler.UseProxy = $false
$client = [System.Net.Http.HttpClient]::new($handler)
$client.Timeout = [TimeSpan]::FromSeconds(8)
$marker = [Guid]::NewGuid().ToString('N')
$firstId = New-Project
$firstPath = "projects/$firstId"
$lockKey = "dramaai:lock:project:$firstId"
$lockOwner = "verify-$marker"
$eventFile = Join-Path ([IO.Path]::GetTempPath()) "dramaai-sse-$marker.txt"
$listener = $null
$held = $false
try {
    $created = Invoke-Compose @('exec', '-T', 'redis', 'redis-cli', 'SET', $lockKey, $lockOwner, 'NX', 'PX', '50000')
    Assert-Check (($created -join '').Trim() -eq 'OK') 'Could not acquire test lease'
    $held = $true

    $watch = [Diagnostics.Stopwatch]::StartNew()
    $firstPost = $client.PostAsync("$api/$firstPath/video/generate", $null)
    $secondPost = $client.PostAsync("$api/$firstPath/video/generate", $null)
    $task = Read-202 ($firstPost.GetAwaiter().GetResult())
    $watch.Stop()
    Assert-Check ($watch.Elapsed.TotalSeconds -lt 3) "HTTP 202 took $($watch.ElapsedMilliseconds) ms"
    $otherTask = Read-202 ($secondPost.GetAwaiter().GetResult())
    Assert-Check ($otherTask -eq $task) 'Concurrent requests created different tasks'

    $url = "$api/$firstPath/progress/stream?taskId=$task"
    $listener = Start-Process -FilePath 'curl.exe' -WindowStyle Hidden -PassThru -ArgumentList @(
        '--silent', '--fail', '--no-buffer', '--noproxy', '*', '--max-time', "$TimeoutSeconds", $url
    ) -RedirectStandardOutput $eventFile
    $blocked = Wait-State $firstId $task 'RETRYING' 40
    Assert-Check ($blocked.completed_steps -eq 0) 'A step ran while the project lease was held'
    $unlock = "if redis.call('GET',KEYS[1])==ARGV[1] then return redis.call('DEL',KEYS[1]) end return 0"
    $null = Invoke-Compose @('exec', '-T', 'redis', 'redis-cli', 'EVAL', $unlock, '1', $lockKey, $lockOwner)
    $held = $false

    $done = Wait-State $firstId $task 'DONE' $TimeoutSeconds
    Assert-Check ($done.percent -eq 100) 'Completed task did not reach 100 percent'
    $project = Invoke-Api $firstPath
    Assert-Check ($project.status -eq 'DONE' -and $project.final_video_url -like 'mock://*') 'Mock final video missing'
    Assert-Check ($listener.WaitForExit(8000) -and $listener.ExitCode -eq 0) 'SSE stream did not close after completion'
    $events = Get-Content -LiteralPath $eventFile -Raw
    Assert-Check ($events -match 'event:\s*progress' -and $events -match '"step_type"\s*:\s*"TTS"' -and
        $events -match '"percent"\s*:\s*100') 'SSE progress snapshot missing'

    $priorLogs = @(Invoke-Api "$firstPath/logs")
    $duplicate = Invoke-Compose @('exec', '-T', 'rmqbroker', 'sh', 'mqadmin', 'sendMessage',
        '-n', 'rmqnamesrv:9876', '-t', $Topic, '-k', "$($task):0", '-p', "$($task):0")
    Assert-Check (($duplicate -join ' ') -match 'SEND_OK') 'Broker did not acknowledge the duplicate test message'

    $secondId = New-Project
    $secondPath = "projects/$secondId"
    $secondTask = Read-202 ($client.PostAsync("$api/$secondPath/video/generate", $null).GetAwaiter().GetResult())
    $null = Wait-State $secondId $secondTask 'DONE' $TimeoutSeconds
    $secondProject = Invoke-Api $secondPath
    $metrics = @(Invoke-Api "$secondPath/metrics")
    foreach ($step in 'TTS', 'IMAGE') {
        $firstRows = @($priorLogs | Where-Object { $_.step_type -eq $step })
        $row = $metrics | Where-Object { $_.step_type -eq $step }
        Assert-Check ($firstRows.Count -eq 1 -and -not $firstRows[0].is_reused) "First project did not execute $step once"
        Assert-Check ($row.reused_count -eq 1 -and $row.executed_count -eq 0) "Expected one content hash hit for $step"
    }
    Assert-Check ($project.shots[0].audio_url -eq $secondProject.shots[0].audio_url -and
        $project.shots[0].image_url -eq $secondProject.shots[0].image_url) 'Reused artifacts do not match'
    Assert-Check (@(Invoke-Api "$firstPath/logs").Count -eq $priorLogs.Count) 'Duplicate MQ delivery changed the ledger'
    Write-Host "PASS: HTTP 202 ($($watch.ElapsedMilliseconds) ms), lock contention, MQ output, duplicate delivery, TTS/image reuse and SSE"
} finally {
    if ($held) {
        $unlock = "if redis.call('GET',KEYS[1])==ARGV[1] then return redis.call('DEL',KEYS[1]) end return 0"
        $null = Invoke-Compose @('exec', '-T', 'redis', 'redis-cli', 'EVAL', $unlock, '1', $lockKey, $lockOwner)
    }
    if ($listener) {
        if (-not $listener.HasExited) { $listener.Kill(); $listener.WaitForExit() }
        $listener.Dispose()
    }
    if (Test-Path -LiteralPath $eventFile) { Remove-Item -LiteralPath $eventFile }
    $client.Dispose()
}
