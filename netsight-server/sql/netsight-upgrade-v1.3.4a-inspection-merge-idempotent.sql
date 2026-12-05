-- ============================================================================
-- 点检巡检改造 v1.3.4a：存量重复数据环境的幂等迁移（替代 v1.3.4，仅结构 + 模板）
--
-- 背景：115 测试库 inspection_task 已有 168 条历史任务（旧"每设备一条"模型），
--       存在 37 组 (tenant_id, plan_id, plan_date) 重复；若直接执行 v1.3.4 第 4 节的
--       `ADD UNIQUE KEY uk_plan_date` 会因 1062 唯一冲突失败，且 v1.3.4 第 2/3 节的
--       ALTER ADD COLUMN 非幂等，重跑同样失败。
--
-- 方案：用生成列做唯一性守卫，不删除、不改写任何历史行：
--   新增 uk_merge_key（STORED 生成列）+ 唯一键 uk_plan_date_merge
--     · 新合并任务（target_id IS NULL）：KEY = M:租户:计划:日期  → 同计划同日只允许一条主任务
--     · 历史每设备任务（target_id 非空）：KEY = L:租户:计划:设备:日期 → 等价原 uk_plan_target_date
--   历史重复行因 target_id 不同而各自唯一，可正常建索引；新代码插入（target_id 为空）仍会
--   触发唯一冲突，从而保留 generateTasks「冲突即当日已生成、忽略」的既有去重语义。
--
-- 幂等：所有结构变更先查 information_schema，缺失才执行；模板按编码先清后插。
-- 新库（无历史任务）可直接使用 v1.3.4；已有存量数据的环境使用本脚本。
-- ============================================================================

DROP PROCEDURE IF EXISTS `nams_v134a_apply`;
DELIMITER //
CREATE PROCEDURE `nams_v134a_apply`()
BEGIN
    -- 1. 任务-设备关联表
    CREATE TABLE IF NOT EXISTS `inspection_task_device` (
      `id`             BIGINT       NOT NULL AUTO_INCREMENT COMMENT '主键',
      `tenant_id`      BIGINT       NOT NULL DEFAULT 1 COMMENT '租户ID',
      `task_id`        BIGINT       NOT NULL COMMENT '点检任务ID',
      `device_id`      BIGINT       NOT NULL COMMENT '设备ID',
      `device_code`    VARCHAR(64)  DEFAULT NULL COMMENT '设备编码快照',
      `device_name`    VARCHAR(128) DEFAULT NULL COMMENT '设备名称快照',
      `device_type`    VARCHAR(32)  DEFAULT NULL COMMENT '设备类型快照',
      `device_ip`      VARCHAR(64)  DEFAULT NULL COMMENT '设备IP快照',
      `location`       VARCHAR(255) DEFAULT NULL COMMENT '位置快照',
      `inspect_status` TINYINT      NOT NULL DEFAULT 0 COMMENT '设备结果：0未检 1正常 2异常',
      `abnormal_items` VARCHAR(512) DEFAULT NULL COMMENT '异常点检项名称汇总（展示用，快照）',
      `create_time`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
      `update_time`    DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
      `del_flag`       TINYINT      NOT NULL DEFAULT 0 COMMENT '逻辑删除 0正常 2删除',
      PRIMARY KEY (`id`),
      UNIQUE KEY `uk_task_device` (`task_id`, `device_id`),
      KEY `idx_device` (`device_id`)
    ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='点检任务-设备关联表';

    -- 2. 点检记录补设备锚点与现场照片
    IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS
                   WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'inspection_record'
                     AND COLUMN_NAME = 'device_id') THEN
        ALTER TABLE `inspection_record`
            ADD COLUMN `device_id` BIGINT DEFAULT NULL COMMENT '点检设备ID' AFTER `task_id`;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS
                   WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'inspection_record'
                     AND COLUMN_NAME = 'photos') THEN
        ALTER TABLE `inspection_record`
            ADD COLUMN `photos` VARCHAR(1024) DEFAULT NULL COMMENT '现场照片URL JSON数组' AFTER `text_result`;
    END IF;

    -- 3. 工单补设备与来源回链
    IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS
                   WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'work_order'
                     AND COLUMN_NAME = 'device_id') THEN
        ALTER TABLE `work_order`
            ADD COLUMN `device_id` BIGINT DEFAULT NULL COMMENT '关联设备ID' AFTER `event_id`;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS
                   WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'work_order'
                     AND COLUMN_NAME = 'source_biz_id') THEN
        ALTER TABLE `work_order`
            ADD COLUMN `source_biz_id` BIGINT DEFAULT NULL COMMENT '来源业务ID（点检任务ID）' AFTER `device_id`;
    END IF;

    -- 4. 任务唯一性改造（旧唯一键下线 → target_id 可空 → 生成列守卫）
    IF EXISTS (SELECT 1 FROM information_schema.STATISTICS
               WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'inspection_task'
                 AND INDEX_NAME = 'uk_plan_target_date') THEN
        ALTER TABLE `inspection_task` DROP INDEX `uk_plan_target_date`;
    END IF;
    IF EXISTS (SELECT 1 FROM information_schema.COLUMNS
               WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'inspection_task'
                 AND COLUMN_NAME = 'target_id' AND IS_NULLABLE = 'NO') THEN
        ALTER TABLE `inspection_task` MODIFY COLUMN `target_id` BIGINT NULL;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS
                   WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'inspection_task'
                     AND COLUMN_NAME = 'uk_merge_key') THEN
        ALTER TABLE `inspection_task`
            ADD COLUMN `uk_merge_key` VARCHAR(96)
                GENERATED ALWAYS AS (
                    CASE WHEN `target_id` IS NULL
                         THEN CONCAT('M:', `tenant_id`, ':', `plan_id`, ':', `plan_date`)
                         ELSE CONCAT('L:', `tenant_id`, ':', `plan_id`, ':', `target_id`, ':', `plan_date`)
                    END
                ) STORED COMMENT '合并任务唯一性守卫：新合并任务按租户+计划+日期唯一，历史每设备任务按租户+计划+设备+日期唯一';
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.STATISTICS
                   WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'inspection_task'
                     AND INDEX_NAME = 'uk_plan_date_merge') THEN
        ALTER TABLE `inspection_task` ADD UNIQUE KEY `uk_plan_date_merge` (`uk_merge_key`);
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.STATISTICS
                   WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'inspection_task'
                     AND INDEX_NAME = 'idx_tenant_plan_date') THEN
        ALTER TABLE `inspection_task` ADD KEY `idx_tenant_plan_date` (`tenant_id`, `plan_id`, `plan_date`);
    END IF;

    -- 5. 点检任务通知模板（租户1 模板库；其他租户按需复制本租户定义）
    --    幂等：同租户同编码先清后插；channel_id 留空，由通道中心按通道类型解析默认实例。
    DELETE FROM `notification_template`
     WHERE `tenant_id` = 1 AND `template_code` = 'tpl_inspection_dispatch';
    INSERT INTO `notification_template`
      (`tenant_id`, `template_code`, `template_name`, `channel_type`, `channel_id`, `content`, `enabled`, `create_time`, `update_time`, `del_flag`)
    VALUES
      (1, 'tpl_inspection_dispatch', '点检任务通知', 'aliyun_sms', NULL,
       '【运维点检】{{plan_name}} 任务{{task_no}}：共{{device_count}}台设备，请{{assignee_name}}于{{plan_date}}完成点检。', 1, NOW(), NOW(), 0),
      (1, 'tpl_inspection_dispatch', '点检任务通知', 'pushplus', NULL,
       '### 点检任务提醒\n- 计划：{{plan_name}}\n- 任务编号：{{task_no}}\n- 执行人：{{assignee_name}}\n- 设备数量：{{device_count}}\n- 计划日期：{{plan_date}}\n- 状态：{{status_text}}', 1, NOW(), NOW(), 0),
      (1, 'tpl_inspection_dispatch', '点检任务通知', 'wechat', NULL,
       '{"templateId":"<服务号模板ID，申请后回填>","url":"{{task_url}}","fields":[{"key":"thing1","value":"{{plan_name}}","default":"点检任务"},{"key":"character_string2","value":"{{task_no}}","default":"-"},{"key":"thing3","value":"{{assignee_name}}","default":""},{"key":"number4","value":"{{device_count}}","default":"0"},{"key":"date5","value":"{{plan_date}}","default":""},{"key":"phrase6","value":"{{status_text}}","default":"待执行"}]}', 1, NOW(), NOW(), 0);
END //
DELIMITER ;

CALL `nams_v134a_apply`();
DROP PROCEDURE IF EXISTS `nams_v134a_apply`;

-- ============ 执行后核对（人工留痕用，非必需） ============
SELECT 'tbl_task_device' AS obj, COUNT(*) AS found FROM information_schema.TABLES
 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'inspection_task_device'
UNION ALL
SELECT 'record.device_id', COUNT(*) FROM information_schema.COLUMNS
 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'inspection_record' AND COLUMN_NAME = 'device_id'
UNION ALL
SELECT 'record.photos', COUNT(*) FROM information_schema.COLUMNS
 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'inspection_record' AND COLUMN_NAME = 'photos'
UNION ALL
SELECT 'order.device_id', COUNT(*) FROM information_schema.COLUMNS
 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'work_order' AND COLUMN_NAME = 'device_id'
UNION ALL
SELECT 'order.source_biz_id', COUNT(*) FROM information_schema.COLUMNS
 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'work_order' AND COLUMN_NAME = 'source_biz_id'
UNION ALL
SELECT 'uk_plan_target_date(应0)', COUNT(*) FROM information_schema.STATISTICS
 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'inspection_task' AND INDEX_NAME = 'uk_plan_target_date'
UNION ALL
SELECT 'uk_plan_date_merge', COUNT(*) FROM information_schema.STATISTICS
 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'inspection_task' AND INDEX_NAME = 'uk_plan_date_merge'
UNION ALL
SELECT 'tpl_inspection_dispatch', COUNT(*) FROM notification_template
 WHERE template_code = 'tpl_inspection_dispatch' AND del_flag = 0;
