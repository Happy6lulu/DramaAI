param(
    [string]$JavaHome = 'C:\Program Files\Java\jdk-21.0.10',
    [string]$FfmpegBin,
    [switch]$UseRealApi
)

$ErrorActionPreference = 'Stop'
$backend = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..')).Path
$env:JAVA_HOME = $JavaHome
$env:Path = "$(Join-Path $JavaHome 'bin');$env:Path"
if ($FfmpegBin) {
    $env:Path = "$((Resolve-Path -LiteralPath $FfmpegBin).Path);$env:Path"
}

foreach ($tool in @('ffmpeg', 'ffprobe')) {
    if (Get-Command $tool -ErrorAction SilentlyContinue) {
        & $tool -version | Select-Object -First 1
    } elseif ($UseRealApi) {
        throw "$tool is required for real media verification"
    } else {
        Write-Host "$tool unavailable. The offline command tests will still run."
    }
}

$mvn = (Get-ChildItem "$env:USERPROFILE\.m2\wrapper\dists\apache-maven-3.10.0-bin" -Filter mvn.cmd -Recurse |
    Select-Object -First 1).FullName
if (-not $mvn) { throw 'Cached mvn.cmd was not found' }
$repo = "-Dmaven.repo.local=$env:USERPROFILE\.m2\repository"

function Invoke-MediaApi([string]$Path, [string]$Method, $Body) {
    $request = @{ Uri = "$origin/api/$Path"; Method = $Method; TimeoutSec = 720; UseBasicParsing = $true }
    if ($null -ne $Body) {
        $json = $Body | ConvertTo-Json -Compress
        $request.Body = [System.Text.Encoding]::UTF8.GetBytes($json)
        $request.ContentType = 'application/json; charset=utf-8'
    }
    $response = Invoke-WebRequest @request
    return ([System.Text.Encoding]::UTF8.GetString($response.RawContentStream.ToArray()) | ConvertFrom-Json).data
}

Push-Location $backend
try {
    if (-not $UseRealApi) {
        $testOutput = & $mvn -q -o $repo '-Dtest=FfmpegShotVideoComposerTest' test 2>&1
        if ($LASTEXITCODE -ne 0) {
            $testOutput | Select-String 'ERROR|Caused by:' | Select-Object -First 12
            throw 'Offline media verification failed'
        }
        $benchmark = $testOutput | Select-String '^MEDIA_BENCHMARK (\d+) (\d+) ([\d.]+)$' | Select-Object -Last 1
        if ($benchmark) {
            $numbers = $benchmark.Matches[0].Groups
            @(
                [pscustomobject]@{ Method = '-c copy'; Milliseconds = [long]$numbers[1].Value; Speedup = $numbers[3].Value + 'x' }
                [pscustomobject]@{ Method = 'concat filter + re-encode'; Milliseconds = [long]$numbers[2].Value; Speedup = '1.000x' }
            ) | Format-Table -AutoSize
        } else {
            Write-Host 'Offline command assertions passed. FFmpeg benchmark was skipped.'
        }
        return
    }

    $buildOutput = & $mvn -q -o $repo -DskipTests package 2>&1
    if ($LASTEXITCODE -ne 0) {
        $buildOutput | Select-String 'ERROR|Caused by:' | Select-Object -First 12
        throw 'Backend package failed'
    }
    $listener = [System.Net.Sockets.TcpListener]::new([System.Net.IPAddress]::Loopback, 0)
    $listener.Start()
    try { $port = $listener.LocalEndpoint.Port } finally { $listener.Stop() }
    $origin = "http://127.0.0.1:$port"
    $runDirectory = Join-Path $backend "target\media-real-$([Guid]::NewGuid().ToString('N'))"
    $null = New-Item -ItemType Directory -Path $runDirectory
    $jar = Join-Path $backend 'target\dramaai-backend-0.1.0-SNAPSHOT.jar'
    $java = Join-Path $JavaHome 'bin\java.exe'
    $arguments = @('-jar', ('"{0}"' -f $jar), '--spring.profiles.active=local',
        '--spring.config.additional-location=optional:file:./src/main/resources/',
        '--server.address=127.0.0.1', "--server.port=$port",
        '--dramaai.media.provider=siliconflow', '--dramaai.llm.provider=openai',
        ('--dramaai.media.storage-dir="{0}"' -f (Join-Path $runDirectory 'data')))
    $launch = @{
        FilePath = $java
        ArgumentList = $arguments
        PassThru = $true
        WindowStyle = 'Hidden'
        WorkingDirectory = $backend
        RedirectStandardOutput = Join-Path $runDirectory 'backend.log'
        RedirectStandardError = Join-Path $runDirectory 'backend.err'
    }
    $oldLlmKey = $env:OPENAI_API_KEY
    $oldLlmBase = $env:OPENAI_BASE_URL
    $oldLlmModel = $env:OPENAI_MODEL
    try {
        if (-not $env:OPENAI_API_KEY -and $env:SILICONFLOW_API_KEY) { $env:OPENAI_API_KEY = $env:SILICONFLOW_API_KEY }
        if (-not $env:OPENAI_BASE_URL) {
            $env:OPENAI_BASE_URL = if ($env:SILICONFLOW_BASE_URL) { $env:SILICONFLOW_BASE_URL } else { 'https://api.siliconflow.cn/v1' }
        }
        if (-not $env:OPENAI_MODEL) { $env:OPENAI_MODEL = 'deepseek-ai/DeepSeek-V3.2' }
        $server = Start-Process @launch
    } finally {
        $env:OPENAI_API_KEY = $oldLlmKey
        $env:OPENAI_BASE_URL = $oldLlmBase
        $env:OPENAI_MODEL = $oldLlmModel
    }

    try {
        $ready = $false
        for ($attempt = 0; $attempt -lt 45; $attempt++) {
            if ($server.HasExited) { throw "Backend startup failed. See $runDirectory" }
            try {
                $ready = (Invoke-MediaApi 'health' Get).status -eq 'UP'
            } catch {
                Start-Sleep -Seconds 1
            }
            if ($ready) { break }
        }
        if (-not $ready) { throw "Backend did not become ready. See $runDirectory" }
        $project = Invoke-MediaApi 'projects' Post @{
            title = 'Real media verification'
            novel_text = 'Lin opens the wooden gate and sees a lantern in the rain.'
            style_anchor = 'Portrait ink wash, muted blue light'
            character_anchor = 'Lin wears a white raincoat'
        }
        $story = Invoke-MediaApi "projects/$($project.id)/storyboard/generate" Post
        if ($story.remaining_errors.Count -gt 0) { throw "Storyboard validation failed for project $($project.id)" }
        $result = Invoke-MediaApi "projects/$($project.id)/video/generate" Post
        if ($result.project_status -ne 'DONE') {
            $detail = $result.failed_shots | ConvertTo-Json -Depth 4 -Compress
            throw "Media generation failed for project $($project.id). Shots $detail. Concat $($result.concat_error)"
        }
        $detail = Invoke-MediaApi "projects/$($project.id)" Get
        $firstShot = $detail.shots[0]
        foreach ($asset in @(@($firstShot.audio_url, 'audio/mpeg'), @($firstShot.image_url, 'image/png'),
                @($result.final_video_url, 'video/mp4'))) {
            $head = Invoke-WebRequest "$origin$($asset[0])" -Method Head -UseBasicParsing
            if (($head.Headers['Content-Type'] -join ',') -notlike "$($asset[1])*") {
                throw "Unexpected Content-Type for $($asset[0])"
            }
        }
        [pscustomobject]@{
            ProjectId = $project.id
            DurationMs = $result.total_duration_ms
            FinalMp4 = Join-Path $runDirectory "data\projects\$($project.id)\final.mp4"
        }
    } finally {
        if (-not $server.HasExited) {
            Stop-Process -InputObject $server
            $null = $server.WaitForExit(10000)
        }
    }
} finally {
    Pop-Location
}
