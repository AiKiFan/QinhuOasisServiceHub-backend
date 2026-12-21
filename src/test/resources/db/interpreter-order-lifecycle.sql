-- 译员订单生命周期第一批结构迁移；仅 DDL，不改动、删除或归并存量订单/评价。
-- 执行前请先备份数据库；先在测试库验证，再应用到开发库。
-- 可重复执行：新增列按 information_schema 检查；active_flag 重建后含状态 7。
SET @schema_name = DATABASE();

SET @ddl = (SELECT IF(COUNT(*) = 0,
    'ALTER TABLE biz_order ADD COLUMN prev_status TINYINT NULL AFTER status',
    'SELECT ''prev_status already exists''')
  FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = @schema_name AND TABLE_NAME = 'biz_order' AND COLUMN_NAME = 'prev_status');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @ddl = (SELECT IF(COUNT(*) = 0,
    'ALTER TABLE biz_order ADD COLUMN cancel_request_by VARCHAR(20) NULL AFTER cancelled_by',
    'SELECT ''cancel_request_by already exists''')
  FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = @schema_name AND TABLE_NAME = 'biz_order' AND COLUMN_NAME = 'cancel_request_by');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @ddl = (SELECT IF(COUNT(*) = 0,
    'ALTER TABLE biz_order ADD COLUMN cancel_request_reason VARCHAR(200) NULL AFTER cancel_request_by',
    'SELECT ''cancel_request_reason already exists''')
  FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = @schema_name AND TABLE_NAME = 'biz_order' AND COLUMN_NAME = 'cancel_request_reason');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @ddl = (SELECT IF(COUNT(*) = 0,
    'ALTER TABLE biz_order ADD COLUMN cancel_request_time DATETIME NULL AFTER cancel_request_reason',
    'SELECT ''cancel_request_time already exists''')
  FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = @schema_name AND TABLE_NAME = 'biz_order' AND COLUMN_NAME = 'cancel_request_time');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 将挂起状态继续视作占用预约时段。只重建现有生成列，不触碰订单数据。
SET @ddl = (SELECT IF(COUNT(*) > 0,
    'ALTER TABLE biz_order MODIFY COLUMN active_flag TINYINT GENERATED ALWAYS AS (CASE WHEN deleted = 0 AND status IN (0,1,2,7) THEN 1 ELSE NULL END) STORED',
    'SELECT ''active_flag absent: apply idempotent-order-uk.sql first''')
  FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = @schema_name AND TABLE_NAME = 'biz_order' AND COLUMN_NAME = 'active_flag');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;
