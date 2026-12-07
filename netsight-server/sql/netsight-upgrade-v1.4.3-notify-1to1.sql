-- ============================================================================
-- NetSight 通知链路 1:1:1 收口升级脚本 v1.4.3
-- 方案依据：docs/通知链路1对1收口改造方案-20261206.md（§四表结构 / §七迁移收口 / §九测试回归 / §十已拍板结论）
-- 收口口径：一场景 · 一渠道 · 一模板 · 一规则；规则只绑 scene_code，不再挂模板行指针与渠道列表。
--
-- 执行顺序（严格遵守，任一步未复核通过即停止，不要强行 DROP 旧列）：
--   1) 先执行本段脚本第 1~4 段：加列 → 事件类型映射回填 → 模板兜底回填 → 导出复核清单；
--   2) 人工复核：无 scene_code 的规则数、同租户同事件类型多条启用规则、模板组收口清单；
--   3) 复核通过后再部署新后端 jar；再执行第 5 段模板组/重复规则收口；
--   4) 确认无未回填规则、无待人工处理组后，最后执行第 6 段 DROP 旧列；
--   5) 第 7 段复验查询供人工确认。
--
-- 约束：
--   * 本脚本不含任何凭据；幂等可重复执行（加列/回填/收口均可重跑）；
--   * 模板表既有唯一键 uk_template_scene_channel(tenant_id,template_code,channel_id) 保留不动，
--     收口后应用层唯一性为 (tenant_id,template_code)，不在 DB 加硬唯一索引（方案 §3.1/§4.2）；
--   * 基线模板 tenant_id=0 不参与模板组收口，仅作文案/布局兜底；
--   * 主行渠道实例必须存在、启用、归属同租户；不满足的组标记待人工处理，不自动绑定、不自动停用其余行。
-- 执行：mysql --default-character-set=utf8mb4 netsight < netsight-upgrade-v1.4.3-notify-1to1.sql
-- ============================================================================

-- ----------------------------------------------------------------------------
-- 1. 规则表新增场景编码列 scene_code（information_schema 判断，幂等）
-- ----------------------------------------------------------------------------
SET @col := (SELECT COUNT(*) FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE()
               AND TABLE_NAME = 'notification_rule' AND COLUMN_NAME = 'scene_code');
SET @ddl := IF(@col = 0,
    'ALTER TABLE `notification_rule` ADD COLUMN `scene_code` VARCHAR(64) DEFAULT NULL COMMENT ''绑定的消息场景编码（message_scene.scene_code）'' AFTER `receiver_strategy_json`',
    'SELECT 1');
PREPARE stmt FROM @ddl;
EXECUTE stmt;
DEALLOCATE PREPARE stmt;

-- ----------------------------------------------------------------------------
-- 2. 事件类型 → 场景编码映射回填（8 类标准事件，与 EventCenterService.EVENT_SCENE_MAP 一致）
--    仅回填尚未有 scene_code 的规则；已显式绑定场景的规则不覆盖。
-- ----------------------------------------------------------------------------
UPDATE `notification_rule` SET `scene_code` = 'tpl_device_offline'
WHERE `del_flag` = 0 AND `event_type` = 'device_offline'
  AND (`scene_code` IS NULL OR `scene_code` = '');

UPDATE `notification_rule` SET `scene_code` = 'tpl_device_line'
WHERE `del_flag` = 0 AND `event_type` = 'device_line_abnormal'
  AND (`scene_code` IS NULL OR `scene_code` = '');

UPDATE `notification_rule` SET `scene_code` = 'tpl_device_recovered'
WHERE `del_flag` = 0 AND `event_type` = 'device_recovered'
  AND (`scene_code` IS NULL OR `scene_code` = '');

UPDATE `notification_rule` SET `scene_code` = 'tpl_device_cpu_high'
WHERE `del_flag` = 0 AND `event_type` = 'device_cpu_high'
  AND (`scene_code` IS NULL OR `scene_code` = '');

UPDATE `notification_rule` SET `scene_code` = 'tpl_device_mem_high'
WHERE `del_flag` = 0 AND `event_type` = 'device_mem_high'
  AND (`scene_code` IS NULL OR `scene_code` = '');

UPDATE `notification_rule` SET `scene_code` = 'tpl_order_dispatch'
WHERE `del_flag` = 0 AND `event_type` = 'order_dispatch'
  AND (`scene_code` IS NULL OR `scene_code` = '');

UPDATE `notification_rule` SET `scene_code` = 'tpl_stock_low'
WHERE `del_flag` = 0 AND `event_type` = 'stock_low'
  AND (`scene_code` IS NULL OR `scene_code` = '');

UPDATE `notification_rule` SET `scene_code` = 'tpl_manual'
WHERE `del_flag` = 0 AND `event_type` = 'manual_notify'
  AND (`scene_code` IS NULL OR `scene_code` = '');

-- ----------------------------------------------------------------------------
-- 3. 兜底回填：事件类型映射缺失、但 template_id 非空的规则，
--    按模板行 id 关联 notification_template 取 template_code 回填 scene_code。
--    仍缺失的规则不自动删除，列入第 4 段复核清单交人工处理。
-- ----------------------------------------------------------------------------
UPDATE `notification_rule` r
JOIN `notification_template` t ON r.`template_id` = t.`id`
SET r.`scene_code` = t.`template_code`
WHERE r.`del_flag` = 0
  AND (r.`scene_code` IS NULL OR r.`scene_code` = '')
  AND r.`template_id` IS NOT NULL;

-- ----------------------------------------------------------------------------
-- 4. 复核查询（dry-run 人工复核，默认注释态；执行前逐段取消注释导出清单）
-- ----------------------------------------------------------------------------

-- 4.1 仍无 scene_code 的规则（必须为 0 才允许进入第 5、6 段）
-- SELECT r.id, r.tenant_id, r.rule_name, r.event_type, r.template_id, r.channels_json
-- FROM `notification_rule` r
-- WHERE r.`del_flag` = 0 AND (r.`scene_code` IS NULL OR r.`scene_code` = '')
-- ORDER BY r.tenant_id, r.event_type;

-- 4.2 同租户同事件类型多条启用规则（收口口径：保留最新一条，其余停用，清单交人工复核）
-- SELECT tenant_id, event_type, COUNT(*) AS enabled_cnt,
--        GROUP_CONCAT(id ORDER BY id DESC) AS rule_ids
-- FROM `notification_rule`
-- WHERE `del_flag` = 0 AND `enabled` = 1
-- GROUP BY tenant_id, event_type HAVING enabled_cnt > 1
-- ORDER BY tenant_id, event_type;

-- 4.3 模板组清单：同 (tenant_id, template_code) 多行，标注渠道类型/实例 ID/启用状态/是否基线行
-- SELECT t.tenant_id, t.template_code, t.id, t.channel_type, t.channel_id,
--        t.enabled, t.del_flag,
--        CASE WHEN t.tenant_id = 0 THEN 'baseline' ELSE 'tenant' END AS row_kind,
--        c.channel_type AS inst_type, c.enabled AS inst_enabled, c.tenant_id AS inst_tenant
-- FROM `notification_template` t
-- LEFT JOIN `notify_channel` c ON t.channel_id = c.id
-- WHERE t.`del_flag` = 0
-- ORDER BY t.tenant_id, t.template_code, t.channel_type;

-- 4.4 待人工处理组：候选主行绑定的渠道实例不存在/停用/跨租户（不自动绑定、不自动停用其余行）
-- SELECT t.tenant_id, t.template_code, t.id, t.channel_type, t.channel_id,
--        c.id AS inst_id, c.enabled AS inst_enabled, c.tenant_id AS inst_tenant
-- FROM `notification_template` t
-- LEFT JOIN `notify_channel` c ON t.channel_id = c.id
-- WHERE t.`del_flag` = 0 AND t.tenant_id <> 0 AND t.channel_id IS NOT NULL
--   AND (c.id IS NULL OR c.enabled = 0 OR c.tenant_id <> t.tenant_id)
-- ORDER BY t.tenant_id, t.template_code;

-- ----------------------------------------------------------------------------
-- 5. 模板组收口 + 重复启用规则收口
--    模板组主行优先级（方案 §7.2，已拍板）：
--      enabled=1 → channel_id 非空 → 渠道实例有效（存在/启用/同租户）→
--      渠道族优先级 sms > wechat > pushplus → 最早创建行；其余行停用。
--    基线 tenant_id=0 不参与；渠道实例无效的组整组保留，交人工处理。
-- ----------------------------------------------------------------------------

-- 5.1 模板组候选排名（临时表，会话结束自动释放）
DROP TEMPORARY TABLE IF EXISTS tmp_tpl_rank;
CREATE TEMPORARY TABLE tmp_tpl_rank AS
SELECT t.`id`, t.`tenant_id`, t.`template_code`, t.`channel_type`, t.`channel_id`,
       t.`enabled`, t.`create_time`,
       CASE
         WHEN t.`channel_type` IN ('sms', 'aliyun_sms', 'tencent_sms') THEN 1
         WHEN t.`channel_type` IN ('wechat', 'wechat_mp')      THEN 2
         WHEN t.`channel_type` = 'pushplus'                       THEN 3
         ELSE 4
       END AS fam_rank,
       CASE WHEN c.`id` IS NOT NULL AND c.`enabled` = 1
                 AND c.`tenant_id` = t.`tenant_id` THEN 1 ELSE 0 END AS channel_valid
FROM `notification_template` t
LEFT JOIN `notify_channel` c ON t.channel_id = c.id
WHERE t.`del_flag` = 0 AND t.`tenant_id` <> 0;

DROP TEMPORARY TABLE IF EXISTS tmp_tpl_rank2;
CREATE TEMPORARY TABLE tmp_tpl_rank2 AS
SELECT r.*,
       ROW_NUMBER() OVER (
           PARTITION BY r.`tenant_id`, r.`template_code`
           ORDER BY r.`enabled` DESC,
                    (r.`channel_id` IS NULL),
                    r.`channel_valid` DESC,
                    r.`fam_rank` ASC,
                    r.`create_time` ASC,
                    r.`id` ASC
       ) AS rn
FROM tmp_tpl_rank r;

-- 5.2 仅对“存在有效主行”的组停用非主行；主行渠道无效的组不参与自动收口（见 4.4 清单）
UPDATE `notification_template` t
JOIN tmp_tpl_rank2 r ON t.`id` = r.`id`
JOIN tmp_tpl_rank2 p ON p.`tenant_id` = r.`tenant_id`
                    AND p.`template_code` = r.`template_code`
                    AND p.`rn` = 1 AND p.`channel_valid` = 1
SET t.`enabled` = 0, t.`update_time` = NOW()
WHERE r.`rn` <> 1;

-- 5.3 重复启用规则收口：同租户同事件类型保留最新一条（id 最大），其余停用；清单见 4.2
DROP TEMPORARY TABLE IF EXISTS tmp_rule_dup;
CREATE TEMPORARY TABLE tmp_rule_dup AS
SELECT `id`, `tenant_id`, `event_type`,
       ROW_NUMBER() OVER (PARTITION BY `tenant_id`, `event_type`
                          ORDER BY `id` DESC) AS rn
FROM `notification_rule`
WHERE `del_flag` = 0 AND `enabled` = 1;

UPDATE `notification_rule` r
JOIN tmp_rule_dup d ON r.`id` = d.`id`
SET r.`enabled` = 0, r.`update_time` = NOW()
WHERE d.`rn` > 1;

-- ----------------------------------------------------------------------------
-- 6. 【醒目】旧列物理删除段 —— 必须在以下条件全部满足后再执行：
--      * 第 4.1 段复核结果为 0 条未回填规则；
--      * 第 4.2/4.3/4.4 清单已逐条人工确认，待人工处理组已单独处置；
--      * 新后端 jar 已启动且按 scene_code 正常写入，不再读写 template_id / channels_json。
--    任一条不满足：不要执行本段，旧列保留作回滚兜底。
--    回滚方式：用迁移前 mysqldump 备份恢复 notification_rule 表。
-- ----------------------------------------------------------------------------
ALTER TABLE `notification_rule`
  DROP COLUMN `template_id`,
  DROP COLUMN `channels_json`;

-- ----------------------------------------------------------------------------
-- 7. 复验查询（执行后人工确认，默认注释态）
-- ----------------------------------------------------------------------------

-- 7.1 规则场景绑定覆盖率（未绑定应为 0）
-- SELECT COUNT(*) AS unbound_rules
-- FROM `notification_rule`
-- WHERE `del_flag` = 0 AND (`scene_code` IS NULL OR `scene_code` = '');

-- 7.2 同租户同场景启用模板行应收敛为至多 1 行（基线 tenant_id=0 除外）
-- SELECT tenant_id, template_code, COUNT(*) AS enabled_rows
-- FROM `notification_template`
-- WHERE `del_flag` = 0 AND `enabled` = 1 AND `tenant_id` <> 0
-- GROUP BY tenant_id, template_code HAVING enabled_rows > 1
-- ORDER BY tenant_id, template_code;

-- 7.3 旧列残留确认（DROP 后应为报错 Unknown column）
-- SHOW COLUMNS FROM `notification_rule` LIKE 'template_id';
-- SHOW COLUMNS FROM `notification_rule` LIKE 'channels_json';
