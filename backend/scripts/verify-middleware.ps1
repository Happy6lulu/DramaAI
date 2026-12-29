param(
    [string]$BaseUrl = 'http://127.0.0.1:8080',
    [string]$Topic = 'dramaai-media',
    [string]$Docker = 'docker',
    [string]$FaultBaseUrl,
    [string]$FaultConsumerGroup,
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

function New-Project([string]$NovelText = "The same test narration $marker.") {
    $item = Invoke-Api 'projects' POST @{
        title = "Middleware $marker"
        novel_text = $NovelText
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
$reuseNovel = "The same test narration $marker.`nA second strand of narration begins $marker."
$firstId = New-Project $reuseNovel
$firstPath = "projects/$firstId"
$firstShots = (Invoke-Api $firstPath).shots
Assert-Check ($firstShots.Count -eq 2) 'Expected two shots for the parallel lock test'
$firstShot = $firstShots[0].id
$lockKey = "dramaai:lock:shot:$firstShot"
$lockOwner = "verify-${marker}:1"
# RLock stores an owner field and reentrancy count in a Redis hash.
$hold = "if redis.call('EXISTS',KEYS[1])==0 then redis.call('HSET',KEYS[1],ARGV[1],1) return redis.call('PEXPIRE',KEYS[1],50000) end return 0"
$unlock = "if redis.call('HEXISTS',KEYS[1],ARGV[1])==1 then return redis.call('DEL',KEYS[1]) end return 0"
$eventFile = Join-Path ([IO.Path]::GetTempPath()) "dramaai-sse-$marker.txt"
$listener = $null
$held = $false
try {
    $created = Invoke-Compose @('exec', '-T', 'redis', 'redis-cli', 'EVAL', $hold, '1', $lockKey, $lockOwner)
    Assert-Check (($created -join '').Trim() -eq '1') 'Could not acquire test lease'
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
    Assert-Check (@($blocked.steps[0..2] | Where-Object status -eq 'DONE').Count -eq 0) 'A locked shot step ran'
    for ($poll = 0; $poll -lt 20 -and $blocked.steps[5].status -ne 'DONE'; $poll++) {
        Start-Sleep -Milliseconds 200
        $blocked = Invoke-Api "$firstPath/progress?taskId=$task"
    }
    Assert-Check ($blocked.steps[5].status -eq 'DONE') 'Unlocked shot did not finish independently'
    Assert-Check ($blocked.steps[6].status -eq 'PENDING') 'Concat started while a shot was locked'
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
    Assert-Check (@($priorLogs | Where-Object step_type -eq 'FFMPEG_CONCAT').Count -eq 1) 'Expected one concat'
    $duplicate = Invoke-Compose @('exec', '-T', 'rmqbroker', 'sh', 'mqadmin', 'sendMessage',
        '-n', 'rmqnamesrv:9876', '-t', $Topic, '-k', "$($task):0", '-p', "$($task):0")
    Assert-Check (($duplicate -join ' ') -match 'SEND_OK') 'Broker did not acknowledge the duplicate test message'

    $secondId = New-Project $reuseNovel
    $secondPath = "projects/$secondId"
    $secondTask = Read-202 ($client.PostAsync("$api/$secondPath/video/generate", $null).GetAwaiter().GetResult())
    $null = Wait-State $secondId $secondTask 'DONE' $TimeoutSeconds
    $secondProject = Invoke-Api $secondPath
    $metrics = @(Invoke-Api "$secondPath/metrics")
    foreach ($step in 'TTS', 'IMAGE') {
        $firstRows = @($priorLogs | Where-Object { $_.step_type -eq $step })
        $row = $metrics | Where-Object { $_.step_type -eq $step }
        Assert-Check ($firstRows.Count -eq 2 -and @($firstRows | Where-Object is_reused).Count -eq 0) "First project did not execute $step per shot"
        Assert-Check ($row.reused_count -eq 2 -and $row.executed_count -eq 0) "Expected two content hash hits for $step"
    }
    for ($index = 0; $index -lt $project.shots.Count; $index++) {
        Assert-Check ($project.shots[$index].audio_url -eq $secondProject.shots[$index].audio_url -and
            $project.shots[$index].image_url -eq $secondProject.shots[$index].image_url) 'Reused artifacts do not match'
    }
    Assert-Check (@(Invoke-Api "$firstPath/logs").Count -eq $priorLogs.Count) 'Duplicate MQ delivery changed the ledger'
    Write-Host "PASS: HTTP 202 ($($watch.ElapsedMilliseconds) ms), independent shot locks, MQ output, one concat, duplicate delivery, TTS/image reuse and SSE"
} finally {
    if ($held) {
        $null = Invoke-Compose @('exec', '-T', 'redis', 'redis-cli', 'EVAL', $unlock, '1', $lockKey, $lockOwner)
    }
    if ($listener) {
        if (-not $listener.HasExited) { $listener.Kill(); $listener.WaitForExit() }
        $listener.Dispose()
    }
    if (Test-Path -LiteralPath $eventFile) { Remove-Item -LiteralPath $eventFile }
    $client.Dispose()
}

if ($FaultBaseUrl) {
    Assert-Check ([bool]$FaultConsumerGroup) 'Pass the consumer group of the fault-injected Mock instance.'
    $api = $FaultBaseUrl.TrimEnd('/') + '/api'
    $faultHealth = Invoke-Api 'health'
    Assert-Check ($faultHealth.llm_provider -eq 'mock' -and $faultHealth.media_provider -eq 'mock' -and
        $faultHealth.async_enabled -eq 'true' -and $faultHealth.redis_enabled -eq 'true') 'Enable Mock and middleware on the fault instance.'
    $marker = [Guid]::NewGuid().ToString('N')
    $faultId = New-Project "The traveler arrives $marker.`nThe crowd falls silent.`nThe traveler sets out again."
    $faultPath = "projects/$faultId"
    $faultProject = Invoke-Api $faultPath
    Assert-Check ($faultProject.shots.Count -eq 3) 'Expected three shots for the fault scenario'
    $response = Invoke-WebRequest "$api/$faultPath/video/generate" -Method Post
    Assert-Check ($response.StatusCode -eq 202) 'Fault scenario did not return HTTP 202'
    $faultTask = ($response.Content | ConvertFrom-Json).data.task_id
    $failed = Wait-State $faultId $faultTask 'FAILED' $TimeoutSeconds
    Assert-Check ($failed.completed_steps -eq 7 -and $failed.steps[4].status -eq 'FAILED' -and
        $failed.steps[9].status -eq 'SKIPPED') 'Failed shot progress or concat barrier is incorrect'
    $faultProject = Invoke-Api $faultPath
    Assert-Check ($faultProject.shots[0].status -eq 'DONE' -and $faultProject.shots[2].status -eq 'DONE' -and
        $faultProject.shots[1].audio_url -like 'mock://*' -and !$faultProject.final_video_url) 'Failure lost reusable output'
    $dlq = "%DLQ%$FaultConsumerGroup"
    $key = "$($faultTask):3"
    $found = $false
    for ($attempt = 0; $attempt -lt 10 -and !$found; $attempt++) {
        $result = Invoke-Compose @('exec', '-T', 'rmqbroker', 'sh', 'mqadmin', 'queryMsgByKey',
            '-n', 'rmqnamesrv:9876', '-t', $dlq, '-k', $key)
        $found = ($result -join "`n") -match '(?m)^\s*[a-fA-F0-9]{16,}\s+'
        if (!$found) { Start-Sleep -Milliseconds 500 }
    }
    Assert-Check $found 'Broker did not return the exhausted message from the DLQ'

    Write-Host 'PASS: isolated shot failure, retained artifacts and native DLQ'
    $faultProject
}
