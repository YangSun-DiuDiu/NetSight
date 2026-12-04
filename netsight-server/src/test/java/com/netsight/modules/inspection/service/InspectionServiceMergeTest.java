package com.netsight.modules.inspection.service;

import com.netsight.modules.inspection.entity.InspectionPlan;
import com.netsight.modules.inspection.entity.InspectionTask;
import com.netsight.modules.inspection.entity.InspectionTaskDevice;
import com.netsight.modules.inspection.mapper.InspectionItemMapper;
import com.netsight.modules.inspection.mapper.InspectionPlanMapper;
import com.netsight.modules.inspection.mapper.InspectionRecordMapper;
import com.netsight.modules.inspection.mapper.InspectionTaskDeviceMapper;
import com.netsight.modules.inspection.mapper.InspectionTaskMapper;
import com.netsight.modules.system.entity.Device;
import com.netsight.modules.system.mapper.DeviceMapper;
import com.netsight.modules.system.mapper.SysUserMapper;
import com.netsight.modules.workflow.service.WorkflowService;
import com.netsight.modules.workorder.mapper.WorkOrderMapper;
import com.netsight.modules.workorder.service.WorkOrderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 点检任务合并粒度单元测试：同一计划同日只生成一条主任务，内挂全部设备关联行。
 */
@ExtendWith(MockitoExtension.class)
class InspectionServiceMergeTest {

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
    }

    private Device device(Long id, String name, String type, String ip, String location) {
        Device d = new Device();
        d.setId(id);
        d.setTenantId(34L);
        d.setDeviceCode("SW-" + id);
        d.setDeviceName(name);
        d.setDeviceType(type);
        d.setIpAddress(ip);
        d.setLocation(location);
        return d;
    }

    @Test
    void 同一计划同日生成一条主任务并写入全部设备关联() {
        InspectionPlan plan = new InspectionPlan();
        plan.setId(10L);
        plan.setTenantId(34L);
        plan.setPlanName("核心交换机周巡检");
        plan.setStatus(1);
        plan.setTargetType("device");
        plan.setTargetIds("[101,102]");
        plan.setItemIds("[1,2]");
        plan.setAssigneeId(8L);
        plan.setAssigneeName("陈国锋");

        Device d1 = device(101L, "核心交换机-1", "switch", "10.0.0.1", "机房A");
        Device d2 = device(102L, "核心交换机-2", "switch", "10.0.0.2", "机房A");
        when(deviceMapper.selectBatchIds(any())).thenReturn(List.of(d1, d2));

        // 主任务插入后回填自增 ID
        when(taskMapper.insert(any(InspectionTask.class))).thenAnswer(inv -> {
            InspectionTask t = inv.getArgument(0);
            t.setId(500L);
            return 1;
        });

        int created = service.doGenerateTasks(plan, LocalDate.of(2026, 12, 5));

        assertEquals(1, created);
        ArgumentCaptor<InspectionTask> taskCaptor = ArgumentCaptor.forClass(InspectionTask.class);
        verify(taskMapper).insert(taskCaptor.capture());
        InspectionTask main = taskCaptor.getValue();
        assertNull(main.getTargetId());
        assertEquals("核心交换机周巡检", main.getTargetName());
        assertEquals(0, main.getStatus());
        assertEquals(0, main.getAbnormalCount());
        assertEquals(1, main.getAttemptNo());

        ArgumentCaptor<InspectionTaskDevice> devCaptor = ArgumentCaptor.forClass(InspectionTaskDevice.class);
        verify(taskDeviceMapper, org.mockito.Mockito.times(2)).insert(devCaptor.capture());
        List<InspectionTaskDevice> devices = devCaptor.getAllValues();
        assertEquals(2, devices.size());
        assertEquals(101L, devices.get(0).getDeviceId());
        assertEquals(102L, devices.get(1).getDeviceId());
        assertEquals("SW-101", devices.get(0).getDeviceCode());
        assertEquals("10.0.0.1", devices.get(0).getDeviceIp());
        assertEquals("switch", devices.get(0).getDeviceType());
        assertEquals("switch", devices.get(1).getDeviceType());
    }
}
