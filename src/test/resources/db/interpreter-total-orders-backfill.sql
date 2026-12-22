-- 译员已完成订单数（interpreter_profile.total_orders）存量重算脚本
-- 口径：order_type = 1、未删除且当前状态为已完成(3) 的订单数（已完成订单经协商同意取消后不再计入）
-- 可重复执行；执行前建议先备份 interpreter_profile 的 total_orders 列数据
UPDATE interpreter_profile p
SET p.total_orders = (
        SELECT COUNT(*)
        FROM biz_order o
        WHERE o.interpreter_id = p.user_id
          AND o.order_type = 1
          AND o.deleted = 0
          AND o.status = 3
    ),
    p.update_time = NOW();