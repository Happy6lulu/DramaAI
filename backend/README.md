# DramaAI 后端 · 阶段 2

后端使用 JDK 21、Spring Boot 3.5.16、MyBatis-Plus 3.5.17、MySQL 8.0、Jackson 和 Lombok。阶段 2 提供分镜拆解、全量错题本、自动与手动定向修复。默认使用本地 Mock。现有 Vite 前端继续运行自己的演示流程。

## 建库与启动

在 `backend/` 中用具备建库和授权权限的账号连接 MySQL。

```powershell
cd backend
mysql -h 127.0.0.1 -P 3306 -u root -p --default-character-set=utf8mb4
```

在 MySQL 客户端执行以下命令，并替换示例密码。已有阶段 1 数据库时，沿用原表结构，为原应用账号补授 `story_shot` 的 `DELETE` 权限即可。

```sql
CREATE DATABASE IF NOT EXISTS dramaai CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
USE dramaai;
SOURCE src/main/resources/db/schema.sql
CREATE USER 'dramaai'@'127.0.0.1' IDENTIFIED BY 'replace-with-your-local-password';
GRANT SELECT, INSERT, UPDATE ON dramaai.* TO 'dramaai'@'127.0.0.1';
GRANT DELETE ON dramaai.story_shot TO 'dramaai'@'127.0.0.1';
```

```powershell
$env:JAVA_HOME = 'C:\Program Files\Java\jdk-21.0.10'
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
$mvn = (Get-ChildItem "$env:USERPROFILE\.m2\wrapper\dists\apache-maven-3.10.0-bin" -Filter mvn.cmd -Recurse |
    Select-Object -First 1).FullName
& $mvn -v
$env:DB_URL = 'jdbc:mysql://127.0.0.1:3306/dramaai'
$env:DB_USERNAME = 'dramaai'
$env:DB_PASSWORD = 'replace-with-your-local-password'
& $mvn test
& $mvn spring-boot:run
```

使用 PATH 中的 Maven 时可直接运行 `mvn test` 和 `mvn spring-boot:run`。JDBC 地址和用户名的默认值见上例，密码默认为空，`SERVER_PORT` 默认为 `8080`。`application.yml` 关闭了启动时自动建表。CORS 允许 `http://localhost:5173` 和 `http://127.0.0.1:5173` 调用 `/api/**`。

## 模型和分镜配置

| 配置项 | 环境变量 | 默认值 |
| --- | --- | --- |
| `dramaai.llm.provider` | `DRAMAAI_LLM_PROVIDER` | `mock` |
| `dramaai.llm.mock.fault` | `DRAMAAI_LLM_MOCK_FAULT` | `none` |
| `dramaai.llm.openai.base-url` | `OPENAI_BASE_URL` | `https://api.openai.com/v1` |
| `dramaai.llm.openai.api-key` | `OPENAI_API_KEY` | 空 |
| `dramaai.llm.openai.model` | `OPENAI_MODEL` | `your-model` |
| `dramaai.llm.openai.connect-timeout` | `OPENAI_CONNECT_TIMEOUT` | `5s` |
| `dramaai.llm.openai.read-timeout` | `OPENAI_READ_TIMEOUT` | `30s` |
| `dramaai.storyboard.min-shots` | `DRAMAAI_STORYBOARD_MIN_SHOTS` | `1` |
| `dramaai.storyboard.max-shots` | `DRAMAAI_STORYBOARD_MAX_SHOTS` | `8` |
| `dramaai.storyboard.narration-min-len` | `DRAMAAI_STORYBOARD_NARRATION_MIN_LEN` | `1` |
| `dramaai.storyboard.narration-max-len` | `DRAMAAI_STORYBOARD_NARRATION_MAX_LEN` | `300` |
| `dramaai.storyboard.max-repair-rounds` | `DRAMAAI_STORYBOARD_MAX_REPAIR_ROUNDS` | `2` |
| `dramaai.storyboard.enable-fallback` | `DRAMAAI_STORYBOARD_ENABLE_FALLBACK` | `false` |

切换到 OpenAI 兼容服务时，将 provider 设为 `openai`，提供密钥和实际模型。base URL 填 API 根地址，例如带 `/v1` 的地址，客户端追加 `/chat/completions`。也可以把本地配置放在被 Git 忽略的 `src/main/resources/application-local.yml`，设置 `SPRING_PROFILES_ACTIVE=local`。

Mock 可用 `wrapped-json` 返回带前后说明和代码围栏的 JSON。设为 `repairable` 时，第 2 镜台词超长，第 3 镜画面词为空，修复会给出有效字段。设为 `unrepairable` 时，初始故障相同，修复返回原镜头以演示轮数熔断和模板兜底。故障开关通过启动配置生效。验证第 2、3 镜故障时使用至少生成三镜的验收样本。

## 接口与状态

成功返回 `{"code":0,"message":"OK","data":...}`。ID 在 JSON 中使用十进制字符串，字段为 snake_case。

| 方法和路径 | 行为 |
| --- | --- |
| `GET /api/health` | 返回 `data.status = "UP"` |
| `POST /api/projects` | 提交 `title`、`novel_text`、`style_anchor`、`character_anchor`，创建 `DRAFT` 项目 |
| `GET /api/projects/{id}` | 查询项目及按镜号升序排列的分镜 |
| `POST /api/projects/{projectId}/storyboard/generate` | 同步拆解、校验、定向修复，返回 `project_id`、`project_status`、`total_shots`、`repair_rounds`、`fallback_applied`、`remaining_errors`、`shots` |
| `POST /api/projects/{projectId}/shots/{shotId}/repair` | 对一个 `VALIDATION_ERROR` 镜头尝试一次修复，返回 `shot` 和 `remaining_errors`。成功后版本加一，失败时保留原行并返回错误。对无可修复问题的镜头返回 409 |
| `PUT /api/projects/{projectId}/shots/{shotId}` | 人工提交完整的 `narration_text`、`image_prompt`、`camera_motion`。校验有效时版本加一，曾经有错误的镜头变为 `PENDING` |
| `GET /api/projects/{projectId}/logs` | 按 `created_at`、`id` 倒序返回任务日志 |

分镜开始拆解时项目进入 `STORYBOARDING`。拆解产出后继续保持 `STORYBOARDING`，表示分镜待确认，即使错题本仍有错误。合格镜头为 `PENDING`，等待后续阶段触发生成。初次入库的版本为 1，自动、手动或模板修复通过时才递增问题镜头的版本。每次 LLM 调用写一条日志，修复日志绑定实际 `shot_id`。模板兜底也使用 `LLM_REPAIR` 记录，并在日志消息标明来源。

非法 JSON 最多再拆解一次，无法解析、模型调用失败或全局结构错误会将项目置为 `FAILED`，返回 HTTP 422。该响应仍包含 `data.remaining_errors`，`shot_index: null` 表示全局错误。`data.shots` 返回上次保存的分镜列表。其他接口失败保留 `data: null`。默认关闭兜底，逐镜错误保留在 `remaining_errors`，供人工编辑。

生成、手动修复与人工编辑按项目串行写入。整个生成请求使用一个事务，读取接口在提交前看到上一份已提交的分镜。重新拆解时，在新结果结构合法后替换原有待生成草稿，历史任务日志保留，指向被替换行的 `shot_id` 清空。已经进入媒体阶段的项目或分镜受到替换保护。

## PowerShell 验证

用以下配置启动后端，再在另一个 PowerShell 中执行验收脚本。脚本会创建一个测试项目并检查生成响应、项目详情和任务日志。

```powershell
# 启动后端的终端
$env:DRAMAAI_LLM_PROVIDER = 'mock'
$env:DRAMAAI_LLM_MOCK_FAULT = 'repairable'
$env:DRAMAAI_STORYBOARD_ENABLE_FALLBACK = 'false'
& $mvn spring-boot:run
```

```powershell
# 运行验证的终端，位于 backend/
curl.exe -i 'http://localhost:8080/api/health'
.\scripts\verify-storyboard.ps1 -Scenario Repairable
```

预期一轮修复，三镜版本为 `1,2,2`，日志包含一条 `LLM_SPLIT` 和两条绑定问题镜头 ID 的 `LLM_REPAIR`。将故障配置改为 `unrepairable` 后重启，关闭兜底时执行 `-Scenario Unrepairable`，开启兜底时执行 `-Scenario Fallback`。前者验证两轮熔断、手动修复失败和人工编辑，后者验证模板兜底及日志。

已有测试项目时，可单独调用生成与修复接口。

```powershell
$api = 'http://localhost:8080/api'
Invoke-RestMethod "$api/projects/$projectId/storyboard/generate" -Method Post | ConvertTo-Json -Depth 8
Invoke-RestMethod "$api/projects/$projectId/shots/$shotId/repair" -Method Post | ConvertTo-Json -Depth 8
Invoke-RestMethod "$api/projects/$projectId/logs" | ConvertTo-Json -Depth 8
```

## 前端字段与状态映射

| 前端字段或规则 | 后端接口 |
| --- | --- |
| `novel_text`、`style_anchor`、`character_anchor` | 同名。画风和角色锚点由 `PromptAnchorBuilder` 在未来调用生图时拼接，数据库存放可编辑的原始 `image_prompt` |
| `shot_index`、`narration_text`、`image_prompt`、`camera_motion` | 同名。镜号为从 1 开始的连续正整数。按前端 JavaScript 规则去除首尾空白后，台词长度默认 1–300 个 UTF-16 代码单元，画面描述至少一字符，运镜支持 `zoom_in`、`zoom_out`、`pan_left` |
| `validateShot` 的 `field`、`message` | 错题本返回 `shot_index`、`field`、`reason`。展示时可将 `reason` 用作消息，按 `shot_index` 归入相应镜头 |
| `render_version` | 后端的编辑版本 `version`。真实媒体渲染由后续阶段处理 |
| `artifacts`、`audio_duration_ms` | 产物字段为 `audio_url`、`image_url`、`video_url`，字幕为 `subtitle_json`，时长字段同名 |
| `simulated_chapter_words`、`scene_theme` | 前端演示字段 |
| 日志 `timestamp`、`shot_label`、`duration_ms`、`message` | 分别由 `created_at`、`shot_id`、`cost_ms`、`error_msg` 映射，本分镜阶段复用标记为 `false` |
| 日志 `step` | `LLM_SPLIT`、`LLM_REPAIR` 映射为 `LLM`，`FFMPEG_SHOT`、`FFMPEG_CONCAT` 映射为 `FFMPEG`，`TTS`、`IMAGE` 同名 |

阶段 1 的项目、分镜与任务步骤枚举继续使用。前端的分镜文案依次为 `PENDING`（待生成）、`VALIDATION_ERROR`（待修复）、`AUDIO_DONE`（配音完成）、`IMAGE_DONE`（画面完成）、`DONE`（已完成）和 `FAILED`（执行失败）。后端预留的 `VIDEO_DONE` 在沿用现有前端徽标时可映射为 `DONE` 展示。
