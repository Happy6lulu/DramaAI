param(
    [string]$JavaHome = 'C:\Program Files\Java\jdk-21.0.10',
    [string]$MysqlBin = 'C:\Program Files\MySQL\MySQL Server 8.0\bin',
    [switch]$SkipBuild
)

$ErrorActionPreference = 'Stop'
$backend = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$java = Join-Path $JavaHome 'bin\java.exe'
$mysqld = Join-Path $MysqlBin 'mysqld.exe'
$mysql = Join-Path $MysqlBin 'mysql.exe'
$mysqlAdmin = Join-Path $MysqlBin 'mysqladmin.exe'
$jar = Join-Path $backend 'target\dramaai-backend-0.1.0-SNAPSHOT.jar'

function Assert-Workflow([bool]$Condition, [string]$Message) {
    if (-not $Condition) { throw $Message }
}

function Get-FreePort {
    $listener = [System.Net.Sockets.TcpListener]::new([System.Net.IPAddress]::Loopback, 0)
    $listener.Start()
    try { return $listener.LocalEndpoint.Port } finally { $listener.Stop() }
}

function Wait-Ready($Process, [scriptblock]$Probe, [string]$Label) {
    for ($attempt = 0; $attempt -lt 60; $attempt++) {
        if ($Process.HasExited) { throw "$Label exited with code $($Process.ExitCode)" }
        if (& $Probe) { return }
        Start-Sleep -Seconds 1
    }
    throw "$Label did not become ready"
}

function Invoke-Api([string]$Path, [string]$Method = 'Get', $Body, [int]$ExpectedStatus = 0) {
    $request = [System.Net.Http.HttpRequestMessage]::new([System.Net.Http.HttpMethod]::new($Method.ToUpperInvariant()), "$api/$Path")
    $response = $null
    try {
        if ($null -ne $Body) {
            $json = $Body | ConvertTo-Json -Depth 6 -Compress
            $request.Content = [System.Net.Http.StringContent]::new($json, [System.Text.Encoding]::UTF8, 'application/json')
        }
        $response = $client.SendAsync($request).GetAwaiter().GetResult()
        $bytes = $response.Content.ReadAsByteArrayAsync().GetAwaiter().GetResult()
        $json = [System.Text.Encoding]::UTF8.GetString($bytes)
        $status = [int]$response.StatusCode
        if ($ExpectedStatus) {
            Assert-Workflow ($status -eq $ExpectedStatus) "Expected HTTP $ExpectedStatus for $Path, got HTTP $status. $json"
            return $json | ConvertFrom-Json
        }
        Assert-Workflow $response.IsSuccessStatusCode "HTTP $status for $Path. $json"
        return ($json | ConvertFrom-Json).data
    } finally {
        if ($response) { $response.Dispose() }
        $request.Dispose()
    }
}

function New-StoryboardProject {
    $project = Invoke-Api 'projects' Post @{
        title = 'Workflow verification'
        novel_text = "Lin opened the door.$([char]10)She crossed the yard.$([char]10)She picked up the jade."
        style_anchor = 'Ink painting'
        character_anchor = 'Black hair, white robe'
    }
    $storyboard = Invoke-Api "projects/$($project.id)/storyboard/generate" Post
    Assert-Workflow ($storyboard.total_shots -eq 3 -and $storyboard.remaining_errors.Count -eq 0) 'Expected three valid shots'
    return $project.id
}

function Edit-Shot($ProjectId, $Shot, [hashtable]$Changes) {
    $body = @{
        narration_text = $Shot.narration_text
        image_prompt = $Shot.image_prompt
        camera_motion = $Shot.camera_motion
    }
    foreach ($field in $Changes.Keys) { $body[$field] = $Changes[$field] }
    return Invoke-Api "projects/$ProjectId/shots/$($Shot.id)" Put $body
}

function Assert-Generation($Result, [int]$Executed, [int]$Reused) {
    Assert-Workflow ($Result.project_status -eq 'DONE' -and $Result.final_video_url -and
        $Result.total_duration_ms -gt 0 -and $Result.failed_shots.Count -eq 0) 'Expected a completed video'
    Assert-Workflow ($Result.executed_steps -eq $Executed -and $Result.reused_steps -eq $Reused) "Expected $Executed executed and $Reused reused"
}

function Assert-RunLogs($ProjectId, [int]$PreviousCount, [int]$Executed, [int]$Reused, $ShotId, [string[]]$ShotSteps) {
    $logs = @(Invoke-Api "projects/$ProjectId/logs")
    Assert-Workflow ($logs.Count -eq ($PreviousCount + $Executed + $Reused)) 'Unexpected number of task logs'
    $run = @($logs | Select-Object -First ($Executed + $Reused))
    $fresh = @($run | Where-Object { -not $_.is_reused })
    Assert-Workflow ($fresh.Count -eq $Executed) 'Task-log execution count differs from response'
    Assert-Workflow (@($run | Where-Object { $_.is_reused -and $_.cost_ms -ne 0 }).Count -eq 0) 'Reuse should cost zero'
    if ($null -ne $ShotId) {
        $actual = @($fresh | Where-Object shot_id -EQ $ShotId | ForEach-Object step_type | Sort-Object)
        Assert-Workflow (($actual -join ',') -eq (($ShotSteps | Sort-Object) -join ',')) 'Unexpected executed shot steps'
        Assert-Workflow (@($fresh | Where-Object { $_.shot_id -and $_.shot_id -ne $ShotId }).Count -eq 0) 'Another shot was regenerated'
    }
    return $logs.Count
}

function Assert-Metrics($ProjectId) {
    $metrics = @(Invoke-Api "projects/$ProjectId/metrics")
    $query = "SELECT step_type, COUNT(*), SUM(is_reused = 0), SUM(is_reused = 1), SUM(status = 'FAILED'), SUM(cost_ms) FROM gen_task_log WHERE project_id = $ProjectId GROUP BY step_type"
    $rows = @(& $mysql @mysqlArgs --skip-column-names --batch dramaai_verify "--execute=$query")
    Assert-Workflow ($LASTEXITCODE -eq 0 -and $metrics.Count -eq $rows.Count) 'Metrics groups differ from gen_task_log'
    foreach ($row in $rows) {
        $step, $total, $executed, $reused, $failed, $cost = $row.Split([char]9)
        $metric = $metrics | Where-Object step_type -EQ $step
        Assert-Workflow ($metric.total_count -eq [long]$total -and $metric.executed_count -eq [long]$executed -and
            $metric.reused_count -eq [long]$reused -and $metric.failed_count -eq [long]$failed -and
            $metric.total_cost_ms -eq [long]$cost -and
            [Math]::Abs($metric.reuse_rate - ([double]$reused / [long]$total)) -lt 0.0001) "Metrics differ for $step"
    }
}

function Start-Backend([string]$FaultMode) {
    $launch = @{
        FilePath = $java
        WorkingDirectory = $runDirectory
        WindowStyle = 'Hidden'
        PassThru = $true
        RedirectStandardOutput = Join-Path $runDirectory "backend-$FaultMode.log"
        RedirectStandardError = Join-Path $runDirectory "backend-$FaultMode.err"
        ArgumentList = @(
            '-jar', ('"{0}"' -f $jar), '--spring.config.location=classpath:/application.yml',
            '--server.address=127.0.0.1', "--server.port=$serverPort",
            "--spring.datasource.url=jdbc:mysql://127.0.0.1:$mysqlPort/dramaai_verify",
            '--spring.datasource.username=root', '--spring.datasource.password=',
            '--dramaai.llm.provider=mock', '--dramaai.llm.mock.fault=none', '--dramaai.media.provider=mock',
            "--dramaai.media.mock.fault-mode=$FaultMode", '--dramaai.media.mock.fault-shot-index=2',
            '--dramaai.media.mock.fault-step=IMAGE'
        )
    }
    return Start-Process @launch
}

if (-not $SkipBuild) {
    $env:JAVA_HOME = $JavaHome
    $env:Path = "$(Join-Path $JavaHome 'bin');$env:Path"
    $mvn = (Get-ChildItem "$env:USERPROFILE\.m2\wrapper\dists\apache-maven-3.10.0-bin" -Filter mvn.cmd -Recurse |
        Select-Object -First 1).FullName
    Assert-Workflow ([bool]$mvn) 'Cached mvn.cmd was not found'
    Push-Location $backend
    try {
        & $mvn -q "-Dmaven.repo.local=$env:USERPROFILE\.m2\repository" -DskipTests package
        Assert-Workflow ($LASTEXITCODE -eq 0) 'Maven package failed'
    } finally {
        Pop-Location
    }
}

Assert-Workflow (Test-Path -LiteralPath $jar) "Packaged backend not found at $jar"
$mysqlPort = Get-FreePort
do { $serverPort = Get-FreePort } while ($serverPort -eq $mysqlPort)
$api = "http://127.0.0.1:$serverPort/api"
Add-Type -AssemblyName System.Net.Http
$handler = [System.Net.Http.HttpClientHandler]::new()
$handler.UseProxy = $false
$client = [System.Net.Http.HttpClient]::new($handler)
$client.Timeout = [TimeSpan]::FromSeconds(5)
$mysqlArgs = @('--no-defaults', '--protocol=TCP', '--host=127.0.0.1', "--port=$mysqlPort", '--user=root',
    '--default-character-set=utf8mb4')
$runDirectory = Join-Path $backend "target\workflow-verify-$([Guid]::NewGuid().ToString('N'))"
$null = New-Item -ItemType Directory -Path $runDirectory
$dataDirectory = Join-Path $runDirectory 'mysql-data'
$mysqlDirArg = '--datadir="{0}"' -f $dataDirectory
$mysqlLogArg = '--log-error="{0}"' -f (Join-Path $runDirectory 'mysql.log')
$instance = $null
$server = $null
$passed = $false
try {
    $initArgs = @('--no-defaults', '--initialize-insecure', $mysqlDirArg, $mysqlLogArg)
    $init = Start-Process -FilePath $mysqld -WindowStyle Hidden -PassThru -Wait -ArgumentList $initArgs
    Assert-Workflow ($init.ExitCode -eq 0) 'Independent MySQL initialization failed'
    $serverArgs = @('--no-defaults', $mysqlDirArg, $mysqlLogArg, "--port=$mysqlPort", '--bind-address=127.0.0.1', '--mysqlx=OFF')
    $instance = Start-Process -FilePath $mysqld -WindowStyle Hidden -PassThru -ArgumentList $serverArgs
    Wait-Ready $instance {
        try {
            & $mysqlAdmin @mysqlArgs --silent ping 2>$null | Out-Null
            $LASTEXITCODE -eq 0
        } catch { $false }
    } 'MySQL'
    & $mysql @mysqlArgs --execute='CREATE DATABASE dramaai_verify CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci'
    Assert-Workflow ($LASTEXITCODE -eq 0) 'Could not create verification database'
    Get-Content -LiteralPath (Join-Path $backend 'src\main\resources\db\schema.sql') -Raw | & $mysql @mysqlArgs dramaai_verify
    Assert-Workflow ($LASTEXITCODE -eq 0) 'Could not load schema.sql'

    $server = Start-Backend 'none'
    Wait-Ready $server { try { (Invoke-Api 'health').status -eq 'UP' } catch { $false } } 'Backend'
    $projectId = New-StoryboardProject
    $path = "projects/$projectId"
    $logCount = @(Invoke-Api "$path/logs").Count
    $first = Invoke-Api "$path/video/generate" Post
    Assert-Generation $first 10 0
    $logCount = Assert-RunLogs $projectId $logCount 10 0
    $detail = Invoke-Api $path
    Assert-Workflow (($detail.shots.status -join ',') -eq 'DONE,DONE,DONE') 'All shots should be DONE'
    Assert-Workflow (($detail.shots.audio_duration_ms | Measure-Object -Sum).Sum -eq $first.total_duration_ms) 'Final duration differs from shots'

    $second = $detail.shots[1]
    $edited = Edit-Shot $projectId $second @{ narration_text = 'She inspected the jade by the water.' }
    $detail = Invoke-Api $path
    Assert-Workflow ($edited.status -eq 'PENDING' -and $edited.version -eq ($second.version + 1) -and
        $null -eq $edited.audio_url -and $null -eq $edited.audio_duration_ms -and $null -eq $edited.subtitle_json -and
        $null -eq $edited.video_url -and $edited.image_url -eq $second.image_url -and
        $null -eq $detail.final_video_url -and $detail.total_duration_ms -eq 0) (
        "Narration invalidation is incorrect. Shot: $($edited | ConvertTo-Json -Compress -Depth 4). " +
        "Project video: $($detail.final_video_url). Project duration: $($detail.total_duration_ms).")
    Assert-Generation (Invoke-Api "$path/video/generate" Post) 3 7
    $logCount = Assert-RunLogs $projectId $logCount 3 7 $second.id @('TTS', 'FFMPEG_SHOT')

    $second = (Invoke-Api $path).shots[1]
    $edited = Edit-Shot $projectId $second @{ image_prompt = 'Jade on the stone steps' }
    Assert-Workflow ($edited.status -eq 'AUDIO_DONE' -and $edited.audio_url -eq $second.audio_url -and
        $null -ne $edited.subtitle_json -and $null -eq $edited.image_url -and $null -eq $edited.video_url) 'Image invalidation is incorrect'
    Assert-Generation (Invoke-Api "$path/video/generate" Post) 3 7
    $logCount = Assert-RunLogs $projectId $logCount 3 7 $second.id @('IMAGE', 'FFMPEG_SHOT')

    $second = (Invoke-Api $path).shots[1]
    $motion = if ($second.camera_motion -eq 'pan_left') { 'zoom_out' } else { 'pan_left' }
    $edited = Edit-Shot $projectId $second @{ camera_motion = $motion }
    Assert-Workflow ($edited.status -eq 'IMAGE_DONE' -and $edited.audio_url -eq $second.audio_url -and
        $edited.image_url -eq $second.image_url -and $null -eq $edited.video_url) 'Camera invalidation is incorrect'
    Assert-Generation (Invoke-Api "$path/video/generate" Post) 2 8
    $logCount = Assert-RunLogs $projectId $logCount 2 8 $second.id @('FFMPEG_SHOT')

    $before = Invoke-Api $path
    $stable = Invoke-Api "$path/anchors" Put @{ style_anchor = " $($before.style_anchor) " }
    $second = $before.shots[1]
    $edited = Edit-Shot $projectId $second @{ camera_motion = " $($second.camera_motion) " }
    Assert-Workflow ($stable.final_video_url -eq $before.final_video_url -and $edited.video_url -eq $second.video_url) 'Whitespace-only edit invalidated assets'
    Assert-Generation (Invoke-Api "$path/video/generate" Post) 0 10
    $logCount = Assert-RunLogs $projectId $logCount 0 10

    $anchors = Invoke-Api "$path/anchors" Put @{ style_anchor = 'Watercolor'; character_anchor = 'Black hair, blue robe' }
    Assert-Workflow ($anchors.status -eq 'STORYBOARDING' -and $null -eq $anchors.final_video_url -and
        $anchors.total_duration_ms -eq 0 -and ($anchors.shots.status -join ',') -eq 'AUDIO_DONE,AUDIO_DONE,AUDIO_DONE') 'Anchor invalidation is incorrect'
    for ($i = 0; $i -lt 3; $i++) {
        $shot = $anchors.shots[$i]
        Assert-Workflow ($shot.audio_url -eq $before.shots[$i].audio_url -and $null -ne $shot.subtitle_json -and
            $null -eq $shot.image_url -and $null -eq $shot.video_url) 'An anchor edit changed the wrong assets'
    }
    Assert-Generation (Invoke-Api "$path/video/generate" Post) 7 3
    $null = Assert-RunLogs $projectId $logCount 7 3
    Assert-Metrics $projectId

    $invalid = Edit-Shot $projectId (Invoke-Api $path).shots[1] @{ narration_text = '' }
    Assert-Workflow ($invalid.status -eq 'VALIDATION_ERROR') 'Invalid edit was not recorded'
    $rejected = Invoke-Api "$path/video/generate" Post -ExpectedStatus 422
    Assert-Workflow ($rejected.message -match "\b$($invalid.id)\b") "HTTP 422 must identify the invalid shot. $($rejected.message)"

    Stop-Process -InputObject $server
    $server.WaitForExit()
    $server = Start-Backend 'once'
    Wait-Ready $server { try { (Invoke-Api 'health').status -eq 'UP' } catch { $false } } 'Backend with fault injection'
    $faultId = New-StoryboardProject
    $faultPath = "projects/$faultId"
    $failed = Invoke-Api "$faultPath/video/generate" Post
    $detail = Invoke-Api $faultPath
    $second = $detail.shots[1]
    $logs = @(Invoke-Api "$faultPath/logs")
    Assert-Workflow ($failed.project_status -eq 'FAILED' -and $failed.failed_shots.Count -eq 1 -and
        $failed.failed_shots[0].shot_id -eq $second.id -and $failed.failed_shots[0].step_type -eq 'IMAGE' -and
        $failed.failed_shots[0].external_task_id -and $failed.failed_shots[0].error_msg) 'Expected the second shot image failure'
    Assert-Workflow (($detail.shots.status -join ',') -eq 'DONE,FAILED,DONE' -and $second.audio_url -and
        $null -eq $second.image_url -and $null -eq $detail.final_video_url) 'Media step failure did not preserve progress'
    Assert-Workflow (@($logs | Where-Object step_type -EQ 'FFMPEG_CONCAT').Count -eq 0) 'Failed generation should skip concat'
    Assert-Generation (Invoke-Api "$faultPath/shots/$($second.id)/retry" Post) 3 1
    $null = Assert-RunLogs $faultId $logs.Count 3 1 $second.id @('IMAGE', 'FFMPEG_SHOT')
    $detail = Invoke-Api $faultPath
    Assert-Workflow ($detail.shots[1].audio_url -eq $second.audio_url -and ($detail.shots.status -join ',') -eq 'DONE,DONE,DONE') 'Retry failed to reuse audio or finish concat'
    Assert-Metrics $faultId

    $passed = $true
    [pscustomobject]@{
        ProjectId = $projectId
        FaultProjectId = $faultId
        ExecutedReused = 'initial 10/0, narration 3/7, image 3/7, camera 2/8, unchanged 0/10, anchors 7/3, retry 3/1'
        Validation = 'HTTP 422'
        Metrics = 'Verified against gen_task_log'
    }
} finally {
    $client.Dispose()
    if ($server -and -not $server.HasExited) {
        Stop-Process -InputObject $server
        $server.WaitForExit()
    }
    if ($instance -and -not $instance.HasExited) {
        & $mysqlAdmin @mysqlArgs shutdown
        if (-not $instance.WaitForExit(10000)) {
            Stop-Process -InputObject $instance
            $instance.WaitForExit()
        }
    }
    if ($passed) {
        $resolvedRun = (Resolve-Path -LiteralPath $runDirectory).Path
        $targetPrefix = (Resolve-Path -LiteralPath (Join-Path $backend 'target')).Path + [IO.Path]::DirectorySeparatorChar
        if ($resolvedRun.StartsWith($targetPrefix, [StringComparison]::OrdinalIgnoreCase)) {
            Remove-Item -LiteralPath $resolvedRun -Recurse -Force
        }
    } else {
        Write-Warning "Verification logs retained at $runDirectory"
    }
}
