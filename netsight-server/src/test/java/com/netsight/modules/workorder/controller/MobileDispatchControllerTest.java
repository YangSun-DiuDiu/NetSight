package com.netsight.modules.workorder.controller;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.netsight.common.core.PageResult;
import com.netsight.common.core.R;
import com.netsight.common.exception.ServiceException;
import com.netsight.framework.security.LoginUser;
import com.netsight.modules.workorder.entity.Repairer;
import com.netsight.modules.workorder.entity.WorkOrder;
import com.netsight.modules.workorder.mapper.WorkOrderMapper;
import com.netsight.modules.workorder.service.MobileWorkOrderViewService;
import com.netsight.modules.workorder.service.RepairerService;
import com.netsight.modules.workorder.service.WorkOrderService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MobileDispatchControllerTest {

    @Mock private WorkOrderMapper orderMapper;
    @Mock private RepairerService repairerService;
    @Mock private WorkOrderService workOrderService;
    @Mock private MobileWorkOrderViewService workOrderViewService;

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private MobileDispatchController controller() {
        return new MobileDispatchController(orderMapper, repairerService, workOrderService, workOrderViewService);
    }

    private void login(Set<String> roles, Set<String> permissions, boolean superAdmin) {
        LoginUser user = new LoginUser();
        user.setUserId(89L);
        user.setTenantId(34L);
        user.setRoles(roles);
        user.setPermissions(permissions);
        user.setIsSuperAdmin(superAdmin);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }

    @Test
    void summaryWithoutDispatchPermissionSkipsPendingCount() {
        login(Set.of("repairer"), Set.of("workorder:order:list"), false);

        Map<String, Object> data = controller().summary().getData();

        assertEquals(Boolean.FALSE, data.get("canDispatch"));
        assertEquals(0L, data.get("pendingCount"));
        verify(orderMapper, never()).selectCount(any());
    }

    @Test
    void summaryWithDispatchPermissionReturnsPendingCount() {
        login(Set.of("tenant_admin"), Set.of("workorder:order:dispatch"), false);
        when(orderMapper.selectCount(any())).thenReturn(3L);

        Map<String, Object> data = controller().summary().getData();

        assertEquals(Boolean.TRUE, data.get("canDispatch"));
        assertEquals(3L, data.get("pendingCount"));
    }

    @Test
    void listEnrichesPendingOrdersAndSetsStatusText() {
        login(Set.of("tenant_admin"), Set.of("workorder:order:dispatch"), false);
        WorkOrder order = new WorkOrder();
        order.setId(10L);
        order.setStatus(0);
        when(orderMapper.selectPage(any(Page.class), any(Wrapper.class))).thenAnswer(inv -> {
            Page<WorkOrder> page = inv.getArgument(0);
            page.setRecords(new ArrayList<>(Collections.singletonList(order)));
            page.setTotal(1L);
            return page;
        });

        PageResult<WorkOrder> page = controller().list(1, 10, " 设备 ").getData();

        assertEquals(1L, page.getTotal());
        assertEquals("待处理", page.getRows().get(0).getStatusText());
        verify(workOrderViewService).enrichOrders(Collections.singletonList(order));
    }

    @Test
    void detailEnrichesOrderAndReturnsRepairerOptions() {
        login(Set.of("tenant_admin"), Set.of("workorder:order:dispatch"), false);
        WorkOrder order = new WorkOrder();
        order.setId(10L);
        order.setStatus(0);
        order.setTenantId(34L);
        Map<String, Object> detail = new HashMap<>();
        detail.put("order", order);
        detail.put("records", Collections.emptyList());
        when(workOrderService.detail(10L)).thenReturn(detail);
        List<Repairer> repairers = Collections.singletonList(new Repairer());
        when(repairerService.listOptions(10L)).thenReturn(repairers);

        Map<String, Object> data = controller().detail(10L).getData();

        assertSame(order, data.get("order"));
        assertEquals("待处理", order.getStatusText());
        assertSame(repairers, data.get("repairers"));
        verify(workOrderViewService).enrichOrders(Collections.singletonList(order));
    }

    @Test
    void dispatchDelegatesToWorkOrderService() {
        login(Set.of("tenant_admin"), Set.of("workorder:order:dispatch"), false);
        Map<String, Object> body = new HashMap<>();
        body.put("repairerId", "28");
        body.put("description", " 设备离线，需现场检查 ");
        body.put("remark", "尽快上门");

        R<Void> result = controller().dispatch(10L, body);

        assertEquals(200, result.getCode());
        verify(workOrderService).dispatch(eq(10L), eq(28L), eq("尽快上门"), eq(" 设备离线，需现场检查 "));
    }

    @Test
    void dispatchRejectsMissingRepairerAndBlankDescription() {
        login(Set.of("tenant_admin"), Set.of("workorder:order:dispatch"), false);
        Map<String, Object> noRepairer = new HashMap<>();
        noRepairer.put("description", "故障");
        ServiceException e1 = assertThrows(ServiceException.class, () -> controller().dispatch(10L, noRepairer));
        assertTrue(e1.getMessage().contains("请选择维修人员"));

        Map<String, Object> blankDesc = new HashMap<>();
        blankDesc.put("repairerId", 28L);
        blankDesc.put("description", "   ");
        ServiceException e2 = assertThrows(ServiceException.class, () -> controller().dispatch(10L, blankDesc));
        assertTrue(e2.getMessage().contains("请填写故障描述"));

        verify(workOrderService, never()).dispatch(any(), any(), any(), any());
    }

    @Test
    void superAdminFlagGrantsDispatchPermission() {
        login(Collections.emptySet(), Collections.emptySet(), true);
        assertTrue(controller().hasDispatchPermission());

        SecurityContextHolder.clearContext();
        assertFalse(controller().hasDispatchPermission());
    }
}