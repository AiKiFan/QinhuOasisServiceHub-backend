#!/usr/bin/env bash
# ================================================================
# 服务器初始化脚本（Ubuntu / Debian）
#
# 在服务器上以 root 执行一次，完成：
#   1. 安装 Docker Engine + Compose 插件（用阿里云镜像源）
#   2. 配置 Docker 镜像加速与日志轮转
#   3. 创建 2G swap（4G 内存构建镜像时更稳）
#
# 用法：
#   chmod +x init-server.sh && sudo ./init-server.sh
#   # 装完后需重新登录 SSH，docker 组权限才生效
# ================================================================
set -euo pipefail

log() { echo -e "\n\033[1;32m==> $*\033[0m"; }

if [ "$(id -u)" -ne 0 ]; then
    echo "请用 root 或 sudo 执行" >&2
    exit 1
fi

# ── 1. 安装 Docker ─────────────────────────────────────────
log "安装 Docker Engine 与 Compose 插件"

apt-get update -y
apt-get install -y ca-certificates curl gnupg

install -m 0755 -d /etc/apt/keyrings
curl -fsSL https://mirrors.aliyun.com/docker-ce/linux/ubuntu/gpg \
    | gpg --dearmor -o /etc/apt/keyrings/docker.gpg
chmod a+r /etc/apt/keyrings/docker.gpg

# 自动识别发行版代号（Ubuntu 24.04 等）
. /etc/os-release
echo "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.gpg] \
https://mirrors.aliyun.com/docker-ce/linux/${ID} ${VERSION_CODENAME} stable" \
    > /etc/apt/sources.list.d/docker.list

apt-get update -y
apt-get install -y docker-ce docker-ce-cli containerd.io \
    docker-buildx-plugin docker-compose-plugin

# ── 2. 配置镜像加速 ─────────────────────────────────────────
# 国内拉取 Docker Hub 镜像很慢，配置多个加速源，失败可自动切换
log "配置 Docker 镜像加速与日志轮转"

mkdir -p /etc/docker
cat > /etc/docker/daemon.json <<'EOF'
{
  "registry-mirrors": [
    "https://docker.1ms.run",
    "https://docker.xuanyuan.me",
    "https://docker.m.daocloud.io"
  ],
  "log-driver": "json-file",
  "log-opts": {
    "max-size": "50m",
    "max-file": "3"
  }
}
EOF

systemctl daemon-reload
systemctl enable docker
systemctl restart docker

# ── 3. 创建 swap ───────────────────────────────────────────
# 4G 内存构建前端镜像（npm）时峰值可能吃紧，加 2G swap 兜底
if ! swapon --show | grep -q '/swapfile'; then
    log "创建 2G swap"
    fallocate -l 2G /swapfile || dd if=/dev/zero of=/swapfile bs=1M count=2048
    chmod 600 /swapfile
    mkswap /swapfile
    swapon /swapfile
    grep -q '/swapfile' /etc/fstab || echo '/swapfile none swap sw 0 0' >> /etc/fstab
else
    log "swap 已存在，跳过"
fi

# ── 4. 验证 ───────────────────────────────────────────────
log "安装完成，当前版本"
docker --version
docker compose version
free -h | head -2

cat <<'EOF'

────────────────────────────────────────────────────────
接下来：
  1. 退出并重新登录 SSH（让 docker 组权限生效）
  2. 若用非 root 账号操作，执行：
       sudo usermod -aG docker $USER
  3. 继续按 deploy/README.md 部署项目
────────────────────────────────────────────────────────
EOF