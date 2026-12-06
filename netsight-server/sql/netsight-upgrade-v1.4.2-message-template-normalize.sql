-- ============================================================================
-- NetSight 消息模板规范化 v1.4.2 —— 业务类型 × 三渠道模板内容对齐
-- 方案依据：docs/消息模板业务类型三渠道模板内容规范方案.md（第四节模板内容 / 第五节变量字典 / 第八节决策）
-- 范围（硬约束）：
--   * 只调整平台基线 tenant_id=0、在用租户 tenant_id=34，以及指定的脏编码行；
--   * 其他存量租户内容不改写（缺渠道由基线兜底合并）；
--   * 登录验证码 tpl_login_code 仅保留短信渠道，不补微信 / PushPlus；
--   * 占位符统一 snake_case；点检短信收敛为 3 变量对齐阿里云 SMS_512780741；
--   * 本脚本全部 UPDATE / INSERT / DELETE 幂等，可重复执行；不含任何凭据。
-- 前置：已执行 v1.4.0（统一消息模型）、v1.4.1（平台基线模板种子）。
-- 执行：mysql -usadmin -p netsight < netsight-upgrade-v1.4.2-message-template-normalize.sql
-- ============================================================================

-- ----------------------------------------------------------------------------
-- 1. 平台基线（tenant_id=0）文案对齐方案第四节
--    微信 fields 布局保持既有 5 字段（点检 6 字段）不变；本步只改短信 / PushPlus 正文。
-- ----------------------------------------------------------------------------

-- 1.1 短信基线正文（aliyun_sms）
UPDATE `notification_template` SET `content` = '【运维告警】高危故障：{{device_name}}（{{device_ip}}），【{{device_type}}】于{{time}}离线，位置：{{location}}，租户：{{tenant_name}}，请尽快排查！', `update_time` = NOW()
WHERE `tenant_id` = 0 AND `template_code` = 'tpl_device_offline' AND `channel_type` = 'aliyun_sms';

UPDATE `notification_template` SET `content` = '工单 {{order_no}}：设备 {{device_name}}（{{device_ip}}）{{fault_desc}}，请 {{repairer_name}} 尽快上门处理，位置：{{device_location}}。', `update_time` = NOW()
WHERE `tenant_id` = 0 AND `template_code` = 'tpl_order_dispatch' AND `channel_type` = 'aliyun_sms';

-- 点检短信收敛为 3 变量（plan_name / device_count / plan_date），与 paramMap 三变量对齐
UPDATE `notification_template` SET `content` = '【运维点检】{{plan_name}}：共{{device_count}}台设备，请于{{plan_date}}完成点检。', `update_time` = NOW()
WHERE `tenant_id` = 0 AND `template_code` = 'tpl_inspection_dispatch' AND `channel_type` = 'aliyun_sms';

UPDATE `notification_template` SET `content` = '备件 {{part_name}}（{{part_no}}）当前库存 {{quantity}} {{unit}}，低于安全库存 {{safe_stock}} {{unit}}，请及时补货。', `update_time` = NOW()
WHERE `tenant_id` = 0 AND `template_code` = 'tpl_stock_low' AND `channel_type` = 'aliyun_sms';

-- 1.2 PushPlus 基线正文（markdown，9 场景；登录验证码不发 PushPlus）
UPDATE `notification_template` SET `content` = '### 设备离线告警\n- 设备：{{device_name}}（{{device_ip}}）\n- 类型：{{device_type}}\n- 位置：{{location}}\n- 时间：{{time}}\n- 租户：{{tenant_name}}\n请立即排查处理！', `update_time` = NOW()
WHERE `tenant_id` = 0 AND `template_code` = 'tpl_device_offline' AND `channel_type` = 'pushplus';

UPDATE `notification_template` SET `content` = '### 外线异常告警\n- 设备：{{device_name}}（{{device_ip}}）\n- 位置：{{location}}\n- 时间：{{time}}\n建议巡检线路。', `update_time` = NOW()
WHERE `tenant_id` = 0 AND `template_code` = 'tpl_device_line' AND `channel_type` = 'pushplus';

UPDATE `notification_template` SET `content` = '### 设备恢复通知\n- 设备：{{device_name}}（{{device_ip}}）\n- 位置：{{location}}\n- 恢复时间：{{time}}', `update_time` = NOW()
WHERE `tenant_id` = 0 AND `template_code` = 'tpl_device_recovered' AND `channel_type` = 'pushplus';

UPDATE `notification_template` SET `content` = '### CPU 过高告警\n- 设备：{{device_name}}（{{device_ip}}）\n- 时间：{{time}}\n请及时检查。', `update_time` = NOW()
WHERE `tenant_id` = 0 AND `template_code` = 'tpl_device_cpu_high' AND `channel_type` = 'pushplus';

UPDATE `notification_template` SET `content` = '### 内存过高告警\n- 设备：{{device_name}}（{{device_ip}}）\n- 时间：{{time}}\n请及时检查。', `update_time` = NOW()
WHERE `tenant_id` = 0 AND `template_code` = 'tpl_device_mem_high' AND `channel_type` = 'pushplus';

UPDATE `notification_template` SET `content` = '### 新工单派发\n- 工单号：{{order_no}}\n- 设备：{{device_name}}（{{device_ip}}）\n- 故障：{{fault_desc}}\n- 处理人：{{repairer_name}}\n- 位置：{{device_location}}', `update_time` = NOW()
WHERE `tenant_id` = 0 AND `template_code` = 'tpl_order_dispatch' AND `channel_type` = 'pushplus';

UPDATE `notification_template` SET `content` = '### 点检任务提醒\n- 计划：{{plan_name}}\n- 任务编号：{{task_no}}\n- 执行人：{{assignee_name}}\n- 设备数量：{{device_count}}\n- 计划日期：{{plan_date}}\n- 状态：{{status_text}}', `update_time` = NOW()
WHERE `tenant_id` = 0 AND `template_code` = 'tpl_inspection_dispatch' AND `channel_type` = 'pushplus';

UPDATE `notification_template` SET `content` = '### 备件库存预警\n- 备件：{{part_name}}（{{part_no}}）\n- 当前库存：{{quantity}} {{unit}}\n- 安全库存：{{safe_stock}} {{unit}}\n请及时补货。', `update_time` = NOW()
WHERE `tenant_id` = 0 AND `template_code` = 'tpl_stock_low' AND `channel_type` = 'pushplus';

UPDATE `notification_template` SET `content` = '### NetSight 通知\n{{content}}\n租户：{{tenant_name}}', `update_time` = NOW()
WHERE `tenant_id` = 0 AND `template_code` = 'tpl_manual' AND `channel_type` = 'pushplus';

-- ----------------------------------------------------------------------------
-- 2. 变量字典补全（message_variable）
--    order 组补 5 个、stock 组补 3 个；ON DUPLICATE 兜底，重复执行不报错。
-- ----------------------------------------------------------------------------
INSERT INTO `message_variable`
  (`scene_code`, `var_name`, `var_type`, `required`, `example`, `description`, `sort_no`)
VALUES
  ('order', 'device_name',      'string', 1, '核心交换机-1F', '工单设备名称', 240),
  ('order', 'device_ip',        'string', 1, '192.168.1.1',   '工单设备IP',   250),
  ('order', 'device_type',      'string', 0, 'switch',        '工单设备类型', 260),
  ('order', 'device_location',  'string', 0, '一楼弱电间',     '工单设备位置', 270),
  ('order', 'tenant_name',      'string', 1, '青少年宫',       '租户名称',     280),
  ('stock', 'location',         'string', 0, '一楼弱电间',     '备件存放位置', 460),
  ('stock', 'tenant_name',      'string', 1, '青少年宫',       '租户名称',     470),
  ('stock', 'part_type',        'string', 0, '交换机',        '备件类型',     480)
ON DUPLICATE KEY UPDATE
  `var_type` = VALUES(`var_type`), `required` = VALUES(`required`),
  `example` = VALUES(`example`), `description` = VALUES(`description`),
  `sort_no` = VALUES(`sort_no`);

-- ----------------------------------------------------------------------------
-- 3. 租户 34 对齐基线
--    3.1 既有遗留行：camelCase 改 snake_case，正文对齐基线，spec_version 统一为 2，needs_config 置 0；
--        已绑定真实 templateId / 阿里云模板号的行（374 / 393 / 394）其通道私有参数保留不动。
-- ----------------------------------------------------------------------------

-- 工单派单：短信（原 orderNo/deviceName/deviceIp/faultDesc/repairerName/deviceLocation/tenantName）
UPDATE `notification_template` SET
  `content` = '工单 {{order_no}}：设备 {{device_name}}（{{device_ip}}）{{fault_desc}}，请 {{repairer_name}} 尽快上门处理，位置：{{device_location}}。',
  `render_spec_json` = JSON_OBJECT(), `spec_version` = 2, `needs_config` = 0, `update_time` = NOW()
WHERE `tenant_id` = 34 AND `template_code` = 'tpl_order_dispatch' AND `channel_type` = 'aliyun_sms';

-- 工单派单：PushPlus（原脏数据 content='9001'，改为基线 markdown）
UPDATE `notification_template` SET
  `content` = '### 新工单派发\n- 工单号：{{order_no}}\n- 设备：{{device_name}}（{{device_ip}}）\n- 故障：{{fault_desc}}\n- 处理人：{{repairer_name}}\n- 位置：{{device_location}}',
  `render_spec_json` = JSON_OBJECT('titleTemplate', '{{scene_title}}', 'format', 'html'),
  `spec_version` = 2, `needs_config` = 0, `update_time` = NOW()
WHERE `tenant_id` = 34 AND `template_code` = 'tpl_order_dispatch' AND `channel_type` = 'pushplus';

-- 工单派单：微信（原 camelCase 长文，改为基线兜底文案；字段布局由基线合并兜底）
UPDATE `notification_template` SET
  `content` = '新工单 {{order_no}}：{{fault_desc}}，处理人 {{repairer_name}}。',
  `spec_version` = 2, `needs_config` = 0, `update_time` = NOW()
WHERE `tenant_id` = 34 AND `template_code` = 'tpl_order_dispatch' AND `channel_type` = 'wechat';

-- 库存预警：短信（原 partName/partNo/safeStock）
UPDATE `notification_template` SET
  `content` = '备件 {{part_name}}（{{part_no}}）当前库存 {{quantity}} {{unit}}，低于安全库存 {{safe_stock}} {{unit}}，请及时补货。',
  `render_spec_json` = JSON_OBJECT(), `spec_version` = 2, `needs_config` = 0, `update_time` = NOW()
WHERE `tenant_id` = 34 AND `template_code` = 'tpl_stock_low' AND `channel_type` = 'aliyun_sms';

-- 库存预警：微信（原 partName/partNo/partType/safeStock）
UPDATE `notification_template` SET
  `content` = '备件 {{part_name}}（{{part_no}}）库存不足，当前 {{quantity}} {{unit}}。',
  `spec_version` = 2, `needs_config` = 0, `update_time` = NOW()
WHERE `tenant_id` = 34 AND `template_code` = 'tpl_stock_low' AND `channel_type` = 'wechat';

-- 外线异常：微信遗留行正文对齐基线兜底文案，版本统一为 2
UPDATE `notification_template` SET
  `content` = '设备 {{device_name}}（{{device_ip}}）外线异常，位置：{{location}}。',
  `spec_version` = 2, `needs_config` = 0, `update_time` = NOW()
WHERE `tenant_id` = 34 AND `template_code` = 'tpl_device_line' AND `channel_type` = 'wechat';

-- 设备离线：短信遗留行正文已符合基线，版本对齐；render 置空由基线兜底
UPDATE `notification_template` SET
  `render_spec_json` = JSON_OBJECT(), `spec_version` = 2, `needs_config` = 0, `update_time` = NOW()
WHERE `tenant_id` = 34 AND `template_code` = 'tpl_device_offline' AND `channel_type` = 'aliyun_sms';

-- 设备恢复：微信遗留行版本对齐
UPDATE `notification_template` SET
  `content` = '设备 {{device_name}}（{{device_ip}}）已恢复，位置：{{location}}。',
  `spec_version` = 2, `needs_config` = 0, `update_time` = NOW()
WHERE `tenant_id` = 34 AND `template_code` = 'tpl_device_recovered' AND `channel_type` = 'wechat';

-- 点检短信：正文收敛 3 变量；保留 providerTemplateCode / signName / paramMap 通道私有参数
UPDATE `notification_template` SET `content` = '【运维点检】{{plan_name}}：共{{device_count}}台设备，请于{{plan_date}}完成点检。', `update_time` = NOW()
WHERE `tenant_id` = 34 AND `template_code` = 'tpl_inspection_dispatch' AND `channel_type` = 'aliyun_sms';

-- 点检微信遗留行版本对齐
UPDATE `notification_template` SET
  `content` = '点检任务 {{task_no}}：计划 {{plan_name}}，共 {{device_count}} 台设备。',
  `spec_version` = 2, `needs_config` = 0, `update_time` = NOW()
WHERE `tenant_id` = 34 AND `template_code` = 'tpl_inspection_dispatch' AND `channel_type` = 'wechat';

-- 手动通知：短信 / 微信遗留行版本对齐
UPDATE `notification_template` SET
  `render_spec_json` = JSON_OBJECT(), `spec_version` = 2, `needs_config` = 0, `update_time` = NOW()
WHERE `tenant_id` = 34 AND `template_code` = 'tpl_manual' AND `channel_type` = 'aliyun_sms';

UPDATE `notification_template` SET
  `content` = '{{content}}（租户：{{tenant_name}}）',
  `spec_version` = 2, `needs_config` = 0, `update_time` = NOW()
WHERE `tenant_id` = 34 AND `template_code` = 'tpl_manual' AND `channel_type` = 'wechat';

-- 3.2 租户 34 补齐缺失渠道（channel_id=NULL，按类型解析默认通道实例；NOT EXISTS 防重复插入）

-- 外线异常：补短信
INSERT INTO `notification_template`
  (`tenant_id`, `template_code`, `template_name`, `channel_type`, `channel_id`,
   `content`, `title_template`, `render_spec_json`, `spec_version`, `needs_config`, `enabled`, `create_time`, `update_time`, `del_flag`)
SELECT 34, 'tpl_device_line', '外线异常告警', 'aliyun_sms', NULL,
  '设备 {{device_name}}（{{device_ip}}）于 {{time}} 外线异常，位置：{{location}}。',
  '【外线异常】{{device_name}}', JSON_OBJECT(), 2, 0, 1, NOW(), NOW(), 0
WHERE NOT EXISTS (SELECT 1 FROM `notification_template` t
  WHERE t.tenant_id = 34 AND t.template_code = 'tpl_device_line' AND t.channel_type = 'aliyun_sms');

-- 外线异常：补 PushPlus
INSERT INTO `notification_template`
  (`tenant_id`, `template_code`, `template_name`, `channel_type`, `channel_id`,
   `content`, `title_template`, `render_spec_json`, `spec_version`, `needs_config`, `enabled`, `create_time`, `update_time`, `del_flag`)
SELECT 34, 'tpl_device_line', '外线异常告警', 'pushplus', NULL,
  '### 外线异常告警\n- 设备：{{device_name}}（{{device_ip}}）\n- 位置：{{location}}\n- 时间：{{time}}\n建议巡检线路。',
  '{{scene_title}}', JSON_OBJECT('titleTemplate', '{{scene_title}}', 'format', 'html'), 2, 0, 1, NOW(), NOW(), 0
WHERE NOT EXISTS (SELECT 1 FROM `notification_template` t
  WHERE t.tenant_id = 34 AND t.template_code = 'tpl_device_line' AND t.channel_type = 'pushplus');

-- 设备离线：补 PushPlus
INSERT INTO `notification_template`
  (`tenant_id`, `template_code`, `template_name`, `channel_type`, `channel_id`,
   `content`, `title_template`, `render_spec_json`, `spec_version`, `needs_config`, `enabled`, `create_time`, `update_time`, `del_flag`)
SELECT 34, 'tpl_device_offline', '设备离线告警', 'pushplus', NULL,
  '### 设备离线告警\n- 设备：{{device_name}}（{{device_ip}}）\n- 类型：{{device_type}}\n- 位置：{{location}}\n- 时间：{{time}}\n- 租户：{{tenant_name}}\n请立即排查处理！',
  '{{scene_title}}', JSON_OBJECT('titleTemplate', '{{scene_title}}', 'format', 'html'), 2, 0, 1, NOW(), NOW(), 0
WHERE NOT EXISTS (SELECT 1 FROM `notification_template` t
  WHERE t.tenant_id = 34 AND t.template_code = 'tpl_device_offline' AND t.channel_type = 'pushplus');

-- 设备恢复：补短信
INSERT INTO `notification_template`
  (`tenant_id`, `template_code`, `template_name`, `channel_type`, `channel_id`,
   `content`, `title_template`, `render_spec_json`, `spec_version`, `needs_config`, `enabled`, `create_time`, `update_time`, `del_flag`)
SELECT 34, 'tpl_device_recovered', '设备恢复通知', 'aliyun_sms', NULL,
  '设备 {{device_name}}（{{device_ip}}）已于 {{time}} 恢复，位置：{{location}}。',
  '【设备恢复】{{device_name}}', JSON_OBJECT(), 2, 0, 1, NOW(), NOW(), 0
WHERE NOT EXISTS (SELECT 1 FROM `notification_template` t
  WHERE t.tenant_id = 34 AND t.template_code = 'tpl_device_recovered' AND t.channel_type = 'aliyun_sms');

-- 设备恢复：补 PushPlus
INSERT INTO `notification_template`
  (`tenant_id`, `template_code`, `template_name`, `channel_type`, `channel_id`,
   `content`, `title_template`, `render_spec_json`, `spec_version`, `needs_config`, `enabled`, `create_time`, `update_time`, `del_flag`)
SELECT 34, 'tpl_device_recovered', '设备恢复通知', 'pushplus', NULL,
  '### 设备恢复通知\n- 设备：{{device_name}}（{{device_ip}}）\n- 位置：{{location}}\n- 恢复时间：{{time}}',
  '{{scene_title}}', JSON_OBJECT('titleTemplate', '{{scene_title}}', 'format', 'html'), 2, 0, 1, NOW(), NOW(), 0
WHERE NOT EXISTS (SELECT 1 FROM `notification_template` t
  WHERE t.tenant_id = 34 AND t.template_code = 'tpl_device_recovered' AND t.channel_type = 'pushplus');

-- 手动通知：补 PushPlus
INSERT INTO `notification_template`
  (`tenant_id`, `template_code`, `template_name`, `channel_type`, `channel_id`,
   `content`, `title_template`, `render_spec_json`, `spec_version`, `needs_config`, `enabled`, `create_time`, `update_time`, `del_flag`)
SELECT 34, 'tpl_manual', '手动通知', 'pushplus', NULL,
  '### NetSight 通知\n{{content}}\n租户：{{tenant_name}}',
  '{{scene_title}}', JSON_OBJECT('titleTemplate', '{{scene_title}}', 'format', 'html'), 2, 0, 1, NOW(), NOW(), 0
WHERE NOT EXISTS (SELECT 1 FROM `notification_template` t
  WHERE t.tenant_id = 34 AND t.template_code = 'tpl_manual' AND t.channel_type = 'pushplus');

-- 备件库存预警：补 PushPlus
INSERT INTO `notification_template`
  (`tenant_id`, `template_code`, `template_name`, `channel_type`, `channel_id`,
   `content`, `title_template`, `render_spec_json`, `spec_version`, `needs_config`, `enabled`, `create_time`, `update_time`, `del_flag`)
SELECT 34, 'tpl_stock_low', '备件库存预警', 'pushplus', NULL,
  '### 备件库存预警\n- 备件：{{part_name}}（{{part_no}}）\n- 当前库存：{{quantity}} {{unit}}\n- 安全库存：{{safe_stock}} {{unit}}\n请及时补货。',
  '{{scene_title}}', JSON_OBJECT('titleTemplate', '{{scene_title}}', 'format', 'html'), 2, 0, 1, NOW(), NOW(), 0
WHERE NOT EXISTS (SELECT 1 FROM `notification_template` t
  WHERE t.tenant_id = 34 AND t.template_code = 'tpl_stock_low' AND t.channel_type = 'pushplus');

-- ----------------------------------------------------------------------------
-- 4. 脏数据清理（删除前已在 dry-run 报告逐条列出 id/tenant/code/channel）
--    4.1 全部租户的 tpl_device_offline_aliyun（短信脏编码后缀行）
--    4.2 租户 7 的 TPL_device_offline2、tpl_validate_test_ok（测试残留行）
--    说明：tenant 17 的 tpl_t17_alert 不在标准 10 场景清单内，本轮仅列入报告，不删除。
-- ----------------------------------------------------------------------------
DELETE FROM `notification_template` WHERE `template_code` = 'tpl_device_offline_aliyun';
DELETE FROM `notification_template` WHERE `tenant_id` = 7 AND `template_code` IN ('TPL_device_offline2', 'tpl_validate_test_ok');

-- ----------------------------------------------------------------------------
-- 5. 复验查询（执行后人工确认）
-- ----------------------------------------------------------------------------
-- SELECT channel_type, COUNT(*) FROM notification_template WHERE tenant_id=0 GROUP BY channel_type;
-- SELECT template_code, channel_type, LEFT(content, 50) FROM notification_template WHERE tenant_id=34 ORDER BY template_code, channel_type;
-- SELECT scene_code, COUNT(*) FROM message_variable WHERE scene_code IN ('order','stock') GROUP BY scene_code;
