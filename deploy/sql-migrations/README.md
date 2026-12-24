# 数据库历史增量脚本

全新部署直接使用 `../mysql-init/01-init.sql`，该文件已包含当前完整表结构与数据，无需再执行本目录脚本。

本目录仅保留旧版本数据库的增量迁移脚本，供已有数据库按需升级或追溯历史结构使用；脚本均已设计为可重复执行。

## 建议执行顺序

1. `argon2id-token-version.sql`
2. `guide-module-increment.sql`
3. `idempotent-order-uk.sql`
4. `interpreter-contact.sql`
5. `interpreter-order-lifecycle.sql`
6. `interpreter-order-active-flag-fix.sql`
7. `interpreter-review.sql`
8. `interpreter-total-orders-backfill.sql`（数据回填）
9. `interpreter-review-backfill.sql`（数据回填）
10. `interpreter-review-cancel-score-reconcile.sql`（数据回填）
11. `sys-user-contact-backfill.sql`（数据回填）

执行前请先备份数据库，并确认已选择目标库（`USE qinhu_oasis;`）。