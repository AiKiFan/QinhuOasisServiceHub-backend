-- 译员订单时段占用生成列修正：已完成订单发起的取消协商不再重新占用原预约时段。
--
-- 背景：active_flag 原先对 status IN (0,1,2,7) 全部置 1。已完成订单(3) 的 active_flag 为 NULL、时段已释放，
-- 同一游客可能已再次预订同一译员同一 start_time/end_time；此时对旧的已完成订单发起取消申请，status 变为 7，
-- active_flag 重新变 1，与新订单组成相同的 (user_id, interpreter_id, start_time, end_time, 1)，
-- 撞唯一索引 uk_order_active_booking，取消申请发不出去并误报“请勿重复预约同一时段”。
--
-- 修正后仅以下状态占用时段：
--   1) 待接单(0) / 待服务(1) / 服务中(2)；
--   2) 从待服务或服务中发起的取消协商（status = 7 且 prev_status IN (1,2)）。
-- 从已完成(3) 发起的取消协商（status = 7 且 prev_status = 3）active_flag 保持 NULL。
--
-- 执行前请先备份数据库；先在测试库验证，再应用到开发库。脚本可重复执行。
SET @schema_name = DATABASE();

-- 前置检查：prev_status 列必须已存在（由 interpreter-order-lifecycle.sql 添加）
SET @has_prev = (SELECT COUNT(*)
  FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = @schema_name AND TABLE_NAME = 'biz_order' AND COLUMN_NAME = 'prev_status');

SET @ddl = (SELECT IF(@has_prev > 0,
    'ALTER TABLE biz_order MODIFY COLUMN active_flag TINYINT GENERATED ALWAYS AS (CASE WHEN deleted = 0 AND (status IN (0,1,2) OR (status = 7 AND prev_status IN (1,2))) THEN 1 ELSE NULL END) STORED',
    'SELECT ''prev_status absent: apply interpreter-order-lifecycle.sql first'''));
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;