-- 点检巡检改造：任务合并粒度 + 设备锚点 + 异常工单回链（v1.3.4）
-- 历史数据保留不迁移；新增表/列对旧版本只读兼容。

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
ALTER TABLE `inspection_record`
  ADD COLUMN `device_id` BIGINT DEFAULT NULL COMMENT '点检设备ID' AFTER `task_id`,
  ADD COLUMN `photos`    VARCHAR(1024) DEFAULT NULL COMMENT '现场照片URL JSON数组' AFTER `text_result`;

-- 3. 工单补设备与来源回链
ALTER TABLE `work_order`
  ADD COLUMN `device_id`    BIGINT DEFAULT NULL COMMENT '关联设备ID' AFTER `event_id`,
  ADD COLUMN `source_biz_id` BIGINT DEFAULT NULL COMMENT '来源业务ID（点检任务ID）' AFTER `device_id`;

-- 4. 点检任务唯一键改造：同一计划+同一日期只生成一条主任务
ALTER TABLE `inspection_task` DROP INDEX `uk_plan_target_date`;
ALTER TABLE `inspection_task` MODIFY COLUMN `target_id` BIGINT NULL;
ALTER TABLE `inspection_task` ADD UNIQUE KEY `uk_plan_date` (`tenant_id`, `plan_id`, `plan_date`);

-- 5. 点检任务通知模板（tpl_inspection_dispatch，租户1 模板库；其他租户按需复制）
--    幂等：先清同编码同租户记录再插入；channel_id 留空待通道绑定。
DELETE FROM `notification_template` WHERE `tenant_id` = 1 AND `template_code` = 'tpl_inspection_dispatch';
INSERT INTO `notification_template`
  (`tenant_id`, `template_code`, `template_name`, `channel_type`, `channel_id`, `content`, `enabled`, `create_time`, `update_time`, `del_flag`)
VALUES
  (1, 'tpl_inspection_dispatch', '点检任务通知', 'aliyun_sms', NULL,
   '【运维点检】{{plan_name}} 任务{{task_no}}：共{{device_count}}台设备，请{{assignee_name}}于{{plan_date}}完成点检。', 1, NOW(), NOW(), 0),
  (1, 'tpl_inspection_dispatch', '点检任务通知', 'pushplus', NULL,
   '### 点检任务提醒\n- 计划：{{plan_name}}\n- 任务编号：{{task_no}}\n- 执行人：{{assignee_name}}\n- 设备数量：{{device_count}}\n- 计划日期：{{plan_date}}\n- 状态：{{status_text}}', 1, NOW(), NOW(), 0),
  (1, 'tpl_inspection_dispatch', '点检任务通知', 'wechat', NULL,
   '{"templateId":"<服务号模板ID，申请后回填>","url":"{{task_url}}","fields":[{"key":"thing1","value":"{{plan_name}}","default":"点检任务"},{"key":"character_string2","value":"{{task_no}}","default":"-"},{"key":"thing3","value":"{{assignee_name}}","default":""},{"key":"number4","value":"{{device_count}}","default":"0"},{"key":"date5","value":"{{plan_date}}","default":""},{"key":"phrase6","value":"{{status_text}}","default":"待执行"}]}', 1, NOW(), NOW(), 0);
