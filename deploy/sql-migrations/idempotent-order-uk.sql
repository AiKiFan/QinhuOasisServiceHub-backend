-- ============================================================
-- 译员订单重复预约防护：条件唯一索引
--
-- 目的：挡住"同一用户 + 同一译员 + 同一时段"的重复下单。
-- 这类重复由前端连点或网络重试造成，接口层已有幂等令牌，
-- 此索引是数据库层的最终兜底（Redis 不可用时仍然有效）。
--
-- 为什么不用普通唯一索引：
--   用户取消订单后应当可以重新预约同一时段。普通唯一索引会让
--   "取消 → 重新预约" 直接失败。MySQL 不支持部分索引（WHERE 子句），
--   因此用生成列 active_flag 构造条件唯一性：
--     活跃订单（deleted=0 且 status IN (0,1,2)）→ active_flag = 1
--     其余（已取消/已完成/已删除）           → active_flag = NULL
--   NULL 不参与唯一性比较，故同一时段可以存在任意多条历史订单，
--   但活跃订单只允许一条。
--
-- 注意：本脚本可重复执行。
-- ============================================================

-- 1) 新增生成列（若不存在）
SET @col_exists := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME   = 'biz_order'
      AND COLUMN_NAME  = 'active_flag'
);
SET @sql := IF(@col_exists = 0,
    'ALTER TABLE biz_order
       ADD COLUMN active_flag TINYINT
         AS (CASE WHEN deleted = 0 AND status IN (0,1,2) THEN 1 ELSE NULL END) STORED',
    'SELECT ''active_flag already exists'' AS note');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 2) 新增唯一索引（若不存在）
SET @idx_exists := (
    SELECT COUNT(*) FROM information_schema.STATISTICS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME   = 'biz_order'
      AND INDEX_NAME   = 'uk_order_active_booking'
);
SET @sql := IF(@idx_exists = 0,
    'ALTER TABLE biz_order
       ADD UNIQUE KEY uk_order_active_booking
         (user_id, interpreter_id, start_time, end_time, active_flag)',
    'SELECT ''uk_order_active_booking already exists'' AS note');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 3) 检查是否仍存在重复的活跃订单。
--    如果这里返回了行，说明建索引会失败（脚本第 2 步已经报错），
--    需要先人工处理这些历史重复数据再重跑。
SELECT user_id, interpreter_id, start_time, end_time,
       COUNT(*) AS duplicate_count,
       GROUP_CONCAT(id ORDER BY id) AS order_ids,
       GROUP_CONCAT(status ORDER BY id) AS statuses
FROM biz_order
WHERE deleted = 0
  AND order_type = 1
  AND status IN (0, 1, 2)
GROUP BY user_id, interpreter_id, start_time, end_time
HAVING COUNT(*) > 1;