package com.netsight.modules.inspection.service;

import com.netsight.modules.alert.entity.NotificationContact;
import com.netsight.modules.alert.entity.NotificationTemplate;
import com.netsight.modules.alert.mapper.NotificationTemplateMapper;
import com.netsight.modules.alert.service.NotificationChannelService;
import com.netsight.modules.alert.service.NotificationContactService;
import com.netsight.modules.inspection.entity.InspectionTask;
import com.netsight.modules.system.entity.SysTenant;
import com.netsight.modules.system.entity.SysUser;
import com.netsight.modules.system.mapper.SysTenantMapper;
import com.netsight.modules.system.mapper.SysUserMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 点检任务通知单元测试：有手机号命中联系人按模板编码展开发送；无手机号跳过不抛异常。
 */
@ExtendWith(MockitoExtension.class)
class InspectionNotifierTest {

    @Mock private NotificationTemplateMapper templateMapper;
    @Mock private NotificationChannelService channelService;
    @Mock private SysTenantMapper tenantMapper;
    @Mock private NotificationContactService contactService;
    @Mock private SysUserMapper userMapper;

    private InspectionNotifier notifier;

    @BeforeEach
    void setUp() {
        notifier = new InspectionNotifier(templateMapper, channelService, tenantMapper, contactService, userMapper);
    }

    @Test
    void 执行人有手机号且命中联系人_按点检模板编码展开发送() {
        InspectionTask task = new InspectionTask();
        task.setId(500L);
        task.setTenantId(34L);
        task.setTaskNo("IN20261205001");
        task.setAssigneeId(8L);
        task.setAssigneeName("陈国锋");

        SysUser user = new SysUser();
        user.setPhone("13800000008");
        when(userMapper.selectById(8L)).thenReturn(user);

        NotificationContact contact = new NotificationContact();
        contact.setName("陈国锋");
        contact.setMobile("13800000008");
        contact.setStatus(1);
        when(contactService.listByTenantAndPhone(34L, "13800000008")).thenReturn(List.of(contact));

        NotificationTemplate tpl = new NotificationTemplate();
        tpl.setId(90L);
        tpl.setTenantId(34L);
        tpl.setTemplateCode("tpl_inspection_dispatch");
        when(templateMapper.selectOne(any())).thenReturn(tpl);
        when(channelService.dispatch(any(), any(), any(), any(), any(), any())).thenReturn(List.of());

        SysTenant tenant = new SysTenant();
        tenant.setTenantName("测试租户");
        when(tenantMapper.selectById(34L)).thenReturn(tenant);

        notifier.notifyTaskGenerated(task, "核心交换机周巡检", 12, LocalDate.of(2026, 12, 5));

        ArgumentCaptor<Map<String, Object>> varsCaptor = ArgumentCaptor.forClass(Map.class);
        verify(channelService).dispatch(any(), any(), any(), any(), varsCaptor.capture(), any());
        Map<String, Object> vars = varsCaptor.getValue();
        assertEquals("核心交换机周巡检", vars.get("planName"));
        assertEquals("核心交换机周巡检", vars.get("plan_name"));
        assertEquals("IN20261205001", vars.get("taskNo"));
        assertEquals("IN20261205001", vars.get("task_no"));
        assertEquals(12, vars.get("deviceCount"));
        assertEquals(12, vars.get("device_count"));
        assertEquals("/m/inspection/500", vars.get("task_url"));
        assertEquals("待执行", vars.get("status_text"));
    }

    @Test
    void 执行人无手机号_跳过通知且不抛异常() {
        InspectionTask task = new InspectionTask();
        task.setId(501L);
        task.setTenantId(34L);
        task.setAssigneeId(9L);
        task.setAssigneeName("无名氏");
        // userMapper 默认返回 null：执行人无手机号，通知应跳过且不抛异常

        assertDoesNotThrow(() -> notifier.notifyTaskGenerated(task, "计划B", 3, LocalDate.of(2026, 12, 5)));
        verify(channelService, never()).dispatch(any(), any(), any(), any(), any(), any());
    }
}
