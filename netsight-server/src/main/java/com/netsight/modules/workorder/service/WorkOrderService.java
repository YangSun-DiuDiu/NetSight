package com.netsight.modules.workorder.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.netsight.common.core.PageResult;
import com.netsight.common.core.ResultCode;
import com.netsight.common.exception.ServiceException;
import com.netsight.config.PushWebSocketHandler;
import com.netsight.framework.security.SecurityUtils;
import com.netsight.modules.alert.entity.EventRecord;
import com.netsight.modules.system.entity.SysUser;
import com.netsight.modules.system.mapper.SysUserMapper;
import com.netsight.modules.workorder.constant.WorkOrderStatus;
import com.netsight.modules.workorder.entity.Repairer;
import com.netsight.modules.workorder.entity.WorkOrder;
import com.netsight.modules.workorder.entity.WorkOrderPart;
import com.netsight.modules.workorder.entity.WorkOrderRecord;
import com.netsight.modules.workorder.mapper.RepairerMapper;
import com.netsight.modules.workorder.mapper.WorkOrderMapper;
import com.netsight.modules.workorder.mapper.WorkOrderPartMapper;
import com.netsight.modules.workorder.mapper.WorkOrderRecordMapper;
import com.netsight.modules.workflow.entity.ApprovalBill;
import com.netsight.modules.workflow.mapper.ApprovalBillMapper;
import com.netsight.modules.workflow.service.WorkflowService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;

/**
 * 故障工单服务（联系单 + 报修派单闭环）
 * 职责：工单查询/CRUD → 事件联动自动建单（24h 去重）→ 派单状态机 → 完工关闭。
 * 派单通知发送已抽到 {@link WorkOrderNotifier}，事件路由已抽到
 * {@link com.netsight.modules.workorder.listener.WorkOrderEventListener}。
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WorkOrderService {

    /** 工单编号日期段格式：yyMMdd（如 261213），与租户段、日内序列拼接 */
    private static final DateTimeFormatter ORDER_DAY_FMT = DateTimeFormatter.ofPattern("yyMMdd");

    /** 工单编号日内序列 Redis 前缀：维度 = 租户 + 日期（key 形如 netsight:wo:seq:34:261213） */
    private static final String ORDER_SEQ_PREFIX = "netsight:wo:seq:";

    /** 日内序列 key 过期时间（小时）：按日换新 key，旧 key 到期自动清理 */
    private static final long ORDER_SEQ_TTL_HOURS = 48L;

    /** 编号冲突最大重试次数（Redis 序列正常时不触发，仅降级随机/极端并发兜底） */
    private static final int ORDER_NO_MAX_RETRY = 10;

    /**
     * 原子发号脚本：先保证 Redis 序号不低于当天数据库已用最大号（避免 Redis key 丢失/重置后从 0001 重新撞号），
     * 再执行 INCR；首次创建或 key 无过期时间时补 48h TTL。KEYS[1]=序列 key，ARGV[1]=已用最大号，ARGV[2]=TTL 秒。
     */
    private static final DefaultRedisScript<Long> NEXT_ORDER_SEQ_SCRIPT = new DefaultRedisScript<>(
            "local cur = tonumber(redis.call('get', KEYS[1]) or '0') "
                    + "local floor = tonumber(ARGV[1]) "
                    + "if cur < floor then redis.call('set', KEYS[1], floor) end "
                    + "local seq = redis.call('incr', KEYS[1]) "
                    + "if redis.call('ttl', KEYS[1]) < 0 then redis.call('expire', KEYS[1], ARGV[2]) end "
                    + "return seq",
            Long.class);

    
    private final WorkOrderMapper orderMapper;
    private final WorkOrderRecordMapper recordMapper;
    private final WorkOrderPartMapper orderPartMapper;
    private final RepairerMapper repairerMapper;
        private final WorkOrderNotifier notifier;
    private final WorkflowService workflowService;
    private final ApprovalBillMapper approvalBillMapper;
    private final SysUserMapper sysUserMapper;
    private final StringRedisTemplate redisTemplate;

    /** 工单完工验收流程（租户未发布时走原有直接完工逻辑，保持向后兼容） */
    public static final String FLOW_WORKORDER_ACCEPT = "work_order_accept";
    public static final String BIZ_WORKORDER_ACCEPT = "work_order_accept";

    /** 故障类型映射（事件类型 → 工单故障类型/描述） */
    private static final Map<String, String> FAULT_TYPE = Map.of(
            "device_offline", "offline",
            "device_line_abnormal", "line_abnormal");

    // ==================== 查询 ====================

    /**
     * 工单分页查询（租户隔离由多租户插件自动处理）
     */
    public PageResult<WorkOrder> pageOrder(long pageNum, long pageSize, String orderNo,
                                           Integer status, String deviceName, String faultType) {
        Page<WorkOrder> page = new Page<>(pageNum, pageSize);
        LambdaQueryWrapper<WorkOrder> wrapper = new LambdaQueryWrapper<WorkOrder>()
                .like(StringUtils.hasText(orderNo), WorkOrder::getOrderNo, orderNo)
                .eq(status != null, WorkOrder::getStatus, status)
                .like(StringUtils.hasText(deviceName), WorkOrder::getDeviceName, deviceName)
                .eq(StringUtils.hasText(faultType), WorkOrder::getFaultType, faultType)
                .orderByDesc(WorkOrder::getId);
        Page<WorkOrder> result = orderMapper.selectPage(page, wrapper);
        List<WorkOrder> records = result.getRecords();
        if (!records.isEmpty()) {
            // 【优化】批量 IN 统计记录数与备件数（2 次查询），替代循环内逐行 selectCount（原 N*2 次查询）
            List<Long> orderIds = records.stream().map(WorkOrder::getId).collect(Collectors.toList());
            Map<Long, Long> recordCountMap = recordMapper.selectList(
                            new LambdaQueryWrapper<WorkOrderRecord>().in(WorkOrderRecord::getOrderId, orderIds))
                    .stream().collect(Collectors.groupingBy(WorkOrderRecord::getOrderId, Collectors.counting()));
            Map<Long, Long> partCountMap = orderPartMapper.selectList(
                            new LambdaQueryWrapper<WorkOrderPart>().in(WorkOrderPart::getOrderId, orderIds))
                    .stream().collect(Collectors.groupingBy(WorkOrderPart::getOrderId, Collectors.counting()));
            // 待验收标记：批量查询验收审批中的审批单（bizId=工单编号），状态文案补充“待验收”
            List<String> orderNos = records.stream().map(WorkOrder::getOrderNo).collect(Collectors.toList());
            Map<String, Long> pendingAcceptMap = approvalBillMapper.selectList(new LambdaQueryWrapper<ApprovalBill>()
                            .eq(ApprovalBill::getBizType, BIZ_WORKORDER_ACCEPT)
                            .eq(ApprovalBill::getApprovalStatus, WorkflowService.STATUS_PROCESSING)
                            .in(ApprovalBill::getBizId, orderNos))
                    .stream().collect(Collectors.toMap(ApprovalBill::getBizId, ApprovalBill::getId, (a, b) -> b));
            records.forEach(o -> {
                String text = WorkOrderStatus.textOf(o.getStatus());
                if (o.getStatus() != null && o.getStatus() == 2 && pendingAcceptMap.containsKey(o.getOrderNo())) {
                    text = text + "（待验收）";
                }
                o.setStatusText(text);
                o.setRecordCount(Math.toIntExact(recordCountMap.getOrDefault(o.getId(), 0L)));
                o.setPartCount(Math.toIntExact(partCountMap.getOrDefault(o.getId(), 0L)));
            });
        }
        return PageResult.of(result.getTotal(), result.getRecords());
    }

    /**
     * 工单详情：基础信息 + 处理记录 + 备件关联
     */
    public Map<String, Object> detail(Long id) {
        WorkOrder order = checkTenantOrder(id);
        Map<String, Object> result = new HashMap<>();
        order.setStatusText(WorkOrderStatus.textOf(order.getStatus()));
        result.put("order", order);
        result.put("records", recordMapper.selectList(new LambdaQueryWrapper<WorkOrderRecord>()
                .eq(WorkOrderRecord::getOrderId, id).orderByDesc(WorkOrderRecord::getId)));
        result.put("parts", orderPartMapper.selectList(new LambdaQueryWrapper<WorkOrderPart>()
                .eq(WorkOrderPart::getOrderId, id).orderByDesc(WorkOrderPart::getId)));
        // 完工验收审批信息（未配置该流程的租户返回空列表）
        result.put("acceptBills", approvalBillMapper.selectList(new LambdaQueryWrapper<ApprovalBill>()
                .eq(ApprovalBill::getBizType, BIZ_WORKORDER_ACCEPT)
                .eq(ApprovalBill::getBizId, order.getOrderNo())
                .orderByDesc(ApprovalBill::getId)));
        return result;
    }

    /**
     * 工单统计（顶部卡片：待处理/已派单/维修中/已完成/已自动恢复）
     */
    public Map<String, Object> stats() {
        Map<String, Object> stats = new HashMap<>();
        stats.put("pending", orderMapper.selectCount(new LambdaQueryWrapper<WorkOrder>().eq(WorkOrder::getStatus, 0)));
        stats.put("dispatched", orderMapper.selectCount(new LambdaQueryWrapper<WorkOrder>().eq(WorkOrder::getStatus, 1)));
        stats.put("repairing", orderMapper.selectCount(new LambdaQueryWrapper<WorkOrder>().eq(WorkOrder::getStatus, 2)));
        stats.put("completed", orderMapper.selectCount(new LambdaQueryWrapper<WorkOrder>().eq(WorkOrder::getStatus, 3)));
        stats.put("recovered", orderMapper.selectCount(new LambdaQueryWrapper<WorkOrder>().eq(WorkOrder::getStatus, 5)));
        stats.put("total", orderMapper.selectCount(new LambdaQueryWrapper<>()));
        return stats;
    }

    // ==================== 维护 ====================

    /**
     * 手动新增工单（租户取当前登录上下文）
     */
    @Transactional(rollbackFor = Exception.class)
    public Long addOrder(WorkOrder order) {
        return addOrder(order, SecurityUtils.getTenantId());
    }

    /**
     * 新增工单（显式指定租户）。
     * 供系统内部调用（如点检异常自动报修）传入业务归属租户——调用方必须保证 tenantId 与业务上下文一致，
     * 否则会跨租户落库；对外入口统一走无参重载（取当前登录租户）。
     */
    @Transactional(rollbackFor = Exception.class)
    public Long addOrder(WorkOrder order, Long tenantId) {
        order.setTenantId(tenantId);
        order.setOrderNo(generateOrderNo(tenantId));
        if (order.getSourceType() == null) {
            order.setSourceType("manual");
        }
        if (order.getStatus() == null) {
            order.setStatus(0);
        }
        if (!StringUtils.hasText(order.getFaultType())) {
            order.setFaultType("manual");
        }
        if (!StringUtils.hasText(order.getSeverity())) {
            order.setSeverity("info");
        }
        orderMapper.insert(order);
        addRecord(tenantId, order.getId(), "auto_create", currentUsername(), "联系单生成（手动）：" + (StringUtils.hasText(order.getDescription()) ? order.getDescription() : order.getDeviceName()));
        return order.getId();
    }

    /**
     * 修改工单（仅未派单状态允许）
     */
    @Transactional(rollbackFor = Exception.class)
    public void updateOrder(WorkOrder order) {
        WorkOrder exist = checkTenantOrder(order.getId());
        if (exist.getStatus() != null && exist.getStatus() != 0) {
            throw new ServiceException(500, "仅待处理状态可修改工单");
        }
        order.setOrderNo(null);
        order.setTenantId(null);
        order.setSourceType(null);
        order.setStatus(null);
        order.setEventId(null);
        order.setRepairerId(null);
        order.setRepairerName(null);
        order.setDispatchTime(null);
        order.setRepairStartTime(null);
        order.setRepairEndTime(null);
        orderMapper.updateById(order);
    }

    /**
     * 删除工单（软删，级联删除处理记录与备件关联）
     */
    @Transactional(rollbackFor = Exception.class)
    public void removeOrder(Long id) {
        checkTenantOrder(id);
        orderMapper.deleteById(id);
        recordMapper.delete(new LambdaQueryWrapper<WorkOrderRecord>().eq(WorkOrderRecord::getOrderId, id));
        orderPartMapper.delete(new LambdaQueryWrapper<WorkOrderPart>().eq(WorkOrderPart::getOrderId, id));
    }

    // ==================== 事件联动（由 WorkOrderEventListener 路由进入） ====================

    /**
     * 告警事件自动生成联系单（方案9.1）
     * 规则：device_offline / device_line_abnormal 自动建单；同一设备同一故障 24h 内不重复
     */
    @Transactional(rollbackFor = Exception.class)
    public Long autoCreateFromEvent(EventRecord event) {
        String faultType = FAULT_TYPE.get(event.getEventType());
        if (faultType == null) {
            return null;
        }
        // 24h 去重：同一设备同一故障类型 24h 内已有未关闭工单则不再生成
        // 注意：work_order.device_code 列当前承载"设备标识"，建单时写入的是设备 IP（见下方 setDeviceCode(event.getDeviceIp())），
        // 因此这里按 device_code=event.deviceIp 匹配；如需改为独立 device_ip 列，需同步迁移存量数据（勿单独改一边）。
        // 【加固】① 显式附加 tenant_id = event.tenantId：本方法在 @EventListener 异步线程执行，无登录租户上下文，
        //    TenantLine 拦截器会跳过租户过滤，若不显式加租户条件，去重查询会命中其他租户的同设备工单导致漏建单；
        // ② deviceIp 与 deviceName 均为空时跳过去重（eq(null) 会被 MyBatis-Plus 忽略变成全表扫描，无意义），
        //    直接进入建单流程。
        String deviceKey = event.getDeviceIp() == null ? event.getDeviceName() : event.getDeviceIp();
        boolean dedupCheckable = StringUtils.hasText(deviceKey);
        if (dedupCheckable) {
            LocalDateTime since = LocalDateTime.now().minusHours(24);
            Long exist = orderMapper.selectCount(new LambdaQueryWrapper<WorkOrder>()
                    .eq(WorkOrder::getTenantId, event.getTenantId())
                    .eq(WorkOrder::getDeviceCode, deviceKey)
                    .eq(WorkOrder::getFaultType, faultType)
                    .in(WorkOrder::getStatus, 0, 1, 2)
                    .ge(WorkOrder::getCreateTime, since));
            if (exist != null && exist > 0) {
                log.info("事件[{}]命中 24h 去重，同设备同故障已有工单，跳过自动建单", event.getId());
                return null;
            }
        }
        WorkOrder order = new WorkOrder();
        order.setTenantId(event.getTenantId());
        order.setOrderNo(generateOrderNo(event.getTenantId()));
        order.setSourceType("event");
        order.setEventId(event.getId());
        order.setDeviceCode(event.getDeviceIp());
        order.setDeviceName(event.getDeviceName());
        order.setDeviceIp(event.getDeviceIp());
        order.setDeviceType(event.getDeviceType());
        order.setDeviceLocation(event.getLocation());
        order.setFaultType(faultType);
        order.setSeverity(event.getSeverity() == null ? "warning" : event.getSeverity());
        order.setDescription(event.getContent());
        // 自动建单只生成待处理联系单（status=0），不做自动指派：
        // 由接收到告警通知的管理员/运维登录系统后，在工单管理页手动派单并指定维修人员。
        order.setStatus(0);
        orderMapper.insert(order);
        addRecord(event.getTenantId(), order.getId(), "auto_create", "系统",
                "告警事件[" + event.getEventType() + "]自动生成联系单，等待管理员派单");

        log.info("告警事件[{}]自动生成工单[{}]，等待管理员手动派单", event.getId(), order.getOrderNo());
        pushOrder(order, "auto_create");
        return order.getId();
    }

    /**
     * 设备恢复事件：同一设备未完成工单自动标记「已自动恢复」（方案9.1）
     */
    @Transactional(rollbackFor = Exception.class)
    public void handleRecover(EventRecord event) {
        // 【加固】① 显式附加 tenant_id = event.tenantId：本方法在 @EventListener 异步线程执行，无登录租户上下文，
        //    TenantLine 拦截器会跳过租户过滤，若不显式加租户条件，会把其他租户的同设备未完成工单全部置为"已自动恢复"（跨租户篡改）；
        // ② deviceIp 为空时直接返回：eq(null) 会被 MyBatis-Plus 忽略变成"匹配全部未完成工单"，
        //    此前会导致一次恢复事件把所有租户所有未完成工单全部误归档。
        if (!StringUtils.hasText(event.getDeviceIp())) {
            log.warn("恢复事件[{}]缺少设备 IP，跳过工单自动归档", event.getId());
            return;
        }
        List<WorkOrder> orders = orderMapper.selectList(new LambdaQueryWrapper<WorkOrder>()
                .eq(WorkOrder::getTenantId, event.getTenantId())
                .eq(WorkOrder::getDeviceIp, event.getDeviceIp())
                .in(WorkOrder::getStatus, 0, 1, 2)
                .orderByAsc(WorkOrder::getId));
        for (WorkOrder order : orders) {
            order.setStatus(5);
            orderMapper.updateById(order);
            addRecord(event.getTenantId(), order.getId(), "recover", "系统", "设备恢复，工单自动标记为已自动恢复（不再派单）");
            log.info("工单[{}]设备恢复自动归档", order.getOrderNo());
            pushOrder(order, "recover");
        }
    }

    // ==================== 报修派单闭环 ====================

    /**
     * 报修派单（兼容旧调用，不修改故障描述）
     */
    @Transactional(rollbackFor = Exception.class)
    public void dispatch(Long id, Long repairerId, String remark) {
        dispatch(id, repairerId, remark, null);
    }

    /**
     * 报修派单：选择维修人员 → 可同时修订故障描述 → 更新工单 → 自动通知（通知由 WorkOrderNotifier 在事务提交后发送）
     * description 为空（未传或纯空白）时保留原故障描述，兼容旧客户端。
     */
    @Transactional(rollbackFor = Exception.class)
    public void dispatch(Long id, Long repairerId, String remark, String description) {
        WorkOrder order = checkTenantOrder(id);
        if (order.getStatus() != 0) {
            throw new ServiceException(500, "仅待处理状态可报修派单");
        }
        Repairer repairer = repairerMapper.selectById(repairerId);
        if (repairer == null || repairer.getStatus() == null || repairer.getStatus() != 1) {
            throw new ServiceException(500, "维修人员不存在或不在岗");
        }
        // 【跨租户加固】派单人与工单必须同租户：防止超管把 A 租户工单派给 B 租户维修人员，
        // 导致维修人员在 H5 端因租户隔离看不到工单。
        if (!order.getTenantId().equals(repairer.getTenantId())) {
            throw new ServiceException(500, "维修人员与工单不属于同一租户，请重新选择");
        }
        validateRepairerAccount(repairer);
        // 1. 更新工单
        order.setStatus(1);
        order.setRepairerId(repairerId);
        order.setRepairerName(repairer.getName());
        order.setDispatchTime(LocalDateTime.now());
        order.setRemark(StringUtils.hasText(remark) ? remark : order.getRemark());
        boolean descriptionUpdated = false;
        if (StringUtils.hasText(description)) {
            String normalizedDescription = description.trim();
            if (normalizedDescription.length() > 500) {
                throw new ServiceException(500, "故障描述不能超过500字");
            }
            if (!normalizedDescription.equals(order.getDescription())) {
                order.setDescription(normalizedDescription);
                descriptionUpdated = true;
            }
        }
        orderMapper.updateById(order);
        addRecord(SecurityUtils.getTenantId(), order.getId(), "dispatch", currentUsername(),
                "报修派单 → " + repairer.getName()
                        + (StringUtils.hasText(remark) ? "，说明：" + remark : "")
                        + (descriptionUpdated ? "，已更新故障描述" : ""));

        // 2. 自动通知维修人员（经外部消息平台 sceneCode=WORK_ORDER_DISPATCH）
        // 【加固】通知移出数据库事务：事务提交后再发送；无活动事务（纯单测/直调）时直接执行。
        // notifyRepairer 已标 @Async("eventExecutor")，afterCommit 内仅把任务提交到线程池，不阻塞派单接口。
        Runnable notifyTask = () -> {
            try {
                notifier.notifyRepairer(order, repairer);
            } catch (Exception e) {
                log.error("工单[{}]派单通知发送失败（不影响工单状态）: {}", order.getOrderNo(), e.getMessage());
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    notifyTask.run();
                }
            });
        } else {
            notifyTask.run();
        }
        pushOrder(order, "dispatch");
    }

    /**
     * 维修开始（维修人员接单后进入维修中）
     */
    @Transactional(rollbackFor = Exception.class)
    public void repairStart(Long id) {
        WorkOrder order = checkTenantOrder(id);
        if (order.getStatus() != 1) {
            throw new ServiceException(500, "仅已派单状态可开始维修");
        }
        order.setStatus(2);
        order.setRepairStartTime(LocalDateTime.now());
        orderMapper.updateById(order);
        addRecord(SecurityUtils.getTenantId(), order.getId(), "repair_start", currentUsername(), "开始维修");
        pushOrder(order, "repair_start");
    }

    /**
     * 完工：回填维修结果。
     * 若租户已发布“工单完工验收”流程（work_order_accept），完工不直接置为已完成，
     * 而是发起审批并保持“维修中（待验收）”，审批通过后由监听器置为已完成；
     * 未发布该流程的租户保持原有直接完工逻辑（向后兼容）。
     *
     * @return 验收审批单；直接完工时返回 null
     */
    @Transactional(rollbackFor = Exception.class)
    public ApprovalBill complete(Long id, String repairResult) {
        return complete(id, repairResult, null);
    }

    @Transactional(rollbackFor = Exception.class)
    public ApprovalBill complete(Long id, String repairResult, String repairPhotos) {
        WorkOrder order = checkTenantOrder(id);
        if (order.getStatus() != 1 && order.getStatus() != 2) {
            throw new ServiceException(500, "仅已派单/维修中状态可完工");
        }
        boolean needAccept = workflowService.hasPublishedFlow(FLOW_WORKORDER_ACCEPT, order.getTenantId());
        if (needAccept) {
            ApprovalBill pending = approvalBillMapper.selectOne(new LambdaQueryWrapper<ApprovalBill>()
                    .eq(ApprovalBill::getBizType, BIZ_WORKORDER_ACCEPT)
                    .eq(ApprovalBill::getBizId, order.getOrderNo())
                    .eq(ApprovalBill::getApprovalStatus, WorkflowService.STATUS_PROCESSING)
                    .orderByDesc(ApprovalBill::getId)
                    .last("limit 1"));
            if (pending != null) {
                throw new ServiceException("该工单已提交验收，请等待审批（审批单 #" + pending.getId() + "）");
            }
            order.setRepairResult(repairResult);
            order.setRepairPhotos(repairPhotos);
            order.setRepairEndTime(LocalDateTime.now());
            if (order.getRepairStartTime() == null) {
                order.setRepairStartTime(LocalDateTime.now());
            }
            order.setRemark("完工待验收");
            orderMapper.updateById(order);
            addRecord(SecurityUtils.getTenantId(), order.getId(), "complete_submit", currentUsername(),
                    "完工提交验收：" + (StringUtils.hasText(repairResult) ? repairResult : "维修完成"));
            pushOrder(order, "complete_submit");
            ApprovalBill bill = workflowService.start(FLOW_WORKORDER_ACCEPT, BIZ_WORKORDER_ACCEPT,
                    order.getOrderNo(), "工单完工验收 #" + order.getOrderNo());
            log.info("工单完工已提交验收 orderId={} orderNo={} billId={}", order.getId(), order.getOrderNo(), bill.getId());
            return bill;
        }
        order.setStatus(3);
        order.setRepairResult(repairResult);
        order.setRepairPhotos(repairPhotos);
        order.setRepairEndTime(LocalDateTime.now());
        if (order.getRepairStartTime() == null) {
            order.setRepairStartTime(LocalDateTime.now());
        }
        orderMapper.updateById(order);
        addRecord(SecurityUtils.getTenantId(), order.getId(), "complete", currentUsername(), "完工：" + (StringUtils.hasText(repairResult) ? repairResult : "维修完成"));
        pushOrder(order, "complete");
        return null;
    }

    /**
     * 完工验收审批结果回调（由 WorkOrderAcceptanceListener 调用）
     * 通过 → 工单置为已完成；驳回 → 回到维修中并记录驳回意见，可重新提交完工。
     */
    @Transactional(rollbackFor = Exception.class)
    public void onAcceptance(String orderNo, boolean pass, String comment) {
        if (!StringUtils.hasText(orderNo)) {
            return;
        }
        WorkOrder order = orderMapper.selectOne(new LambdaQueryWrapper<WorkOrder>()
                .eq(WorkOrder::getOrderNo, orderNo).last("limit 1"));
        if (order == null) {
            log.warn("完工验收回调未找到工单 orderNo={}", orderNo);
            return;
        }
        Long tenantId = order.getTenantId();
        if (pass) {
            order.setStatus(3);
            if (order.getRepairEndTime() == null) {
                order.setRepairEndTime(LocalDateTime.now());
            }
            order.setRemark("验收通过");
            orderMapper.updateById(order);
            addRecord(tenantId, order.getId(), "accept_pass", currentUsername(), "验收通过：" + (StringUtils.hasText(comment) ? comment : "维修结果确认"));
            pushOrder(order, "accept_pass");
        } else {
            // 驳回：保持维修中（允许维修人员重新提交完工），仅记录驳回意见
            order.setStatus(2);
            order.setRemark("验收驳回：" + (StringUtils.hasText(comment) ? comment : "维修结果未通过"));
            orderMapper.updateById(order);
            addRecord(tenantId, order.getId(), "accept_reject", currentUsername(), "验收驳回：" + (StringUtils.hasText(comment) ? comment : "请重新处理"));
            pushOrder(order, "accept_reject");
        }
        log.info("工单验收结果同步 orderNo={} pass={} status={}", orderNo, pass, order.getStatus());
    }

    /**
     * 关闭工单（管理员自行处理/无需维修）
     */
    @Transactional(rollbackFor = Exception.class)
    public void close(Long id, String remark) {
        WorkOrder order = checkTenantOrder(id);
        if (order.getStatus() != 0 && order.getStatus() != 5) {
            throw new ServiceException(500, "仅待处理/已自动恢复状态可关闭");
        }
        order.setStatus(4);
        orderMapper.updateById(order);
        addRecord(SecurityUtils.getTenantId(), order.getId(), "close", currentUsername(), "关闭工单：" + (StringUtils.hasText(remark) ? remark : "管理员自行处理，无需维修"));
        pushOrder(order, "close");
    }

    // ==================== 内部 ====================

    /**
     * 派单前校验维修员是否拥有可登录账号。
     * 存量 type=0 且未绑定账号的档案保留可派，避免历史工单无法流转。
     */
    void validateRepairerAccount(Repairer repairer) {
        if (repairer.getUserId() != null) {
            SysUser user = sysUserMapper.selectById(repairer.getUserId());
            if (user == null) {
                throw new ServiceException(500, "维修人员账号不存在，请重新选择");
            }
            if (user.getStatus() == null || user.getStatus() != 1) {
                throw new ServiceException(500, "该维修人员账号已被禁用，无法接单");
            }
        }
        if (repairer.getRepairerType() != null
                && repairer.getRepairerType() == 2
                && repairer.getUserId() == null) {
            throw new ServiceException(500,
                    "该外聘维修人员未绑定登录账号，无法 H5 接单，请先补建账号");
        }
    }

    /**
     * 工单变更实时推送（前端工单列表/大屏看板刷新）
     */
    private void pushOrder(WorkOrder order, String action) {
        try {
            PushWebSocketHandler.broadcast("order", Map.of(
                    "orderId", order.getId(), "orderNo", order.getOrderNo(),
                    "deviceName", order.getDeviceName() == null ? "" : order.getDeviceName(),
                    "status", order.getStatus(), "action", action));
        } catch (Exception ignored) {
            // 推送失败不影响主流程
        }
    }

    private WorkOrder checkTenantOrder(Long id) {
        WorkOrder order = orderMapper.selectById(id);
        if (order == null) {
            throw new ServiceException(500, "工单不存在");
        }
        // 【加固】显式租户校验：非超管只能操作本租户工单。
        // selectById 依赖 TenantLine 拦截器自动附加 tenant_id，但未登录/异步线程等无租户上下文时拦截器会跳过，
        // 必须在此显式校验，防止跨租户篡改他人工单（如越权派单/关闭其他租户工单）。
        // tenantId 为 null 属于脏数据，一并按越权拦截（防空指针也防无租户数据被任意操作）。
        if (!SecurityUtils.isSuperAdmin()
                && (order.getTenantId() == null || !order.getTenantId().equals(SecurityUtils.getTenantId()))) {
            throw new ServiceException(ResultCode.FORBIDDEN);
        }
        return order;
    }

    private void addRecord(Long tenantId, Long orderId, String action, String operator, String content) {
        WorkOrderRecord record = new WorkOrderRecord();
        record.setTenantId(tenantId);
        record.setOrderId(orderId);
        record.setAction(action);
        record.setOperator(operator);
        record.setContent(content);
        recordMapper.insert(record);
    }

    /**
     * 生成工单业务编号（v1.7.0 缩短并前置租户段）。
     *
     * <p>格式：{@code {租户ID}-WO{yyMMdd}{4位日内序列}}，例：租户 34 在 2026-12-13 第 1 单 → {@code 34-WO2612130001}。
     * <ul>
     *   <li>租户段取 sys_tenant 主键 tenant_id 并置于最前，跨租户编号天然不重复，与唯一索引 uk_order_no(tenant_id, order_no) 对齐；</li>
     *   <li>Redis INCR 原子发号、多实例安全；发号前以数据库当天已用最大号为下限校准 Redis，避免 Redis key 丢失/重置后撞号；</li>
     *   <li>Redis 不可用时降级为 4 位随机后缀，并在 insert 前按 (tenant_id, order_no) 查库去重，最多重试 {@value #ORDER_NO_MAX_RETRY} 次；</li>
     *   <li>历史 20 位编号（WO+yyyyMMddHHmmss+4位随机）不迁移，新老格式共存；前端、短信模板变量、审批 bizId、备件关联均按字符串透传，不解析格式。</li>
     * </ul>
     */
    private String generateOrderNo(Long tenantId) {
        String tenantPart = tenantId == null ? "0" : tenantId.toString();
        String day = LocalDateTime.now().format(ORDER_DAY_FMT);
        long dbMax = maxOrderSeqFromDb(tenantId, day);
        for (int attempt = 1; attempt <= ORDER_NO_MAX_RETRY; attempt++) {
            long seq = nextOrderSeq(tenantId, day, dbMax);
            String orderNo = tenantPart + "-WO" + day + String.format("%04d", seq);
            Long exists = orderMapper.selectCount(new LambdaQueryWrapper<WorkOrder>()
                    .eq(WorkOrder::getTenantId, tenantId)
                    .eq(WorkOrder::getOrderNo, orderNo));
            if (exists == null || exists == 0L) {
                return orderNo;
            }
            log.warn("工单编号[{}]已存在，第 {} 次重新发号（tenantId={}）", orderNo, attempt, tenantId);
            // 极端并发或库中已有更多号时，以最新数据库最大号为下限再校准
            dbMax = Math.max(dbMax, maxOrderSeqFromDb(tenantId, day));
            long currentSeq = parseOrderSeq(orderNo, tenantPart + "-WO" + day);
            if (currentSeq > dbMax) {
                dbMax = currentSeq;
            }
        }
        throw new ServiceException(500, "工单编号生成冲突，请稍后重试");
    }

    /**
     * 取租户当日下一个序号：优先执行 Lua 脚本（按数据库最大号校准下限 + INCR，key 无 TTL 时补 48h）；
     * Redis 异常时降级为 4 位随机数。
     */
    private long nextOrderSeq(Long tenantId, String day, long floor) {
        String key = ORDER_SEQ_PREFIX + tenantId + ":" + day;
        try {
            Long seq = redisTemplate.execute(NEXT_ORDER_SEQ_SCRIPT, List.of(key),
                    String.valueOf(floor), String.valueOf(Duration.ofHours(ORDER_SEQ_TTL_HOURS).getSeconds()));
            if (seq != null && seq > 0L) {
                return seq;
            }
        } catch (Exception e) {
            log.warn("工单编号序列 Redis 发号失败，降级随机后缀 key={}: {}", key, e.getMessage());
        }
        return ThreadLocalRandom.current().nextInt(1000, 10000);
    }

    /**
     * 查询租户当天已有工单编号的最大 4 位日内序号（无记录或异常时返回 0），用于校准 Redis 序列下限。
     */
    private long maxOrderSeqFromDb(Long tenantId, String day) {
        String prefix = (tenantId == null ? "0" : tenantId) + "-WO" + day;
        try {
            List<WorkOrder> latest = orderMapper.selectList(new LambdaQueryWrapper<WorkOrder>()
                    .eq(WorkOrder::getTenantId, tenantId)
                    .likeRight(WorkOrder::getOrderNo, prefix)
                    .orderByDesc(WorkOrder::getOrderNo)
                    .last("LIMIT 1"));
            if (latest != null && !latest.isEmpty()) {
                return parseOrderSeq(latest.get(0).getOrderNo(), prefix);
            }
        } catch (Exception e) {
            log.warn("查询工单当日最大编号失败（tenantId={}，day={}）: {}", tenantId, day, e.getMessage());
        }
        return 0L;
    }

    private long parseOrderSeq(String orderNo, String prefix) {
        if (orderNo == null || !orderNo.startsWith(prefix)) {
            return 0L;
        }
        String suffix = orderNo.substring(prefix.length());
        if (suffix.isEmpty() || suffix.length() > 9 || !suffix.chars().allMatch(Character::isDigit)) {
            return 0L;
        }
        try {
            return Long.parseLong(suffix);
        } catch (NumberFormatException e) {
            return 0L;
        }
    }

    /** 当前登录用户名（未登录返回系统） */
    private String currentUsername() {
        try {
            if (SecurityUtils.isAuthenticated() && SecurityUtils.getLoginUser() != null
                    && StringUtils.hasText(SecurityUtils.getLoginUser().getUsername())) {
                return SecurityUtils.getLoginUser().getUsername();
            }
        } catch (Exception ignored) {
        }
        return "系统";
    }
}
