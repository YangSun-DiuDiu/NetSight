-- ============================================================================
-- NetSight v1.5.0 迁移追加节（T19，必须紧接主脚本执行；幂等，可重复跑）
-- 目的：
--   1) 平台基线 tenant0 七行补齐 R15 短信契约（登录码有号；设备/工单空号待配置）
--   2) 存量 paramMap 旧契约转 R15 有序 vars（保留 providerTemplateCode/signName）
--   3) needs_config 按最终契约归一（sms 无号=1、有号=0；非 sms 恒 0）
--   4) 规则 template_id 重绑：修复主脚本 4.3 只填 NULL、不修“指向已删/停用模板”的缺口
-- 执行前后都必须留存 SELECT 输出；主脚本第 9 节 + 本文件第 E 节全绿才允许 T20。
-- ============================================================================

-- ---------------------------------------------------------------------------
-- A. 平台基线（tenant_id=0）短信契约种子：只作用于 sms 基线三行
-- ---------------------------------------------------------------------------
-- A1 登录验证码基线：有物理模板号 + code 单变量
UPDATE notification_template
SET render_spec_json = JSON_SET(
        COALESCE(NULLIF(render_spec_json, ''), '{}'),
        '$.providerTemplateCode', 'SMS_512231197',
        '$.vars', CAST('[{"provider":"code","source":"code","required":true}]' AS JSON)
    ),
    spec_version = 2,
    needs_config = 0
WHERE tenant_id = 0 AND del_flag = 0
  AND template_code = 'login_code' AND channel_type = 'sms';

-- A2 设备离线基线：空号待配置 + 推荐有序变量（供应商侧名称可按实际模板再改）
UPDATE notification_template
SET render_spec_json = JSON_SET(
        COALESCE(NULLIF(render_spec_json, ''), '{}'),
        '$.providerTemplateCode', '',
        '$.vars', CAST('[{"provider":"deviceName","source":"device_name","required":true},{"provider":"deviceIp","source":"device_ip","required":true},{"provider":"time","source":"time","required":true},{"provider":"location","source":"location","required":false},{"provider":"tenantName","source":"tenant_name","required":false}]' AS JSON)
    ),
    spec_version = 2,
    needs_config = 1
WHERE tenant_id = 0 AND del_flag = 0
  AND template_code = 'device_offline' AND channel_type = 'sms';

-- A3 工单派单基线：空号待配置 + 推荐有序变量
UPDATE notification_template
SET render_spec_json = JSON_SET(
        COALESCE(NULLIF(render_spec_json, ''), '{}'),
        '$.providerTemplateCode', '',
        '$.vars', CAST('[{"provider":"orderNo","source":"order_no","required":true},{"provider":"repairerName","source":"repairer_name","required":true},{"provider":"deviceName","source":"device_name","required":true},{"provider":"deviceIp","source":"device_ip","required":true}]' AS JSON)
    ),
    spec_version = 2,
    needs_config = 1
WHERE tenant_id = 0 AND del_flag = 0
  AND template_code = 'order_dispatch' AND channel_type = 'sms';

-- ---------------------------------------------------------------------------
-- B. 存量 paramMap → R15 vars（仅 sms 行、仅当 vars 缺失/为空；不覆盖已有 vars）
-- ---------------------------------------------------------------------------
-- B1 设备离线：115 实测 id=1（tenant1，paramMap deviceName/deviceIp/time）
UPDATE notification_template
SET render_spec_json = JSON_SET(
        JSON_REMOVE(render_spec_json, '$.paramMap'),
        '$.vars', CAST('[{"provider":"deviceName","source":"device_name","required":true},{"provider":"deviceIp","source":"device_ip","required":true},{"provider":"time","source":"time","required":true}]' AS JSON)
    ),
    spec_version = 2
WHERE del_flag = 0 AND channel_type = 'sms' AND template_code = 'device_offline'
  AND JSON_EXTRACT(render_spec_json, '$.paramMap') IS NOT NULL
  AND (JSON_EXTRACT(render_spec_json, '$.vars') IS NULL
       OR JSON_LENGTH(JSON_EXTRACT(render_spec_json, '$.vars')) = 0);

-- B2 登录验证码：115 实测 id=396（tenant1，paramMap code）
UPDATE notification_template
SET render_spec_json = JSON_SET(
        JSON_REMOVE(render_spec_json, '$.paramMap'),
        '$.vars', CAST('[{"provider":"code","source":"code","required":true}]' AS JSON)
    ),
    spec_version = 2
WHERE del_flag = 0 AND channel_type = 'sms' AND template_code = 'login_code'
  AND JSON_EXTRACT(render_spec_json, '$.paramMap') IS NOT NULL
  AND (JSON_EXTRACT(render_spec_json, '$.vars') IS NULL
       OR JSON_LENGTH(JSON_EXTRACT(render_spec_json, '$.vars')) = 0);

-- B3 工单派单：当前 115 无 paramMap 行；留给其他环境/重跑，映射与 A3 一致
UPDATE notification_template
SET render_spec_json = JSON_SET(
        JSON_REMOVE(render_spec_json, '$.paramMap'),
        '$.vars', CAST('[{"provider":"orderNo","source":"order_no","required":true},{"provider":"repairerName","source":"repairer_name","required":true},{"provider":"deviceName","source":"device_name","required":true},{"provider":"deviceIp","source":"device_ip","required":true}]' AS JSON)
    ),
    spec_version = 2
WHERE del_flag = 0 AND channel_type = 'sms' AND template_code = 'order_dispatch'
  AND JSON_EXTRACT(render_spec_json, '$.paramMap') IS NOT NULL
  AND (JSON_EXTRACT(render_spec_json, '$.vars') IS NULL
       OR JSON_LENGTH(JSON_EXTRACT(render_spec_json, '$.vars')) = 0);

-- ---------------------------------------------------------------------------
-- C. needs_config 归一（T6c 口径）
-- ---------------------------------------------------------------------------
-- C1 非 sms 一律 0（P7 / T6c M3）
UPDATE notification_template
SET needs_config = 0
WHERE del_flag = 0 AND channel_type <> 'sms' AND needs_config <> 0;

-- C2 sms：最终 spec 无号=1、有号=0
UPDATE notification_template
SET needs_config = CASE
        WHEN COALESCE(JSON_UNQUOTE(JSON_EXTRACT(render_spec_json, '$.providerTemplateCode')), '') = ''
        THEN 1 ELSE 0 END
WHERE del_flag = 0 AND channel_type = 'sms';

-- ---------------------------------------------------------------------------
-- D. 规则 template_id 重绑（修复指向已硬删/软删/停用模板的存量绑定）
--    选择口径：同租户、启用、已绑实例、device_offline 的最小 id 模板
-- ---------------------------------------------------------------------------
UPDATE notification_rule r
JOIN (
    SELECT tenant_id, MIN(id) AS tid
    FROM notification_template
    WHERE del_flag = 0 AND enabled = 1 AND channel_id IS NOT NULL
      AND template_code = 'device_offline'
    GROUP BY tenant_id
) t ON t.tenant_id = r.tenant_id
SET r.template_id = t.tid, r.update_time = NOW()
WHERE r.del_flag = 0 AND r.event_type = 'device_offline'
  AND (
      r.template_id IS NULL
      OR NOT EXISTS (
          SELECT 1 FROM notification_template t2
          WHERE t2.id = r.template_id
            AND t2.tenant_id = r.tenant_id
            AND t2.del_flag = 0
            AND t2.enabled = 1
            AND t2.channel_id IS NOT NULL
            AND t2.template_code = 'device_offline'
      )
  );

-- ---------------------------------------------------------------------------
-- E. 追加节校验（全部符合预期才允许 T20）
-- ---------------------------------------------------------------------------
-- E1 9.1 渠道仅三族
SELECT channel_type, COUNT(*) AS cnt FROM notify_channel GROUP BY channel_type ORDER BY channel_type;

-- E2 9.2 租户每业务至多 1 行
SELECT tenant_id, template_code, COUNT(*) AS cnt
FROM notification_template WHERE del_flag = 0 AND tenant_id <> 0
GROUP BY tenant_id, template_code HAVING cnt > 1;

-- E3 9.3 规则绑定率（unbound 必须 0）
SELECT event_type, COUNT(*) AS total,
       SUM(template_id IS NOT NULL) AS bound,
       SUM(template_id IS NULL) AS unbound
FROM notification_rule WHERE del_flag = 0 GROUP BY event_type;

-- E4 9.4 字典表已删（期望 0）
SELECT COUNT(*) AS dict_tables_left FROM information_schema.tables
WHERE table_schema = DATABASE() AND table_name IN ('message_scene','message_variable');

-- E5 9.5 列状态（old_scene_col=0、rule_template_col=1、log_biz_col=1）
SELECT
 (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='notification_rule' AND column_name='scene_code') AS old_scene_col,
 (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='notification_rule' AND column_name='template_id') AS rule_template_col,
 (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='notification_log' AND column_name='biz_type') AS log_biz_col;

-- E6 9.6 启用规则模板有效性（期望 0 行）
SELECT r.id, r.tenant_id, r.template_id
FROM notification_rule r
LEFT JOIN notification_template t ON t.id = r.template_id
WHERE r.del_flag = 0 AND r.enabled = 1 AND r.template_id IS NOT NULL
  AND (t.id IS NULL OR t.tenant_id <> r.tenant_id OR t.channel_id IS NULL
       OR t.enabled <> 1 OR t.del_flag <> 0 OR t.template_code <> 'device_offline');

-- E7 P4 渠道实例可用性（期望 0 行）
SELECT r.id, r.tenant_id, r.template_id, c.id AS channel_id, c.enabled, c.tenant_id AS channel_tenant
FROM notification_rule r
JOIN notification_template t ON t.id = r.template_id
LEFT JOIN notify_channel c ON c.id = t.channel_id
WHERE r.del_flag = 0 AND r.enabled = 1
  AND (c.id IS NULL OR c.enabled <> 1 OR c.tenant_id <> r.tenant_id);

-- E8 9.7 模板渠道族仅三族（期望 0 行）
SELECT id, tenant_id, template_code, channel_type
FROM notification_template
WHERE del_flag = 0 AND channel_type NOT IN ('sms','wechat','pushplus');

-- E9 9.8 基线行数（期望 7 行）
SELECT template_code, channel_type, COUNT(*) AS cnt
FROM notification_template
WHERE tenant_id = 0 AND del_flag = 0
GROUP BY template_code, channel_type ORDER BY template_code, channel_type;

-- E10 契约分布（基线 + 租户 sms 行逐行核对）
SELECT id, tenant_id, template_code, channel_type, enabled, spec_version, needs_config,
       COALESCE(JSON_UNQUOTE(JSON_EXTRACT(render_spec_json, '$.providerTemplateCode')), '') AS provider_code,
       JSON_LENGTH(JSON_EXTRACT(render_spec_json, '$.vars')) AS var_count,
       LEFT(render_spec_json, 260) AS spec_head
FROM notification_template
WHERE del_flag = 0 AND template_code IN ('device_offline','order_dispatch','login_code')
ORDER BY tenant_id, template_code, channel_type, id;

-- E11 旧 paramMap 残留（期望 0 行）
SELECT id, tenant_id, template_code, channel_type
FROM notification_template
WHERE del_flag = 0 AND channel_type = 'sms'
  AND JSON_EXTRACT(render_spec_json, '$.paramMap') IS NOT NULL
  AND (JSON_EXTRACT(render_spec_json, '$.vars') IS NULL
       OR JSON_LENGTH(JSON_EXTRACT(render_spec_json, '$.vars')) = 0);

-- E12 非 sms needs_config 残留（期望 0 行）
SELECT id, tenant_id, template_code, channel_type, needs_config
FROM notification_template
WHERE del_flag = 0 AND channel_type <> 'sms' AND needs_config <> 0;

-- E13 规则绑定明细（人工确认 rid1→template1、rid7/8→template43、rid13→template373）
SELECT r.id AS rule_id, r.tenant_id, r.event_type, r.enabled, r.template_id,
       t.template_code, t.channel_type, t.channel_id, t.enabled AS tpl_enabled, t.del_flag AS tpl_del
FROM notification_rule r
LEFT JOIN notification_template t ON t.id = r.template_id
WHERE r.del_flag = 0
ORDER BY r.tenant_id, r.id;
