# 沁湖驿站云服务平台 — 部署指南

## 一、服务构成

一共 **6 个容器**，其中 2 个是自己构建的镜像，4 个用官方镜像：

| 容器 | 镜像来源 | 作用 | 对外端口 |
|---|---|---|---|
| `qinhu-gateway` | `nginx:1.27-alpine` | 外层网关：统一入口，反代 `/api` 与前端静态资源 | 3000（公网） |
| `qinhu-frontend` | 本地构建 | 前端静态容器：仅托管 H5 产物 | 不暴露（仅内网） |
| `qinhu-mysql` | `mysql:8.0` | 数据库 | 127.0.0.1:3306（仅本机，走 SSH 隧道） |
| `qinhu-redis` | `redis:7-alpine` | 缓存、限流、幂等令牌 | 不暴露 |
| `qinhu-minio` | `chainguard/minio:latest` | 图片对象存储 | 9000（公网）、9001（仅本机） |
| `qinhu-backend` | 本地构建 | Spring Boot 应用 | 不暴露 |

**网关与前端静态资源分离**：`gateway` 使用挂载配置（`nginx/gateway.conf`）的官方 Nginx 镜像，
负责统一入口、HTTPS 终止（预留）与反向代理；`frontend` 只负责构建并托管 H5 产物，
两者可独立更新，前端重新构建时无需改动网关配置。

请求流向：

```
浏览器 ──3000──> gateway(Nginx) ──┬── /api/* ──> backend:8080 ──> mysql / redis / minio
                                  └── 其余路径 ──> frontend:80（H5 静态产物）
浏览器 ──9000──> minio                 （图片直连，不经网关与后端）
```

图片之所以直连 MinIO：数据库只存相对路径 `/bucket/xxx.jpg`，由前端用
`VITE_MINIO_BASE_URL` 拼成完整地址，不走后端转发，省带宽也省一层故障点。

## 二、服务器端口

当前服务器 `101.43.18.64`，SSH 端口 `22033`。

### 需要在安全组放行的端口

| 端口 | 用途 | 是否必须 |
|---|---|---|
| **3000** | 站点访问 `http://101.43.18.64:3000` | 必须（已放行） |
| **9000** | 图片直连 MinIO，不放行则所有图片不显示 | **必须** |
| 22033 | SSH 登录 | 必须（已放行） |

### 不需要放行的端口

| 端口 | 原因 | 如何访问 |
|---|---|---|
| 3306（MySQL） | 已绑定 `127.0.0.1`，公网无法连接 | 走 SSH 隧道，见下 |
| 9001（MinIO 控制台） | 同上，管理入口暴露公网风险高 | 走 SSH 隧道 |
| 6379（Redis） | 容器内网访问，不映射到宿主机 | — |
| 8080（后端） | 仅容器内网，由 gateway 反代 | — |
| 80（前端静态容器） | 仅容器内网，由 gateway 反代 | — |

### Navicat 连接数据库

**不需要开放 3306**。MySQL 只监听容器所在的宿主机回环地址，用 SSH 隧道即可：

```bash
ssh -L 3307:127.0.0.1:3306 root@101.43.18.64 -p 22033
```

保持这个 SSH 会话开启，然后 Navicat 新建连接填：

| 项 | 值 |
|---|---|
| 主机 | `127.0.0.1` |
| 端口 | `3307`（本地端口，随便挑一个没被占用的） |
| 用户名 | `root` |
| 密码 | `.env` 中的 `MYSQL_ROOT_PASSWORD` |

这样做的好处：数据库端口不对公网暴露，**避免被扫描后暴力破解**。3306 一旦公网可达，
通常几小时内就会开始收到爆破尝试。

MinIO 控制台同理：

```bash
ssh -L 9001:127.0.0.1:9001 root@101.43.18.64 -p 22033
# 然后本机打开 http://localhost:9001
```

## 三、前置准备

### 1. 安装 Docker（服务器尚无 Docker 时）

用自带脚本一次装完，包含 Docker、Compose 插件、镜像加速与 2G swap：

```bash
# 上传脚本到服务器
scp -P 22033 init-server.sh root@101.43.18.64:/root/

# 服务器上执行
chmod +x /root/init-server.sh && /root/init-server.sh

# 装完退出重登，让 docker 组权限生效
```

如果你的服务器还没有 Docker，只需这一步。脚本做了四件事：

| 步骤 | 作用 |
|---|---|
| 装 Docker Engine + Compose 插件 | 用阿里云 apt 源，避开官方源慢的问题 |
| 配 `registry-mirrors` | 国内拉取基础镜像（maven/node/nginx）很慢，配了三个加速源互为兜底 |
| 配日志轮转 | 限制单容器日志 50MB × 3 份，防止日志撑满磁盘 |
| 建 2G swap | 构建前端镜像（npm）时内存峰值较高，留个缓冲 |

手动安装也可，但至少要做镜像加速，否则拉 `maven:3.9` 这类大镜像可能超时。

### 2. 验证环境

```bash
docker --version
docker compose version
free -h      # 确认 swap 已生效
```

若用非 root 账号操作，需加入 docker 组：

```bash
sudo usermod -aG docker $USER   # 之后重新登录
```

## 四、部署步骤

### 1. 拉取代码

后端仓库（含本 deploy 目录）与前段仓库需**放在同级目录**，
因为 compose 里前端构建上下文写的是 `../../QinhuOasisServiceHub-frontend`：

```bash
mkdir -p /opt/qinhu && cd /opt/qinhu
git clone <后端仓库地址>
git clone <前端仓库地址>
ls   # 应看到两个仓库目录平级
```

### 2. 准备配置

```bash
cd QinhuOasisServiceHub-backend/deploy
cp .env.example .env
vi .env
```

**必须修改的项**：

| 变量 | 说明 |
|---|---|
| `MINIO_PUBLIC_ENDPOINT` | 填 `http://101.43.18.64:9000`。**填错图片全部不显示** |
| `MYSQL_ROOT_PASSWORD` | 数据库密码 |
| `REDIS_PASSWORD` | Redis 密码 |
| `MINIO_ROOT_USER` / `MINIO_ROOT_PASSWORD` | MinIO 凭据 |
| `JWT_SECRET` | 至少 32 字符，用 `openssl rand -base64 48` 生成 |
| `APP_ADMIN_INIT_PASSWORD` | 首次启动创建管理员用，之后建议置空 |

### 3. 准备数据库

把本地开发库导出后放到 `mysql-init/`，详见 [mysql-init/README.md](mysql-init/README.md)。

```bash
mysqldump -uroot -p --single-transaction --routines --triggers \
  --set-gtid-purged=OFF --default-character-set=utf8mb4 \
  qinhu_oasis > deploy/mysql-init/01-init.sql
```

### 4. 迁移图片

MinIO 的数据是文件目录，直接打包搬运：

```bash
# 本地：MinIO 数据目录通常在 ~/data 或启动时指定的目录
tar czf minio-data.tar.gz -C /path/to/minio-data .

# 服务器：解压到数据卷
docker run --rm -v qinhu_minio-data:/data -v $(pwd):/backup alpine \
  tar xzf /backup/minio-data.tar.gz -C /data
```

桶的访问策略由后端启动时的 `MinioBucketInitializer` 自动重建，无需手工设置。

### 5. 启动

```bash
cd QinhuOasisServiceHub-backend/deploy
docker compose up -d --build
```

首次构建需下载 Maven / npm 依赖，耗时较长（约 5-15 分钟，取决于网络）。

### 6. 验证

```bash
docker compose ps                       # 6 个容器都应为 Up/healthy
curl -I http://101.43.18.64:3000/       # 应返回 200
curl http://101.43.18.64:3000/api/scenic-spots   # 应返回 JSON
curl -I http://101.43.18.64:9000/qosh-ugc-images/  # 403 属正常（目录不可列举）
```

## 五、日常运维

```bash
# 查看日志
docker compose logs -f gateway
docker compose logs -f backend
docker compose logs -f frontend

# 重启某个服务
docker compose restart backend

# 仅修改网关配置后重载（无需重启容器）
docker compose exec gateway nginx -s reload

# 更新代码后重新部署
git pull
docker compose up -d --build backend frontend gateway

# 停止（保留数据）
docker compose down

# 停止并删除数据（危险：库与图片全丢）
docker compose down -v
```

## 六、常见问题

**图片不显示**
1. 检查 `.env` 的 `MINIO_PUBLIC_ENDPOINT` 是否为 `http://101.43.18.64:9000`
2. 安全组是否放行 **9000**
3. 改过该值后必须**重新构建前端镜像**（Vite 变量在构建期固化）：
   `docker compose up -d --build frontend`

**后端启动失败，提示找不到数据库**
MySQL 首次初始化需要时间，`backend` 已配置 `depends_on: service_healthy`，
若仍失败多为初始化脚本报错，查看 `docker compose logs mysql`。

**源文件时区不对**
三个有数据写入的服务都设了 `TZ=Asia/Shanghai`，MySQL 另加 `--default-time-zone=+08:00`。
若自行改动，注意停车计费依赖 `LocalDateTime.now()`，时区错了费用会算错。

**前端请求 404**
检查 `nginx/gateway.conf` 的 `proxy_pass http://backend:8080;` —— 服务名必须与
compose 中的服务名一致，Docker 内部靠它解析。若静态页面 502，检查 `qinhu-frontend` 是否健康运行。

**端口 3000 已被占用**
若宿主机上已有其他服务占用，改 `.env` 的 `HTTP_PORT` 并同步放行新端口。

## 七、安全提醒

- `.env` 与 `mysql-init/*.sql` 含真实密钥与密码哈希，**已在 .gitignore 中忽略，切勿提交**
- Redis、后端、前端静态容器均未暴露宿主机端口，只能经容器网络访问，这是刻意的
- MySQL 与 MinIO 控制台只绑回环地址，需 SSH 隧道访问
- 生产环境 `APP_CORS_ALLOWED_ORIGINS` 建议收敛为实际域名而非 `*`
- **当前仅 HTTP**：密码与 Token 明文传输。网关已独立为 `qinhu-gateway`，后续绑定域名时
  只需在 `nginx/gateway.conf` 增加 443 SSL server 块并将证书挂载进 `gateway` 容器，
  再在 compose 中映射 443 端口即可，无需改动前后端业务代码
