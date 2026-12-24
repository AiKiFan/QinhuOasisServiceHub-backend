# 数据库初始化目录

MySQL 容器**首次启动**时（`mysql-data` 卷为空）会按文件名字典序执行本目录下的 `*.sql`。
库已存在后该目录不会再执行，改动需手动导入或删除数据卷重建。

## 首次部署

放一个导出文件即可，命名建议 `01-init.sql`：

```bash
# 从本地开发库导出（结构与数据）
mysqldump -uroot -p --single-transaction --routines --triggers \
  --set-gtid-purged=OFF --default-character-set=utf8mb4 \
  qinhu_oasis > deploy/mysql-init/01-init.sql
```

## 已有数据的环境：迁移已有库

若库里已有数据、只是要搬到服务器，**不要**用上面的方式重建，改用导入导出：

```bash
# 1. 本地导出
mysqldump -uroot -p --single-transaction --routines --triggers \
  --set-gtid-purged=OFF qinhu_oasis > backup.sql

# 2. 拷到服务器后导入（容器名见 docker-compose.yml）
docker exec -i qinhu-mysql mysql -uroot -p"$MYSQL_ROOT_PASSWORD" qinhu_oasis < backup.sql
```

## 注意

- 本目录下的 `*.sql` 含账号密码哈希与个人信息，**已加入 .gitignore，不要提交**
- 结构变更后若需要增量脚本，见 `deploy/sql-migrations/` 目录及其中 README 说明
