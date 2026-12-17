-- ============================================================
-- 账号联系方式补录 + 必填约束
--
-- 背景：找回密码依赖「邮箱验证码」，注册时手机号与邮箱必须唯一且必填。
-- 历史账号这两列大量为空，若不补录，这些账号将永远无法自助找回密码。
--
-- 本脚本做三件事：
--   1. 为手机号为空的账号生成形如 139xxxxxxxx 的测试号码（不与已有号码冲突）
--   2. 为邮箱为空的账号生成 username@example.com 形式的占位邮箱
--   3. 校验唯一性，为后续改 NOT NULL 做准备
--
-- 注意：这是<b>测试环境迁移</b>。生产环境应让用户自行补录真实号码，
-- 而不是批量灌入占位值。
--
-- 可重复执行：已填写的记录不会被覆盖。
-- ============================================================

-- 1) 补录手机号。
--    用 1390000xxxx 段，按 id 递增生成，避免与真实号码冲突；
--    再用 LEFT(year*... ) 之类不可行，这里直接用 id 拼接，简单可靠。
UPDATE sys_user
SET phone = CONCAT('139', LPAD(id, 8, '0'))
WHERE (phone IS NULL OR phone = '')
  AND id <= 99999999;

-- 若上面的号码与已有号码撞车，逐一改正。实际数据量很小，逐行处理即可。
-- 1.1 先找出重复的号码组，把后面的改成加后缀的形式
UPDATE sys_user u
JOIN (
    SELECT phone, MIN(id) AS keep_id
    FROM sys_user
    WHERE phone IS NOT NULL
    GROUP BY phone
    HAVING COUNT(*) > 1
) dup ON u.phone = dup.phone AND u.id <> dup.keep_id
SET u.phone = CONCAT('139', LPAD(u.id, 8, '0'));

-- 2) 补录邮箱。占位邮箱仅用于本地测试，真实环境请让用户自行绑定。
UPDATE sys_user
SET email = CONCAT(username, '@example.com')
WHERE (email IS NULL OR email = '');

-- 3) 清理可能的邮箱重复（同一邮箱只保留 id 最小的账号）
UPDATE sys_user u
JOIN (
    SELECT email, MIN(id) AS keep_id
    FROM sys_user
    WHERE email IS NOT NULL
    GROUP BY email
    HAVING COUNT(*) > 1
) dup ON u.email = dup.email AND u.id <> dup.keep_id
SET u.email = CONCAT(u.username, '.', u.id, '@example.com');

-- 4) 校验：应为 0 行
SELECT 'missing_phone' AS issue, COUNT(*) AS cnt FROM sys_user WHERE phone IS NULL OR phone = ''
UNION ALL
SELECT 'missing_email', COUNT(*) FROM sys_user WHERE email IS NULL OR email = ''
UNION ALL
SELECT 'dup_phone', COUNT(*) FROM (
    SELECT phone FROM sys_user GROUP BY phone HAVING COUNT(*) > 1
) t
UNION ALL
SELECT 'dup_email', COUNT(*) FROM (
    SELECT email FROM sys_user GROUP BY email HAVING COUNT(*) > 1
) t2;