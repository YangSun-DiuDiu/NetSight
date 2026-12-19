package com.netsight.modules.workorder.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.netsight.common.core.PageResult;
import com.netsight.common.core.R;
import com.netsight.common.exception.ServiceException;
import com.netsight.framework.security.LoginUser;
import com.netsight.framework.security.SecurityUtils;
import com.netsight.modules.workorder.constant.WorkOrderStatus;
import com.netsight.modules.workorder.entity.Repairer;
import com.netsight.modules.workorder.entity.WorkOrder;
import com.netsight.modules.workorder.mapper.WorkOrderMapper;
import com.netsight.modules.workorder.service.MobileWorkOrderViewService;
import com.netsight.modules.workorder.service.RepairerService;
import com.netsight.modules.workorder.service.WorkOrderService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 移动端工单派单控制器（H5 / 安卓 WebView 壳共用）。
 * 面向具备派单权限的管理员：查看待派单列表、工单摘要与同租户在岗维修人员，提交派单。
 * 派单核心逻辑统一复用 {@link WorkOrderService#dispatch}，与 PC 端保持完全一致。
 */
@RestController
@RequestMapping("/m/dispatch")
@RequiredArgsConstructor
public class MobileDispatchController {

    private static final String DISPATCH_PERMISSION = "workorder:order:dispatch";
    private static final String DISPATCH_EXPR =
            "hasRole('super_admin') or hasAuthority('workorder:order:dispatch')";

    private final WorkOrderMapper orderMapper;
    private final RepairerService repairerService;
    private final WorkOrderService workOrderService;
    private final MobileWorkOrderViewService workOrderViewService;

    /**
     * 首页入口摘要：所有已登录用户可调用，无派单权限返回 canDispatch=false，
     * 避免维修人员打开工作台时因 403 产生报错。
     */
    @GetMapping("/summary")
    public R<Map<String, Object>> summary() {
        boolean canDispatch = hasDispatchPermission();
        Map<String, Object> result = new HashMap<>();
        result.put("canDispatch", canDispatch);
        result.put("pendingCount", canDispatch
                ? orderMapper.selectCount(new LambdaQueryWrapper<WorkOrder>().eq(WorkOrder::getStatus, 0))
                : 0L);
        return R.ok(result);
    }

    /**
     * 待派单工单分页列表：仅 status=0（待处理），支持按工单号 / 设备名称 / 设备 IP 搜索。
     */
    @PreAuthorize(DISPATCH_EXPR)
    @GetMapping("/list")
    public R<PageResult<WorkOrder>> list(@RequestParam(defaultValue = "1") long pageNum,
                                         @RequestParam(defaultValue = "10") long pageSize,
                                         @RequestParam(required = false) String keyword) {
        long safePageNum = Math.max(pageNum, 1);
        long safePageSize = Math.min(Math.max(pageSize, 1), 50);
        String search = StringUtils.hasText(keyword) ? keyword.trim() : null;
        Page<WorkOrder> page = new Page<>(safePageNum, safePageSize);
        LambdaQueryWrapper<WorkOrder> wrapper = new LambdaQueryWrapper<WorkOrder>()
                .eq(WorkOrder::getStatus, 0)
                .and(StringUtils.hasText(search), q -> q
                        .like(WorkOrder::getOrderNo, search)
                        .or().like(WorkOrder::getDeviceName, search)
                        .or().like(WorkOrder::getDeviceIp, search))
                .orderByDesc(WorkOrder::getId);
        Page<WorkOrder> result = orderMapper.selectPage(page, wrapper);
        List<WorkOrder> records = result.getRecords();
        workOrderViewService.enrichOrders(records);
        for (WorkOrder order : records) {
            order.setStatusText(WorkOrderStatus.textOf(order.getStatus()));
        }
        return R.ok(PageResult.of(result.getTotal(), records));
    }

    /**
     * 派单页数据：工单摘要 + 处理记录 + 同租户在岗维修人员选项。
     * 同一租户校验由 WorkOrderService.detail 完成。
     */
    @PreAuthorize(DISPATCH_EXPR)
    @GetMapping("/{id}")
    public R<Map<String, Object>> detail(@PathVariable Long id) {
        Map<String, Object> result = workOrderService.detail(id);
        Object orderObj = result.get("order");
        if (orderObj instanceof WorkOrder) {
            WorkOrder order = (WorkOrder) orderObj;
            workOrderViewService.enrichOrders(java.util.Collections.singletonList(order));
            order.setStatusText(WorkOrderStatus.textOf(order.getStatus()));
        }
        List<Repairer> repairers = repairerService.listOptions(id);
        result.put("repairers", repairers);
        return R.ok(result);
    }

    /**
     * 提交派单：故障描述可编辑，维修人员必须为同租户在岗人员。
     * Body: {"repairerId": 2, "description": "故障描述", "remark": "补充说明"}
     */
    @PreAuthorize(DISPATCH_EXPR)
    @PostMapping("/{id}")
    public R<Void> dispatch(@PathVariable Long id, @RequestBody Map<String, Object> body) {
        if (body == null) {
            throw new ServiceException(500, "派单参数不能为空");
        }
        Long repairerId = parseLong(body.get("repairerId"));
        if (repairerId == null) {
            throw new ServiceException(500, "请选择维修人员");
        }
        String description = body.get("description") == null ? null : String.valueOf(body.get("description"));
        if (!StringUtils.hasText(description)) {
            throw new ServiceException(500, "请填写故障描述");
        }
        String remark = body.get("remark") == null ? null : String.valueOf(body.get("remark"));
        workOrderService.dispatch(id, repairerId, remark, description);
        return R.ok("已派单并通知维修人员", null);
    }

    /**
     * 当前登录用户是否具备派单权限：超管角色 / 超管标记 / 拥有派单权限（或全权限通配符）。
     */
    boolean hasDispatchPermission() {
        if (!SecurityUtils.isAuthenticated()) {
            return false;
        }
        LoginUser user = SecurityUtils.getLoginUser();
        if (Boolean.TRUE.equals(user.getIsSuperAdmin())) {
            return true;
        }
        Set<String> roles = user.getRoles();
        if (roles != null && (roles.contains("super_admin") || roles.contains("ROLE_super_admin"))) {
            return true;
        }
        Set<String> permissions = user.getPermissions();
        return permissions != null
                && (permissions.contains("*:*:*") || permissions.contains(DISPATCH_PERMISSION));
    }

    private Long parseLong(Object value) {
        if (value == null) {
            return null;
        }
        String text = String.valueOf(value).trim();
        if (text.isEmpty()) {
            return null;
        }
        try {
            return Long.valueOf(text);
        } catch (NumberFormatException e) {
            throw new ServiceException(500, "维修人员参数不合法");
        }
    }
}