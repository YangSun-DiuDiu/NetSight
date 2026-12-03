-- =====================================================================
-- 租户34 监控系统巡检计划：每周 + 每月（115 测试库 netsight）
-- 背景：租户34 现有 11 台海康摄像头（device_type=camera），无 NVR / 交换机 / 门禁。
-- 口径（已与用户确认）：
--   1. 停用旧遗留：计划 id=7「设备每周巡检」、点检项 id=10「设备状态巡检」（内容为空），由新体系替代；
--   2. 周期：周检每周三（cycle_day=3），月检每月 1 日（cycle_day=1）；
--   3. 执行人：陈国锋（sys_user id=91，租户34）；
--   4. 目标按设备类型 device_type=["camera"] 自动覆盖本租户全部摄像头（含后续新增）；
--   5. 周检项（11-14）：在线状态 / 画面质量 / 运行指示灯 / 镜头朝向覆盖；
--      月检项（15-20）：电源线缆 / 设备温度 / 镜头清洁 / 安装固定 / 周边环境 / 录像回看核查。
-- 说明：脚本可重复执行（先清理本次显式 ID 的记录再插入）。
-- =====================================================================

-- 1. 停用旧遗留计划与点检项（仅置停用，不物理删除，保留历史记录）
UPDATE inspection_item SET status = 0, update_time = NOW()
 WHERE tenant_id = 34 AND id = 10 AND del_flag = 0;
UPDATE inspection_plan SET status = 0, update_time = NOW()
 WHERE tenant_id = 34 AND id = 7 AND del_flag = 0;

-- 2. 幂等清理本次新增记录（显式 ID，避免与自增冲突）
DELETE FROM inspection_plan WHERE tenant_id = 34 AND id IN (8, 9);
DELETE FROM inspection_item WHERE tenant_id = 34 AND id BETWEEN 11 AND 20;

-- 3. 监控系统点检项（result_type=check 勾选；周检 sort 1-4，月检 sort 1-6）
INSERT INTO inspection_item
    (id, tenant_id, item_name, check_content, check_standard, result_type, status, sort, del_flag)
VALUES
    -- 周检项
    (11, 34, '摄像头在线状态', '检查设备是否在线、网络链路是否正常', '设备在线、链路正常，无离线掉线', 'check', 1, 1, 0),
    (12, 34, '监控画面质量',   '查看实时画面是否清晰，有无黑屏、花屏、遮挡', '画面清晰完整，无黑屏花屏与明显遮挡', 'check', 1, 2, 0),
    (13, 34, '运行指示灯',     '检查设备面板运行指示灯是否正常',       '指示灯正常亮起/闪烁，无报警红灯',   'check', 1, 3, 0),
    (14, 34, '镜头朝向覆盖',   '检查镜头角度与监控覆盖范围是否正常',   '朝向与覆盖范围正常，无偏移错位',     'check', 1, 4, 0),
    -- 月检项
    (15, 34, '电源与线缆',     '检查电源线、网线连接是否牢固、有无破损', '线缆连接牢固，无松动、无老化破损',   'check', 1, 1, 0),
    (16, 34, '设备温度',       '检查设备表面温度是否过热',             '表面温度正常，无烫手过热现象',       'check', 1, 2, 0),
    (17, 34, '镜头清洁度',     '检查镜头是否洁净，有无积尘、污渍、水雾', '镜头洁净，画面无污渍水雾干扰',       'check', 1, 3, 0),
    (18, 34, '安装固定',       '检查支架、底座固定是否牢固，有无松动锈蚀', '支架底座牢固，无松动、无明显锈蚀',   'check', 1, 4, 0),
    (19, 34, '周边环境',       '检查设备周边有无遮挡、杂物，通风是否良好', '无遮挡杂物，通风良好',             'check', 1, 5, 0),
    (20, 34, '录像回看核查',   '抽查近期录像是否可正常回放、时段是否完整', '录像可正常回放，时段完整无缺录',     'check', 1, 6, 0);

-- 4. 巡检计划：周检（周三）+ 月检（每月1日）
INSERT INTO inspection_plan
    (id, tenant_id, plan_name, cycle_type, cycle_day, target_type, target_ids, item_ids,
     assignee_id, assignee_name, start_date, end_date, status, remark, del_flag)
VALUES
    (8, 34, '监控设备每周巡检', 'weekly',   '3', 'device_type', '["camera"]', '["11","12","13","14"]',
     91, '陈国锋', NULL, NULL, 1, '监控系统摄像头每周例行巡检：在线状态、画面质量、运行指示灯、镜头朝向覆盖', 0),
    (9, 34, '监控设备每月巡检', 'monthly',  '1', 'device_type', '["camera"]', '["15","16","17","18","19","20"]',
     91, '陈国锋', NULL, NULL, 1, '监控系统摄像头每月深度巡检：电源线缆、温度、镜头清洁、安装固定、周边环境、录像回看核查', 0);

-- 5. 校验
SELECT id, item_name, result_type, status, sort FROM inspection_item WHERE tenant_id = 34 AND del_flag = 0 ORDER BY sort, id;
SELECT id, plan_name, cycle_type, cycle_day, target_type, target_ids, item_ids, assignee_name, status, remark
  FROM inspection_plan WHERE tenant_id = 34 AND del_flag = 0 ORDER BY id;
