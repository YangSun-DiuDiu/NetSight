package com.netsight.modules.inspection.service;

import com.netsight.framework.security.LoginUser;
import com.netsight.modules.inspection.entity.InspectionTask;
import com.netsight.modules.inspection.entity.InspectionTaskDevice;
import com.netsight.modules.inspection.mapper.InspectionItemMapper;
import com.netsight.modules.inspection.mapper.InspectionPlanMapper;
import com.netsight.modules.inspection.mapper.InspectionRecordMapper;
import com.netsight.modules.inspection.mapper.InspectionTaskDeviceMapper;
import com.netsight.modules.inspection.mapper.InspectionTaskMapper;
import com.netsight.modules.system.mapper.DeviceMapper;
import com.netsight.modules.system.mapper.SysUserMapper;
import com.netsight.modules.workflow.service.WorkflowService;
import com.netsight.modules.workorder.entity.WorkOrder;
import com.netsight.modules.workorder.mapper.WorkOrderMapper;
import com.netsight.modules.workorder.service.WorkOrderService;
import com.netsight.common.exception.ServiceException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 点检异常工单按设备聚合单元测试：两设备各一单、同设备多异常合并一单；
 * 工单回链真实设备、待人工派单（不调 dispatch）；无现场照片阻断提交。
 */
@ExtendWith(MockitoExtension.class)
class InspectionServiceRepairTest {

    @Mock private InspectionItemMapper itemMapper;
    @Mock private InspectionPlanMapper planMapper;
    @Mock private InspectionTaskMapper taskMapper;
    @Mock private InspectionRecordMapper recordMapper;
    @Mock private DeviceMapper deviceMapper;
    @Mock private SysUserMapper userMapper;
    @Mock private WorkOrderService workOrderService;
    @Mock private WorkOrderMapper workOrderMapper;
    @Mock private WorkflowService workflowService;
    @Mock private InspectionTaskDeviceMapper taskDeviceMapper;
    @Mock private InspectionNotifier notifier;

    private InspectionService service;

    @BeforeEach
    void setUp() {
        service = new InspectionService(itemMapper, planMapper, taskMapper, recordMapper, deviceMapper,
                userMapper, workOrderService, workOrderMapper, workflowService, taskDeviceMapper, notifier);
        LoginUser loginUser = new LoginUser();
        loginUser.setUserId(30L);
        loginUser.setUsername("admin");
        loginUser.setRealName("管理员");
        loginUser.setTenantId(34L);
        loginUser.setIsSuperAdmin(true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(loginUser, null, loginUser.getAuthorities()));
    }

    private InspectionTaskDevice device(Long taskId, Long deviceId, String name, String type, String ip, String location) {
        InspectionTaskDevice d = new InspectionTaskDevice();
        d.setTenantId(34L);
        d.setTaskId(taskId);
        d.setDeviceId(deviceId);
        d.setDeviceCode("SW-" + deviceId);
        d.setDeviceName(name);
        d.setDeviceType(type);
        d.setDeviceIp(ip);
        d.setLocation(location);
        d.setInspectStatus(0);
        return d;
    }

    private Map<String, Object> item(Long itemId, String itemName, int result, Long deviceId,
                                     List<String> photos, String remark) {
        Map<String, Object> m = new HashMap<>();
        m.put("itemId", itemId);
        m.put("itemName", itemName);
        m.put("resultType", "check");
        m.put("result", result);
        m.put("deviceId", deviceId);
        m.put("photos", photos);
        m.put("remark", remark);
        return m;
    }

    @Test
    void 两设备异常各出一单_同设备多异常合并_工单回链设备且待处理() {
        InspectionTask task = new InspectionTask();
        task.setId(500L);
        task.setTenantId(34L);
        task.setTaskNo("IN20261205001");
        task.setStatus(1);
        task.setAttemptNo(1);
        when(taskMapper.selectById(500L)).thenReturn(task);

        InspectionTaskDevice dev1 = device(500L, 101L, "核心交换机-1", "switch", "10.0.0.1", "机房A");
        InspectionTaskDevice dev2 = device(500L, 102L, "核心交换机-2", "switch", "10.0.0.2", "机房A");
        when(taskDeviceMapper.selectList(any())).thenReturn(List.of(dev1, dev2));

        AtomicLong seq = new AtomicLong(900L);
        when(workOrderService.addOrder(any(WorkOrder.class), eq(34L))).thenAnswer(inv -> {
            WorkOrder o = inv.getArgument(0);
            long id = seq.incrementAndGet();
            o.setId(id);
            return id;
        });

        Map<String, Object> body = new HashMap<>();
        body.put("taskId", 500L);
        body.put("repairMode", 1);
        body.put("photos", List.of("/upload/a.jpg"));
        List<Map<String, Object>> items = new ArrayList<>();
        items.add(item(1L, "端口光功率", 1, 101L, List.of("/upload/a.jpg"), "光功率偏低"));
        items.add(item(2L, "风扇状态", 1, 101L, List.of(), "风扇告警"));
        items.add(item(3L, "CPU 温度", 1, 102L, List.of(), "温度偏高"));
        body.put("items", items);

        Map<String, Object> result = service.submitTask(body);

        // 两台设备各一单
        verify(workOrderService, times(2)).addOrder(any(WorkOrder.class), eq(34L));
        ArgumentCaptor<WorkOrder> orderCaptor = ArgumentCaptor.forClass(WorkOrder.class);
        verify(workOrderService, times(2)).addOrder(orderCaptor.capture(), eq(34L));
        List<WorkOrder> orders = orderCaptor.getAllValues();
        WorkOrder o1 = orders.stream().filter(o -> Long.valueOf(101L).equals(o.getDeviceId())).findFirst().orElseThrow();
        WorkOrder o2 = orders.stream().filter(o -> Long.valueOf(102L).equals(o.getDeviceId())).findFirst().orElseThrow();
        assertEquals("inspection", o1.getSourceType());
        assertEquals("inspection", o1.getFaultType());
        assertEquals(500L, o1.getSourceBizId());
        assertEquals(0, o1.getStatus());
        assertEquals(0, o2.getStatus());
        assertEquals("SW-101", o1.getDeviceCode());
        assertEquals("10.0.0.1", o1.getDeviceIp());
        // 不触发派单：WorkOrderService 只有 addOrder 被调，dispatch 从未被调
        verify(workOrderService, never()).dispatch(any(), any(), any());
        assertEquals(3, result.get("abnormalCount"));

        // 设备级结果状态回写：两台异常设备均置 2，异常项名称汇总到关联行
        assertEquals(2, dev1.getInspectStatus());
        assertTrue(dev1.getAbnormalItems() != null && dev1.getAbnormalItems().contains("端口光功率"));
        assertTrue(dev1.getAbnormalItems().contains("风扇状态"));
        assertEquals(2, dev2.getInspectStatus());
        verify(taskDeviceMapper, times(2)).updateById(any(InspectionTaskDevice.class));
    }

    @Test
    void 全正常设备_回写正常状态且不建工单() {
        InspectionTask task = new InspectionTask();
        task.setId(503L);
        task.setTenantId(34L);
        task.setTaskNo("IN20261205003");
        task.setStatus(1);
        task.setAttemptNo(1);
        when(taskMapper.selectById(503L)).thenReturn(task);

        InspectionTaskDevice dev = device(503L, 103L, "核心交换机-3", "switch", "10.0.0.3", "机房B");
        when(taskDeviceMapper.selectList(any())).thenReturn(List.of(dev));

        Map<String, Object> body = new HashMap<>();
        body.put("taskId", 503L);
        body.put("repairMode", 1);
        body.put("photos", List.of("/upload/c.jpg"));
        body.put("items", List.of(item(5L, "端口光功率", 0, 103L, List.of("/upload/c.jpg"), "")));

        Map<String, Object> result = service.submitTask(body);

        assertEquals(0, result.get("abnormalCount"));
        assertEquals(1, dev.getInspectStatus());
        assertNull(dev.getAbnormalItems());
        verify(workOrderService, never()).addOrder(any(), any());
        verify(taskDeviceMapper, times(1)).updateById(any(InspectionTaskDevice.class));
    }

    @Test
    void 未上传照片_提交被阻断() {
        InspectionTask task = new InspectionTask();
        task.setId(502L);
        task.setTenantId(34L);
        task.setStatus(1);
        task.setAttemptNo(1);
        when(taskMapper.selectById(502L)).thenReturn(task);

        Map<String, Object> body = new HashMap<>();
        body.put("taskId", 502L);
        body.put("repairMode", 0);
        body.put("items", List.of(item(1L, "端口光功率", 0, 101L, List.of(), "")));

        ServiceException ex = assertThrows(ServiceException.class, () -> service.submitTask(body));
        assertTrue(ex.getMessage().contains("现场照片"));
    }
}
