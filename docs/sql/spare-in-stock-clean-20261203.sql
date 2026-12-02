-- ============================================================
-- 备件入库空骨架模板清洗（2026-12-03）
-- 适用：MySQL 8.0，库 netsight
-- 关联代码：feature/wechat-mp-full-support
--   入库审批 spare_in_stock 复用工作流租户隔离加固（随 three-fix 已生效，无代码变更）；
--   本脚本仅清理库内残留的 0 节点 0 跳转空骨架定义，与出库清洗同类。
--
-- 执行前建议备份：flow_definition / flow_node / flow_skip / approval_bill / spare_out_request
-- 本脚本幂等；删除动作均以 flow_code='spare_in_stock' 作为守卫。
-- 已核验：下列定义无 flow_instance / flow_task 引用，删除不影响在用审批单。
-- ============================================================

-- ------------------------------------------------------------
-- 清洗 spare_in_stock 空骨架定义（0 节点 0 跳转，复制后无法流转）
-- 删除顺序：flow_skip → flow_node → flow_definition
-- ------------------------------------------------------------
DELETE FROM flow_skip WHERE definition_id IN (
    2110639375813439492,  -- 租户1 空骨架 0/0
    2111785550276980737   -- 租户7 空骨架 0/0
);
DELETE FROM flow_node WHERE definition_id IN (
    2110639375813439492,
    2111785550276980737
);
DELETE FROM flow_definition WHERE id IN (
    2110639375813439492,
    2111785550276980737
) AND flow_code = 'spare_in_stock';

-- ------------------------------------------------------------
-- 复核：入库模板不应再出现 0/0 空骨架；节点租户应与定义租户一致
-- ------------------------------------------------------------
-- SELECT d.id, d.tenant_id,
--        (SELECT COUNT(*) FROM flow_node n WHERE n.definition_id=d.id)  AS node_cnt,
--        (SELECT COUNT(*) FROM flow_skip s WHERE s.definition_id=d.id) AS skip_cnt,
--        (SELECT COUNT(*) FROM flow_node n WHERE n.definition_id=d.id AND n.tenant_id <> d.tenant_id) AS mismatch_node
-- FROM flow_definition d
-- WHERE d.flow_code = 'spare_in_stock'
-- ORDER BY d.tenant_id, d.id;
