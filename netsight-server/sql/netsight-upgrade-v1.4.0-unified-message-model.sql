-- ============================================================================
-- NetSight 统一消息组装模型 v1.4.0
-- 内容：模板表扩展 + 唯一键调整 + 场景/变量字典 + 登录验证码模板种子
-- 说明：
--   1) 本脚本为一次性升级脚本，ALTER 语句不支持 IF NOT EXISTS，重复执行会报错；
--   2) 只新增表/列与字典数据，不删除、不改写任何存量模板内容；
--   3) 存量模板清洗由 deploy/migrate_unified_message.py 执行（默认 dry-run，先备份）；
--   4) 执行前请先备份 notification_template / notification_log。
-- 执行：mysql -usadmin -p netsight < netsight-upgrade-v1.4.0-unified-message-model.sql
-- ============================================================================

-- ----------------------------------------------------------------------------
-- 1. notification_template 扩展：文案与通道私有参数回到模板行
-- ----------------------------------------------------------------------------
ALTER TABLE `notification_template`
  ADD COLUMN `title_template`   VARCHAR(255) DEFAULT NULL COMMENT '标题模板（PushPlus/日志摘要）' AFTER `content`,
  ADD COLUMN `render_spec_json` JSON         DEFAULT NULL COMMENT '通道私有渲染参数（短信模板号/微信字段等）' AFTER `title_template`,
  ADD COLUMN `spec_version`     TINYINT      NOT NULL DEFAULT 1 COMMENT '渲染版本：1旧逻辑 2统一模型' AFTER `render_spec_json`,
  ADD COLUMN `needs_config`     TINYINT      NOT NULL DEFAULT 0 COMMENT '1=参数缺失待运营配置，禁止发送' AFTER `spec_version`;

-- 唯一键：原 (tenant_id, template_code, channel_type) 无法支持同一场景挂多个短信实例
-- 先确认无重复：(tenant_id, template_code, channel_id) 非空组合当前无重复（2026-12-05 已核）。
ALTER TABLE `notification_template`
  DROP INDEX `uk_template_code_channel`,
  ADD UNIQUE KEY `uk_template_scene_channel` (`tenant_id`, `template_code`, `channel_id`),
  ADD KEY `idx_scene_enabled` (`template_code`, `enabled`);

-- ----------------------------------------------------------------------------
-- 2. notification_log 扩展：保存实际下发快照，支持与供应商后台对账
-- ----------------------------------------------------------------------------
ALTER TABLE `notification_log`
  ADD COLUMN `scene_code`   VARCHAR(64) DEFAULT NULL COMMENT '场景编码' AFTER `event_type`,
  ADD COLUMN `payload_json` TEXT        DEFAULT NULL COMMENT '实际下发参数快照' AFTER `content`,
  ADD COLUMN `context_json` TEXT        DEFAULT NULL COMMENT '变量上下文快照' AFTER `payload_json`;

-- ----------------------------------------------------------------------------
-- 3. 场景注册表
--    title_template：该场景在 PushPlus / 日志中的默认标题，可在模板行覆盖
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `message_scene` (
  `scene_code`        VARCHAR(64)  NOT NULL COMMENT '场景编码（沿用 template_code）',
  `scene_name`        VARCHAR(128) NOT NULL COMMENT '场景名称',
  `var_group`         VARCHAR(32)  NOT NULL COMMENT '变量组：device/order/inspection/stock/auth/manual',
  `module`            VARCHAR(32)  NOT NULL COMMENT '所属模块',
  `title_template`    VARCHAR(255) DEFAULT NULL COMMENT '默认标题模板',
  `jump_url_template` VARCHAR(512) DEFAULT NULL COMMENT '默认跳转地址模板',
  `enabled`           TINYINT      NOT NULL DEFAULT 1 COMMENT '1启用 0停用',
  `remark`            VARCHAR(255) DEFAULT NULL COMMENT '说明',
  `create_time`       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time`       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`scene_code`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='消息场景注册表';

INSERT INTO `message_scene`
  (`scene_code`, `scene_name`, `var_group`, `module`, `title_template`, `jump_url_template`, `remark`)
VALUES
  ('tpl_login_code',          '登录验证码',   'auth',       'system',     '【NetSight】登录验证码',            NULL, '原直连短信通道，改走统一模型'),
  ('tpl_device_offline',      '设备离线告警', 'device',     'alert',      '【设备离线】{{device_name}}',        '/device', '设备离线事件'),
  ('tpl_device_line',         '外线异常告警', 'device',     'alert',      '【外线异常】{{device_name}}',        '/device', '链路/外线异常'),
  ('tpl_device_recovered',    '设备恢复通知', 'device',     'alert',      '【设备恢复】{{device_name}}',        '/device', '告警恢复'),
  ('tpl_device_cpu_high',     'CPU 过高告警', 'device',     'alert',      '【CPU过高】{{device_name}}',         '/device', 'CPU 阈值告警'),
  ('tpl_device_mem_high',     '内存过高告警', 'device',     'alert',      '【内存过高】{{device_name}}',        '/device', '内存阈值告警'),
  ('tpl_order_dispatch',      '工单派单通知', 'order',      'workorder',  '【工单派发】{{order_no}}',           '/m/orders', '手工派单与自动派单'),
  ('tpl_inspection_dispatch', '点检任务通知', 'inspection', 'inspection', '【点检任务】{{plan_name}}',          '/m/inspections', '点检任务生成'),
  ('tpl_stock_low',           '备件库存预警', 'stock',      'spare',      '【库存预警】{{part_name}}',          '/spare/part', '低于安全库存'),
  ('tpl_manual',              '手动通知',     'manual',     'alert',      '【运维通知】{{scene_title}}',        NULL, '管理端手动发送')
ON DUPLICATE KEY UPDATE
  `scene_name` = VALUES(`scene_name`), `var_group` = VALUES(`var_group`),
  `module` = VALUES(`module`), `title_template` = VALUES(`title_template`),
  `jump_url_template` = VALUES(`jump_url_template`), `remark` = VALUES(`remark`);

-- ----------------------------------------------------------------------------
-- 4. 变量字典
--    scene_code 取值约定：'*' = 公共变量；变量组名 = 该组通用；场景编码 = 场景专属
--    模板保存校验、前端提示、变量选择器统一读本表
-- ----------------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS `message_variable` (
  `id`          BIGINT       NOT NULL AUTO_INCREMENT,
  `scene_code`  VARCHAR(64)  NOT NULL COMMENT '* / 变量组 / 场景编码',
  `var_name`    VARCHAR(64)  NOT NULL COMMENT '规范变量名（snake_case）',
  `var_type`    VARCHAR(16)  NOT NULL DEFAULT 'string' COMMENT 'string/int/datetime/enum',
  `required`    TINYINT      NOT NULL DEFAULT 0 COMMENT '1必填',
  `example`     VARCHAR(128) DEFAULT NULL COMMENT '示例值',
  `description` VARCHAR(255) DEFAULT NULL COMMENT '说明',
  `sort_no`     INT          NOT NULL DEFAULT 0,
  `create_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  `update_time` DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_scene_var` (`scene_code`, `var_name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='消息变量字典';

INSERT INTO `message_variable`
  (`scene_code`, `var_name`, `var_type`, `required`, `example`, `description`, `sort_no`)
VALUES
  -- 公共变量
  ('*', 'tenant_name',   'string',   1, '青少年宫',                    '租户名称', 10),
  ('*', 'scene_title',   'string',   1, '点检任务提醒',                '场景标题', 20),
  ('*', 'time',          'datetime', 1, '2026-12-05 15:11:42',         '消息时间', 30),
  ('*', 'biz_id',        'string',   0, 'INSP2026120515114143',        '业务编号', 40),
  ('*', 'severity',      'enum',     0, 'critical',                    '级别编码', 50),
  ('*', 'severity_text', 'string',   0, '严重',                        '级别中文', 60),
  ('*', 'status_text',   'string',   0, '待执行',                      '状态文案', 70),
  ('*', 'jump_url',      'string',   0, 'http://www.netsightplus.cn/m/orders', '跳转地址', 80),
  ('*', 'content',       'string',   0, '今晚 22:00 核心交换机割接',   '自由正文（手动通知）', 90),

  -- 设备组
  ('device', 'device_name',  'string', 1, '核心交换机-1F',   '设备名称', 110),
  ('device', 'device_ip',    'string', 1, '192.168.1.1',      '设备IP',   120),
  ('device', 'device_type',  'string', 0, 'switch',           '设备类型', 130),
  ('device', 'location',     'string', 0, '一楼弱电间',        '位置',     140),
  ('device', 'device_no',    'string', 0, 'DEV0001',          '设备编码', 150),
  ('device', 'event_title',  'string', 0, '设备离线',          '事件标题', 160),
  ('device', 'event_state',  'string', 0, '离线',              '事件状态', 170),

  -- 工单组
  ('order', 'order_no',        'string', 1, 'WO202612050001',        '工单编号',     210),
  ('order', 'repairer_name',   'string', 1, '陈国锋',                 '维修人',       220),
  ('order', 'fault_desc',      'string', 0, '端口不通',               '故障描述',     230),
  ('order', 'device_name',     'string', 1, '核心交换机-1F',          '工单设备名称', 240),
  ('order', 'device_ip',       'string', 1, '192.168.1.1',            '工单设备IP',   250),
  ('order', 'device_type',     'string', 0, 'switch',                 '工单设备类型', 260),
  ('order', 'device_location', 'string', 0, '一楼弱电间',             '工单设备位置', 270),
  ('order', 'tenant_name',     'string', 1, '青少年宫',               '租户名称',     280),

  -- 点检组
  ('inspection', 'plan_name',     'string', 1, '监控系统周巡检',      '计划名称', 310),
  ('inspection', 'task_no',       'string', 1, 'INSP202612050001',    '任务编号', 320),
  ('inspection', 'assignee_name', 'string', 0, '陈国锋',               '执行人',   330),
  ('inspection', 'device_count',  'int',    1, '11',                   '设备数量', 340),
  ('inspection', 'plan_date',     'string', 1, '2026-12-05',           '计划日期', 350),

  -- 库存组
  ('stock', 'part_name',   'string', 1, 'POE交换机',   '备件名称',     410),
  ('stock', 'part_no',     'string', 0, 'SP-T7-003',   '备件编码',     420),
  ('stock', 'quantity',    'int',    1, '0',           '当前库存',     430),
  ('stock', 'unit',        'string', 0, '台',          '单位',         440),
  ('stock', 'safe_stock',  'int',    0, '2',           '安全库存',     450),
  ('stock', 'location',    'string', 0, '一楼弱电间',   '备件存放位置', 460),
  ('stock', 'tenant_name', 'string', 1, '青少年宫',     '租户名称',     470),
  ('stock', 'part_type',   'string', 0, '交换机',      '备件类型',     480),

  -- 登录验证码
  ('auth', 'code',           'string', 1, '123456', '验证码',       510),
  ('auth', 'expire_minutes', 'int',    0, '5',      '有效期（分钟）', 520),
  ('auth', 'phone_masked',   'string', 0, '138****8000', '脱敏手机号', 530),

  -- 手动通知
  ('manual', 'content', 'string', 1, '今晚 22:00 核心交换机割接', '通知正文', 610)
ON DUPLICATE KEY UPDATE
  `var_type` = VALUES(`var_type`), `required` = VALUES(`required`),
  `example` = VALUES(`example`), `description` = VALUES(`description`),
  `sort_no` = VALUES(`sort_no`);

-- ----------------------------------------------------------------------------
-- 5. 登录验证码模板种子（租户 1，绑定通道 3「平台登录认证」）
--    幂等：先清同租户同编码，再插入
-- ----------------------------------------------------------------------------
DELETE FROM `notification_template`
WHERE `tenant_id` = 1 AND `template_code` = 'tpl_login_code';

INSERT INTO `notification_template`
  (`tenant_id`, `template_code`, `template_name`, `channel_type`, `channel_id`,
   `content`, `title_template`, `render_spec_json`, `spec_version`, `needs_config`,
   `enabled`, `create_time`, `update_time`, `del_flag`)
VALUES
  (1, 'tpl_login_code', '登录验证码', 'aliyun_sms', 3,
   '您的验证码为 {{code}}，{{expire_minutes}} 分钟内有效，请勿泄露。',
   '【NetSight】登录验证码',
   JSON_OBJECT(
     'providerTemplateCode', 'SMS_512231197',
     'paramMap', JSON_OBJECT('code', 'code')
   ),
   2, 0, 1, NOW(), NOW(), 0);

-- ----------------------------------------------------------------------------
-- 6. 平台基线模板（tenant_id=0）种子（模板继承解析在 P1 落地时补齐各场景基线行）
--    规则：
--      * channel_id=NULL，不绑定通道实例；spec_version=2，enabled=1，needs_config=0；
--      * 短信基线仅存默认正文（日志/预览兜底），不含 providerTemplateCode，
--        供应商模板号由租户覆盖行提供；
--      * 微信基线只存 fields 字段布局与 urlTemplate，templateId 由覆盖行回填；
--      * PushPlus 基线存默认正文与 titleTemplate。
--    合并规则：覆盖行非空字段优先，缺失字段从基线补；基线不携带任何凭据。
--    完整各场景 × 三通道基线行见 netsight-upgrade-v1.4.1-baseline-templates.sql（在本脚本之后执行）。
--    示例（设备离线 PushPlus 基线）：
-- INSERT INTO `notification_template`
--   (`tenant_id`, `template_code`, `template_name`, `channel_type`, `channel_id`,
--    `content`, `title_template`, `render_spec_json`, `spec_version`, `needs_config`,
--    `enabled`, `create_time`, `update_time`, `del_flag`)
-- VALUES
--   (0, 'tpl_device_offline', '设备离线告警基线', 'pushplus', NULL,
--    '设备 {{device_name}}（{{device_ip}}）于 {{time}} 离线，位置：{{location}}。',
--    '{{scene_title}}',
--    JSON_OBJECT('titleTemplate', '{{scene_title}}', 'format', 'html'),
--    2, 0, 1, NOW(), NOW(), 0);

-- ----------------------------------------------------------------------------
-- 7. 校验查询（执行后人工确认）
-- ----------------------------------------------------------------------------
-- SELECT COUNT(*) AS scenes FROM message_scene;
-- SELECT COUNT(*) AS variables FROM message_variable;
-- SHOW INDEX FROM notification_template;
-- SELECT id, tenant_id, template_code, channel_type, channel_id, spec_version, needs_config, enabled
-- FROM notification_template WHERE template_code = 'tpl_login_code';
