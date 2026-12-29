# DramaAI 后端开测前审计与补测

日期为 2026-12-29（北京时间）。基于 `8f1397c` 及开测时已有的阶段 7 工作区变更。阶段 1 为只读代码审计，阶段 2 为离线及本机 Mock 实测。真实硅基流动 API 全部未执行。此次新增三个手动运行的脚本及本报告。

## 阶段 1 · 只读审计

### 实际位置和入口

| 项目 | 仓库位置或接口 |
| --- | --- |
| 历史离线基准 | [backend/README.md 第 261–298 行](../README.md#L261) |
| 基础设施 | [verify-middleware.ps1](../scripts/verify-middleware.ps1)、[migration_stage6.sql](../src/main/resources/db/migration_stage6.sql)、[migration_stage7.sql](../src/main/resources/db/migration_stage7.sql) |
| 提交和单镜续跑 | `GenerationController` 的 `POST /api/projects/{projectId}/video/generate`、`POST /api/projects/{projectId}/shots/{shotId}/retry`，异步模式下进入 `AsyncGeneration.submit` |
| 查询 | `GenerationProgressController` 的 `GET /api/projects/{projectId}/progress?taskId={taskId}` 和 `GET /api/projects/{projectId}/progress/stream`。`ProjectController` 提供 `GET /api/projects/{projectId}/logs` 和 `GET /api/projects/{projectId}/metrics` |
| 分镜生成和修复 | `StoryboardController` 的 `POST /api/projects/{projectId}/storyboard/generate`、`POST /api/projects/{projectId}/shots/{shotId}/repair` |

README 历史基准每组为 1 轮预热、3 轮正式测量，使用固定延时 Mock 和真实 FFmpeg。总墙钟中位数 9.904 s → 3.340 s，流复制进程中位数 123 ms → 126 ms。这组数不含数据库、Redis、RocketMQ 和线上限流开销。本次未复跑该历史全流程对照。当前 README 未找到约 85 ms 异步受理或 57 项测试的可定位记录。第 2 阶段独立报告本次受理样本及回归数。

### `gen_task_log` 的覆盖范围

| 路径 | 保存内容及统计边界 |
| --- | --- |
| TTS、生图、单镜渲染、拼接执行成功 | `DONE`，`is_reused=0`，客户端或合成器返回的 `cost_ms` 与追踪 ID。TTS 包含请求、音频探测和落盘，生图包含请求、下载和落盘，FFmpeg 包含对应合成器的操作耗时。Redis 缓存外层的部分开销不在供应商耗时内 |
| 镜头产物、Redis 内容键、成片复用 | `DONE`，`is_reused=1`，`cost_ms=0`，追踪 ID 空。0 是记账约定。单镜续跑中未纳入计划的其他镜头不新增复用账本行 |
| 媒体步骤失败 | 已提交的尝试记录 `FAILED`、`is_reused=0`、错误详情及该步经过时间。Redis 缓存锁等待等失败可计入失败耗时，具体取决于抛出位置 |
| 重试、重复投递 | 一次逻辑步骤可先后有多条失败及一条成功记录。并行消费以工作行锁、消息索引和完成位图拦截重复投递，并跳过已完成的素材。`gen_task_log` 无生成任务 ID、尝试序号和每步骤去重键，项目聚合会把多轮执行、失败尝试与复用累计在一起 |
| 账本未覆盖的失败 | 提交校验拒绝、分镜或项目锁争用、中间件异常、版本变化导致的取消，会分别由 HTTP 错误、进度或 MQ 状态反映。事务回滚会撤回该事务内的日志。如果供应商已经响应而提交未成功，后续重试仍有重复外部调用的窗口 |
| LLM 拆解和修复 | `LLM_SPLIT`、`LLM_REPAIR` 逐尝试记录从请求开始至解析校验的耗时及错误。解析失败最多再拆解一次，上游调用异常直接结束拆解。模板也占用 `LLM_REPAIR`，用详情识别。项目指标的 `failed_count` 仅统计 `FAILED`，`VALIDATION_ERROR` 独立存在于日志 |

`external_task_id` 在硅基流动 TTS 和生图 POST 上取 `x-request-id`，其次尝试 `x-siliconcloud-trace-id`，没有合适响应头时沿用本地 UUID 追踪号。图片下载沿用生成追踪 ID。FFmpeg 和 Mock 使用本地标识，LLM 日志留空。当前链路使用同步供应商响应，该字段未提供可轮询的上游异步任务 ID。阶段 3 应分别报告墙钟耗时和各阶段耗时之和。并行步骤会重叠，阶段耗时除以墙钟可描述各阶段的相对量级，占比之和可能超过 100%。

代码位置见 [GenerationWorkflow](../src/main/java/com/dramaai/workflow/GenerationWorkflow.java#L155)、[AsyncGeneration](../src/main/java/com/dramaai/async/AsyncGeneration.java#L165)、[任务账本表](../src/main/resources/db/schema.sql#L36)、[聚合 SQL](../src/main/java/com/dramaai/mapper/GenTaskLogMapper.java#L12)、[SiliconFlowHttp](../src/main/java/com/dramaai/media/SiliconFlowHttp.java#L72) 和 [StoryboardWorkflow](../src/main/java/com/dramaai/workflow/StoryboardWorkflow.java#L110)。

### 限流、并发和超时

| 配置项 | 基础值与覆盖 |
| --- | --- |
| 异步、Redis | 基础值均为 `false`，可用 `DRAMAAI_ASYNC_ENABLED`、`DRAMAAI_REDIS_ENABLED` 启用。`REDIS_HOST`、`REDIS_PORT` 和 `ROCKETMQ_NAME_SERVER` 可设地址。Redis 连接及命令超时均为 2 s |
| 滑动窗口 | Lua 用 Redis `TIME` 和有序集合，固定滑动 1,000 ms。每个操作分别 2 QPS，等待上限 5 s。可分别通过 `DRAMAAI_REDIS_RATE_LIMIT_LLM_QPS`、`DRAMAAI_REDIS_RATE_LIMIT_TTS_QPS`、`DRAMAAI_REDIS_RATE_LIMIT_IMAGE_QPS`、`DRAMAAI_REDIS_RATE_LIMIT_MAX_WAIT` 或 Spring 属性覆盖。键按操作共享，同一个 Redis DB 内的实例共用配额 |
| 跨镜和同镜并发 | RocketMQ 消费线程最小值和最大值均为每实例 4。单次同镜素材工作最多在虚拟线程上并行 1 个 TTS 和 1 个生图，无单独的素材线程池上限配置。理论同时在途素材上限为 8，实际受调度、缓存与限流约束 |
| FFmpeg | `dramaai.media.video.render-concurrency=2`，每实例公平信号量，单镜编码和拼接共用。可用 `DRAMAAI_MEDIA_VIDEO_RENDER_CONCURRENCY` 覆盖。进程超时 120 s |
| LLM | `OpenAiCompatibleLlmClient` 的连接 5 s、读取 30 s，通过 `OPENAI_CONNECT_TIMEOUT`、`OPENAI_READ_TIMEOUT` 设置基础值。`application-local.yml` 单独设读取 90 s，连接沿用基础值。当前 LLM HTTP 客户端无自动重试 |
| TTS、生图 | `SiliconFlowHttp` 使用同一 60 s 值设置连接超时、请求超时和等待完整响应体的上限，图片下载也使用 60 s。`DRAMAAI_MEDIA_SILICONFLOW_TIMEOUT_SECONDS` 可覆盖。每次客户端调用对 429 或 5xx 最多再试 2 次，间隔 250、500 ms，网络或读取超时由调用立即抛出。MQ 重试额度独立，基础值 3 |

每类 2 QPS 意味着同一类型的五镜突发会分批获得配额，TTS 与生图可同时通过各自的窗口。空闲时通常表现为每类先放 2 个，余下请求等待窗口释放。慢响应可与后续请求重叠，因此 2 QPS 不能转换成固定在途数。阈值只能约束同一 Redis DB 的开始速率，无法消除供应商按账户、模型、在途并发或其他窗口返回 429 的可能。Mock 自动化测得的是本地行为，供应商的实际配额和 429 频率未执行。

最终错误文本区分本地 `限流服务未授予配额` 和上游 `HTTP 429`。本地配额等待、重试成功前收到的 429、供应商重试次数都没有结构化账本记录。媒体内部重试会再次申请 POST 配额，图片下载 GET 不申请。Redis 不可用等故障也可能折叠为未授予配额。`local` Profile 选择真实供应商且配置含明文密钥。补测显式覆盖为 Mock，并给真实客户端参数提供回环地址及空密钥。

来源见 [application.yml](../src/main/resources/application.yml)、[application-local.yml](../src/main/resources/application-local.yml)、[RedisAiRateLimiter](../src/main/java/com/dramaai/middleware/RedisAiRateLimiter.java)、[RocketTaskTransport](../src/main/java/com/dramaai/async/RocketTaskTransport.java#L52)、[FFmpeg 合成器](../src/main/java/com/dramaai/media/FfmpegShotVideoComposer.java#L39) 和 [LLM 客户端](../src/main/java/com/dramaai/llm/OpenAiCompatibleLlmClient.java#L48)。

### 缓存隔离及分镜统计

- Redis 缓存键为 `dramaai:media:<SHA-256>`。`RedisMediaArtifactCache` 对长度前缀编码后的 UTF-8 字段散列。字段包括操作、供应商、API 基址、文本。TTS 还含音色、模型、语速、采样率及字幕分段长度，生图还含模型和尺寸。生图文本是组装后的锚点与分镜提示词。键不含项目 ID，锁为 `dramaai:lock:content:<hash>`。默认缓存 7 天，争抢等待上限 60 s。
- 冷测用专用 Redis DB、独立媒体目录和未附加产物的新项目。暖测用同一环境中的第二个新项目和逐镜完全相同的内容及配置，确保走 Redis 而非已有镜头产物。共用 Redis 时以唯一输入隔离，按实现算法计算精确键。仅在确认由本次测试创建且无在途工作后删除这些键。文件清理限定于测试目录。
- 分镜响应已有 `repair_rounds`、`fallback_applied`、`remaining_errors` 及逐镜状态。每个新项目取一次响应及该次日志。首轮通过要求首条 `LLM_SPLIT` 成功、无重写、无模板、无剩余错误。二次解析后通过单列。定向重写后通过要求至少一条真实 `LLM_REPAIR`、无模板且无剩余错误。模板降级从 `fallback_applied` 和 `已应用模板兜底` 日志确认。全局校验失败、422 和仍有错误的样本单列，保留在分母中。重写轮数取响应，实际模型尝试取上游 POST 计数。模板在默认配置下关闭，评估降级率时需显式开启。

来源见 [缓存实现](../src/main/java/com/dramaai/media/RedisMediaArtifactCache.java#L54)、[分镜响应](../src/main/java/com/dramaai/llm/StoryboardResponseDTO.java) 和 [分镜工作流](../src/main/java/com/dramaai/workflow/StoryboardWorkflow.java#L63)。

## 阶段 2 · 离线基准与本地实测

| 用例 | 样本或轮数 | 实测结论 | 状态 |
| --- | --- | --- | --- |
| FFmpeg concat | 同一 5 镜，每组预热 1 轮、正式 3 轮 | 流复制中位数 **86.650 ms**，重编码中位数 **901.492 ms** | 完成 |
| 异步受理 | 3 次预热、20 次正式，每次独立 5 镜项目 | 中位数 **16.548 ms**，P95 **35.621 ms**，全部 202，后续均完成 | 完成 |
| 同项目防重 | 1 轮 16 个并发 POST | 16 个 202、1 个任务 ID、1 条实际数据库任务、查询时 1 条活跃 | 完成 |
| 缓存防击穿 | 1 个冷 SHA-256 TTS 键、10 线程 | **1 次 Mock 调用、9 次命中**，10 次返回同一产物 URL | 完成 |
| Redis Lua 限流 | 三类各 1 轮 4 个突发请求，另测默认等待 | 零等待时每类 **2 放行 / 2 拦截**，下一窗口三类均恢复。默认等待的生图 4 个均放行 | 完成 |
| 默认回归 | 1 次初始离线打包测试，补测后 1 次 `mvn -o test` | 两次均发现 **59**、通过 **57**、失败 **0**、错误 **0**、跳过 **2** | 完成 |

### FFmpeg 流复制与重编码

Windows 11 10.0.22631、20 逻辑处理器、FFmpeg 与 ffprobe 9.1 essentials、Python 3.12。输入为 5 段预生成合成画面和正弦音，每段 1.600 s。输入大小依次为 553856、560847、597785、594966、561495 B。各轮重复使用同一文件，SHA-256 在原始结果中。按流复制、重编码顺序交替。只计 FFmpeg 子进程启动至退出，输入预制、列表生成、探测和解码验收均移出计时段。三轮报告中位数和范围，P95 不适用。

两种输出均为 720×1280、25 fps、H.264 `yuv420p` 和 AAC 44,100 Hz 双声道，视频时间基 `1/12800`。重编码沿用项目单镜 `libx264` 默认 `medium`、CRF 23、自动编码线程及 AAC `128k`。输入与重编码产物的 x264 编码信息均显示 `crf=23.0`。单镜的画面滤镜不在已编码 MP4 上重复应用。

| 轮次 | 流复制 ms | 流复制 B | 重编码 ms | 重编码 B |
| --- | ---: | ---: | ---: | ---: |
| 0，预热 | 102.648 | 2863461 | 867.473 | 2743331 |
| 1 | 116.229 | 2863461 | 916.221 | 2743331 |
| 2 | 86.650 | 2863461 | 901.492 | 2743331 |
| 3 | 84.558 | 2863461 | 891.289 | 2743331 |
| 中位数 | 86.650 | 2863461 | 901.492 | 2743331 |
| 最小 / 最大 | 84.558 / 116.229 | 2863461 | 891.289 / 916.221 | 2743331 |

`ffprobe` 确认每个文件恰有一音一画，视频均为 200 帧、8.000000 s。流复制容器和音频均为 8.023220 s，重编码容器和音频均为 8.000000 s。每个成片都通过 FFmpeg 完整解码（`-xerror`）。流复制列表的每镜 `duration` 为 1.600000 s。本组素材的容器时长与项目实现采用的视频轨时长相同。

以下是正式第 1 轮命令，其他轮仅替换输出名。

```powershell
ffmpeg -hide_banner -loglevel error -nostdin -y -f concat -safe 0 -i concat_list.txt -map 0:v:0 -map 0:a:0 -c copy -video_track_timescale 12800 -movflags +faststart copy-1.mp4
ffmpeg -hide_banner -loglevel error -nostdin -y -i shot-1.mp4 -i shot-2.mp4 -i shot-3.mp4 -i shot-4.mp4 -i shot-5.mp4 -filter_complex '[0:v:0][0:a:0][1:v:0][1:a:0][2:v:0][2:a:0][3:v:0][3:a:0][4:v:0][4:a:0]concat=n=5:v=1:a=1[v][a]' -map '[v]' -map '[a]' -c:v libx264 -pix_fmt yuv420p -r 25 -video_track_timescale 12800 -c:a aac -ar 44100 -ac 2 -b:a 128k -movflags +faststart encode-1.mp4
ffprobe -v error -show_streams -show_format -of json copy-1.mp4
ffprobe -v error -show_streams -show_format -of json encode-1.mp4
```

脚本及完整命令、逐轮流参数见 [benchmark-concat.py](../scripts/benchmark-concat.py) 和 [concat/results.json](../target/benchmark-2026/concat/results.json)。

### 异步受理与并发防重

本机回环 HTTP、JDK 21.0.10、Spring Boot 3.5.16、MySQL 8.0.46 临时实例、Docker Redis 7.4.12（DB 15）、RocketMQ 5.5.0 独立 topic 和消费组。应用启用异步和 Redis，显式使用 Mock LLM、TTS、图片及视频合成。逐请求新建 HTTP 连接，从发送开始计至响应 body 读完，包含 TCP、HTTP、Spring 调度和提交事务。预先创建项目和校验分镜。MQ 投递及消费发生在受理之后，每次等 `DONE` 再测下一个。提交路由本身无鉴权及供应商限流步骤，Mock 供应商也不触发真实客户端限流。

| 样本 | 按提交先后排列的原始毫秒值 |
| --- | --- |
| 预热 1–3 | 68.3985, 21.0696, 18.3415 |
| 正式 1–10 | 20.7960, 15.0265, 16.8431, 26.0285, 16.2532, 24.5160, 13.8364, 35.6209, 31.6181, 31.5274 |
| 正式 11–20 | 12.2230, 12.1289, 11.3309, 24.6713, 40.8643, 13.5401, 11.4230, 12.6592, 13.1625, 25.9775 |

中位数 **16.548 ms**，最近秩 P95 **35.621 ms**（第 19 个排序值），最小 **11.331 ms**，最大 **40.864 ms**。23 条含预热的回执均为 202 且有任务 ID，后续均 `DONE`，每条完成 16 步。

并发防重使用一个新的 5 镜项目，16 个线程由同一屏障起跑。以该项目第一镜的测试 Redis 锁暂缓完成，避免采样结束前活跃任务已释放。实际结果为 16 个 202、1 个任务 ID，数据库查得 1 条总记录且 `active_project_id=24`，查验时为 `QUEUED`。`SHOW INDEX` 确认 `uk_generation_active_project` 对可空的 `active_project_id` 唯一。额外的隔离事务尝试写入相同活跃值，MySQL 以 **1062** 拒绝。释放测试锁后同一任务走到 `DONE`，仍为 1 条任务且 `active_project_id=NULL`。结合 `READ_COMMITTED` 中 `FOR UPDATE` 前后两次查询，结果符合当前行锁双检与稀疏唯一约束设计。此用例没有禁用任何一层机制来单独测量。

并发请求的毫秒值为 20.0317, 29.6751, 13.8192, 16.6290, 15.6896, 19.9578, 21.5489, 13.1673, 13.9526, 14.6706, 21.6049, 20.6939, 23.4590, 25.0252, 24.9137, 22.7942。这组数据仅作防重验收原始记录，受理延迟统计使用前述串行样本。见 [benchmark-submit.py](../scripts/benchmark-submit.py)、[submit-final/results.json](../target/benchmark-2026/submit-final/results.json) 和 [提交双检](../src/main/java/com/dramaai/async/AsyncGeneration.java#L59)。

### 缓存防击穿和 Lua 限流

同一台机的 JDK 21.0.10、真实 Redis 7.4.12（DB 14）、Lettuce 和 Redisson 3.52.0。直接调用生产 `RedisMediaArtifactCache` 与 `RedisAiRateLimiter`，使用真实锁和 Lua。这两个组件用例无需 HTTP、MySQL 或 MQ。防击穿使用 10 个线程同时查询一个冷 TTS SHA-256 键，Mock 生成等待 400 ms。按线程提交顺序的复用标记为 `true, true, true, true, false, true, true, true, true, true`。1 次 Mock 调用、9 次命中、10 次返回、1 个唯一产物 URL，共 1 轮。该用例只验证调用数及命中，不对耗时计算中位数或 P95。测试删除了本次缓存键，限流键自然过期。

| 操作 | 阈值 / 窗口 | 等待上限 | 请求数 | 放行 / 拦截 | 四次调用耗时 ms（按提交顺序） | 窗口恢复 |
| --- | --- | ---: | ---: | ---: | --- | --- |
| LLM | 2 / 1,000 ms | 0 ms | 4 | 2 / 2 | 79.1991, 79.1836, 80.1393, 80.0573 | 等 1,100 ms 后放行，3.4665 ms |
| TTS | 2 / 1,000 ms | 0 ms | 4 | 2 / 2 | 2.3645, 2.3415, 1.8581, 2.0594 | 等 1,100 ms 后放行，2.6511 ms |
| 生图 | 2 / 1,000 ms | 0 ms | 4 | 2 / 2 | 1.8491, 1.8937, 1.7957, 1.8147 | 等 1,100 ms 后放行，2.1622 ms |
| 生图 | 2 / 1,000 ms | 5,000 ms（默认） | 4 | 4 / 0 | 1007.0392, 2.3605, 1006.9295, 2.2166 | 同一突发中 2 个等待到下一窗口后放行 |

零等待三轮突发从发起至全部返回分别为 81.4081、3.4626、2.8277 ms，均在一个窗口内。将等待上限置 0 用于显式观察拒绝。默认等待样本用于核对排队语义。每种模式仅做一次突发，报告逐请求耗时，不计算延迟分位数。见 [BenchmarkRedis.java](../scripts/BenchmarkRedis.java) 和 [redis-results.json](../target/benchmark-2026/redis-results.json)。

### 回归及复跑入口

JDK 21.0.10、缓存 Maven 3.10.0，PATH 含 FFmpeg 与 ffprobe 9.1。补测后从 `backend` 运行离线默认测试，未传测试过滤或手动开关。Maven 报告 59 项，57 通过、0 失败、0 错误、2 跳过，`BUILD SUCCESS`。跳过的是已存在的 `GenerationPerformanceTest` 离线基准和 `RedissonLockConfigurationTest` 的真实 Redis Watchdog 用例。当前环境的 JDK 访问缓存 JAR 需要桌面权限复核，正式运行通过后生成 [mvn-test.log](../target/benchmark-2026/mvn-test.log)。

三个补测入口位于 `backend/scripts/`，在 Maven 默认发现范围外。以下命令从仓库根目录运行，使用新的输出目录和预留的空 Redis DB。提交脚本需要先对当前后端运行 `mvn package`，并运行仓库 Compose 的 Redis 与 RocketMQ。MySQL 为独立临时进程。Redis 组件探针只依赖 Redis，`mvn package` 提供它所需的生产类和依赖。

```powershell
python backend/scripts/benchmark-concat.py backend/target/benchmark-rerun/concat
python backend/scripts/benchmark-submit.py backend/target/benchmark-rerun/submit `
  --mysql-bin 'C:/Program Files/MySQL/MySQL Server 8.0/bin' `
  --java 'C:/Program Files/Java/jdk-21.0.10/bin/java.exe' --redis-db 13
python -m zipfile -e backend/target/dramaai-backend-0.1.0-SNAPSHOT.jar backend/target/benchmark-rerun/runtime
$benchRuntime = (Resolve-Path backend/target/benchmark-rerun/runtime).Path
java -cp "$benchRuntime/BOOT-INF/classes;$benchRuntime/BOOT-INF/lib/*" `
  backend/scripts/BenchmarkRedis.java 6379 12 backend/target/benchmark-rerun/redis-results.json
```

## 阶段 3 · 真实硅基流动 API 实测

**全部未执行，等待确认。** 下表只列计划发出的供应商 POST 次数，未产生付费调用或真实 API 结果。普通路径假定各素材内容不同、首轮分镜通过且没有供应商重试。

| 计划用例 | 样本量及采集项 | 预计 LLM / TTS / 生图 | 状态 |
| --- | --- | --- | --- |
| 五镜无缓存闭环 | 1 个新项目。限制分镜数为 5，记录分镜生成、异步受理、提交至完成、全流程墙钟、账本阶段耗时与口径、429/重试及最终 `ffprobe` 时长和字节数 | **1 / 5 / 5**。若需定向修复，LLM 多发对应请求 | 未执行 |
| 单镜台词修改后续跑 | 1 次 `POST /api/projects/{projectId}/shots/{shotId}/retry`。用新台词触发该镜 TTS，核对该镜重渲染及重拼接，逐镜比对其余 4 镜产物 URL、版本和工作计划 | **0 / 1 / 0** | 未执行 |
| SHA-256 复用 | 新项目复制续跑后当前的 5 镜内容和锚点，使用同一 Redis DB、供应商模型及媒体根目录。统计 TTS、生图 `is_reused` 的各自分子分母，并记录墙钟及 FFmpeg 阶段 | **0 / 0 / 0**，假定 10 个素材键可读。新项目本身仍需本地渲染 | 未执行 |
| 可选分镜校验 | 5 或 20 段，每段 1 次生成，显式开启模板兜底。统计首轮通过率、解析重试后通过率、定向重写后通过率、模板降级率、未通过率、平均重写轮数 | **5 / 0 / 0** 或 **20 / 0 / 0** 为首轮都通过的预算，另加实际解析重试和逐镜重写 | 未执行 |

前三项的正常路径预计合计 **LLM 1、TTS 6、生图 5**。生图另有 5 次产物下载 GET，不计入生图生成 POST。五镜冷测默认至多 2 次 LLM 拆解尝试和 10 次定向重写，合计最多 12 次。可选分镜若保留默认 1–8 镜、最多 2 轮逐镜重写，理论上限每段 18 次 LLM，5 段上限 90，20 段上限 360。媒体每步单次客户端调用最多 3 个 POST，默认 MQ 共至多 4 次投递尝试，实际请求数因失败类型、缓存和已完成步骤而变。为核对真实次数，届时使用只记录方法、端点、时间和状态的回环转发计数，结合任务进度和项目账本增量。中间 429 和最终失败分列。所有实际耗时、命中率、供应商状态和费用均待执行后填写。

## 可直接写进简历的核实数据（附严谨限定词）

- 在本机 MySQL、Redis、RocketMQ 和 Mock 上游环境，测得 5 镜异步生成提交接口中位数 16.548 ms、P95 35.621 ms（20 次正式提交，客户端回环 HTTP）。
- 同一项目 16 个并发生成请求均返回 HTTP 202 和相同任务 ID。数据库只创建 1 条任务，稀疏唯一键拒绝重复活跃记录。
- 使用真实 Redis/Redisson 对单个冷 TTS 内容键进行 10 线程并发验证，Mock 上游调用 1 次，缓存命中 9 次。真实 Redis Lua 滑动窗口中，零等待 2 QPS 每类对 4 个突发请求放行 2 个、拦截 2 个，下一窗口恢复。
- Windows 11、FFmpeg 9.1 下，同一批 5 段 720×1280、25 fps 的 H.264/AAC MP4，3 轮正式 concat 进程中位数分别为流复制 86.650 ms、全量重编码 901.492 ms，成片音画均通过完整解码。
- 默认 Maven 套件通过 57 项，0 失败、0 错误，2 个手动用例按默认配置跳过。

## 发现的代码风险及与当前简历描述的口径差异

- 现有 README 的 9.904 s → 3.340 s、126 ms 是历史固定延时 Mock 离线数据。此次 16.548 ms 和 35.621 ms 是本机 Mock 受理，86.650 ms 是本次素材的 FFmpeg 流复制进程耗时。约 85 ms 的提交样本未在当前 README 核实。未提供简历正文，以上按请求中给出的参考数字核对。
- `is_reused` 合并已有产物和缓存两类复用，复用时间固定记 0。账本缺少任务或尝试归属，项目指标累计重试。建议履历里的命中率注明独立冷键或新项目的样本条件。
- 账本漏掉客户端中间 429、限额排队、锁和事务回滚等诊断维度。`external_task_id` 仅作追踪字段，供应商响应到数据库提交之间仍可能重复调用。付费闭环、供应商配额验证和分镜通过率采样均未执行。
- `application-local.yml` 存在硬编码供应商密钥且会选择真实供应商。应将可用密钥移出配置并轮换。此次本地验证有一次夹具因项目创建接口实际返回 HTTP 201 而提前结束，已按实际契约修正测试脚本后重新执行，正式结果来自完整复跑。
