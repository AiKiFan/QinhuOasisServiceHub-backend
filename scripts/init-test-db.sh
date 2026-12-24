#!/usr/bin/env bash
# ================================================================
# 测试库初始化脚本
# ----------------------------------------------------------------
# 用途：重建 qinhu_oasis_test 测试库，供单元/集成/冒烟测试使用。
# 设计原则：测试库结构必须与开发库一致，否则冒烟测试会因表结构
#           缺失而失败（例如 ugc_post.is_private 曾因增量 SQL 未
#           执行导致 /posts 接口 500）。
# 用法：
#   bash scripts/init-test-db.sh
# 前置：本机 MySQL 已启动，root 密码与下方 DB_PASSWORD 一致。
# ================================================================
set -euo pipefail

DB_HOST="${DB_HOST:-localhost}"
DB_PORT="${DB_PORT:-3306}"
DB_USER="${DB_USER:-root}"
DB_PASSWORD="${DB_PASSWORD:-123456}"
TEST_DB="${TEST_DB:-qinhu_oasis_test}"

# 后端项目根目录（脚本位于 <root>/scripts/ 下）
BACKEND_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

# 表结构来源：部署用全量初始化 SQL（已包含全部历史增量结构）
STRUCT_SQL="$BACKEND_DIR/deploy/mysql-init/01-init.sql"

mysql_exec() {
  mysql -h"$DB_HOST" -P"$DB_PORT" -u"$DB_USER" -p"$DB_PASSWORD" "$@" 2>/dev/null
}

echo "==> 重建测试库 $TEST_DB"
mysql_exec -e "DROP DATABASE IF EXISTS \`$TEST_DB\`; CREATE DATABASE \`$TEST_DB\` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;"

echo "==> 导入全量初始化 SQL $(basename "$STRUCT_SQL")"
mysql_exec "$TEST_DB" < "$STRUCT_SQL"

TABLE_COUNT=$(mysql_exec -N "$TEST_DB" -e "SELECT COUNT(*) FROM information_schema.TABLES WHERE TABLE_SCHEMA='$TEST_DB';")
echo "==> 完成，测试库现有 $TABLE_COUNT 张表"

# 清空测试用 Redis DB，避免上一次运行的缓存/锁残留影响断言
if command -v redis-cli >/dev/null 2>&1; then
  echo "==> 清空 Redis DB 15（测试专用）"
  redis-cli -n 15 FLUSHDB >/dev/null 2>&1 || echo "    (redis-cli 执行失败，可忽略)"
fi

echo "==> 测试库已就绪，可执行: mvn test"
