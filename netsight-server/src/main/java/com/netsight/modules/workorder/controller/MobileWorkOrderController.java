package com.netsight.modules.workorder.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.netsight.common.core.PageResult;
import com.netsight.common.core.R;
import com.netsight.common.exception.ServiceException;
import com.netsight.framework.security.SecurityUtils;
import com.netsight.modules.spare.entity.SparePart;
import com.netsight.modules.spare.mapper.SparePartMapper;
import com.netsight.modules.workorder.constant.WorkOrderStatus;
import com.netsight.modules.workflow.entity.ApprovalBill;
import com.netsight.modules.workflow.mapper.ApprovalBillMapper;
import com.netsight.modules.workflow.service.WorkflowService;
import com.netsight.modules.workorder.entity.Repairer;
import com.netsight.modules.workorder.entity.WorkOrder;
import com.netsight.modules.workorder.entity.WorkOrderPart;
import com.netsight.modules.workorder.entity.WorkOrderRecord;
import com.netsight.modules.workorder.mapper.WorkOrderMapper;
import com.netsight.modules.workorder.mapper.WorkOrderPartMapper;
import com.netsight.modules.workorder.mapper.WorkOrderRecordMapper;
import com.netsight.modules.workorder.service.MobileWorkOrderViewService;
import com.netsight.modules.workorder.service.RepairerAccountResolver;
import com.netsight.modules.workorder.service.WorkOrderService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 移动端工单控制器（维修人员 H5 专用）
 * 维修人员通过手机号登录后，查看派给自己的工单、开始维修、上传照片、领用备件、完工提交
 */
@Slf4j
@RestController
@RequestMapping("/m/order")
@RequiredArgsConstructor
public class MobileWorkOrderController {

    private final WorkOrderMapper orderMapper;
    private final WorkOrderRecordMapper recordMapper;
    private final WorkOrderPartMapper orderPartMapper;
    private final RepairerAccountResolver repairerAccountResolver;
    private final SparePartMapper sparePartMapper;
    private final WorkOrderService workOrderService;
    private final ApprovalBillMapper approvalBillMapper;
    private final MobileWorkOrderViewService workOrderViewService;

    /**
     * 当前登录用户对应的维修人员（统一走 RepairerAccountResolver：
     * JWT repairerId → userId → 存量手机号）
     */
    Repairer currentRepairer() {
        return repairerAccountResolver.resolve(SecurityUtils.getLoginUser());
    }

    /**
     * 待验收标注：status=2 且存在审批中的完工验收单（work_order_accept）时，
     * 状态文案追加“（待验收）”，与 PC 端工单列表口径保持一致。
     */
    private void fillPendingAcceptText(List<WorkOrder> orders) {
        if (orders == null || orders.isEmpty()) {
            return;
        }
        List<String> orderNos = orders.stream().map(WorkOrder::getOrderNo).collect(Collectors.toList());
        Set<String> pendingNos = approvalBillMapper.selectList(new LambdaQueryWrapper<ApprovalBill>()
                        .eq(ApprovalBill::getBizType, WorkOrderService.BIZ_WORKORDER_ACCEPT)
                        .eq(ApprovalBill::getApprovalStatus, WorkflowService.STATUS_PROCESSING)
                        .in(ApprovalBill::getBizId, orderNos))
                .stream().map(ApprovalBill::getBizId).collect(Collectors.toSet());
        orders.forEach(o -> {
            String text = WorkOrderStatus.textOf(o.getStatus());
            if (o.getStatus() != null && o.getStatus() == 2 && pendingNos.contains(o.getOrderNo())) {
                text = text + "（待验收）";
            }
            o.setStatusText(text);
        });
    }

    /**
     * 我的工单列表（按状态筛选）
     * GET /m/order/my-list?status=1&pageNum=1&pageSize=10
     */
    @GetMapping("/my-list")
    public R<PageResult<WorkOrder>> myList(@RequestParam(required = false) Integer status,
                                            @RequestParam(defaultValue = "1") long pageNum,
                                            @RequestParam(defaultValue = "10") long pageSize) {
        Repairer repairer = currentRepairer();
        Page<WorkOrder> page = new Page<>(pageNum, pageSize);
        LambdaQueryWrapper<WorkOrder> wrapper = new LambdaQueryWrapper<WorkOrder>()
                .eq(WorkOrder::getRepairerId, repairer.getId())
                .eq(status != null, WorkOrder::getStatus, status)
                .orderByDesc(WorkOrder::getId);
        Page<WorkOrder> result = orderMapper.selectPage(page, wrapper);

        // 填充状态文本（含“待验收”标注，对齐 PC 列表口径）
        fillPendingAcceptText(result.getRecords());
        workOrderViewService.enrichOrders(result.getRecords());

        return R.ok(PageResult.of(result.getTotal(), result.getRecords()));
    }

    /**
     * 我的工单统计（顶部Tab数字）
     */
    @GetMapping("/my-stats")
    public R<Map<String, Object>> myStats() {
        Repairer repairer = currentRepairer();
        Map<String, Object> stats = new HashMap<>();
        stats.put("dispatched", orderMapper.selectCount(new LambdaQueryWrapper<WorkOrder>()
                .eq(WorkOrder::getRepairerId, repairer.getId()).eq(WorkOrder::getStatus, 1)));
        stats.put("repairing", orderMapper.selectCount(new LambdaQueryWrapper<WorkOrder>()
                .eq(WorkOrder::getRepairerId, repairer.getId()).eq(WorkOrder::getStatus, 2)));
        stats.put("completed", orderMapper.selectCount(new LambdaQueryWrapper<WorkOrder>()
                .eq(WorkOrder::getRepairerId, repairer.getId()).eq(WorkOrder::getStatus, 3)));
        return R.ok(stats);
    }

    /**
     * 工单详情（含处理记录 + 备件）
     */
    @GetMapping("/{id}")
    public R<Map<String, Object>> detail(@PathVariable Long id) {
        Repairer repairer = currentRepairer();
        WorkOrder order = orderMapper.selectById(id);
        if (order == null || !order.getRepairerId().equals(repairer.getId())) {
            throw new ServiceException(500, "工单不存在或不属于当前维修人员");
        }
        Map<String, Object> result = new HashMap<>();
        fillPendingAcceptText(Collections.singletonList(order));
        workOrderViewService.enrichOrders(Collections.singletonList(order));
        result.put("order", order);
        result.put("records", recordMapper.selectList(new LambdaQueryWrapper<WorkOrderRecord>()
                .eq(WorkOrderRecord::getOrderId, id).orderByAsc(WorkOrderRecord::getId)));
        result.put("parts", orderPartMapper.selectList(new LambdaQueryWrapper<WorkOrderPart>()
                .eq(WorkOrderPart::getOrderId, id)));
        return R.ok(result);
    }

    /**
     * 开始维修（已派单 → 维修中）
     */
    @PostMapping("/{id}/start")
    @Transactional(rollbackFor = Exception.class)
    public R<Void> start(@PathVariable Long id) {
        Repairer repairer = currentRepairer();
        WorkOrder order = orderMapper.selectById(id);
        if (order == null || !order.getRepairerId().equals(repairer.getId())) {
            throw new ServiceException(500, "工单不存在或不属于当前维修人员");
        }
        if (order.getStatus() != 1) {
            throw new ServiceException(500, "仅已派单状态可开始维修");
        }
        order.setStatus(2);
        order.setRepairStartTime(LocalDateTime.now());
        orderMapper.updateById(order);
        addRecord(order, "repair_start", repairer.getName(), "开始维修");
        return R.ok("已开始维修", null);
    }

    /**
     * 完工提交（维修中 → 已完成）
     * Body: {"repairResult":"...","photos":["url1","url2"],"parts":[{"partId":1,"quantity":1}]}
     */
    @PostMapping("/{id}/complete")
    @Transactional(rollbackFor = Exception.class)
    public R<Map<String, Object>> complete(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        Repairer repairer = currentRepairer();
        WorkOrder order = orderMapper.selectById(id);
        if (order == null || !order.getRepairerId().equals(repairer.getId())) {
            throw new ServiceException(500, "工单不存在或不属于当前维修人员");
        }
        if (order.getStatus() != 1 && order.getStatus() != 2) {
            throw new ServiceException(500, "仅已派单/维修中状态可完工");
        }

        String repairResult = body.get("repairResult") == null ? null : String.valueOf(body.get("repairResult"));
        if (!StringUtils.hasText(repairResult)) {
            throw new ServiceException(500, "维修结果不能为空");
        }

        // 照片校验
        Object photosObj = body.get("photos");
        if (photosObj == null || ((List<?>) photosObj).isEmpty()) {
            throw new ServiceException(500, "请至少上传一张维修照片");
        }
        String photosJson = toJsonArray(photosObj);

        // 复用工单服务统一完工分支：已发布验收流程则发起审批并保持“待验收”，未发布则直接完工。
        // 不再在移动端内联置为已完成，避免绕过完工验收审批。
        ApprovalBill bill = workOrderService.complete(id, repairResult, photosJson);
        Map<String, Object> data = new HashMap<>();
        if (bill != null) {
            // accepted=true：已发起完工验收审批，工单保持“维修中（待验收）”
            data.put("accepted", true);
            return R.ok("已提交完工验收，等待审批（审批单 #" + bill.getId() + "）", data);
        }
        // accepted=false：未配置验收流程，工单直接置为已完成
        data.put("accepted", false);
        return R.ok("工单已完成", data);
    }

    /**
     * 可领用备件列表（当前租户有库存的）
     */
    @GetMapping("/parts")
    public R<List<SparePart>> parts() {
        List<SparePart> list = sparePartMapper.selectList(new LambdaQueryWrapper<SparePart>()
                .gt(SparePart::getQuantity, 0)
                .orderByAsc(SparePart::getPartType));
        return R.ok(list);
    }

    private void addRecord(WorkOrder order, String action, String operator, String content) {
        WorkOrderRecord record = new WorkOrderRecord();
        record.setTenantId(order.getTenantId());
        record.setOrderId(order.getId());
        record.setAction(action);
        record.setOperator(operator);
        record.setContent(content);
        recordMapper.insert(record);
    }

    private String toJsonArray(Object obj) {
        if (!(obj instanceof List)) return "[]";
        List<?> list = (List<?>) obj;
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(",");
            sb.append("\"").append(String.valueOf(list.get(i)).replace("\"", "\\\"")).append("\"");
        }
        sb.append("]");
        return sb.toString();
    }
}
