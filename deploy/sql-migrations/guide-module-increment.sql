-- 官方攻略 / 游客攻略模块增量 SQL
-- 文件用途：在不执行完整 Navicat 导出脚本的情况下，补齐本次攻略模块所需表结构
-- 执行位置：请先 USE 你的业务库，例如 USE qinhu_oasis;
-- 执行建议：执行前请先备份 ugc_post 表或当前数据库

-- 新增攻略私密字段：0-公开，1-仅作者可见
-- 采用 information_schema + 动态 SQL，避免重复执行时报 Duplicate column 错误
SET @column_count := (
    SELECT COUNT(*)
    FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'ugc_post'
      AND COLUMN_NAME = 'is_private'
);

SET @ddl := IF(
    @column_count = 0,
    'ALTER TABLE `ugc_post` ADD COLUMN `is_private` tinyint(1) NOT NULL DEFAULT 0 COMMENT ''是否私密: 0-公开 1-仅作者可见'' AFTER `status`',
    'SELECT ''ugc_post.is_private 已存在，跳过新增'' AS message'
);

PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
