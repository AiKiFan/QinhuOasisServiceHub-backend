-- 按当前有效（已完成）译员订单评价重算档案分数；保留所有历史评论和订单。
-- 执行前备份；可重复执行。与 InterpreterProfileMapper.refreshReviewScoreByUserId 使用同一资格口径。
UPDATE interpreter_profile p LEFT JOIN (
    SELECT c.target_id, COUNT(*) AS valid_count, ROUND(AVG(c.rating), 2) AS valid_rating
    FROM biz_comment c
    JOIN biz_order o ON o.id = c.order_id AND o.order_type = 1
        AND o.status = 3 AND o.deleted = 0 AND o.user_id = c.user_id
    JOIN interpreter_profile owner ON owner.id = c.target_id AND owner.user_id = o.interpreter_id
    WHERE c.target_type = 5 AND c.parent_id IS NULL AND c.deleted = 0
      AND c.status = 1 AND c.rating BETWEEN 1 AND 5
    GROUP BY c.target_id
) agg ON agg.target_id = p.id
SET p.review_count = COALESCE(agg.valid_count, 0),
    p.rating = COALESCE(agg.valid_rating, 0.00), p.update_time = NOW()
WHERE p.review_count <> COALESCE(agg.valid_count, 0)
   OR p.rating <> COALESCE(agg.valid_rating, 0.00);
