-- 存量译员评价回填：只处理可核实为已完成订单、游客本人、译员档案唯一匹配的评论。
-- 不删除无订单评论，不猜测目标 ID；先备份并核对下方 SELECT 后执行，可重复运行。
SELECT c.id AS comment_id, c.order_id, c.target_id AS old_target_id,
       p.id AS verified_profile_id, c.user_id, o.status
FROM biz_comment c JOIN biz_order o ON o.id = c.order_id
JOIN interpreter_profile p ON p.user_id = o.interpreter_id
WHERE c.target_type IN (3,5) AND c.parent_id IS NULL AND c.deleted = 0 AND c.status = 1
  AND c.rating BETWEEN 1 AND 5 AND o.order_type = 1 AND o.deleted = 0
  AND o.status = 3 AND o.user_id = c.user_id
  AND (c.target_type = 3 OR c.target_id = o.interpreter_id OR c.target_id = p.id)
ORDER BY c.id;

UPDATE biz_comment c JOIN biz_order o ON o.id = c.order_id
JOIN interpreter_profile p ON p.user_id = o.interpreter_id
SET c.target_type = 5, c.target_id = p.id
WHERE c.target_type IN (3,5) AND c.parent_id IS NULL AND c.deleted = 0 AND c.status = 1
  AND c.rating BETWEEN 1 AND 5 AND o.order_type = 1 AND o.deleted = 0
  AND o.status = 3 AND o.user_id = c.user_id
  AND (c.target_type = 3 OR c.target_id = o.interpreter_id OR c.target_id = p.id);

UPDATE biz_order o JOIN biz_comment c ON c.order_id = o.id
JOIN interpreter_profile p ON p.id = c.target_id AND p.user_id = o.interpreter_id
SET o.is_commented = 1
WHERE o.order_type = 1 AND o.deleted = 0 AND o.status = 3
  AND c.target_type = 5 AND c.parent_id IS NULL AND c.deleted = 0
  AND c.status = 1 AND c.rating BETWEEN 1 AND 5 AND c.user_id = o.user_id;

UPDATE interpreter_profile p LEFT JOIN (
    SELECT c.target_id, COUNT(*) AS valid_count, ROUND(AVG(c.rating),2) AS valid_rating
    FROM biz_comment c JOIN biz_order o ON o.id = c.order_id AND o.order_type = 1
      AND o.status = 3 AND o.deleted = 0 AND o.user_id = c.user_id
    JOIN interpreter_profile owner ON owner.id = c.target_id AND owner.user_id = o.interpreter_id
    WHERE c.target_type = 5 AND c.parent_id IS NULL AND c.deleted = 0
      AND c.status = 1 AND c.rating BETWEEN 1 AND 5
    GROUP BY c.target_id
) agg ON agg.target_id = p.id
SET p.review_count = COALESCE(agg.valid_count,0), p.rating = COALESCE(agg.valid_rating,0.00);
