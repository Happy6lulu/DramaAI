# DramaAI

## 本地联调

1. 启动 MySQL 8.0，按 [后端说明](backend/README.md#建库与启动) 初始化数据库。
2. 在 `backend/` 用 JDK 21 和缓存的 Maven 启动 `local` profile。以下命令显式使用 Mock，数据库连接沿用本机的 local 配置。

   ```powershell
   $env:JAVA_HOME = 'C:\Program Files\Java\jdk-21.0.10'
   $env:Path = "$env:JAVA_HOME\bin;$env:Path"
   $mvn = (Get-ChildItem "$env:USERPROFILE\.m2\wrapper\dists\apache-maven-3.10.0-bin" -Filter mvn.cmd -Recurse |
       Select-Object -First 1).FullName
   & $mvn -q -o spring-boot:run '-Dspring-boot.run.profiles=local' '-Dspring-boot.run.arguments=--dramaai.llm.provider=mock --dramaai.media.provider=mock'
   ```

3. 在仓库根目录运行 `npm ci` 安装依赖，运行 `npm run dev`，打开 [http://localhost:5173](http://localhost:5173)。Vite 将 `/api`、`/media` 代理到 `http://127.0.0.1:8080`。后端端口不同时，在启动 Vite 前设置 `DRAMAAI_BACKEND_URL`。

填写小说和锚点，生成并确认分镜，再生成成片。保留界面上的项目 ID，可从第一步重新加载。Mock 模式下，配音、图片和视频显示占位。生成后可回到第二步修改一镜，再到第三步查看本轮执行和复用次数。联调结束后按 Ctrl+C 停止两个开发服务。

## 阶段 6 · 异步媒体联调

默认使用同步 Mock。在 Docker Desktop 启用 WSL 2 Linux 容器引擎后，从仓库根目录启动 Redis 和 RocketMQ。

```powershell
docker compose up -d --wait
docker compose ps
```

按后端说明应用迁移并以双开关和 Mock 模式启动 Spring Boot，然后运行验收脚本。

```powershell
.\backend\scripts\verify-middleware.ps1
docker compose down
```

RocketMQ 向宿主机广播 `127.0.0.1`。Compose 只绑定本机 Redis 的 `6379`、NameServer 的 `9876` 和 Broker 的 `10909/10911/10912`，Spring Boot 继续使用 `8080`。启动细节、Windows 排错和死信处理见 [后端阶段 6 说明](backend/README.md#阶段-6--redis-与-rocketmq)。
