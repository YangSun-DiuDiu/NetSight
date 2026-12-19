package com.netsight.modules.inspection.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.netsight.common.core.PageResult;
import com.netsight.common.core.ResultCode;
import com.netsight.common.exception.ServiceException;
import com.netsight.framework.security.SecurityUtils;
import com.netsight.modules.inspection.entity.InspectionItem;
import com.netsight.modules.inspection.entity.InspectionPlan;
import com.netsight.modules.inspection.entity.InspectionRecord;
import com.netsight.modules.inspection.entity.InspectionTask;
import com.netsight.modules.inspection.entity.InspectionTaskDevice;
import com.netsight.modules.inspection.mapper.InspectionItemMapper;
import com.netsight.modules.inspection.mapper.InspectionPlanMapper;
import com.netsight.modules.inspection.mapper.InspectionRecordMapper;
import com.netsight.modules.inspection.mapper.InspectionTaskDeviceMapper;
import com.netsight.modules.inspection.mapper.InspectionTaskMapper;
import com.netsight.modules.system.entity.Device;
import com.netsight.modules.system.entity.SysUser;
import com.netsight.modules.system.mapper.DeviceMapper;
import com.netsight.modules.system.mapper.SysUserMapper;
import com.netsight.modules.workflow.entity.ApprovalBill;
import com.netsight.modules.workflow.service.WorkflowService;
import com.netsight.modules.workorder.entity.WorkOrder;
import com.netsight.modules.workorder.mapper.WorkOrderMapper;
import com.netsight.modules.workorder.service.WorkOrderService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;
import tools.jackson.databind.ObjectMapper;

/**
 * 点检巡检服务
 * 点检项库 + 点检计划（周期自动生成任务）+ 点检任务执行 + 点检记录
 * 异常项可联动报修工单（复用 WorkOrderService.addOrder）
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class InspectionService {

    private final InspectionItemMapper itemMapper;
    private final InspectionPlanMapper planMapper;
    private final InspectionTaskMapper taskMapper;
    private final InspectionRecordMapper recordMapper;
    private final DeviceMapper deviceMapper;
    private final SysUserMapper userMapper;
    private final WorkOrderService workOrderService;
    private final WorkOrderMapper workOrderMapper;
    private final WorkflowService workflowService;
    private final InspectionTaskDeviceMapper taskDeviceMapper;
    private final InspectionNotifier inspectionNotifier;

    /** 点检任务确认审批业务类型 */
    public static final String BIZ_INSPECTION_CONFIRM = "inspection_task_confirm";
    /** 点检任务确认流程编码（统一编码，与备件/工单同一套“租户1 预置模板 → 复制到其它租户”机制） */
    public static final String FLOW_INSPECTION_CONFIRM = "inspection_task_confirm";

    /** 照片等 JSON 序列化（Jackson 3.x，不用 fastjson） */
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    // ==================== 点检项库 ====================

    public PageResult<InspectionItem> pageItem(long pageNum, long pageSize, String itemName) {
        Page<InspectionItem> page = new Page<>(pageNum, pageSize);
        LambdaQueryWrapper<InspectionItem> wrapper = new LambdaQueryWrapper<InspectionItem>()
                .like(StringUtils.hasText(itemName), InspectionItem::getItemName, itemName);
        if (!SecurityUtils.isSuperAdmin()) {
            wrapper.eq(InspectionItem::getTenantId, SecurityUtils.getTenantId());
        }
        wrapper.orderByAsc(InspectionItem::getSort).orderByDesc(InspectionItem::getId);
        Page<InspectionItem> result = itemMapper.selectPage(page, wrapper);
        return PageResult.of(result.getTotal(), result.getRecords());
    }

    /** 启用的点检项列表（执行任务时选择点检项） */
    public List<InspectionItem> listEnabledItems() {
        LambdaQueryWrapper<InspectionItem> wrapper = new LambdaQueryWrapper<InspectionItem>()
                .eq(InspectionItem::getStatus, 1);
        if (!SecurityUtils.isSuperAdmin()) {
            wrapper.eq(InspectionItem::getTenantId, SecurityUtils.getTenantId());
        }
        wrapper.orderByAsc(InspectionItem::getSort).orderByAsc(InspectionItem::getId);
        return itemMapper.selectList(wrapper);
    }

    public void addItem(InspectionItem item) {
        if (!StringUtils.hasText(item.getItemName())) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "点检项名称不能为空");
        }
        if (item.getTenantId() == null) {
            item.setTenantId(SecurityUtils.getTenantId());
        }
        if (item.getStatus() == null) {
            item.setStatus(1);
        }
        if (item.getSort() == null) {
            item.setSort(0);
        }
        if (!StringUtils.hasText(item.getResultType())) {
            item.setResultType("check");
        }
        itemMapper.insert(item);
    }

    public void updateItem(InspectionItem item) {
        InspectionItem exist = itemMapper.selectById(item.getId());
        if (exist == null) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "点检项不存在");
        }
        checkTenantPermission(exist.getTenantId());
        item.setTenantId(exist.getTenantId());
        itemMapper.updateById(item);
    }

    public void deleteItem(Long id) {
        InspectionItem exist = itemMapper.selectById(id);
        if (exist == null) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "点检项不存在");
        }
        checkTenantPermission(exist.getTenantId());
        itemMapper.deleteById(id);
    }

    // ==================== 点检计划 ====================

    public PageResult<InspectionPlan> pagePlan(long pageNum, long pageSize, String planName, Integer status) {
        Page<InspectionPlan> page = new Page<>(pageNum, pageSize);
        LambdaQueryWrapper<InspectionPlan> wrapper = new LambdaQueryWrapper<InspectionPlan>()
                .like(StringUtils.hasText(planName), InspectionPlan::getPlanName, planName)
                .eq(status != null, InspectionPlan::getStatus, status);
        if (!SecurityUtils.isSuperAdmin()) {
            wrapper.eq(InspectionPlan::getTenantId, SecurityUtils.getTenantId());
        }
        wrapper.orderByDesc(InspectionPlan::getId);
        Page<InspectionPlan> result = planMapper.selectPage(page, wrapper);
        // 解析目标列为展示名（设备名 / 设备类型中文名）
        fillPlanTargetNames(result.getRecords());
        return PageResult.of(result.getTotal(), result.getRecords());
    }

    public void addPlan(InspectionPlan plan) {
        if (!StringUtils.hasText(plan.getPlanName())) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "计划名称不能为空");
        }
        if (!StringUtils.hasText(plan.getCycleType())) {
            plan.setCycleType("daily");
        }
        if (!StringUtils.hasText(plan.getTargetType())) {
            plan.setTargetType("device");
        }
        if (plan.getStatus() == null) {
            plan.setStatus(1);
        }
        if (plan.getTenantId() == null) {
            plan.setTenantId(SecurityUtils.getTenantId());
        }
        // 执行人校验：存在且同租户；姓名以系统用户为准（防手填错名/跨租户）
        checkAssignee(plan);
        planMapper.insert(plan);
    }

    public void updatePlan(InspectionPlan plan) {
        InspectionPlan exist = planMapper.selectById(plan.getId());
        if (exist == null) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "点检计划不存在");
        }
        checkTenantPermission(exist.getTenantId());
        plan.setTenantId(exist.getTenantId());
        checkAssignee(plan);
        planMapper.updateById(plan);
    }

    public void deletePlan(Long id) {
        InspectionPlan exist = planMapper.selectById(id);
        if (exist == null) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "点检计划不存在");
        }
        checkTenantPermission(exist.getTenantId());
        planMapper.deleteById(id);
    }

    /** 手动按计划生成指定日期任务（默认今天；去重靠唯一键）——供 Controller 调用，带登录态租户校验 */
    @Transactional(rollbackFor = Exception.class)
    public int generateTasks(Long planId, LocalDate date) {
        InspectionPlan plan = planMapper.selectById(planId);
        if (plan == null) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "点检计划不存在");
        }
        checkTenantPermission(plan.getTenantId());
        return doGenerateTasks(plan, date != null ? date : LocalDate.now());
    }

    /**
     * 实际生成逻辑：不依赖登录态（@Scheduled 定时线程无租户上下文），
     * 目标设备恒按 plan.tenantId 过滤，保证任务与目标设备同租户。
     * 超管手动调用 generateTasks(planId) 时同样按所选计划的租户过滤设备，避免跨租户生成任务。
     */
    @Transactional(rollbackFor = Exception.class)
    public int doGenerateTasks(InspectionPlan plan, LocalDate targetDate) {
        if (plan.getStatus() == null || plan.getStatus() != 1) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "计划已停用，无法生成任务");
        }
        List<Map<String, Object>> targets = resolveTargets(plan);
        if (targets.isEmpty()) {
            return 0;
        }
        // 唯一键 uk_plan_date：同租户+同计划+同日期只一条主任务；冲突即当日已生成，忽略
        InspectionTask task = new InspectionTask();
        task.setTenantId(plan.getTenantId());
        task.setTaskNo(genTaskNo());
        task.setPlanId(plan.getId());
        task.setPlanName(plan.getPlanName());
        task.setItemIds(plan.getItemIds());
        // 合并后主任务不挂单台设备；targetName 存计划名称快照兼容旧列表展示
        task.setTargetId(null);
        task.setTargetName(plan.getPlanName());
        task.setTargetType(plan.getTargetType());
        task.setTargetLocation(null);
        task.setAssigneeId(plan.getAssigneeId());
        task.setAssigneeName(plan.getAssigneeName());
        task.setPlanDate(targetDate);
        task.setStatus(0);
        task.setAbnormalCount(0);
        task.setDeviceCount(targets.size());
        task.setAttemptNo(1);
        try {
            taskMapper.insert(task);
        } catch (Exception e) {
            log.debug("generateTasks duplicate ignored, planId={}, date={}", plan.getId(), targetDate);
            return 0;
        }
        List<InspectionTaskDevice> devices = buildTaskDevices(task, targets);
        for (InspectionTaskDevice d : devices) {
            taskDeviceMapper.insert(d);
        }
        // 事务提交后再发短信：平台调用失败不影响任务生成，也不占用数据库事务时间
        notifyAfterCommit(task, targets.size());
        return 1;
    }

    /** 提交后异步通知负责人（负责人为空由 InspectionNotifier 自行跳过）。 */
    private void notifyAfterCommit(InspectionTask task, int deviceCount) {
        Runnable notify = () -> {
            try {
                inspectionNotifier.notifyAssignee(task, deviceCount);
            } catch (Exception e) {
                log.warn("点检任务[{}]通知提交失败: {}", task.getTaskNo(), e.getMessage());
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    notify.run();
                }
            });
        } else {
            notify.run();
        }
    }

    /** 按目标设备清单组装任务-设备关联行（含设备快照） */
    private List<InspectionTaskDevice> buildTaskDevices(InspectionTask task, List<Map<String, Object>> targets) {
        List<InspectionTaskDevice> list = new ArrayList<>();
        for (Map<String, Object> t : targets) {
            InspectionTaskDevice d = new InspectionTaskDevice();
            d.setTenantId(task.getTenantId());
            d.setTaskId(task.getId());
            d.setDeviceId((Long) t.get("id"));
            d.setDeviceCode((String) t.get("code"));
            d.setDeviceName((String) t.get("name"));
            d.setDeviceType((String) t.get("type"));
            d.setDeviceIp((String) t.get("ip"));
            d.setLocation((String) t.get("location"));
            d.setInspectStatus(0);
            list.add(d);
        }
        return list;
    }

    /** 解析计划目标为 {id,name,targetType,location} 列表（目标设备恒限定 plan.tenantId，任务与设备同租户） */
    private List<Map<String, Object>> resolveTargets(InspectionPlan plan) {
        List<Map<String, Object>> result = new ArrayList<>();
        List<String> raw = parseStringList(plan.getTargetIds());
        if (raw.isEmpty()) {
            return result;
        }
        if ("device".equals(plan.getTargetType())) {
            List<Long> targetIds = new ArrayList<>();
            for (String s : raw) {
                try {
                    targetIds.add(Long.parseLong(s.trim()));
                } catch (NumberFormatException ignored) {
                }
            }
            if (targetIds.isEmpty()) {
                return result;
            }
            List<Device> devices = deviceMapper.selectBatchIds(targetIds);
            for (Device d : devices) {
                // 显式租户校验：计划只允许指向本租户设备（selectBatchIds 在无租户上下文时不做过滤，必须手动过滤）
                if (!plan.getTenantId().equals(d.getTenantId())) {
                    continue;
                }
                Map<String, Object> m = new HashMap<>();
                m.put("id", d.getId());
                m.put("code", d.getDeviceCode());
                m.put("name", d.getDeviceName());
                m.put("targetType", "device");
                m.put("type", d.getDeviceType());
                m.put("ip", d.getIpAddress());
                m.put("location", d.getLocation());
                result.add(m);
            }
        } else {
            // 按设备类型：查询计划所属租户该类型全部设备
            LambdaQueryWrapper<Device> wrapper = new LambdaQueryWrapper<Device>()
                    .in(Device::getDeviceType, raw)
                    .eq(Device::getTenantId, plan.getTenantId());
            List<Device> devices = deviceMapper.selectList(wrapper);
            for (Device d : devices) {
                Map<String, Object> m = new HashMap<>();
                m.put("id", d.getId());
                m.put("code", d.getDeviceCode());
                m.put("name", d.getDeviceName());
                m.put("targetType", "device");
                m.put("type", d.getDeviceType());
                m.put("ip", d.getIpAddress());
                m.put("location", d.getLocation());
                result.add(m);
            }
        }
        return result;
    }

    // ==================== 点检任务 ====================

    /** 任务列表：管理员看全部，普通角色看"我的任务"（assignee_id=当前用户）；sort=planDateAsc 供 H5 按日期升序 */
    public PageResult<InspectionTask> pageTask(long pageNum, long pageSize, String targetName, Integer status, Boolean my, String sort) {
        Page<InspectionTask> page = new Page<>(pageNum, pageSize);
        LambdaQueryWrapper<InspectionTask> wrapper = new LambdaQueryWrapper<InspectionTask>()
                .like(StringUtils.hasText(targetName), InspectionTask::getTargetName, targetName)
                .eq(status != null, InspectionTask::getStatus, status);
        boolean isManager = isTaskManager();
        if (Boolean.TRUE.equals(my)) {
            // 管理员勾选"我的任务"：仅看分配给自己的
            wrapper.eq(InspectionTask::getAssigneeId, SecurityUtils.getUserId());
        } else if (!isManager) {
            // 普通角色：看分配给自己的 + 未分配的任务（未分配任务同租户可执行，避免"无人可执行"）
            wrapper.and(w -> w.eq(InspectionTask::getAssigneeId, SecurityUtils.getUserId())
                    .or().isNull(InspectionTask::getAssigneeId));
        }
        if (!SecurityUtils.isSuperAdmin()) {
            wrapper.eq(InspectionTask::getTenantId, SecurityUtils.getTenantId());
        }
        if ("planDateAsc".equals(sort)) {
            // H5：按计划日期升序，便于“今天/未来”分组且跨页不乱序
            wrapper.orderByAsc(InspectionTask::getPlanDate).orderByAsc(InspectionTask::getStatus).orderByDesc(InspectionTask::getId);
        } else {
            wrapper.orderByDesc(InspectionTask::getPlanDate).orderByAsc(InspectionTask::getStatus).orderByDesc(InspectionTask::getId);
        }
        Page<InspectionTask> result = taskMapper.selectPage(page, wrapper);
        fillTaskDeviceCounts(result.getRecords());
        return PageResult.of(result.getTotal(), result.getRecords());
    }

    /**
     * 批量回填任务列表的设备数 / 已检数（按 inspection_task_device 聚合）。
     * 旧任务无关联行时两字段保持 null，前端展示 "-"。
     */
    private void fillTaskDeviceCounts(List<InspectionTask> tasks) {
        if (tasks == null || tasks.isEmpty()) {
            return;
        }
        List<Long> taskIds = tasks.stream().map(InspectionTask::getId).collect(Collectors.toList());
        List<InspectionTaskDevice> all = taskDeviceMapper.selectList(
                new LambdaQueryWrapper<InspectionTaskDevice>().in(InspectionTaskDevice::getTaskId, taskIds));
        Map<Long, List<InspectionTaskDevice>> byTask = all.stream()
                .collect(Collectors.groupingBy(InspectionTaskDevice::getTaskId));
        for (InspectionTask t : tasks) {
            List<InspectionTaskDevice> ds = byTask.get(t.getId());
            if (ds == null || ds.isEmpty()) {
                continue;
            }
            t.setDeviceCount(ds.size());
            t.setCheckedCount((int) ds.stream()
                    .filter(d -> d.getInspectStatus() != null && d.getInspectStatus() != 0).count());
        }
    }

    /** 任务详情（含点检记录列表） */
    public Map<String, Object> taskDetail(Long id) {
        InspectionTask task = taskMapper.selectById(id);
        if (task == null) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "点检任务不存在");
        }
        checkTenantPermission(task.getTenantId());
        List<InspectionRecord> records = recordMapper.selectList(
                new LambdaQueryWrapper<InspectionRecord>().eq(InspectionRecord::getTaskId, id));
        // 批量补关联工单业务编号 orderNo（按 orderId 反查 work_order，展示给用户而非内部主键）
        fillOrderNo(records);
        Map<String, Object> result = new HashMap<>();
        result.put("task", task);
        result.put("records", records);
        // 本任务应点检的项：优先任务快照 itemIds，空=全部启用项（兼容旧任务）
        result.put("taskItems", resolveTaskItems(task));
        // 设备关联列表（合并粒度新任务）；旧任务无关联行时为空，前端按旧单设备口径兼容展示
        List<InspectionTaskDevice> devices = taskDeviceMapper.selectList(
                new LambdaQueryWrapper<InspectionTaskDevice>().eq(InspectionTaskDevice::getTaskId, id));
        result.put("devices", devices);
        return result;
    }

    /**
     * 批量给点检记录填充关联工单业务编号 orderNo。
     * 前端展示用：用户在工单管理页只能按 orderNo（WO 开头的业务单号）检索，
     * 直接展示内部自增 orderId 会导致跨模块跳转/检索断裂。
     * orderId 为空（正常项）或工单已删除时保持 orderNo 为 null。
     */
    private void fillOrderNo(List<InspectionRecord> records) {
        if (records == null || records.isEmpty()) {
            return;
        }
        List<Long> orderIds = records.stream()
                .map(InspectionRecord::getOrderId)
                .filter(Objects::nonNull)
                .distinct()
                .collect(Collectors.toList());
        if (orderIds.isEmpty()) {
            return;
        }
        Map<Long, String> idToNo = workOrderMapper.selectBatchIds(orderIds).stream()
                .collect(Collectors.toMap(WorkOrder::getId, WorkOrder::getOrderNo));
        for (InspectionRecord r : records) {
            if (r.getOrderId() != null) {
                r.setOrderNo(idToNo.get(r.getOrderId()));
            }
        }
    }

    /** 开始执行（待执行/逾期可开始；仅执行人或管理员可操作） */
    public void startTask(Long id) {
        InspectionTask task = taskMapper.selectById(id);
        if (task == null) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "点检任务不存在");
        }
        checkTenantPermission(task.getTenantId());
        // 【加固】归属校验：非管理员只能开始分配给自己的任务（防止代他人执行/越权操作）
        checkTaskAssignee(task);
        if (task.getStatus() == null || (task.getStatus() != 0 && task.getStatus() != 3)) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "仅待执行/逾期任务可开始");
        }
        // 【业务约束】不允许提前执行：计划日期未到则拦截并提示
        LocalDate planDate = task.getPlanDate();
        LocalDate today = LocalDate.now();
        if (planDate != null && planDate.isAfter(today)) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(),
                    "任务计划日期为 " + planDate.format(DateTimeFormatter.ISO_LOCAL_DATE) + "，尚未到执行日期，不能提前执行");
        }
        InspectionTask update = new InspectionTask();
        update.setId(id);
        update.setStatus(1);
        taskMapper.updateById(update);
    }

    /**
     * 提交点检执行：批量写入记录，任务置已完成；异常项可选报修生成工单
     * body: {taskId, remark, repairMode(0/1), items:[{itemId,itemName,checkContent,checkStandard,resultType,result,textResult,remark}]}
     */
    @Transactional(rollbackFor = Exception.class)
    public Map<String, Object> submitTask(Map<String, Object> body) {
        Long taskId = ((Number) body.get("taskId")).longValue();
        InspectionTask task = taskMapper.selectById(taskId);
        if (task == null) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "点检任务不存在");
        }
        checkTenantPermission(task.getTenantId());
        // 【加固】归属校验：非管理员只能提交分配给自己的任务
        checkTaskAssignee(task);
        // 允许状态 0 待执行 / 1 执行中 / 3 已逾期（逾期任务补录，修复此前"逾期死锁"：逾期任务无法提交的流程缺陷）
        if (task.getStatus() == null || (task.getStatus() != 0 && task.getStatus() != 1 && task.getStatus() != 3)) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "仅待执行/执行中/逾期任务可提交");
        }
        int repairMode = body.get("repairMode") == null ? 0 : ((Number) body.get("repairMode")).intValue();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> items = (List<Map<String, Object>>) body.get("items");
        if (items == null || items.isEmpty()) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "点检项不能为空");
        }
        String operator = currentUsername();
        String operatorRealName = currentRealName(operator);
        Long operatorId = SecurityUtils.getUserId();

        // 现场照片必传：整任务至少一张（PC/H5 同口径）；顶层与各点检项的照片一并收集
        List<String> allPhotos = new ArrayList<>();
        collectPhotoUrls(body.get("photos"), allPhotos);
        for (Map<String, Object> it : items) {
            collectPhotoUrls(it.get("photos"), allPhotos);
        }
        if (allPhotos.isEmpty()) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "请上传现场照片");
        }

        int abnormal = 0;
        Long orderId = null;
        // 异常记录按设备ID分组：同设备多异常合并一单，跨设备各出一单
        Map<Long, List<InspectionRecord>> abnormalGroups = new LinkedHashMap<>();
        Map<Long, List<String>> abnormalNames = new LinkedHashMap<>();
        // 全部已落库记录按设备ID分组（用于回写设备级结果状态；deviceId 为 null 归入兜底组）
        Map<Long, List<InspectionRecord>> recordsByDevice = new LinkedHashMap<>();
        for (Map<String, Object> it : items) {
            InspectionRecord record = new InspectionRecord();
            record.setTenantId(task.getTenantId());
            record.setTaskId(taskId);
            if (it.get("itemId") != null) {
                record.setItemId(((Number) it.get("itemId")).longValue());
            }
            record.setItemName((String) it.getOrDefault("itemName", ""));
            record.setCheckContent((String) it.getOrDefault("checkContent", ""));
            record.setCheckStandard((String) it.getOrDefault("checkStandard", ""));
            record.setResultType((String) it.getOrDefault("resultType", "check"));
            int result = it.get("result") == null ? 0 : ((Number) it.get("result")).intValue();
            record.setResult(result);
            record.setTextResult((String) it.getOrDefault("textResult", ""));
            record.setRemark((String) it.getOrDefault("remark", ""));
            record.setOperatorId(operatorId);
            record.setOperatorName(operator);
            // 设备锚点与现场照片（JSON 数组字符串）
            if (it.get("deviceId") != null) {
                record.setDeviceId(((Number) it.get("deviceId")).longValue());
            }
            Object photosObj = it.get("photos");
            if (photosObj instanceof List && !((List<?>) photosObj).isEmpty()) {
                try {
                    record.setPhotos(OBJECT_MAPPER.writeValueAsString(photosObj));
                } catch (Exception e) {
                    log.warn("点检照片序列化失败 taskId={}: {}", taskId, e.getMessage());
                    record.setPhotos(null);
                }
            }
            if (result == 1) {
                abnormal++;
                abnormalGroups.computeIfAbsent(record.getDeviceId(), k -> new ArrayList<>()).add(record);
                abnormalNames.computeIfAbsent(record.getDeviceId(), k -> new ArrayList<>())
                        .add((String) it.getOrDefault("itemName", ""));
            }
            recordMapper.insert(record);
            recordsByDevice.computeIfAbsent(record.getDeviceId(), k -> new ArrayList<>()).add(record);
        }

        // 异常联动报修：按设备分组建单；仅建单待人工派单，不调 dispatch、不触发派单通知
        if (repairMode == 1 && !abnormalGroups.isEmpty()) {
            List<InspectionTaskDevice> taskDevices = taskDeviceMapper.selectList(
                    new LambdaQueryWrapper<InspectionTaskDevice>().eq(InspectionTaskDevice::getTaskId, taskId));
            Map<Long, InspectionTaskDevice> deviceMap = taskDevices.stream()
                    .collect(Collectors.toMap(InspectionTaskDevice::getDeviceId, d -> d, (a, b) -> a));
            for (Map.Entry<Long, List<InspectionRecord>> entry : abnormalGroups.entrySet()) {
                Long deviceId = entry.getKey();
                InspectionTaskDevice snap = deviceId == null ? null : deviceMap.get(deviceId);
                Long oid = createRepairOrder(task, deviceId, snap, abnormalNames.get(deviceId), operator);
                for (InspectionRecord r : entry.getValue()) {
                    r.setOrderId(oid);
                    recordMapper.updateById(r);
                }
                if (orderId == null) {
                    orderId = oid;
                }
            }
        }

        // 回写设备级结果状态：有提交记录的关联行按异常情况置 1 正常 / 2 异常；未提交设备保持 0 未检。
        // 旧任务无关联行则跳过，不补造；deviceId 为 null 的兜底记录不强行匹配关联行。
        writeBackDeviceStatus(taskId, recordsByDevice);
        InspectionTask update = new InspectionTask();
        update.setId(taskId);
        update.setStatus(2);
        update.setAbnormalCount(abnormal);
        update.setFinishTime(LocalDateTime.now());
        int attemptNo = task.getAttemptNo() == null ? 1 : task.getAttemptNo();
        update.setAttemptNo(attemptNo);
        if (body.get("remark") != null) {
            update.setRemark((String) body.get("remark"));
        }

        // 点检完成即自动发起“点检任务确认”审批：统一编码，各租户从租户1 模板库复制本租户定义；
        // 未配置流程的租户保持原有“完成即结束”逻辑，不阻断点检提交。
        String flowCode = FLOW_INSPECTION_CONFIRM;
        ApprovalBill bill = null;
        if (workflowService.hasPublishedFlow(flowCode, task.getTenantId())) {
            String title = "点检任务确认 - " + task.getTaskNo() + "（第" + attemptNo + "轮）";
            bill = workflowService.startForTenant(task.getTenantId(), operatorId, operatorRealName,
                    flowCode, BIZ_INSPECTION_CONFIRM, task.getTaskNo(), title);
        } else {
            log.warn("点检任务确认流程未配置，任务按无审批完成 tenantId={} taskNo={} flowCode={}",
                    task.getTenantId(), task.getTaskNo(), flowCode);
        }
        if (bill != null) {
            update.setApprovalStatus(WorkflowService.STATUS_PROCESSING);
            update.setApprovalBillId(bill.getId());
        }
        taskMapper.updateById(update);

        Map<String, Object> result = new HashMap<>();
        result.put("abnormalCount", abnormal);
        result.put("orderId", orderId);
        result.put("approvalStarted", bill != null);
        result.put("approvalBillId", bill == null ? null : bill.getId());
        result.put("attemptNo", attemptNo);
        // 同步返回工单业务编号，前端提示用，避免只展示内部主键
        if (orderId != null) {
            WorkOrder order = workOrderMapper.selectById(orderId);
            result.put("orderNo", order != null ? order.getOrderNo() : null);
        }
        return result;
    }

    /**
     * 点检异常 → 按设备生成报修工单。
     * 来源/故障类型标记 inspection，回链真实设备与点检任务；status=0 待人工派单。
     * 仅调 addOrder 建单，不调 dispatch、不触发派单通知；人工派单走既有 WorkOrderService.dispatch 链路。
     * 设备快照优先取任务-设备关联行；关联行缺失时从 deviceMapper 补查，查不到对应字段置空不阻断建单。
     */
    private Long createRepairOrder(InspectionTask task, Long deviceId, InspectionTaskDevice device,
                                   List<String> abnormalItemNames, String operator) {
        WorkOrder order = new WorkOrder();
        order.setSourceType("inspection");
        order.setFaultType("inspection");
        order.setDeviceId(deviceId);
        order.setSourceBizId(task.getId());
        order.setSeverity("warning");
        order.setStatus(0);
        // 设备字段逐项兜底：任务设备快照优先，单字段缺失时用设备表当前值补齐，避免异常工单缺 IP/编码/位置
        Device d = deviceId == null ? null : deviceMapper.selectById(deviceId);
        String deviceName = firstText(device == null ? null : device.getDeviceName(),
                d == null ? null : d.getDeviceName(), task.getTargetName());
        order.setDeviceCode(firstText(device == null ? null : device.getDeviceCode(),
                d == null ? null : d.getDeviceCode()));
        order.setDeviceName(deviceName);
        order.setDeviceIp(firstText(device == null ? null : device.getDeviceIp(),
                d == null ? null : d.getIpAddress()));
        order.setDeviceType(firstText(device == null ? null : device.getDeviceType(),
                d == null ? null : d.getDeviceType()));
        order.setDeviceLocation(firstText(device == null ? null : device.getLocation(),
                d == null ? null : d.getLocation()));
        String itemsDesc = String.join("、", abnormalItemNames == null ? List.of() : abnormalItemNames);
        order.setDescription("点检异常报修：设备【" + (StringUtils.hasText(deviceName) ? deviceName : "-")
                + "】异常项【" + itemsDesc + "】（任务" + task.getTaskNo() + "）");
        // 显式传任务所属租户：保证工单与点检任务同租户闭环
        return workOrderService.addOrder(order, task.getTenantId());
    }

    /** 取第一个非空文本，全部为空返回 null */
    private String firstText(String... values) {
        if (values == null) {
            return null;
        }
        for (String v : values) {
            if (StringUtils.hasText(v)) {
                return v;
            }
        }
        return null;
    }

    /** 从照片字段（List）收集非空照片 URL 到目标列表；兼容空值/非列表 */
    @SuppressWarnings("unchecked")
    private void collectPhotoUrls(Object photosObj, List<String> target) {
        if (photosObj instanceof List) {
            for (Object o : (List<?>) photosObj) {
                if (o != null && StringUtils.hasText(o.toString())) {
                    target.add(o.toString());
                }
            }
        }
    }

    /**
     * 回写设备级结果状态到 inspection_task_device。
     * 关联行存在任一异常记录 → inspectStatus=2，否则=1；abnormalItems 汇总异常点检项名称（顿号连接，512 字符截断）。
     * 旧任务无关联行直接跳过；未提交记录的设备保持 inspectStatus=0；deviceId 为 null 的兜底记录不匹配关联行。
     */
    private void writeBackDeviceStatus(Long taskId, Map<Long, List<InspectionRecord>> recordsByDevice) {
        if (recordsByDevice == null || recordsByDevice.isEmpty()) {
            return;
        }
        List<InspectionTaskDevice> taskDevices = taskDeviceMapper.selectList(
                new LambdaQueryWrapper<InspectionTaskDevice>().eq(InspectionTaskDevice::getTaskId, taskId));
        if (taskDevices == null || taskDevices.isEmpty()) {
            return;
        }
        Map<Long, InspectionTaskDevice> byDevice = taskDevices.stream()
                .collect(Collectors.toMap(InspectionTaskDevice::getDeviceId, d -> d, (a, b) -> a));
        for (Map.Entry<Long, List<InspectionRecord>> entry : recordsByDevice.entrySet()) {
            Long deviceId = entry.getKey();
            if (deviceId == null) {
                continue;
            }
            InspectionTaskDevice snap = byDevice.get(deviceId);
            if (snap == null) {
                continue;
            }
            List<String> abnormalNames = entry.getValue().stream()
                    .filter(r -> r.getResult() != null && r.getResult() == 1)
                    .map(InspectionRecord::getItemName)
                    .filter(StringUtils::hasText)
                    .collect(Collectors.toList());
            boolean hasAbnormal = !abnormalNames.isEmpty();
            snap.setInspectStatus(hasAbnormal ? 2 : 1);
            if (hasAbnormal) {
                String abnormalItems = String.join("、", abnormalNames);
                if (abnormalItems.length() > 512) {
                    abnormalItems = abnormalItems.substring(0, 512);
                }
                snap.setAbnormalItems(abnormalItems);
            } else {
                snap.setAbnormalItems(null);
            }
            taskDeviceMapper.updateById(snap);
        }
    }

    /** 任务统计（待执行/执行中/已完成/逾期/总数/异常数） */
    public Map<String, Object> taskStats() {
        LambdaQueryWrapper<InspectionTask> wrapper = new LambdaQueryWrapper<>();
        if (!SecurityUtils.isSuperAdmin()) {
            wrapper.eq(InspectionTask::getTenantId, SecurityUtils.getTenantId());
        }
        long total = taskMapper.selectCount(wrapper);
        long pending = taskMapper.selectCount(new LambdaQueryWrapper<InspectionTask>()
                .eq(InspectionTask::getStatus, 0).eq(!SecurityUtils.isSuperAdmin(), InspectionTask::getTenantId, SecurityUtils.getTenantId()));
        long running = taskMapper.selectCount(new LambdaQueryWrapper<InspectionTask>()
                .eq(InspectionTask::getStatus, 1).eq(!SecurityUtils.isSuperAdmin(), InspectionTask::getTenantId, SecurityUtils.getTenantId()));
        long done = taskMapper.selectCount(new LambdaQueryWrapper<InspectionTask>()
                .eq(InspectionTask::getStatus, 2).eq(!SecurityUtils.isSuperAdmin(), InspectionTask::getTenantId, SecurityUtils.getTenantId()));
        long overdue = taskMapper.selectCount(new LambdaQueryWrapper<InspectionTask>()
                .eq(InspectionTask::getStatus, 3).eq(!SecurityUtils.isSuperAdmin(), InspectionTask::getTenantId, SecurityUtils.getTenantId()));
        long abnormal = taskMapper.selectCount(new LambdaQueryWrapper<InspectionTask>()
                .gt(InspectionTask::getAbnormalCount, 0).eq(!SecurityUtils.isSuperAdmin(), InspectionTask::getTenantId, SecurityUtils.getTenantId()));
        Map<String, Object> result = new HashMap<>();
        result.put("total", total);
        result.put("pending", pending);
        result.put("running", running);
        result.put("done", done);
        result.put("overdue", overdue);
        result.put("abnormal", abnormal);
        return result;
    }

    // ==================== 点检记录查询 ====================

    public PageResult<InspectionRecord> pageRecord(long pageNum, long pageSize, Long taskId, Integer result) {
        Page<InspectionRecord> page = new Page<>(pageNum, pageSize);
        LambdaQueryWrapper<InspectionRecord> wrapper = new LambdaQueryWrapper<InspectionRecord>()
                .eq(taskId != null, InspectionRecord::getTaskId, taskId)
                .eq(result != null, InspectionRecord::getResult, result);
        if (!SecurityUtils.isSuperAdmin()) {
            wrapper.eq(InspectionRecord::getTenantId, SecurityUtils.getTenantId());
        }
        wrapper.orderByDesc(InspectionRecord::getId);
        Page<InspectionRecord> resultPage = recordMapper.selectPage(page, wrapper);
        return PageResult.of(resultPage.getTotal(), resultPage.getRecords());
    }

    // ==================== 定时任务 ====================

    /** 每日 00:10 扫描启用的计划，按周期生成当天任务（幂等；定时线程无登录态，走 doGenerateTasks 不依赖 SecurityUtils） */
    @Scheduled(cron = "0 10 0 * * ?")
    public void scheduledGenerateTasks() {
        LocalDate today = LocalDate.now();
        List<InspectionPlan> plans = planMapper.selectList(new LambdaQueryWrapper<InspectionPlan>()
                .eq(InspectionPlan::getStatus, 1));
        for (InspectionPlan plan : plans) {
            try {
                if (isDueToday(plan, today)) {
                    // 【加固】不调用 generateTasks(planId)（其内部 checkTenantPermission 依赖登录态，
                    // 定时线程无登录上下文会抛 FORBIDDEN 导致任务丢失），直接走 doGenerateTasks 平台级生成。
                    int created = doGenerateTasks(plan, today);
                    log.info("scheduledGenerateTasks: planId={} date={} created={}", plan.getId(), today, created);
                }
            } catch (Exception e) {
                log.error("scheduledGenerateTasks error, planId={}", plan.getId(), e);
            }
        }
    }

    /** 每日 00:05 将已过计划日期且【待执行】的任务置为逾期（执行中任务不置逾期，允许跨天继续完成） */
    @Scheduled(cron = "0 5 0 * * ?")
    public void scheduledMarkOverdue() {
        List<InspectionTask> tasks = taskMapper.selectList(new LambdaQueryWrapper<InspectionTask>()
                .lt(InspectionTask::getPlanDate, LocalDate.now())
                .eq(InspectionTask::getStatus, 0));
        for (InspectionTask task : tasks) {
            InspectionTask update = new InspectionTask();
            update.setId(task.getId());
            update.setStatus(3);
            taskMapper.updateById(update);
        }
        if (!tasks.isEmpty()) {
            log.info("scheduledMarkOverdue: marked {} tasks overdue", tasks.size());
        }
    }

    /** 判断计划今天是否应生成任务（cycleDay 支持自定义：weekly=周几 / monthly=每月几号，空=默认 周一/1日） */
    private boolean isDueToday(InspectionPlan plan, LocalDate today) {
        if (plan.getStartDate() != null && today.isBefore(plan.getStartDate())) {
            return false;
        }
        if (plan.getEndDate() != null && today.isAfter(plan.getEndDate())) {
            return false;
        }
        return switch (plan.getCycleType() == null ? "daily" : plan.getCycleType()) {
            case "daily" -> true;
            case "weekly" -> today.getDayOfWeek().getValue() == parseCycleDay(plan.getCycleDay(), 1, 7);
            case "monthly" -> today.getDayOfMonth() == parseCycleDay(plan.getCycleDay(), 1, 31);
            default -> false;
        };
    }

    /** 解析周期自定义日期：weekly 1-7 / monthly 1-31；非法值回退默认 1 */
    private int parseCycleDay(String cycleDay, int def, int max) {
        if (!StringUtils.hasText(cycleDay)) {
            return def;
        }
        try {
            int v = Integer.parseInt(cycleDay.trim());
            return (v >= 1 && v <= max) ? v : def;
        } catch (NumberFormatException e) {
            return def;
        }
    }

    // ==================== 工具方法 ====================

    /**
     * 生成点检任务业务单号（与计划目标选择方式无关，仅用于任务入库时贴号）。
     * 规则：INSP + yyyyMMddHHmmss + 2位随机数，例如 INSP2026101600103547。
     * 使用场景：doGenerateTasks() 在定时/手动展开计划时，为每条 inspection_task 生成 taskNo；
     * 加2位随机数是为了同一秒批量为多台设备生成任务时单号不冲突（数据库唯一键兜底）。
     * taskNo 是给人看的业务单号（H5端、工单联动、检索），与自增主键 id 区分。
     */
    private String genTaskNo() {
        return "INSP" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"))
                + String.format("%02d", ThreadLocalRandom.current().nextInt(100));
    }

    /** 解析 JSON 字符串数组为字符串列表：["network","camera"] -> [network, camera] */
    private List<String> parseStringList(String json) {
        List<String> result = new ArrayList<>();
        if (!StringUtils.hasText(json)) {
            return result;
        }
        String s = json.replace("[", "").replace("]", "").replace("\"", "").replace(" ", "");
        for (String part : s.split(",")) {
            if (StringUtils.hasText(part)) {
                result.add(part.trim());
            }
        }
        return result;
    }

    private List<Long> parseLongList(String json) {
        List<Long> result = new ArrayList<>();
        if (!StringUtils.hasText(json)) {
            return result;
        }
        String s = json.replace("[", "").replace("]", "").replace("\"", "").replace(" ", "");
        for (String part : s.split(",")) {
            if (StringUtils.hasText(part)) {
                try {
                    result.add(Long.parseLong(part.trim()));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return result;
    }

    private String currentUsername() {
        try {
            return SecurityUtils.getLoginUser().getUsername();
        } catch (Exception e) {
            return "系统";
        }
    }

    /** 审批单展示用真实姓名，取不到时回退登录名 */
    private String currentRealName(String fallback) {
        try {
            String realName = SecurityUtils.getLoginUser().getRealName();
            return realName == null || realName.isEmpty() ? fallback : realName;
        } catch (Exception e) {
            return fallback;
        }
    }

    /**
     * 是否为点检管理角色（超管 / 租户管理员 / 具备 inspection:task:list 权限者）。
     * 管理角色可查看全部任务并代执行；普通角色只能操作分配给自己的任务。
     */
    private boolean isTaskManager() {
        return SecurityUtils.isSuperAdmin()
                || (SecurityUtils.getLoginUser().getRoles() != null && SecurityUtils.getLoginUser().getRoles().contains("tenant_admin"))
                || (SecurityUtils.getLoginUser().getPermissions() != null && SecurityUtils.getLoginUser().getPermissions().contains("inspection:task:list"));
    }

    /**
     * 点检任务归属校验：非管理员仅允许操作 assignee_id = 当前用户 的任务
     */
    private void checkTaskAssignee(InspectionTask task) {
        if (!isTaskManager() && !SecurityUtils.getUserId().equals(task.getAssigneeId())) {
            throw new ServiceException(ResultCode.FORBIDDEN);
        }
    }

    /** 数据隔离校验：非超管不能操作其他租户数据（targetTenantId 为 null 属脏数据，一并拦截防 NPE/越权） */
    private void checkTenantPermission(Long targetTenantId) {
        if (!SecurityUtils.isSuperAdmin()
                && (targetTenantId == null || !targetTenantId.equals(SecurityUtils.getTenantId()))) {
            throw new ServiceException(ResultCode.FORBIDDEN);
        }
    }

    /**
     * 执行人校验：assigneeId 必须存在且（非超管）属于本租户；
     * assigneeName 以系统用户真实姓名为准，覆盖前端手填值（防错名/跨租户脏数据）。
     */
    private void checkAssignee(InspectionPlan plan) {
        if (plan.getAssigneeId() == null) {
            return;
        }
        SysUser user = userMapper.selectById(plan.getAssigneeId());
        if (user == null) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "执行人不存在，请选择本租户有效用户");
        }
        if (!SecurityUtils.isSuperAdmin() && !plan.getTenantId().equals(user.getTenantId())) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "执行人必须属于本租户");
        }
        plan.setAssigneeName(StringUtils.hasText(user.getRealName()) ? user.getRealName() : user.getUsername());
    }

    /**
     * 解析任务应点检的项：
     * 1. 任务 itemIds 快照有值 → 按快照 ID 查询（快照语义：项库后续增删不改动本任务，已删除项跳过）；
     * 2. 快照为空（旧任务）→ 回退查询该租户全部启用项，兼容历史数据。
     */
    private List<InspectionItem> resolveTaskItems(InspectionTask task) {
        List<Long> ids = parseLongList(task.getItemIds());
        if (ids.isEmpty()) {
            return itemMapper.selectList(new LambdaQueryWrapper<InspectionItem>()
                    .eq(InspectionItem::getTenantId, task.getTenantId())
                    .eq(InspectionItem::getStatus, 1)
                    .orderByAsc(InspectionItem::getSort)
                    .orderByAsc(InspectionItem::getId));
        }
        List<InspectionItem> items = itemMapper.selectBatchIds(ids);
        Map<Long, InspectionItem> byId = items.stream()
                .collect(Collectors.toMap(InspectionItem::getId, i -> i, (a, b) -> a));
        List<InspectionItem> ordered = new ArrayList<>();
        for (Long id : ids) {
            InspectionItem item = byId.get(id);
            if (item != null) {
                ordered.add(item);
            }
        }
        return ordered;
    }

    /** 解析计划目标列为展示名：设备 → 设备名称；类型 → 类型中文名 */
    private void fillPlanTargetNames(List<InspectionPlan> plans) {
        for (InspectionPlan plan : plans) {
            List<String> raw = parseStringList(plan.getTargetIds());
            if (raw.isEmpty()) {
                plan.setTargetNames("-");
                continue;
            }
            if ("device".equals(plan.getTargetType())) {
                List<Long> ids = parseLongList(plan.getTargetIds());
                List<Device> devices = ids.isEmpty() ? List.of() : deviceMapper.selectBatchIds(ids);
                Map<Long, Device> byId = devices.stream()
                        .collect(Collectors.toMap(Device::getId, d -> d, (a, b) -> a));
                plan.setTargetNames(ids.stream()
                        .map(byId::get)
                        .filter(Objects::nonNull)
                        .map(d -> StringUtils.hasText(d.getDeviceName()) ? d.getDeviceName() : String.valueOf(d.getId()))
                        .collect(Collectors.joining("、")));
                if (!StringUtils.hasText(plan.getTargetNames())) {
                    plan.setTargetNames("-");
                }
            } else {
                plan.setTargetNames(raw.stream().map(InspectionService::typeNameZh)
                        .collect(Collectors.joining("、")));
            }
        }
    }

    /** 设备类型代码 → 中文名（未知类型原样展示） */
    private static String typeNameZh(String code) {
        return switch (code == null ? "" : code) {
            case "network" -> "网络设备";
            case "camera" -> "摄像头";
            case "nvr" -> "NVR";
            case "door_controller" -> "门禁控制器";
            case "server" -> "服务器";
            default -> code;
        };
    }
}
