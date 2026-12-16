-- ============================================================================
-- NetSight v1.6.1 通知规则增加发送频率（消息平台已移除幂等去重，由 netsight业务平台控频）
-- 幂等：可重复执行；MySQL 8.0。
-- 说明：
--   1) notification_rule 增加 send_interval_minutes（分钟），0=不限制；
--      默认 1440（24 小时），与升级前写死的 DEDUP_TTL 行为一致，旧数据不受影响；
--   2) 只加列，不删列不改名；旧 jar 可整包回滚。
-- ============================================================================

SET @col := (SELECT COUNT(*) FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'notification_rule'
               AND COLUMN_NAME = 'send_interval_minutes');
SET @ddl := IF(@col = 0,
    'ALTER TABLE `notification_rule` ADD COLUMN `send_interval_minutes` INT NOT NULL DEFAULT 1440 COMMENT ''同一告警最短发送间隔（分钟），0=不限制'' AFTER `enabled`',
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;