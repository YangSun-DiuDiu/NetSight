-- ============================================================================
-- NetSight v1.6.0 接入外部消息平台（消息发送能力解耦）
-- 幂等：可重复执行；MySQL 8.0。执行前必须完成全库 mysqldump 备份。
-- 对应文档：docs/superpowers/specs/2026-12-13-message-platform-integration-design-v2.md
-- 说明：
--   1) 只加列/加表，不删列不改名；旧 jar 可整包回滚；
--   2) notification_rule 不新增 scene_code（租户不可选场景，由配置全局解析）；
--   3) notification_template / notify_channel 本次保留，v1.7.0 再清理。
-- ============================================================================

-- ----------------------------------------------------------------------------
-- 1. sys_config：系统级键值配置（微信 OAuth 凭据等）
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `sys_config` (
    `id`           BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
    `config_key`   VARCHAR(128) NOT NULL COMMENT '配置键',
    `config_value` TEXT         NULL COMMENT '配置值；enc: 前缀为 AES-GCM 密文',
    `encrypted`    TINYINT      NOT NULL DEFAULT 0 COMMENT '是否加密存储：1是/0否',
    `remark`       VARCHAR(255) NULL COMMENT '说明',
    `create_time`  DATETIME     DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    `update_time`  DATETIME     DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    `del_flag`     TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除：0正常/2已删除',
    PRIMARY KEY (`id`),
    UNIQUE KEY `uk_config_key` (`config_key`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='系统配置（键值）';

INSERT INTO `sys_config` (`config_key`, `config_value`, `encrypted`, `remark`)
VALUES
    ('wechat.oauth.app_id', '', 0, '微信公众号 AppID，仅用于网页授权换 openid'),
    ('wechat.oauth.app_secret', '', 1, '微信公众号 AppSecret，加密存储，仅用于网页授权，不用于推送'),
    ('wechat.oauth.public_base_url', '', 0, '微信授权回调外部基址，如 https://api.netsightplus.cn/prod-api')
ON DUPLICATE KEY UPDATE `remark` = VALUES(`remark`);

-- ----------------------------------------------------------------------------
-- 2. notification_log：平台调用字段（一接收人一行）
-- ----------------------------------------------------------------------------
SET @col := (SELECT COUNT(*) FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'notification_log' AND COLUMN_NAME = 'scene_code');
SET @ddl := IF(@col = 0,
    'ALTER TABLE `notification_log` ADD COLUMN `scene_code` VARCHAR(64) NULL COMMENT ''平台场景码'' AFTER `biz_type`',
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @col := (SELECT COUNT(*) FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'notification_log' AND COLUMN_NAME = 'receiver');
SET @ddl := IF(@col = 0,
    'ALTER TABLE `notification_log` ADD COLUMN `receiver` VARCHAR(128) NULL COMMENT ''接收人（脱敏）'' AFTER `receivers_json`',
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @col := (SELECT COUNT(*) FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'notification_log' AND COLUMN_NAME = 'receive_type');
SET @ddl := IF(@col = 0,
    'ALTER TABLE `notification_log` ADD COLUMN `receive_type` VARCHAR(16) NULL COMMENT ''MOBILE/OPENID'' AFTER `receiver`',
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @col := (SELECT COUNT(*) FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'notification_log' AND COLUMN_NAME = 'platform_message_id');
SET @ddl := IF(@col = 0,
    'ALTER TABLE `notification_log` ADD COLUMN `platform_message_id` VARCHAR(128) NULL COMMENT ''平台消息ID'' AFTER `third_party_msg_id`',
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @col := (SELECT COUNT(*) FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'notification_log' AND COLUMN_NAME = 'platform_status');
SET @ddl := IF(@col = 0,
    'ALTER TABLE `notification_log` ADD COLUMN `platform_status` VARCHAR(32) NULL COMMENT ''平台状态：SUCCESS/ACCEPTED/FAILED_RETRYABLE/DUPLICATE'' AFTER `platform_message_id`',
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @col := (SELECT COUNT(*) FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'notification_log' AND COLUMN_NAME = 'error_code');
SET @ddl := IF(@col = 0,
    'ALTER TABLE `notification_log` ADD COLUMN `error_code` VARCHAR(64) NULL COMMENT ''错误码（平台码或本地码）'' AFTER `error_msg`',
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @col := (SELECT COUNT(*) FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'notification_log' AND COLUMN_NAME = 'http_status');
SET @ddl := IF(@col = 0,
    'ALTER TABLE `notification_log` ADD COLUMN `http_status` INT NULL COMMENT ''平台 HTTP 状态'' AFTER `error_code`',
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @col := (SELECT COUNT(*) FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'notification_log' AND COLUMN_NAME = 'request_json');
SET @ddl := IF(@col = 0,
    'ALTER TABLE `notification_log` ADD COLUMN `request_json` TEXT NULL COMMENT ''请求快照（接收人脱敏）'' AFTER `http_status`',
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @col := (SELECT COUNT(*) FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'notification_log' AND COLUMN_NAME = 'response_json');
SET @ddl := IF(@col = 0,
    'ALTER TABLE `notification_log` ADD COLUMN `response_json` TEXT NULL COMMENT ''响应快照（截断 4KB）'' AFTER `request_json`',
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @idx := (SELECT COUNT(*) FROM information_schema.STATISTICS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'notification_log' AND INDEX_NAME = 'idx_scene_time');
SET @ddl := IF(@idx = 0,
    'ALTER TABLE `notification_log` ADD INDEX `idx_scene_time` (`scene_code`, `create_time`)',
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @idx := (SELECT COUNT(*) FROM information_schema.STATISTICS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'notification_log' AND INDEX_NAME = 'idx_tenant_scene');
SET @ddl := IF(@idx = 0,
    'ALTER TABLE `notification_log` ADD INDEX `idx_tenant_scene` (`tenant_id`, `scene_code`)',
    'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- ----------------------------------------------------------------------------
-- 3. 权限：模板/渠道页下线；新增微信授权配置（系统管理下，仅超管可见）
-- ----------------------------------------------------------------------------
DELETE rp FROM `sys_role_permission` rp
  JOIN `sys_permission` p ON p.id = rp.permission_id
 WHERE p.perm_key LIKE 'alert:template:%' OR p.perm_key LIKE 'alert:channel:%';
DELETE FROM `sys_permission`
 WHERE perm_key LIKE 'alert:template:%' OR perm_key LIKE 'alert:channel:%';

INSERT INTO `sys_permission` (`perm_name`, `perm_key`, `perm_type`, `sort`, `parent_id`, `path`, `component`, `icon`)
VALUES ('微信授权配置', 'system:wechat-oauth:menu', 'menu', 9, 1, 'wechat-oauth', 'system/wechat-oauth/index', 'wechat')
ON DUPLICATE KEY UPDATE `perm_name` = VALUES(`perm_name`), `parent_id` = VALUES(`parent_id`),
                        `path` = VALUES(`path`), `component` = VALUES(`component`), `icon` = VALUES(`icon`);

SET @pid := (SELECT id FROM `sys_permission` WHERE perm_key = 'system:wechat-oauth:menu' LIMIT 1);

INSERT INTO `sys_permission` (`perm_name`, `perm_key`, `perm_type`, `sort`, `parent_id`)
VALUES ('微信授权查看', 'system:wechat-oauth:view', 'button', 1, @pid)
ON DUPLICATE KEY UPDATE `perm_name` = VALUES(`perm_name`), `parent_id` = VALUES(`parent_id`);

INSERT INTO `sys_permission` (`perm_name`, `perm_key`, `perm_type`, `sort`, `parent_id`)
VALUES ('微信授权修改', 'system:wechat-oauth:edit', 'button', 2, @pid)
ON DUPLICATE KEY UPDATE `perm_name` = VALUES(`perm_name`), `parent_id` = VALUES(`parent_id`);

-- 仅授予超管角色（role_id=1）
INSERT IGNORE INTO `sys_role_permission` (`role_id`, `permission_id`)
SELECT 1, `id` FROM `sys_permission`
 WHERE `perm_key` IN ('system:wechat-oauth:menu', 'system:wechat-oauth:view', 'system:wechat-oauth:edit');

-- ----------------------------------------------------------------------------
-- 4. 部署闸：以下校验全部符合预期后才允许部署新 jar
-- ----------------------------------------------------------------------------
-- 4.1 新列齐备（期望 9）
SELECT COUNT(*) AS log_new_columns FROM information_schema.COLUMNS
 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'notification_log'
   AND COLUMN_NAME IN ('scene_code','receiver','receive_type','platform_message_id',
                       'platform_status','error_code','http_status','request_json','response_json');
-- 4.2 旧模板/渠道权限已清空（期望 0）
SELECT COUNT(*) AS legacy_perm_left FROM `sys_permission`
 WHERE perm_key LIKE 'alert:template:%' OR perm_key LIKE 'alert:channel:%';
-- 4.3 sys_config 三条初始键（期望 3）
SELECT COUNT(*) AS sys_config_keys FROM `sys_config`
 WHERE config_key IN ('wechat.oauth.app_id','wechat.oauth.app_secret','wechat.oauth.public_base_url');
