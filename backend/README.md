# DramaAI 后端

后端使用 JDK 21、Spring Boot 3.5.16、MyBatis-Plus 3.5.17、MySQL 8.0、Jackson 和 Lombok。支持分镜拆解、定向修复、硅基流动媒体生成、镜头级重跑和 FFmpeg 流复制拼接。默认使用本地 Mock。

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
& $mvn -q -o test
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
| `PUT /api/projects/{projectId}/shots/{shotId}` | 人工提交完整的 `narration_text`、`image_prompt`、`camera_motion`。保存时版本加一，按字段失效规则清理产物。可保存的校验错误会将镜头标为 `VALIDATION_ERROR` |
| `PUT /api/projects/{projectId}/anchors` | 提交 `style_anchor` 和／或 `character_anchor`，返回更新后的项目详情。使用空字符串可清空对应锚点 |
| `POST /api/projects/{projectId}/video/generate` | 按镜号处理分镜，执行缺失步骤并复用已有产物 |
| `POST /api/projects/{projectId}/shots/{shotId}/retry` | 补跑指定镜头。该项目全部镜头视频就绪时自动拼接或复用成片 |
| `GET /api/projects/{projectId}/metrics` | 按 `step_type` 返回已有日志的总次数 `total_count`、执行次数 `executed_count`、复用次数 `reused_count`、失败次数 `failed_count`、总耗时 `total_cost_ms`、复用率 `reuse_rate` |
| `GET /api/projects/{projectId}/logs` | 按 `created_at`、`id` 倒序返回任务日志 |

分镜开始拆解时项目进入 `STORYBOARDING`。拆解产出后继续保持 `STORYBOARDING`，表示分镜待确认，即使错题本仍有错误。合格镜头为 `PENDING`，等待媒体生成。初次入库的版本为 1，成功修复、人工保存和锚点失效都会递增涉及镜头的版本。每次 LLM 调用写一条日志，修复日志绑定实际 `shot_id`。模板兜底也使用 `LLM_REPAIR` 记录，并在日志消息标明来源。

非法 JSON 最多再拆解一次，无法解析、模型调用失败或全局结构错误会将项目置为 `FAILED`，返回 HTTP 422。该响应仍包含 `data.remaining_errors`，`shot_index: null` 表示全局错误。`data.shots` 返回上次保存的分镜列表。其他接口失败保留 `data: null`。默认关闭兜底，逐镜错误保留在 `remaining_errors`，供人工编辑。

生成、手动修复与人工编辑按项目串行写入。整个生成请求使用一个事务，读取接口在提交前看到上一份已提交的分镜。重新拆解时，在新结果结构合法后替换原有待生成草稿，历史任务日志保留，指向被替换行的 `shot_id` 清空。已经进入媒体阶段的项目或分镜受到替换保护。

## 媒体状态与失效规则

| 实质变更 | 清理的镜头产物 | 校验通过后的镜头状态 |
| --- | --- | --- |
| 台词 `narration_text` | 配音 URL、配音时长、字幕和镜头视频 | `PENDING` |
| 画面词 `image_prompt` | 图片和镜头视频 | 有配音为 `AUDIO_DONE`，其余为 `PENDING` |
| 运镜 `camera_motion` | 镜头视频 | 配音和图片齐备为 `IMAGE_DONE`，仅有配音为 `AUDIO_DONE`，其余为 `PENDING` |
| 画风或角色锚点 | 全部分镜的图片和镜头视频 | 保留 `VALIDATION_ERROR`。其余镜头有配音为 `AUDIO_DONE`，无配音为 `PENDING` |

比较字段时忽略首尾空白。修改多个字段时取失效集合的并集，手动修复使用同一规则。发生失效时成片 URL 清空，总时长归零，已完成项目回到 `STORYBOARDING`。生图调用前拼接画风与角色锚点，镜头的 `image_prompt` 保留可编辑的原始内容。

生成接口和单镜续跑接口都返回 `project_status`、`total_duration_ms`、`final_video_url`、`executed_steps`、`reused_steps`、`failed_shots` 和 `concat_error`。项目没有分镜或存在 `VALIDATION_ERROR` 时返回 HTTP 422，错误消息列出有校验错误的镜头 ID。媒体步骤失败时，响应中的 `failed_shots` 带有本次失败镜头、步骤和错误信息。已成功的产物随该请求提交，供下一次复用。拼接失败时从 `concat_error` 查询原因，下一次生成可复用已渲染的镜头。单镜续跑后若仍有镜头待生成，项目回到 `STORYBOARDING`，若仍有失败镜头则为 `FAILED`。

执行次数包含调用失败的步骤。复用记为 `DONE`，耗时为零。复用率为复用次数除以总次数，取值为 0–1。Mock 字幕为空 JSON 数组。真实媒体模式用 ffprobe 读取 MP3 时长，按中英文标点和有效字符权重生成 `[{text,startMs,endMs}]` 和 UTF-8 SRT。字幕默认每段最多 16 字，可用 `DRAMAAI_MEDIA_SUBTITLE_MAX_CHARS` 调整。

| 媒体配置项 | 环境变量 | 默认值 |
| --- | --- | --- |
| `dramaai.media.provider` | `DRAMAAI_MEDIA_PROVIDER` | `mock` |
| `dramaai.media.mock.fault-mode` | `DRAMAAI_MEDIA_MOCK_FAULT_MODE` | `none` |
| `dramaai.media.mock.fault-shot-index` | `DRAMAAI_MEDIA_MOCK_FAULT_SHOT_INDEX` | `2` |
| `dramaai.media.mock.fault-step` | `DRAMAAI_MEDIA_MOCK_FAULT_STEP` | `IMAGE` |

Mock 产物使用确定性的 `mock://` 标识。将故障模式设为 `once` 可在每个匹配镜头的指定步骤首次调用时模拟失败，设为 `always` 可持续模拟失败。可选步骤为 `TTS`、`IMAGE`、`FFMPEG_SHOT`。重启进程会重置 `once` 注入记录。

## 硅基流动与 FFmpeg

Windows 下可通过 WinGet 安装 FFmpeg，随后打开新终端检查版本。需要支持 `libx264`、`aac` 和用于烧录字幕的 `libass`。[FFmpeg 下载页](https://ffmpeg.org/download.html) · [Gyan Windows 构建](https://www.gyan.dev/ffmpeg/builds/)

```powershell
winget install --id Gyan.FFmpeg --exact
ffmpeg -version
ffprobe -version
```

在本地配置 `SILICONFLOW_API_KEY` 后，将以下模板用于 `src/main/resources/application-local.yml`，并启动 `local` profile。使用已按「建库与启动」初始化的 MySQL 数据库。LLM 沿用 OpenAI 兼容的 `model` 和 `messages` 请求，生图和语音分别使用 Kolors 与 CosyVoice2。[分镜模型接口](https://docs.siliconflow.cn/docs/userguide/capabilities/text-generation) · [生图接口](https://docs.siliconflow.cn/docs/userguide/capabilities/images) · [语音接口](https://docs.siliconflow.cn/docs/api/audio-speech-post)

```yaml
dramaai:
  llm:
    provider: openai
    openai:
      base-url: ${SILICONFLOW_BASE_URL:https://api.siliconflow.cn/v1}
      api-key: ${SILICONFLOW_API_KEY}
      model: deepseek-ai/DeepSeek-V3.2
      read-timeout: 90s
  media:
    provider: siliconflow
    storage-dir: ./data
    siliconflow:
      api-key: ${SILICONFLOW_API_KEY}
    video:
      ffmpeg-path: ffmpeg
      ffprobe-path: ffprobe
      burn-subtitles: true
      subtitle-font: Microsoft YaHei
```

镜头产物写入 `projects/{projectId}/shots/{shotId}/v{version}/`，成片写入 `projects/{projectId}/final.mp4`。默认存储目录为 `backend/data`（从后端目录启动），可通过 `DRAMAAI_MEDIA_STORAGE_DIR` 覆盖。接口返回同源 `/media/...` 路径，可直接用于音频、图片和视频播放。切换到真实模式后，生成接口会补齐仍使用 Mock URL 或缺少本地文件的步骤。仅修改画面或运镜时，可继续使用旧版本配音和同目录的 SRT。

镜头输出统一为 720×1280、25 fps、H.264、`yuv420p`、12800 视频时基和 44.1 kHz 双声道 AAC。支持 `zoom_in`、`zoom_out`、`pan_left`。字幕默认烧录，可将 `dramaai.media.video.burn-subtitles` 设为 `false`。拼接清单按视频流时长对齐镜头边界，成片通过 `-c copy` 拼接，再用 ffprobe 读取总时长。

## PowerShell 验证

在 `backend/` 运行阶段 4 验收。默认用 FFmpeg 合成测试图片和音频，渲染三镜并比较同一批 MP4 的流复制与全量重编码耗时。脚本输出毫秒数和以重编码为基准的加速比。已有项目可在 Java 中把项目 ID 和按镜号排序的镜头视频 URL 传给 `FfmpegShotVideoComposer.benchmarkConcat`，基准输出保存在临时目录。

```powershell
& $mvn -q -o test
.\scripts\verify-media.ps1
# 便携版可用 -FfmpegBin 指向同时包含 ffmpeg.exe 和 ffprobe.exe 的目录
# 显式执行付费 API 验收，使用已初始化的本地数据库和上述配置
.\scripts\verify-media.ps1 -UseRealApi
```

在 `backend/` 下运行阶段 3 验收脚本。脚本使用 JDK 21 和缓存 Maven 打包，在 `target/` 建立独立 MySQL 8.0 数据目录，用临时本机端口验证生成、镜头编辑、锚点失效、单镜续跑和 HTTP 422，并直接读取 `gen_task_log` 核对统计。可以用 `-JavaHome` 和 `-MysqlBin` 指定本机安装目录，或用 `-SkipBuild` 使用已有的可执行 JAR。

```powershell
& $mvn -q test
.\scripts\verify-workflow.ps1
```

验证阶段 2 时，用以下配置启动后端，再在另一个 PowerShell 中执行分镜验收脚本。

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
| `novel_text`、`style_anchor`、`character_anchor` | 同名。画风和角色锚点由 `PromptAnchorBuilder` 在调用生图前拼接，数据库存放可编辑的原始 `image_prompt` |
| `shot_index`、`narration_text`、`image_prompt`、`camera_motion` | 同名。镜号为从 1 开始的连续正整数。按前端 JavaScript 规则去除首尾空白后，台词长度默认 1–300 个 UTF-16 代码单元，画面描述至少一字符，运镜支持 `zoom_in`、`zoom_out`、`pan_left` |
| `validateShot` 的 `field`、`message` | 错题本返回 `shot_index`、`field`、`reason`。展示时可将 `reason` 用作消息，按 `shot_index` 归入相应镜头 |
| `render_version` | 后端的编辑版本 `version`，也用于标识 Mock 产物 |
| `artifacts`、`audio_duration_ms` | 产物字段为 `audio_url`、`image_url`、`video_url`，字幕为 `subtitle_json`，时长字段同名 |
| `simulated_chapter_words`、`scene_theme` | 前端演示字段 |
| 日志 `timestamp`、`shot_label`、`duration_ms`、`message` | 分别由 `created_at`、`shot_id`、`cost_ms`、`error_msg` 映射。媒体复用由 `is_reused` 标记 |
| 日志 `step` | `LLM_SPLIT`、`LLM_REPAIR` 映射为 `LLM`，`FFMPEG_SHOT`、`FFMPEG_CONCAT` 映射为 `FFMPEG`，`TTS`、`IMAGE` 同名 |

阶段 1 的项目、分镜与任务步骤枚举继续使用。前端的分镜文案依次为 `PENDING`（待生成）、`VALIDATION_ERROR`（待修复）、`AUDIO_DONE`（配音完成）、`IMAGE_DONE`（画面完成）、`DONE`（已完成）和 `FAILED`（执行失败）。后端预留的 `VIDEO_DONE` 在沿用现有前端徽标时可映射为 `DONE` 展示。

## 阶段 6 · Redis 与 RocketMQ

默认 `DRAMAAI_ASYNC_ENABLED=false` 和 `DRAMAAI_REDIS_ENABLED=false`，可离线使用原有同步接口。Redis 开关可单独用于同步媒体缓存和 AI 限流。完整异步联调需要两个开关。

### 启动与验收

1. 在 Docker Desktop 的设置中启用 WSL 2 引擎，使用 Linux 容器。在仓库根目录执行 `docker compose up -d --wait` 和 `docker compose ps`。
2. 从 `backend/` 用具备建表权限的账号登录 MySQL，`USE dramaai` 后执行 `SOURCE src/main/resources/db/migration_stage6.sql`。脚本可重复执行，只创建 `media_generation_task` 表。已有为 `dramaai.*` 授予的 SELECT、INSERT、UPDATE 权限适用于新表。
3. 沿用上面的 JDK 21、Maven 和 MySQL 连接设置。在后端目录启动 Mock 验收实例。

   ```powershell
   $env:DRAMAAI_ASYNC_ENABLED = 'true'
   $env:DRAMAAI_REDIS_ENABLED = 'true'
   & $mvn -q -o spring-boot:run '-Dspring-boot.run.arguments=--dramaai.llm.provider=mock --dramaai.llm.mock.fault=none --dramaai.media.provider=mock --dramaai.media.mock.fault-mode=none'
   ```

4. 在仓库根目录运行 `.\backend\scripts\verify-middleware.ps1`。脚本用两个新项目测试 202 延迟、并发请求合并、Redis 租约阻塞、MQ 出片和重投幂等、跨项目 TTS/生图复用及 SSE。可传 `-BaseUrl`、`-Topic` 或 `-Docker` 调整本机地址、Topic 或 Docker CLI 路径。脚本保留验收项目以便检查账本。
5. 结束时先停止后端，再在根目录运行 `docker compose down`。Compose 保留 Redis 和 RocketMQ 数据卷。Redis 缓存索引过期后，本地缓存文件仍保留，供已出片项目引用。

Windows 下找不到 Docker CLI 或报 `docker-credential-desktop` 找不到时，将 Docker Desktop 的 `resources\bin` 加入当前 PowerShell 的 PATH。端口冲突可用 `Get-NetTCPConnection -State Listen -LocalPort 6379,9876,10909,10911,10912,8080` 排查。查看 Broker 启动日志用 `docker compose logs rmqbroker`。宿主机收到 Broker 返回的地址应为 `127.0.0.1:10911`，由 `docker/rocketmq/broker.conf` 的 `brokerIP1` 指定。该编排面向宿主机运行的 Spring Boot。

配置使用 Boot 3.5.16 管理的 Redis Starter，以及 RocketMQ Spring Starter 2.3.5 带来的 5.3.2 Java 客户端。应用在异步开关下显式装配客户端，以访问重投次数和原生死信路由。Broker 镜像为 5.5.0。 [Apache RocketMQ Compose 文档](https://rocketmq.apache.org/docs/quickStart/03quickstartWithDockercompose/) · [RocketMQ 客户端配置](https://rocketmq.apache.org/docs/4.x/parameterConfiguration/01local/)

| 设置 | 默认值 |
| --- | --- |
| `REDIS_HOST` / `REDIS_PORT` | `127.0.0.1` / `6379` |
| `ROCKETMQ_NAME_SERVER` | `127.0.0.1:9876` |
| `DRAMAAI_ASYNC_TOPIC` / `DRAMAAI_ASYNC_CONSUMER_GROUP` | `dramaai-media` / `dramaai-media-worker` |
| `DRAMAAI_ASYNC_MAX_RETRIES` / `DRAMAAI_ASYNC_RETRY_FIRST_DELAY_LEVEL` | 3 次重试，从 RocketMQ 延时级别 3 开始（默认 10 秒、30 秒、1 分钟） |
| `dramaai.redis.project-lock-ttl` / `cache-lock-ttl` | 30 秒 / 10 分钟。MySQL 项目行锁持续到当前步骤提交 |
| `dramaai.redis.cache-ttl` / `cache-wait` | 7 天 / 10 秒 |
| `dramaai.redis.rate-limit.{llm,image,tts}-qps` / `max-wait` | 各 2 QPS / 5 秒 |

### 进度、重试与重放

- 全片生成与单镜续跑在异步模式下返回 HTTP 202，`data.task_id` 是任务 ID。同项目相同请求在任务运行时合并。异步任务使用提交时的镜头版本，消费时发现版本变化会结束该任务，提交新任务即可按最新版本生成。
- 使用 `GET /api/projects/{projectId}/progress?taskId={taskId}` 轮询，或调用 `GET /api/projects/{projectId}/progress/stream?taskId={taskId}` 接收 SSE。每条 `progress` 事件包含完整快照，包括任务状态、完成步骤数、百分比和各镜头的 `shot_id`、`step_type`、`status`。流每 10 秒空闲发送心跳，达到终态自动关闭。前端断线后轮询同一个任务。单镜任务完成后，可在项目状态中查看当前是否已满足成片条件。
- 每条 MQ 消息用 `taskId:stepIndex` 标识任务计划中的唯一镜头、版本和步骤。产物、账本和步骤游标在同一数据库事务内提交。任务首次投递与每个后续步骤通过同一张表恢复发送。已提交步骤的重投会跳过，重复的失败投递也在同一重试次数内跳过调用。真正的外部调用与数据库提交间存在故障窗口，进程在供应商响应落地前终止时，外部调用可能重试。
- 重试耗尽后，任务标记为 `FAILED`，Broker 将消息路由到 `%DLQ%{consumerGroup}`。用进度快照和 `/logs` 定位失败原因。修复后调用成片生成或单镜续跑接口，创建新任务并复用已提交产物。已终止任务的原始消息适合排查，重发仍会命中幂等记录。MySQL 持续不可用到 Broker 耗尽重试时，需在恢复后根据 DLQ 中的任务 ID 核对任务状态。
