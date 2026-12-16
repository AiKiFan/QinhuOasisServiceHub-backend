-- ================================================================
-- Argon2id 迁移 + 令牌版本机制 — 数据库增量脚本
-- ----------------------------------------------------------------
-- 用途：在不执行完整结构导出的前提下，补齐本次改动所需的表结构。
-- 执行位置：请先 USE 你的业务库，例如 USE qinhu_oasis;
-- 执行建议：执行前备份 sys_user 表。
--
-- 注意：本脚本只做结构变更，不含密码重置。
--       密码重置见后续的独立步骤（由代码在应用层用 Argon2id 重新编码）。
-- ================================================================

-- ── 1. 新增 token_version：令牌版本 ─────────────────────────────
-- 语义：用户改密、改角色或被禁用时自增，使已签发的旧 JWT 立即失效。
-- 采用 information_schema 条件判断，避免重复执行时报 Duplicate column。
SET @col_exists := (
    SELECT COUNT(*)
    FROM information_schema.COLUMNS
    WHERE TABLE_SCHEMA = DATABASE()
      AND TABLE_NAME = 'sys_user'
      AND COLUMN_NAME = 'token_version'
);

SET @ddl := IF(
    @col_exists = 0,
    'ALTER TABLE `sys_user` ADD COLUMN `token_version` INT NOT NULL DEFAULT 0 COMMENT ''令牌版本：改密/改角色/禁用时自增，令旧JWT失效'' AFTER `status`',
    'SELECT ''sys_user.token_version 已存在，跳过新增'' AS message'
);

PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;
