-- ============================================================
-- 译员联系方式：支持线下转账付款
--
-- 背景：项目未接入微信支付（需企业资质 + 已备案 HTTPS 域名），
-- 采用「订单接单后线下转账」方案，因此译员必须提供联系方式。
--
-- 隐私约束（务必配合代码使用）：
--   这两列绝不能出现在公开发布的档案查询里（selectPage / selectByIds），
--   仅在订单详情中、且订单状态 >= ACCEPTED(1) 时才下发给下单人。
--   待接单(status=0)时下发没有意义，只会造成绕开平台的私下交易与骚扰。
--
-- 本脚本可重复执行。
-- ============================================================

-- 1) contact_phone 必填。历史数据可能已有档案，先加列为 NULL、回填后再改 NOT NULL。
SET @col_exists := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME   = 'interpreter_profile'
      AND COLUMN_NAME  = 'contact_phone'
);
SET @sql := IF(@col_exists = 0,
    'ALTER TABLE interpreter_profile
       ADD COLUMN contact_phone VARCHAR(20) NULL COMMENT ''接单联系方式（必填）'' AFTER hourly_rate',
    'SELECT ''contact_phone already exists'' AS note');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 2) contact_wechat 选填
SET @col_exists := (
    SELECT COUNT(*) FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME   = 'interpreter_profile'
      AND COLUMN_NAME  = 'contact_wechat'
);
SET @sql := IF(@col_exists = 0,
    'ALTER TABLE interpreter_profile
       ADD COLUMN contact_wechat VARCHAR(50) NULL COMMENT ''微信号（选填）'' AFTER contact_phone',
    'SELECT ''contact_wechat already exists'' AS note');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 3) 回填历史数据的联系方式，否则无法改 NOT NULL。
--    这些是开发/测试环境的历史档案，用占位号码避免 NOT NULL 冲突。
--    生产环境必须先由管理员补录真实号码，再执行第 4 步。
UPDATE interpreter_profile
SET contact_phone = '00000000000'
WHERE contact_phone IS NULL OR contact_phone = '';

-- 4) contact_phone 改为必填（仅当当前仍允许 NULL 时才改）
SET @nullable := (
    SELECT IS_NULLABLE FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME   = 'interpreter_profile'
      AND COLUMN_NAME  = 'contact_phone'
);
SET @sql := IF(@nullable = 'YES',
    'ALTER TABLE interpreter_profile
       MODIFY COLUMN contact_phone VARCHAR(20) NOT NULL COMMENT ''接单联系方式（必填）''',
    'SELECT ''contact_phone already NOT NULL'' AS note');
PREPARE stmt FROM @sql;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- 5) 校验：应无 NULL 联系方式
SELECT COUNT(*) AS missing_contact_phone
FROM interpreter_profile
WHERE contact_phone IS NULL OR contact_phone = '';