# DramaAI 后端 · 阶段 1

后端使用 JDK 21、Spring Boot 3.5.16、MyBatis-Plus 3.5.17、MySQL 8.0、Jackson 和 Lombok。当前提供项目创建与查询、分镜编辑和任务日志查询。LLM、TTS 和文生图保留接口，工作流和媒体生成留待后续实现。现有 Vite 前端仍使用本地 Mock。

## 建库

进入 `backend/`，用具备建库和授权权限的 MySQL 账号连接本地实例。

```powershell
cd backend
mysql -h 127.0.0.1 -P 3306 -u root -p --default-character-set=utf8mb4
```

在 MySQL 客户端执行以下命令。请将示例密码换成本地密码。如果已有应用账号，可直接授权给该账号。

```sql
CREATE DATABASE IF NOT EXISTS dramaai CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
USE dramaai;
SOURCE src/main/resources/db/schema.sql
CREATE USER 'dramaai'@'127.0.0.1' IDENTIFIED BY 'replace-with-your-local-password';
GRANT SELECT, INSERT, UPDATE ON dramaai.* TO 'dramaai'@'127.0.0.1';
```

SQL 只创建 `story_project`、`story_shot`、`gen_task_log` 三张表。表结构由上述命令手动初始化，应用启动时关闭 SQL 自动初始化。

## 配置与启动

`src/main/resources/application.yml` 从环境变量读取本地连接参数。

| 环境变量 | 默认值 | 含义 |
| --- | --- | --- |
| `DB_URL` | `jdbc:mysql://127.0.0.1:3306/dramaai` | MySQL JDBC 地址 |
| `DB_USERNAME` | `dramaai` | 数据库账号 |
| `DB_PASSWORD` | 空 | 数据库密码 |
| `SERVER_PORT` | `8080` | HTTP 端口 |

可在当前 PowerShell 会话设置参数，或将 `spring.datasource` 配置写入被忽略的 `src/main/resources/application-local.yml`，并设置 `SPRING_PROFILES_ACTIVE=local`。

```powershell
# 本机默认 Java 为 25 时，在当前会话切换到已安装的 JDK 21。
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-21.0.10'
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
mvn -v

$env:DB_URL = 'jdbc:mysql://127.0.0.1:3306/dramaai'
$env:DB_USERNAME = 'dramaai'
$env:DB_PASSWORD = 'replace-with-your-local-password'
mvn test-compile
mvn spring-boot:run
```

如果 `mvn` 不在 PATH，可用现有 Maven 安装中的 `mvn.cmd` 完整路径执行同样的命令。CORS 允许 `http://localhost:5173` 和 `http://127.0.0.1:5173` 请求 `/api/**`。

## 接口

响应统一为 `{"code":0,"message":"OK","data":...}`。失败时 `code` 为 HTTP 状态码，`message` 为错误说明，`data` 为 `null`。以下 ID 是自增 BIGINT，响应中用十进制字符串表示。

| 方法和路径 | 行为 |
| --- | --- |
| `GET /api/health` | 进程存活检查，返回 `data.status = "UP"` |
| `POST /api/projects` | 必填 `title`、`novel_text`、`style_anchor`、`character_anchor`。返回 HTTP 201 和 `DRAFT` 项目，初始 `shots` 为空 |
| `GET /api/projects/{id}` | 返回项目字段和按 `shot_index` 升序排列的 `shots` |
| `PUT /api/projects/{projectId}/shots/{shotId}` | 提交 `narration_text`、`image_prompt`、`camera_motion` 三个字段，返回更新后的分镜。参数有效时原子递增 `version`，不触发媒体生成 |
| `GET /api/projects/{projectId}/logs` | 返回项目任务日志，按 `created_at`、`id` 降序排列 |

分镜编辑要求去除首尾空白后的台词非空且最多 300 个 UTF-16 代码单元，与前端 `.length` 的计数单位一致。画面描述须非空白，运镜须为 `zoom_in`、`zoom_out` 或 `pan_left`。无效请求返回 400，项目或项目下的分镜不存在时返回 404。

## PowerShell 验证

保持后端运行，在另一终端中进入 `backend/`。

```powershell
$api = 'http://localhost:8080/api'
curl.exe -i "$api/health"

$projectBody = @{
    title = '阶段 1 验收'
    novel_text = '雨夜，林晚在山门前拾起古玉。'
    style_anchor = '国风厚涂'
    character_anchor = '黑发，白衣'
} | ConvertTo-Json
$created = Invoke-RestMethod "$api/projects" -Method Post -ContentType 'application/json; charset=utf-8' -Body $projectBody
$projectId = $created.data.id
Invoke-RestMethod "$api/projects/$projectId" | ConvertTo-Json -Depth 6
Invoke-RestMethod "$api/projects/$projectId/logs" | ConvertTo-Json -Depth 6
```

阶段 1 的新项目没有分镜和日志。要验证编辑与日志展示，可在刚创建的测试项目中插入一条分镜和一条日志。以下命令用建库时的账号，并读取新增分镜的 ID。

```powershell
$seed = @"
INSERT INTO story_shot (project_id, shot_index, narration_text, image_prompt, camera_motion)
VALUES ($projectId, 1, 'A rainy night.', 'A rainy courtyard', 'zoom_in');
SET @shot_id = LAST_INSERT_ID();
INSERT INTO gen_task_log (project_id, shot_id, step_type, status, is_reused, cost_ms)
VALUES ($projectId, @shot_id, 'FFMPEG_SHOT', 'SUCCESS', 0, 120);
SELECT @shot_id;
"@
$shotId = mysql -h 127.0.0.1 -P 3306 -u root -p --batch --skip-column-names dramaai -e $seed

$shotBody = @{
    narration_text = '雨势渐急，林晚握紧了手里的古玉。'
    image_prompt = '青石广场，雨幕与古玉的金光'
    camera_motion = 'pan_left'
} | ConvertTo-Json
Invoke-RestMethod "$api/projects/$projectId/shots/$shotId" -Method Put -ContentType 'application/json; charset=utf-8' -Body $shotBody | ConvertTo-Json -Depth 6
Invoke-RestMethod "$api/projects/$projectId/logs" | ConvertTo-Json -Depth 6

curl.exe -i -X OPTIONS "$api/projects/$projectId/shots/$shotId" -H 'Origin: http://localhost:5173' -H 'Access-Control-Request-Method: PUT' -H 'Access-Control-Request-Headers: content-type'
```

首次编辑后应返回 `version: 2`。日志第一项应包含 `step_type: "FFMPEG_SHOT"`、`step: "FFMPEG"` 和 `shot_label: "Shot #1"`。跨域预检应返回 `Access-Control-Allow-Origin: http://localhost:5173`。

## 前端字段与状态映射

| 前端 Mock 或组件 | 阶段 1 接口 |
| --- | --- |
| `StepInputNovel` 的标题、原文、画风、角色输入 | `title`、`novel_text`、`style_anchor`、`character_anchor`。新项目状态为 `DRAFT`，后续阶段预留 `STORYBOARDING`、`GENERATING`、`DONE`、`FAILED`。前端用 `currentStep` 和 `isGenerating` 控制界面，没有对应的项目状态枚举 |
| `simulated_chapter_words`、`scene_theme` | Mock 的示例字数和画面主题，仅供前端演示 |
| `shot_index`、`narration_text`、`image_prompt`、`camera_motion`、`audio_duration_ms` | 字段同名。`validateShot` 的台词为空、超长和画面描述为空规则对应编辑接口的 400 参数校验 |
| `render_version` | 展示字段可读取接口的 `version`，注意这里记录编辑版本，Mock 的重渲染行为由后续流程负责 |
| `artifacts.audio_file`、`artifacts.image_file`、`artifacts.video_file` | 分别对应 `audio_url`、`image_url`、`video_url`，生成前可为空。项目级成片用 `final_video_url`、`total_duration_ms` |
| 前端按台词临时切出的字幕和按音频时长拼出的时间轴 | `subtitle_json` 预留存放字幕内容，接口按 JSON 值返回。前端目前仍自行估算时长和切分字幕 |
| 分镜 `is_reused` | 后端在任务日志上记录复用，单镜的复用展示以后可用对应任务日志派生 |
| 日志 `timestamp`、`shot_label`、`duration_ms`、`message` | 接口同时提供原始字段和抽屉展示字段。按 `created_at` 取 `HH:mm:ss`，`shot_id` 为空时显示“全局”，否则显示分镜序号。 `cost_ms` 映射为 `duration_ms`，`error_msg` 映射为 `message`，无错误文本时为空字符串 |
| 日志 `step`、`status`、`is_reused` | `LLM_SPLIT`、`LLM_REPAIR` 映射为 `LLM`，`FFMPEG_SHOT`、`FFMPEG_CONCAT` 映射为 `FFMPEG`，`TTS`、`IMAGE` 同名。日志 `status` 原样返回，抽屉将 `SUCCESS` 外的值列为异常，`is_reused` 返回布尔值 |

| 后端分镜状态 | 前端状态或文案 |
| --- | --- |
| `PENDING` | 待生成 |
| `VALIDATION_ERROR` | 待修复 |
| `AUDIO_DONE` | 配音完成 |
| `IMAGE_DONE` | 画面完成 |
| `VIDEO_DONE` | 后端为单镜视频已生成预留的状态。前端目前在模拟单镜合成后直接使用 `DONE`，接入时若沿用现有徽标，可将 `VIDEO_DONE` 映射为 `DONE` 展示 |
| `DONE` | 已完成 |
| `FAILED` | 执行失败 |
