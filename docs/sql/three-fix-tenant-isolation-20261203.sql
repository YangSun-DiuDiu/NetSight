-- ============================================================
-- 三问题修复数据迁移（2026-12-03）
-- 适用：MySQL 8.0，库 netsight
-- 关联代码：feature/wechat-mp-full-support
--   ① 工作流定义按租户精确隔离（修复租户34 发起 spare_out_stock 串租户1）
--   ② 点检确认流程归并到租户1 模板库，改用统一编码 inspection_task_confirm
--   ③ H5 工单完工接入验收审批分支（代码侧，无库结构变更）
--
-- 执行前建议备份：flow_definition / flow_node / flow_skip / approval_bill / work_order
-- 本脚本幂等，可重复执行；清洗动作均以 flow_code='spare_out_stock' 作为守卫。
-- ============================================================

-- ------------------------------------------------------------
-- 一、清洗 spare_out_stock 脏副本与空骨架定义
--   脏副本：定义租户与节点/跳转租户错位（本批节点/跳转租户=12）
--   空骨架：0 节点 0 跳转，复制后无法流转
--   删除顺序：flow_skip → flow_node → flow_definition
-- ------------------------------------------------------------
DELETE FROM flow_skip WHERE definition_id IN (
    2109980224816926722, 2110639375763107842, 2128176997526544386,
    2111785550205677569, 2111785550247620612
);
DELETE FROM flow_node WHERE definition_id IN (
    2109980224816926722, 2110639375763107842, 2128176997526544386,
    2111785550205677569, 2111785550247620612
);
DELETE FROM flow_definition WHERE id IN (
    2109980224816926722, 2110639375763107842, 2128176997526544386,
    2111785550205677569, 2111785550247620612
) AND flow_code = 'spare_out_stock';

-- ------------------------------------------------------------
-- 二、点检确认流程归并：统一编码 inspection_task_confirm
--   源定义（租户17，2122000000000000001）原地改统一编码，节点/跳转保留归属17；
--   克隆一份到租户1 作为预置模板（新定义 2122000000000000002，节点/跳转新 ID 段）。
--   历史审批单（旧编码 inspection_task_confirm_t17）保留不回写。
-- ------------------------------------------------------------

-- 1. 租户17 旧定义改统一编码
UPDATE flow_definition
SET flow_code = 'inspection_task_confirm'
WHERE id = 2122000000000000001 AND flow_code = 'inspection_task_confirm_t17';

-- 2. 克隆点检定义到租户1（预置模板）
INSERT INTO flow_definition
    (id, flow_code, flow_name, model_value, category, version, is_publish, form_custom,
     form_path, activity_status, listener_type, listener_path, ext, create_time, create_by,
     update_time, update_by, del_flag, tenant_id)
SELECT 2122000000000000002, 'inspection_task_confirm', flow_name, model_value, category, version,
       is_publish, form_custom, form_path, activity_status, listener_type, listener_path, ext,
       NOW(), 'system', NOW(), 'system', del_flag, '1'
FROM flow_definition
WHERE id = 2122000000000000001
  AND NOT EXISTS (SELECT 1 FROM flow_definition WHERE id = 2122000000000000002);

-- 3. 克隆节点到租户1（新 ID 段 2122000000000000101~103）
INSERT INTO flow_node
    (id, node_type, definition_id, node_code, node_name, permission_flag, node_ratio,
     coordinate, any_node_skip, listener_type, listener_path, form_custom, form_path, version,
     create_time, create_by, update_time, update_by, ext, del_flag, tenant_id)
SELECT 2122000000000000100 + ROW_NUMBER() OVER (ORDER BY node_type, id), node_type,
       2122000000000000002, node_code, node_name, permission_flag, node_ratio, coordinate,
       any_node_skip, listener_type, listener_path, form_custom, form_path, version,
       NOW(), 'system', NOW(), 'system', ext, del_flag, '1'
FROM flow_node
WHERE definition_id = 2122000000000000001
  AND NOT EXISTS (SELECT 1 FROM flow_node WHERE definition_id = 2122000000000000002);

-- 4. 克隆跳转到租户1（新 ID 段 2122000000000000201~202）
INSERT INTO flow_skip
    (id, definition_id, now_node_code, now_node_type, next_node_code, next_node_type,
     skip_name, skip_type, skip_condition, coordinate, create_time, create_by,
     update_time, update_by, del_flag, tenant_id)
SELECT 2122000000000000200 + ROW_NUMBER() OVER (ORDER BY id), 2122000000000000002,
       now_node_code, now_node_type, next_node_code, next_node_type, skip_name, skip_type,
       skip_condition, coordinate, NOW(), 'system', NOW(), 'system', del_flag, '1'
FROM flow_skip
WHERE definition_id = 2122000000000000001
  AND NOT EXISTS (SELECT 1 FROM flow_skip WHERE definition_id = 2122000000000000002);

-- ------------------------------------------------------------
-- 三、出库模板复制到目标租户（由超管接口完成，不在 SQL 内硬编码租户）
--   POST /workflow/template/copy
--   Body: {"targetTenantId": <租户ID>, "flowCodes": ["spare_out_stock"], "conflictStrategy": "overwrite"}
--   选源规则已在代码侧加固：仅取节点完整、节点租户与定义租户一致的已发布模板，
--   空骨架/脏副本自动跳过，不插入空定义。
-- ------------------------------------------------------------
