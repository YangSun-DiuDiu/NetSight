-- ============================================================================
-- NetSight 统一消息模型 v1.4.1 —— 平台基线模板（tenant_id=0）种子
-- 内容：为已注册场景补齐平台基线行，作为租户覆盖行缺失字段时的兜底文案/布局来源。
-- 规则（与设计文档 3.3.1 / 5.5 一致）：
--   * 基线行 tenant_id=0、channel_id=NULL，不绑定通道实例，本身不直接发送；
--   * 短信基线只存默认正文（日志/预览兜底），render_spec_json 不含 providerTemplateCode/签名；
--   * 微信基线只存 fields 默认字段布局与 urlTemplate，templateId 留空，由覆盖行回填；
--   * PushPlus 基线存默认正文与 titleTemplate；
--   * 基线不含任何凭据；凭据与供应商模板号始终来自覆盖行 / notify_channel 实例。
-- 幂等：先清理 tenant_id=0 同场景同通道基线行，再插入；可重复执行。
-- 前置：已执行 netsight-upgrade-v1.4.0-unified-message-model.sql
-- 执行：mysql -usadmin -p netsight < netsight-upgrade-v1.4.1-baseline-templates.sql
-- ============================================================================

-- ----------------------------------------------------------------------------
-- 1. 短信基线（aliyun_sms，10 场景）
--    正文仅作日志/预览兜底；paramMap/providerTemplateCode 由租户覆盖行提供。
-- ----------------------------------------------------------------------------
DELETE FROM `notification_template` WHERE `tenant_id` = 0 AND `channel_type` = 'aliyun_sms';

INSERT INTO `notification_template`
  (`tenant_id`, `template_code`, `template_name`, `channel_type`, `channel_id`,
   `content`, `title_template`, `render_spec_json`, `spec_version`, `needs_config`,
   `enabled`, `create_time`, `update_time`, `del_flag`)
VALUES
  (0, 'tpl_login_code',          '登录验证码基线',     'aliyun_sms', NULL,
   '您的验证码为 {{code}}，{{expire_minutes}} 分钟内有效，请勿泄露。',
   '【NetSight】登录验证码', JSON_OBJECT(), 2, 0, 1, NOW(), NOW(), 0),
  (0, 'tpl_device_offline',      '设备离线告警基线',   'aliyun_sms', NULL,
   '【运维告警】高危故障：{{device_name}}（{{device_ip}}），【{{device_type}}】于{{time}}离线，位置：{{location}}，租户：{{tenant_name}}，请尽快排查！',
   '【设备离线】{{device_name}}', JSON_OBJECT(), 2, 0, 1, NOW(), NOW(), 0),
  (0, 'tpl_device_line',         '外线异常告警基线',   'aliyun_sms', NULL,
   '设备 {{device_name}}（{{device_ip}}）于 {{time}} 外线异常，位置：{{location}}。',
   '【外线异常】{{device_name}}', JSON_OBJECT(), 2, 0, 1, NOW(), NOW(), 0),
  (0, 'tpl_device_recovered',    '设备恢复通知基线',   'aliyun_sms', NULL,
   '设备 {{device_name}}（{{device_ip}}）已于 {{time}} 恢复，位置：{{location}}。',
   '【设备恢复】{{device_name}}', JSON_OBJECT(), 2, 0, 1, NOW(), NOW(), 0),
  (0, 'tpl_device_cpu_high',      'CPU 过高告警基线',  'aliyun_sms', NULL,
   '设备 {{device_name}}（{{device_ip}}）CPU 占用过高，请及时检查。',
   '【CPU过高】{{device_name}}', JSON_OBJECT(), 2, 0, 1, NOW(), NOW(), 0),
  (0, 'tpl_device_mem_high',      '内存过高告警基线',  'aliyun_sms', NULL,
   '设备 {{device_name}}（{{device_ip}}）内存占用过高，请及时检查。',
   '【内存过高】{{device_name}}', JSON_OBJECT(), 2, 0, 1, NOW(), NOW(), 0),
  (0, 'tpl_order_dispatch',       '工单派单通知基线',   'aliyun_sms', NULL,
   '工单 {{order_no}}：设备 {{device_name}}（{{device_ip}}）{{fault_desc}}，请 {{repairer_name}} 尽快上门处理，位置：{{device_location}}。',
   '【工单派发】{{order_no}}', JSON_OBJECT(), 2, 0, 1, NOW(), NOW(), 0),
  (0, 'tpl_inspection_dispatch',  '点检任务通知基线',   'aliyun_sms', NULL,
   '【运维点检】{{plan_name}}：共{{device_count}}台设备，请于{{plan_date}}完成点检。',
   '【点检任务】{{plan_name}}', JSON_OBJECT(), 2, 0, 1, NOW(), NOW(), 0),
  (0, 'tpl_stock_low',            '备件库存预警基线',   'aliyun_sms', NULL,
   '备件 {{part_name}}（{{part_no}}）当前库存 {{quantity}} {{unit}}，低于安全库存 {{safe_stock}} {{unit}}，请及时补货。',
   '【库存预警】{{part_name}}', JSON_OBJECT(), 2, 0, 1, NOW(), NOW(), 0),
  (0, 'tpl_manual',               '手动通知基线',       'aliyun_sms', NULL,
   '【NetSight】{{content}}（租户：{{tenant_name}}）',
   '【运维通知】{{scene_title}}', JSON_OBJECT(), 2, 0, 1, NOW(), NOW(), 0);

-- ----------------------------------------------------------------------------
-- 2. 微信基线（wechat，9 场景；登录验证码不发微信）
--    fields 为默认字段布局；templateId 留空，由租户覆盖行回填。
-- ----------------------------------------------------------------------------
DELETE FROM `notification_template` WHERE `tenant_id` = 0 AND `channel_type` = 'wechat';

INSERT INTO `notification_template`
  (`tenant_id`, `template_code`, `template_name`, `channel_type`, `channel_id`,
   `content`, `title_template`, `render_spec_json`, `spec_version`, `needs_config`,
   `enabled`, `create_time`, `update_time`, `del_flag`)
VALUES
  -- 设备离线
  (0, 'tpl_device_offline', '设备离线告警基线', 'wechat', NULL,
   '设备 {{device_name}}（{{device_ip}}）离线，位置：{{location}}。',
   '【设备离线】{{device_name}}',
   JSON_OBJECT(
     'urlTemplate', '{{jump_url}}',
     'fields', JSON_ARRAY(
       JSON_OBJECT('key', 'thing2',             'value', '{{device_name}}',  'default', '未知设备'),
       JSON_OBJECT('key', 'phrase9',             'value', '{{event_state}}',  'default', '设备离线'),
       JSON_OBJECT('key', 'character_string11', 'value', '{{device_ip}}',    'default', '-'),
       JSON_OBJECT('key', 'thing17',             'value', '{{location}}',     'default', '未登记位置'),
       JSON_OBJECT('key', 'phrase20',            'value', '{{severity_text}}','default', '一般'))),
   2, 0, 1, NOW(), NOW(), 0),
  -- 外线异常
  (0, 'tpl_device_line', '外线异常告警基线', 'wechat', NULL,
   '设备 {{device_name}}（{{device_ip}}）外线异常，位置：{{location}}。',
   '【外线异常】{{device_name}}',
   JSON_OBJECT(
     'urlTemplate', '{{jump_url}}',
     'fields', JSON_ARRAY(
       JSON_OBJECT('key', 'thing2',             'value', '{{device_name}}',  'default', '未知设备'),
       JSON_OBJECT('key', 'phrase9',             'value', '{{event_state}}',  'default', '外线异常'),
       JSON_OBJECT('key', 'character_string11', 'value', '{{device_ip}}',    'default', '-'),
       JSON_OBJECT('key', 'thing17',             'value', '{{location}}',     'default', '未登记位置'),
       JSON_OBJECT('key', 'phrase20',            'value', '{{severity_text}}','default', '一般'))),
   2, 0, 1, NOW(), NOW(), 0),
  -- 设备恢复
  (0, 'tpl_device_recovered', '设备恢复通知基线', 'wechat', NULL,
   '设备 {{device_name}}（{{device_ip}}）已恢复，位置：{{location}}。',
   '【设备恢复】{{device_name}}',
   JSON_OBJECT(
     'urlTemplate', '{{jump_url}}',
     'fields', JSON_ARRAY(
       JSON_OBJECT('key', 'thing2',             'value', '{{device_name}}',  'default', '未知设备'),
       JSON_OBJECT('key', 'phrase9',             'value', '{{event_state}}',  'default', '已恢复'),
       JSON_OBJECT('key', 'character_string11', 'value', '{{device_ip}}',    'default', '-'),
       JSON_OBJECT('key', 'thing17',             'value', '{{location}}',     'default', '未登记位置'),
       JSON_OBJECT('key', 'phrase20',            'value', '{{severity_text}}','default', '一般'))),
   2, 0, 1, NOW(), NOW(), 0),
  -- CPU 过高
  (0, 'tpl_device_cpu_high', 'CPU 过高告警基线', 'wechat', NULL,
   '设备 {{device_name}}（{{device_ip}}）CPU 占用过高。',
   '【CPU过高】{{device_name}}',
   JSON_OBJECT(
     'urlTemplate', '{{jump_url}}',
     'fields', JSON_ARRAY(
       JSON_OBJECT('key', 'thing2',             'value', '{{device_name}}',  'default', '未知设备'),
       JSON_OBJECT('key', 'phrase9',             'value', '{{event_state}}',  'default', 'CPU过高'),
       JSON_OBJECT('key', 'character_string11', 'value', '{{device_ip}}',    'default', '-'),
       JSON_OBJECT('key', 'thing17',             'value', '{{location}}',     'default', '未登记位置'),
       JSON_OBJECT('key', 'phrase20',            'value', '{{severity_text}}','default', '一般'))),
   2, 0, 1, NOW(), NOW(), 0),
  -- 内存过高
  (0, 'tpl_device_mem_high', '内存过高告警基线', 'wechat', NULL,
   '设备 {{device_name}}（{{device_ip}}）内存占用过高。',
   '【内存过高】{{device_name}}',
   JSON_OBJECT(
     'urlTemplate', '{{jump_url}}',
     'fields', JSON_ARRAY(
       JSON_OBJECT('key', 'thing2',             'value', '{{device_name}}',  'default', '未知设备'),
       JSON_OBJECT('key', 'phrase9',             'value', '{{event_state}}',  'default', '内存过高'),
       JSON_OBJECT('key', 'character_string11', 'value', '{{device_ip}}',    'default', '-'),
       JSON_OBJECT('key', 'thing17',             'value', '{{location}}',     'default', '未登记位置'),
       JSON_OBJECT('key', 'phrase20',            'value', '{{severity_text}}','default', '一般'))),
   2, 0, 1, NOW(), NOW(), 0),
  -- 工单派单
  (0, 'tpl_order_dispatch', '工单派单通知基线', 'wechat', NULL,
   '新工单 {{order_no}}：{{fault_desc}}，处理人 {{repairer_name}}。',
   '【工单派发】{{order_no}}',
   JSON_OBJECT(
     'urlTemplate', '{{jump_url}}',
     'fields', JSON_ARRAY(
       JSON_OBJECT('key', 'thing2',             'value', '{{device_name}}',  'default', '未知设备'),
       JSON_OBJECT('key', 'phrase9',             'value', '{{event_state}}',  'default', '待接单'),
       JSON_OBJECT('key', 'character_string11', 'value', '{{order_no}}',    'default', '-'),
       JSON_OBJECT('key', 'thing17',             'value', '{{fault_desc}}',   'default', '未填写故障描述'),
       JSON_OBJECT('key', 'phrase20',            'value', '{{severity_text}}','default', '一般'))),
   2, 0, 1, NOW(), NOW(), 0),
  -- 点检任务
  (0, 'tpl_inspection_dispatch', '点检任务通知基线', 'wechat', NULL,
   '点检任务 {{task_no}}：计划 {{plan_name}}，共 {{device_count}} 台设备。',
   '【点检任务】{{plan_name}}',
   JSON_OBJECT(
     'urlTemplate', '{{jump_url}}',
     'fields', JSON_ARRAY(
       JSON_OBJECT('key', 'thing1',             'value', '{{plan_name}}',     'default', '点检任务'),
       JSON_OBJECT('key', 'character_string2',  'value', '{{task_no}}',      'default', '-'),
       JSON_OBJECT('key', 'thing3',             'value', '{{assignee_name}}','default', ''),
       JSON_OBJECT('key', 'number4',            'value', '{{device_count}}', 'default', '0'),
       JSON_OBJECT('key', 'date5',              'value', '{{plan_date}}',    'default', ''),
       JSON_OBJECT('key', 'phrase6',            'value', '{{status_text}}',  'default', '待执行'))),
   2, 0, 1, NOW(), NOW(), 0),
  -- 库存预警
  (0, 'tpl_stock_low', '备件库存预警基线', 'wechat', NULL,
   '备件 {{part_name}}（{{part_no}}）库存不足，当前 {{quantity}} {{unit}}。',
   '【库存预警】{{part_name}}',
   JSON_OBJECT(
     'urlTemplate', '{{jump_url}}',
     'fields', JSON_ARRAY(
       JSON_OBJECT('key', 'thing2',             'value', '{{part_name}}',  'default', '备件'),
       JSON_OBJECT('key', 'phrase9',             'value', '{{event_state}}','default', '库存不足'),
       JSON_OBJECT('key', 'character_string11', 'value', '{{part_no}}',    'default', '-'),
       JSON_OBJECT('key', 'thing17',             'value', '{{location}}',     'default', '未登记位置'),
       JSON_OBJECT('key', 'phrase20',            'value', '{{severity_text}}','default', '一般'))),
   2, 0, 1, NOW(), NOW(), 0),
  -- 手动通知
  (0, 'tpl_manual', '手动通知基线', 'wechat', NULL,
   '{{content}}（租户：{{tenant_name}}）',
   '【运维通知】{{scene_title}}',
   JSON_OBJECT(
     'urlTemplate', '{{jump_url}}',
     'fields', JSON_ARRAY(
       JSON_OBJECT('key', 'thing2',             'value', '{{content}}',      'default', '系统通知'),
       JSON_OBJECT('key', 'phrase9',             'value', '{{event_state}}',  'default', '通知'),
       JSON_OBJECT('key', 'character_string11', 'value', '{{biz_id}}',       'default', '-'),
       JSON_OBJECT('key', 'thing17',             'value', '{{tenant_name}}',  'default', 'NetSight'),
       JSON_OBJECT('key', 'phrase20',            'value', '{{severity_text}}','default', '一般'))),
   2, 0, 1, NOW(), NOW(), 0);

-- ----------------------------------------------------------------------------
-- 3. PushPlus 基线（pushplus，9 场景；登录验证码不发 PushPlus）
-- ----------------------------------------------------------------------------
DELETE FROM `notification_template` WHERE `tenant_id` = 0 AND `channel_type` = 'pushplus';

INSERT INTO `notification_template`
  (`tenant_id`, `template_code`, `template_name`, `channel_type`, `channel_id`,
   `content`, `title_template`, `render_spec_json`, `spec_version`, `needs_config`,
   `enabled`, `create_time`, `update_time`, `del_flag`)
VALUES
  (0, 'tpl_device_offline', '设备离线告警基线', 'pushplus', NULL,
   '### 设备离线告警\n- 设备：{{device_name}}（{{device_ip}}）\n- 类型：{{device_type}}\n- 位置：{{location}}\n- 时间：{{time}}\n- 租户：{{tenant_name}}\n请立即排查处理！',
   '{{scene_title}}', JSON_OBJECT('titleTemplate', '{{scene_title}}', 'format', 'html'),
   2, 0, 1, NOW(), NOW(), 0),
  (0, 'tpl_device_line', '外线异常告警基线', 'pushplus', NULL,
   '### 外线异常告警\n- 设备：{{device_name}}（{{device_ip}}）\n- 位置：{{location}}\n- 时间：{{time}}\n建议巡检线路。',
   '{{scene_title}}', JSON_OBJECT('titleTemplate', '{{scene_title}}', 'format', 'html'),
   2, 0, 1, NOW(), NOW(), 0),
  (0, 'tpl_device_recovered', '设备恢复通知基线', 'pushplus', NULL,
   '### 设备恢复通知\n- 设备：{{device_name}}（{{device_ip}}）\n- 位置：{{location}}\n- 恢复时间：{{time}}',
   '{{scene_title}}', JSON_OBJECT('titleTemplate', '{{scene_title}}', 'format', 'html'),
   2, 0, 1, NOW(), NOW(), 0),
  (0, 'tpl_device_cpu_high', 'CPU 过高告警基线', 'pushplus', NULL,
   '### CPU 过高告警\n- 设备：{{device_name}}（{{device_ip}}）\n- 时间：{{time}}\n请及时检查。',
   '{{scene_title}}', JSON_OBJECT('titleTemplate', '{{scene_title}}', 'format', 'html'),
   2, 0, 1, NOW(), NOW(), 0),
  (0, 'tpl_device_mem_high', '内存过高告警基线', 'pushplus', NULL,
   '### 内存过高告警\n- 设备：{{device_name}}（{{device_ip}}）\n- 时间：{{time}}\n请及时检查。',
   '{{scene_title}}', JSON_OBJECT('titleTemplate', '{{scene_title}}', 'format', 'html'),
   2, 0, 1, NOW(), NOW(), 0),
  (0, 'tpl_order_dispatch', '工单派单通知基线', 'pushplus', NULL,
   '### 新工单派发\n- 工单号：{{order_no}}\n- 设备：{{device_name}}（{{device_ip}}）\n- 故障：{{fault_desc}}\n- 处理人：{{repairer_name}}\n- 位置：{{device_location}}',
   '{{scene_title}}', JSON_OBJECT('titleTemplate', '{{scene_title}}', 'format', 'html'),
   2, 0, 1, NOW(), NOW(), 0),
  (0, 'tpl_inspection_dispatch', '点检任务通知基线', 'pushplus', NULL,
   '### 点检任务提醒\n- 计划：{{plan_name}}\n- 任务编号：{{task_no}}\n- 执行人：{{assignee_name}}\n- 设备数量：{{device_count}}\n- 计划日期：{{plan_date}}\n- 状态：{{status_text}}',
   '{{scene_title}}', JSON_OBJECT('titleTemplate', '{{scene_title}}', 'format', 'html'),
   2, 0, 1, NOW(), NOW(), 0),
  (0, 'tpl_stock_low', '备件库存预警基线', 'pushplus', NULL,
   '### 备件库存预警\n- 备件：{{part_name}}（{{part_no}}）\n- 当前库存：{{quantity}} {{unit}}\n- 安全库存：{{safe_stock}} {{unit}}\n请及时补货。',
   '{{scene_title}}', JSON_OBJECT('titleTemplate', '{{scene_title}}', 'format', 'html'),
   2, 0, 1, NOW(), NOW(), 0),
  (0, 'tpl_manual', '手动通知基线', 'pushplus', NULL,
   '### NetSight 通知\n{{content}}\n租户：{{tenant_name}}',
   '{{scene_title}}', JSON_OBJECT('titleTemplate', '{{scene_title}}', 'format', 'html'),
   2, 0, 1, NOW(), NOW(), 0);

-- ----------------------------------------------------------------------------
-- 4. 校验查询（执行后人工确认）
-- ----------------------------------------------------------------------------
-- SELECT channel_type, COUNT(*) FROM notification_template WHERE tenant_id = 0 GROUP BY channel_type;
-- SELECT template_code, channel_type, LEFT(content, 40) FROM notification_template WHERE tenant_id = 0 ORDER BY channel_type, template_code;
