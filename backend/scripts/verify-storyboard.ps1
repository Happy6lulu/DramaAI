param(
    [string]$BaseUrl = 'http://localhost:8080',
    [ValidateSet('Repairable', 'Unrepairable', 'Fallback')]
    [string]$Scenario = 'Repairable'
)

$ErrorActionPreference = 'Stop'
$api = "$($BaseUrl.TrimEnd('/'))/api"
$contentType = 'application/json; charset=utf-8'

function Assert-Storyboard([bool]$Condition, [string]$Message) {
    if (-not $Condition) {
        throw $Message
    }
}

$body = @{
    title = "阶段 2 验收 $Scenario"
    novel_text = "雨声拍打窗户，林晚推开木门。$([char]10)院里只剩一盏灯，她踏上石阶。$([char]10)风吹散了雾，她终于看清古玉。"
    style_anchor = '国风厚涂'
    character_anchor = '黑发白衣'
} | ConvertTo-Json
$created = Invoke-RestMethod "$api/projects" -Method Post -ContentType $contentType -Body $body
$projectId = $created.data.id
Assert-Storyboard ($created.data.status -eq 'DRAFT') '项目应从 DRAFT 开始'

$generate = "$api/projects/$projectId/storyboard/generate"
$storyboard = (Invoke-RestMethod $generate -Method Post).data
Assert-Storyboard ($storyboard.project_status -eq 'STORYBOARDING') '项目应处于 STORYBOARDING'
Assert-Storyboard ($storyboard.total_shots -eq 3) '故障样本应生成三镜'
$healthy = $storyboard.shots | Where-Object shot_index -EQ 1
$problems = @($storyboard.shots | Where-Object shot_index -IN 2,3)
Assert-Storyboard ($healthy.version -eq 1 -and $healthy.status -eq 'PENDING') '第 1 镜应保留 version=1'

$expectedRounds = if ($Scenario -eq 'Repairable') { 1 } else { 2 }
$expectedLlmRepairs = 2 * $expectedRounds
$expectedRepairLogs = if ($Scenario -eq 'Fallback') { $expectedLlmRepairs + 2 } else { $expectedLlmRepairs }
Assert-Storyboard ($storyboard.repair_rounds -eq $expectedRounds) '自动修复轮数不符合预期'
Assert-Storyboard ($storyboard.fallback_applied -eq ($Scenario -eq 'Fallback')) '兜底标志不符合预期'

if ($Scenario -eq 'Unrepairable') {
    Assert-Storyboard ($storyboard.remaining_errors.Count -eq 2 -and ($problems.version -join ',') -eq '1,1') '未通过校验的分镜应保留原版本和两个错误'
    Assert-Storyboard (@($problems | Where-Object status -NE 'VALIDATION_ERROR').Count -eq 0) '问题镜应保留 VALIDATION_ERROR'
} else {
    Assert-Storyboard ($storyboard.remaining_errors.Count -eq 0 -and ($problems.version -join ',') -eq '2,2') '通过修复的分镜应各递增一次版本'
    Assert-Storyboard (@($problems | Where-Object status -NE 'PENDING').Count -eq 0) '通过修复的分镜应处于 PENDING'
}

$logs = (Invoke-RestMethod "$api/projects/$projectId/logs").data
$splitLogs = @($logs | Where-Object step_type -EQ 'LLM_SPLIT')
$repairLogs = @($logs | Where-Object step_type -EQ 'LLM_REPAIR')
Assert-Storyboard ($splitLogs.Count -eq 1 -and $splitLogs[0].status -eq 'VALIDATION_ERROR' -and $null -eq $splitLogs[0].shot_id) '拆解日志应记录初始错误且属于全局'
Assert-Storyboard ($repairLogs.Count -eq $expectedRepairLogs) '修复日志条数不符合预期'
Assert-Storyboard (@($logs | Where-Object { $_.is_reused -ne $false -or $_.cost_ms -lt 0 }).Count -eq 0) '拆解和修复日志应记录非负耗时，复用标志应为 false'
foreach ($problem in $problems) {
    $perShot = @($repairLogs | Where-Object shot_id -EQ $problem.id)
    $expectedPerShot = if ($Scenario -eq 'Fallback') { $expectedRounds + 1 } else { $expectedRounds }
    Assert-Storyboard ($perShot.Count -eq $expectedPerShot) "第 $($problem.shot_index) 镜的修复日志应绑定真实 shot_id"
}
Assert-Storyboard (@($repairLogs | Where-Object shot_id -EQ $healthy.id).Count -eq 0) '第 1 镜不应有修复日志'

if ($Scenario -eq 'Unrepairable') {
    $shotId = $problems[0].id
    $manual = (Invoke-RestMethod "$api/projects/$projectId/shots/$shotId/repair" -Method Post).data
    Assert-Storyboard ($manual.shot.version -eq 1 -and $manual.remaining_errors.Count -eq 1) '手动修复失败应保留版本并返回当前错误'
    $latestLogs = (Invoke-RestMethod "$api/projects/$projectId/logs").data
    Assert-Storyboard ($latestLogs.Count -eq ($logs.Count + 1) -and $latestLogs[0].shot_id -eq $shotId) '手动修复应记录一条绑定目标镜头的日志'
    $edit = @{narration_text = '她在雨中握紧古玉。'; image_prompt = '雨中的青石台阶'; camera_motion = 'pan_left'} | ConvertTo-Json
    $edited = (Invoke-RestMethod "$api/projects/$projectId/shots/$shotId" -Method Put -ContentType $contentType -Body $edit).data
    Assert-Storyboard ($edited.version -eq 2 -and $edited.status -eq 'PENDING') '人工编辑通过校验后应恢复 PENDING'
}

$detail = (Invoke-RestMethod "$api/projects/$projectId").data
Assert-Storyboard (($detail.shots.shot_index -join ',') -eq '1,2,3') '项目详情应按镜号排序'
Assert-Storyboard ($detail.shots[0].id -eq $healthy.id -and $detail.shots[0].version -eq 1) '合格镜头在项目详情中应保持原行'

[pscustomobject]@{
    Scenario = $Scenario
    ProjectId = $projectId
    Rounds = $storyboard.repair_rounds
    FallbackApplied = $storyboard.fallback_applied
    Versions = $storyboard.shots.version -join ','
    SplitLogs = $splitLogs.Count
    RepairLogs = $repairLogs.Count
}
