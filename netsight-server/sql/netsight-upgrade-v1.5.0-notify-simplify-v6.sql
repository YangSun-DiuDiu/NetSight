-- ============================================================================
-- NetSight v1.5.0 消息通知极简改造（v6.1：1:1:1 单渠道 + 两类通知）
-- 幂等：可重复执行；MySQL 8.0。执行前必须完成全库 mysqldump 备份。
-- 部署闸：本脚本末尾第 9 节校验查询全部符合预期后，才允许部署新 jar。
-- ============================================================================

-- 0. 执行前人工留痕（结果贴入 RELEASES.md）
-- SELECT id, tenant_id, channel_type, channel_name, enabled FROM notify_channel ORDER BY tenant_id, id;
-- SELECT id, tenant_id, template_code, template_name, channel_type, channel_id, enabled FROM notification_template WHERE del_flag=0 ORDER BY tenant_id, template_code;
-- SELECT id, tenant_id, rule_name, event_type, scene_code, enabled FROM notification_rule WHERE del_flag=0;

-- 1. 权限清理：手动发送(id=66, alert:event:manual)、渠道测试(id=145, alert:channel:test)
--    本项目权限体系为 sys_permission + sys_role_permission（无 sys_menu/sys_role_menu）；
--    先删角色-权限关联，再删权限主表；id 与 perm_key 双保险，幂等。
DELETE rp FROM sys_role_permission rp
  JOIN sys_permission p ON p.id = rp.permission_id
 WHERE p.perm_key IN ('alert:event:manual', 'alert:channel:test');
DELETE FROM sys_permission
 WHERE id IN (66, 145)
    OR perm_key IN ('alert:event:manual', 'alert:channel:test');

-- 2. 渠道实例收敛为三族（先执行第 0 节 SELECT 留痕，确认无腾讯云等在用实例）
-- 2.1 历史别名归一：wechat_mp 是 wechat 族旧实例类型（notify_channel 无唯一键，直接更新不撞键）
UPDATE notify_channel SET channel_type = 'wechat' WHERE channel_type = 'wechat_mp';
-- 2.2 删除三族之外的渠道实例（腾讯云短信/钉钉/企微/飞书/Server酱/邮件/Webhook）
DELETE FROM notify_channel WHERE channel_type NOT IN ('aliyun_sms', 'wechat', 'pushplus');

-- 3. 模板数据收敛
-- 3.1 删除非保留业务模板（兼容 tpl_ 前缀与已去前缀两种状态，保证重跑幂等）
DELETE FROM notification_template
WHERE template_code IN (
  'tpl_device_line','tpl_device_recovered','tpl_device_cpu_high','tpl_device_mem_high',
  'tpl_stock_low','tpl_manual','tpl_inspection_dispatch',
  'device_line','device_recovered','device_cpu_high','device_mem_high',
  'stock_low','manual','inspection_dispatch');

-- 3.2 保留业务编码去 tpl_ 前缀（仅三业务）
UPDATE notification_template
SET template_code = SUBSTRING(template_code, 5)
WHERE template_code IN ('tpl_device_offline','tpl_order_dispatch','tpl_login_code');

-- 3.3 归一前先去重（关键：115 模板表唯一键状态未知——v1.1.3 旧键 uk_template_code_channel(tenant_id,template_code,channel_type)
--     与 v1.4.0 新键 uk_template_scene_channel(tenant_id,template_code,channel_id) 可能并存其一；
--     必须先把同 (租户,业务) 的多行收敛为 1 行，再做 channel_type 归一，否则旧键下 UPDATE 归一必撞唯一键）
-- 3.3.1 租户行（tenant_id<>0）：每个 (tenant_id, template_code) 保留最优 1 行——
--       已绑实例且启用优先，其次族优先级 sms>wechat>pushplus，最后 id 升序；其余硬删（部署前已全库备份）
DELETE t FROM notification_template t
JOIN (
  SELECT id,
         ROW_NUMBER() OVER (
           PARTITION BY tenant_id, template_code
           ORDER BY CASE WHEN channel_id IS NOT NULL AND enabled = 1 THEN 0 ELSE 1 END,
                    CASE WHEN channel_type IN ('sms','aliyun_sms','tencent_sms') THEN 0
                         WHEN channel_type IN ('wechat','wechat_mp') THEN 1
                         WHEN channel_type = 'pushplus' THEN 2 ELSE 3 END,
                    id ASC
         ) AS rn
  FROM notification_template
  WHERE tenant_id <> 0 AND del_flag = 0
    AND template_code IN ('device_offline','order_dispatch','login_code')
) k ON k.id = t.id
WHERE k.rn > 1;

-- 3.3.2 基线行（tenant_id=0）：每个 (template_code, 归一族) 保留最优 1 行，
--       保证归一后同业务同族只剩 1 行（基线保留三族 7 行，login_code 多余族在 3.9 清理）
DELETE t FROM notification_template t
JOIN (
  SELECT id,
         ROW_NUMBER() OVER (
           PARTITION BY template_code,
             CASE WHEN channel_type IN ('sms','aliyun_sms','tencent_sms') THEN 'sms'
                  WHEN channel_type IN ('wechat','wechat_mp') THEN 'wechat'
                  WHEN channel_type = 'pushplus' THEN 'pushplus' END
           ORDER BY CASE WHEN channel_id IS NOT NULL AND enabled = 1 THEN 0 ELSE 1 END, id ASC
         ) AS rn
  FROM notification_template
  WHERE tenant_id = 0 AND del_flag = 0
    AND template_code IN ('device_offline','order_dispatch','login_code')
) k ON k.id = t.id
WHERE k.rn > 1;

-- 3.4 模板渠道族归一（spec：模板 channel_type 只存族类型 sms/wechat/pushplus；实例类型经 familyOf 归一）
UPDATE notification_template SET channel_type = 'sms'
WHERE channel_type IN ('aliyun_sms','tencent_sms');
UPDATE notification_template SET channel_type = 'wechat'
WHERE channel_type = 'wechat_mp';

-- 3.5 删除其余已下线渠道族模板（dingtalk/wechat_work/wechat_app/feishu/serverchan/email/webhook）
DELETE FROM notification_template
WHERE channel_type NOT IN ('sms','wechat','pushplus');

-- 3.6 删除绑定了已不存在渠道实例的模板（第 2 节已删除腾讯云等实例；LEFT JOIN 悬空即删，
--     避免模板行 channel_id 指向已删实例导致运行期 assertChannelUsable 失败；部署前已全库备份）
DELETE t FROM notification_template t
LEFT JOIN notify_channel c ON c.id = t.channel_id
WHERE t.channel_id IS NOT NULL AND c.id IS NULL;

-- 3.7 租户行收敛安全网（D1：同租户同业务至多 1 行；3.3.1 已收敛，此处保留为幂等重跑兜底）
--     每个 (tenant_id, template_code) 保留最优一行：已绑实例且启用优先，其次 id 最小；其余硬删
DELETE t FROM notification_template t
JOIN (
  SELECT id,
         ROW_NUMBER() OVER (
           PARTITION BY tenant_id, template_code
           ORDER BY CASE WHEN channel_id IS NOT NULL AND enabled = 1 THEN 0 ELSE 1 END,
                    id ASC
         ) AS rn
  FROM notification_template
  WHERE tenant_id <> 0 AND del_flag = 0
    AND template_code IN ('device_offline','order_dispatch','login_code')
) k ON k.id = t.id
WHERE k.rn > 1;

-- 3.8 幂等补齐 tenant_id=0 基线行：缺失的 (业务,族) 从任意同业务同族存量行复制文案
--     仅复制最小列集（与 copyTemplatesFromDefault 口径一致），不新造文案；
--     ROW_NUMBER 取每组 id 最小行，规避 MySQL 8 ONLY_FULL_GROUP_BY 下非聚合列报错
INSERT INTO notification_template
  (tenant_id, template_code, template_name, channel_type, content,
   spec_version, needs_config, enabled, del_flag, create_time, update_time)
SELECT 0, x.template_code, x.template_name, x.channel_type, x.content,
       2, 0, 1, 0, NOW(), NOW()
FROM (
  SELECT t.template_code, t.channel_type, t.template_name, t.content,
         ROW_NUMBER() OVER (PARTITION BY t.template_code, t.channel_type ORDER BY t.id ASC) AS rn
  FROM notification_template t
  WHERE t.del_flag = 0
    AND t.template_code IN ('device_offline','order_dispatch','login_code')
    AND t.channel_type IN ('sms','wechat','pushplus')
) x
WHERE x.rn = 1
  AND NOT EXISTS (
      SELECT 1 FROM notification_template b
      WHERE b.tenant_id = 0 AND b.del_flag = 0
        AND b.template_code = x.template_code AND b.channel_type = x.channel_type);

-- 3.9 基线 login_code 仅保留 sms 族（spec：登录验证码仅短信）；device_offline/order_dispatch 保留三族
DELETE FROM notification_template
WHERE tenant_id = 0 AND template_code = 'login_code' AND channel_type <> 'sms';

-- 4. 规则收敛与模板绑定（D1：规则 1:1 绑定模板）
-- 4.1 规则收敛（D2：gateway_offline 归一为 device_offline，不删规则；同租户同业务启用规则去重；其余事件类型删除）
-- 4.1.1 网关离线规则归一到设备离线（EventCenter 运行期也会做 bizTypeOf 归一，迁移先把存量规则对齐）
UPDATE notification_rule
SET event_type = 'device_offline', update_time = NOW()
WHERE del_flag = 0 AND event_type = 'gateway_offline';

-- 4.1.2 同租户 device_offline 规则去重：保留最优一条（启用优先、id 最小），其余停用而非硬删，
--       避免同租户多条启用规则导致一次事件重复派发（v1.4.3 曾在应用层停用重复规则，115 执行情况未知，迁移兜底）
UPDATE notification_rule r
JOIN (
  SELECT id,
         ROW_NUMBER() OVER (
           PARTITION BY tenant_id, event_type
           ORDER BY enabled DESC, id ASC
         ) AS rn
  FROM notification_rule
  WHERE del_flag = 0 AND event_type = 'device_offline'
) k ON k.id = r.id
SET r.enabled = 0, r.update_time = NOW()
WHERE k.rn > 1 AND r.enabled = 1;

-- 4.1.3 删除其余事件类型规则（外线异常/CPU/内存/库存/手动等；gateway_offline 已在 4.1.1 归一）
DELETE FROM notification_rule
WHERE del_flag = 0 AND (event_type <> 'device_offline' OR event_type IS NULL);

-- 4.2 幂等加回 template_id 列（v1.4.3 曾物理 DROP）
SET @ddl := (SELECT IF(COUNT(*) = 0,
  'ALTER TABLE notification_rule ADD COLUMN template_id BIGINT DEFAULT NULL COMMENT ''绑定的消息模板ID（notification_template.id，1:1）'' AFTER event_type',
  'SELECT 1')
  FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'notification_rule' AND column_name = 'template_id');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 4.3 存量规则回填 template_id：同租户 device_offline 唯一已绑实例启用模板（ORDER BY id 兜底）
UPDATE notification_rule r
JOIN (
  SELECT tenant_id, MIN(id) AS tid
  FROM notification_template
  WHERE del_flag = 0 AND enabled = 1 AND channel_id IS NOT NULL
    AND template_code = 'device_offline'
  GROUP BY tenant_id
) t ON t.tenant_id = r.tenant_id
SET r.template_id = t.tid
WHERE r.del_flag = 0 AND r.event_type = 'device_offline' AND r.template_id IS NULL;

-- 4.4 幂等删除旧列 scene_code / condition_json（channels_json 已在 v1.4.3 删除，不处理）
SET @ddl := (SELECT IF(COUNT(*) > 0,
  'ALTER TABLE notification_rule DROP COLUMN scene_code', 'SELECT 1')
  FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'notification_rule' AND column_name = 'scene_code');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @ddl := (SELECT IF(COUNT(*) > 0,
  'ALTER TABLE notification_rule DROP COLUMN condition_json', 'SELECT 1')
  FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'notification_rule' AND column_name = 'condition_json');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 5. 发送日志列改名 scene_code → biz_type（D5）
-- 5.1 幂等新增 biz_type
SET @ddl := (SELECT IF(COUNT(*) = 0,
  'ALTER TABLE notification_log ADD COLUMN biz_type VARCHAR(64) DEFAULT NULL COMMENT ''业务类型编码（device_offline/order_dispatch/login_code 等）'' AFTER event_type',
  'SELECT 1')
  FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'notification_log' AND column_name = 'biz_type');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 5.2 历史值归一：去 tpl_ 前缀（保留历史业务值如 stock_low，不删行）
--     幂等守卫：第二遍重跑时 5.3 已 DROP scene_code，直接 UPDATE 会报 Unknown column(1054)，
--     故仅当 scene_code 列仍存在时才 PREPARE 执行
SET @col_exists := (SELECT COUNT(*) FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'notification_log' AND column_name = 'scene_code');
SET @ddl := IF(@col_exists > 0,
  'UPDATE notification_log SET biz_type = CASE WHEN scene_code LIKE ''tpl\_%'' THEN SUBSTRING(scene_code, 5) ELSE scene_code END WHERE biz_type IS NULL AND scene_code IS NOT NULL',
  'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 5.3 幂等删除旧列
SET @ddl := (SELECT IF(COUNT(*) > 0,
  'ALTER TABLE notification_log DROP COLUMN scene_code', 'SELECT 1')
  FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'notification_log' AND column_name = 'scene_code');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 6. 下线 scene 字典表（备份已在部署前完成）
DROP TABLE IF EXISTS message_scene;
DROP TABLE IF EXISTS message_variable;

-- 7. 租户白名单由代码侧 MybatisPlusConfig 同步删除（无 SQL）

-- 8. 租户 1 补齐：租户 1 缺业务模板时按基线复制（D1：每业务仅 1 行，优先 sms 族；
--    复制行 channel_id 为 NULL，属待绑定草稿，由管理员在模板页绑定实例后才能被规则选用）
INSERT INTO notification_template
  (tenant_id, template_code, template_name, channel_type, content,
   spec_version, needs_config, enabled, del_flag, create_time, update_time)
SELECT 1, x.template_code, x.template_name, x.channel_type, x.content,
       2, 0, 1, 0, NOW(), NOW()
FROM (
  SELECT b.template_code, b.channel_type, b.template_name, b.content,
         ROW_NUMBER() OVER (
           PARTITION BY b.template_code
           ORDER BY CASE b.channel_type WHEN 'sms' THEN 0 WHEN 'wechat' THEN 1 ELSE 2 END, b.id ASC
         ) AS rn
  FROM notification_template b
  WHERE b.tenant_id = 0 AND b.del_flag = 0
    AND b.template_code IN ('device_offline','order_dispatch','login_code')
) x
WHERE x.rn = 1
  AND NOT EXISTS (
      SELECT 1 FROM notification_template t
      WHERE t.tenant_id = 1 AND t.del_flag = 0 AND t.template_code = x.template_code);

-- 9. 迁移后校验（人工执行并留存输出；第 3/6/7 项必须为 0/空）
-- 9.1 渠道仅 3 类
SELECT channel_type, COUNT(*) AS cnt FROM notify_channel GROUP BY channel_type;
-- 9.2 模板：每租户每业务至多 1 行（tenant_id=0 基线除外）
SELECT tenant_id, template_code, COUNT(*) AS cnt
FROM notification_template WHERE del_flag = 0 AND tenant_id <> 0
GROUP BY tenant_id, template_code HAVING cnt > 1;
-- 9.3 规则绑定率（unbound 必须为 0；非 0 时在规则页补绑后再部署）
SELECT event_type, COUNT(*) AS total,
       SUM(template_id IS NOT NULL) AS bound,
       SUM(template_id IS NULL) AS unbound
FROM notification_rule WHERE del_flag = 0 GROUP BY event_type;
-- 9.4 字典表已删（期望 0）
SELECT COUNT(*) AS dict_tables_left FROM information_schema.tables
WHERE table_schema = DATABASE() AND table_name IN ('message_scene','message_variable');
-- 9.5 列状态（old_scene_col=0、rule_template_col=1、log_biz_col=1）
SELECT
 (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='notification_rule' AND column_name='scene_code') AS old_scene_col,
 (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='notification_rule' AND column_name='template_id') AS rule_template_col,
 (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='notification_log' AND column_name='biz_type') AS log_biz_col;
-- 9.6 启用规则绑定模板有效性（期望 0 行：模板不存在/跨租户/未绑实例/停用/非离线业务）
SELECT r.id, r.tenant_id, r.template_id
FROM notification_rule r
LEFT JOIN notification_template t ON t.id = r.template_id
WHERE r.del_flag = 0 AND r.enabled = 1 AND r.template_id IS NOT NULL
  AND (t.id IS NULL OR t.tenant_id <> r.tenant_id OR t.channel_id IS NULL
       OR t.enabled <> 1 OR t.del_flag <> 0 OR t.template_code <> 'device_offline');
-- 9.7 模板渠道族仅三族（期望 0 行：残留 aliyun_sms/tencent_sms/dingtalk 等实例类型或已删族）
SELECT id, tenant_id, template_code, channel_type
FROM notification_template
WHERE del_flag = 0 AND channel_type NOT IN ('sms','wechat','pushplus');
-- 9.8 基线行数（期望 7：device_offline/order_dispatch 各 sms/wechat/pushplus 3 行 + login_code sms 1 行）
SELECT template_code, channel_type, COUNT(*) AS cnt
FROM notification_template
WHERE tenant_id = 0 AND del_flag = 0
GROUP BY template_code, channel_type ORDER BY template_code, channel_type;
