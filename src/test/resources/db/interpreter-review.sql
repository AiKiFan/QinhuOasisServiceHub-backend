-- 第二批：译员真实订单评价的结构迁移；不删除或猜测存量评论归属。
-- 需先执行第一批 interpreter-order-lifecycle.sql；执行前备份。可重复运行。
SET @schema_name = DATABASE();

SET @ddl = (SELECT IF(COUNT(*)=0,
 'ALTER TABLE interpreter_profile ADD COLUMN review_count INT UNSIGNED NOT NULL DEFAULT 0 AFTER rating',
 'SELECT ''review_count already exists''') FROM information_schema.COLUMNS
 WHERE TABLE_SCHEMA=@schema_name AND TABLE_NAME='interpreter_profile' AND COLUMN_NAME='review_count');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 新的公开展示以 review_count 判断是否有评分；旧的默认 5.00 不代表真实评价。
-- 真实平均分在完成旧评价核验迁移后重算（interpreter-review-backfill.sql）。
-- 本结构脚本不重算评分，避免未经核对就覆盖现有数据。

-- 非空 order_id 若有重复，ALTER TABLE 会明确失败；须先人工核对，不跳过唯一约束。
SET @ddl = (SELECT IF(COUNT(*)=0,
 'ALTER TABLE biz_comment ADD UNIQUE INDEX uk_order_id (order_id)',
 'SELECT ''uk_order_id already exists''') FROM information_schema.STATISTICS
 WHERE TABLE_SCHEMA=@schema_name AND TABLE_NAME='biz_comment' AND INDEX_NAME='uk_order_id');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
