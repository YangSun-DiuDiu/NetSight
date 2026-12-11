package com.netsight.modules.workorder.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.netsight.common.exception.ServiceException;
import com.netsight.framework.security.LoginUser;
import com.netsight.modules.alert.entity.EventRecord;
import com.netsight.modules.alert.entity.NotificationContact;
import com.netsight.modules.alert.entity.NotificationRule;
import com.netsight.modules.alert.mapper.NotificationContactMapper;
import com.netsight.modules.alert.mapper.NotificationRuleMapper;
import com.netsight.modules.system.entity.SysUser;
import com.netsight.modules.system.mapper.SysUserMapper;
import com.netsight.modules.workflow.entity.ApprovalBill;
import com.netsight.modules.workflow.mapper.ApprovalBillMapper;
import com.netsight.modules.workflow.service.WorkflowService;
import com.netsight.modules.workorder.entity.Repairer;
import com.netsight.modules.workorder.entity.WorkOrder;
import com.netsight.modules.workorder.entity.WorkOrderRecord;
import com.netsight.modules.workorder.mapper.RepairerMapper;
import com.netsight.modules.workorder.mapper.WorkOrderMapper;
import com.netsight.modules.workorder.mapper.WorkOrderPartMapper;
import com.netsight.modules.workorder.mapper.WorkOrderRecordMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class WorkOrderServiceTest {

    @Mock private WorkOrderMapper orderMapper;
    @Mock private WorkOrderRecordMapper recordMapper;
    @Mock private WorkOrderPartMapper orderPartMapper;
    @Mock private RepairerMapper repairerMapper;
    @Mock private NotificationRuleMapper ruleMapper;
    @Mock private NotificationContactMapper contactMapper;
    @Mock private WorkOrderNotifier notifier;
    @Mock private WorkflowService workflowService;
    @Mock private ApprovalBillMapper approvalBillMapper;
    @Mock private SysUserMapper sysUserMapper;
    @Mock private StringRedisTemplate redisTemplate;

    private WorkOrderService service;

    @BeforeEach
    void setUp() {
        // 纯 Mockito 单测无 Spring 容器，需手动初始化相关实体的 MyBatis-Plus TableInfo，
        // 否则 LambdaQueryWrapper.eq(Entity::getXxx, ...) 构造时会抛
        // "can not find lambda cache for this entity"
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, WorkOrder.class);
        TableInfoHelper.initTableInfo(assistant, Repairer.class);
        TableInfoHelper.initTableInfo(assistant, NotificationRule.class);
        TableInfoHelper.initTableInfo(assistant, NotificationContact.class);
        service = new WorkOrderService(orderMapper, recordMapper, orderPartMapper,
                repairerMapper, ruleMapper, contactMapper, notifier, workflowService,
                approvalBillMapper, sysUserMapper, redisTemplate);
        LoginUser loginUser = new LoginUser();
        loginUser.setUserId(30L);
        loginUser.setUsername("nb04_admin");
        loginUser.setTenantId(34L);
        loginUser.setIsSuperAdmin(false);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(loginUser, null, loginUser.getAuthorities()));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private Repairer repairer(Integer type, Long userId) {
        Repairer repairer = new Repairer();
        repairer.setId(101L);
        repairer.setRepairerType(type);
        repairer.setUserId(userId);
        repairer.setStatus(1);
        return repairer;
    }

    private SysUser user(Integer status) {
        SysUser user = new SysUser();
        user.setId(22L);
        user.setStatus(status);
        return user;
    }

    @Test
    void boundEnabledAccountPassesValidation() {
        when(sysUserMapper.selectById(22L)).thenReturn(user(1));

        assertDoesNotThrow(() -> service.validateRepairerAccount(repairer(1, 22L)));
    }

    @Test
    void disabledAccountIsRejected() {
        when(sysUserMapper.selectById(22L)).thenReturn(user(0));

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.validateRepairerAccount(repairer(1, 22L)));

        assertEquals("该维修人员账号已被禁用，无法接单", exception.getMessage());
    }

    @Test
    void externalRepairerWithoutAccountIsRejected() {
        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.validateRepairerAccount(repairer(2, null)));

        assertEquals("该外聘维修人员未绑定登录账号，无法 H5 接单，请先补建账号", exception.getMessage());
    }

    @Test
    void legacyUnboundRepairerStillCanBeDispatched() {
        assertDoesNotThrow(() -> service.validateRepairerAccount(repairer(0, null)));
    }

    private Repairer repairerOf(long id, String name) {
        Repairer repairer = new Repairer();
        repairer.setId(id);
        repairer.setName(name);
        repairer.setRepairerType(1);
        repairer.setStatus(1);
        return repairer;
    }

    @Test
    void roundRobinRotatesThroughCandidates() {
        List<Repairer> candidates = Arrays.asList(
                repairerOf(1L, "甲"), repairerOf(2L, "乙"), repairerOf(3L, "丙"));
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(ops);
        when(ops.increment(anyString())).thenReturn(1L, 2L, 3L, 4L);

        assertEquals(1L, service.pickRoundRobin(34L, "device_offline", candidates).getId());
        assertEquals(2L, service.pickRoundRobin(34L, "device_offline", candidates).getId());
        assertEquals(3L, service.pickRoundRobin(34L, "device_offline", candidates).getId());
        // 第 4 次轮转回到首位
        assertEquals(1L, service.pickRoundRobin(34L, "device_offline", candidates).getId());
    }

    @Test
    void singleCandidateAlwaysAssignedToOnlyRepairer() {
        List<Repairer> candidates = List.of(repairerOf(1L, "甲"));

        assertEquals(1L, service.pickRoundRobin(34L, "device_offline", candidates).getId());
        verifyNoInteractions(redisTemplate);
    }

    @Test
    void redisFailureFallsBackToFirstCandidate() {
        List<Repairer> candidates = Arrays.asList(repairerOf(1L, "甲"), repairerOf(2L, "乙"));
        when(redisTemplate.opsForValue()).thenThrow(new RuntimeException("redis down"));

        assertEquals(1L, service.pickRoundRobin(34L, "device_offline", candidates).getId());
    }

    @Test
    void candidatesAreDeduplicatedByRepairerId() {
        EventRecord event = new EventRecord();
        event.setTenantId(34L);
        event.setEventType("device_offline");

        NotificationRule rule = new NotificationRule();
        rule.setTenantId(34L);
        rule.setEventType("device_offline");
        rule.setEnabled(1);
        rule.setReceiverStrategyJson("{\"type\":\"fixed\",\"contactIds\":[15,16]}");
        when(ruleMapper.selectList(any())).thenReturn(List.of(rule));

        NotificationContact c15 = new NotificationContact();
        c15.setId(15L);
        c15.setMobile("13300000001");
        NotificationContact c16 = new NotificationContact();
        c16.setId(16L);
        c16.setMobile("13300000001");
        when(contactMapper.selectOne(any())).thenReturn(c15, c16);

        Repairer shared = repairerOf(26L, "共用档案");
        when(repairerMapper.selectOne(any())).thenReturn(shared);

        List<Repairer> result = service.collectCandidateRepairers(event);
        assertEquals(1, result.size());
        assertEquals(26L, result.get(0).getId());
    }

    @Test
    void legacyUnquotedStrategyStillResolvesCandidates() {
        // 115 现网 rid1 历史格式 {type: fixed, contactIds: [1]}（键名无引号），
        // 旧私有正则要求带引号键名导致候选人为空、D7 自动指派失效
        EventRecord event = new EventRecord();
        event.setTenantId(1L);
        event.setEventType("device_offline");

        NotificationRule rule = new NotificationRule();
        rule.setTenantId(1L);
        rule.setEventType("device_offline");
        rule.setEnabled(1);
        rule.setReceiverStrategyJson("{type: fixed, contactIds: [1]}");
        when(ruleMapper.selectList(any())).thenReturn(List.of(rule));

        NotificationContact contact = new NotificationContact();
        contact.setId(1L);
        contact.setTenantId(1L);
        contact.setMobile("18667800006");
        contact.setStatus(1);
        when(contactMapper.selectOne(any())).thenReturn(contact);

        Repairer repairer = new Repairer();
        repairer.setId(5L);
        repairer.setTenantId(1L);
        repairer.setName("张师傅");
        repairer.setPhone("18667800006");
        repairer.setStatus(1);
        when(repairerMapper.selectOne(any())).thenReturn(repairer);

        List<Repairer> result = service.collectCandidateRepairers(event);
        assertEquals(1, result.size());
        assertEquals(5L, result.get(0).getId());
    }

    @Test
    void completeSubmitsAcceptanceKeepsPendingAndPersistsPhotos() {
        WorkOrder order = new WorkOrder();
        order.setId(366L);
        order.setOrderNo("WO202612030056332295");
        order.setTenantId(34L);
        order.setStatus(2);
        when(orderMapper.selectById(366L)).thenReturn(order);
        when(workflowService.hasPublishedFlow("work_order_accept", 34L)).thenReturn(true);
        when(approvalBillMapper.selectOne(any())).thenReturn(null);
        ApprovalBill bill = new ApprovalBill();
        bill.setId(901L);
        when(workflowService.start(anyString(), anyString(), anyString(), anyString())).thenReturn(bill);
        when(orderMapper.updateById(any(WorkOrder.class))).thenReturn(1);
        when(recordMapper.insert(any(WorkOrderRecord.class))).thenReturn(1);

        ApprovalBill result = service.complete(366L, "更换线路", "[\"p1.jpg\"]");

        assertEquals(901L, result.getId());
        // 已发布验收流程：保持维修中（待验收），不直接置为已完成
        assertEquals(Integer.valueOf(2), order.getStatus());
        assertEquals("更换线路", order.getRepairResult());
        assertEquals("[\"p1.jpg\"]", order.getRepairPhotos());
        assertEquals("完工待验收", order.getRemark());
    }

    @Test
    void autoAssignsMatchingRepairerAndBackfillsNameAndDispatchTime() {
        EventRecord event = offlineEvent();
        when(orderMapper.selectCount(any())).thenReturn(0L);

        NotificationRule rule = new NotificationRule();
        rule.setTenantId(34L);
        rule.setEventType("device_offline");
        rule.setEnabled(1);
        rule.setReceiverStrategyJson("{\"type\":\"fixed\",\"contactIds\":[15]}");
        when(ruleMapper.selectList(any())).thenReturn(List.of(rule));

        NotificationContact contact = new NotificationContact();
        contact.setTenantId(34L);
        contact.setId(15L);
        contact.setMobile("13362489328");
        contact.setStatus(1);
        when(contactMapper.selectOne(any())).thenReturn(contact);

        Repairer repairer = new Repairer();
        repairer.setId(26L);
        repairer.setTenantId(34L);
        repairer.setName("陈国锋");
        repairer.setPhone("13362489328");
        repairer.setStatus(1);
        when(repairerMapper.selectOne(any())).thenReturn(repairer);

        service.autoCreateFromEvent(event);

        ArgumentCaptor<WorkOrder> captor = ArgumentCaptor.forClass(WorkOrder.class);
        verify(orderMapper).insert(captor.capture());
        WorkOrder order = captor.getValue();
        assertEquals(26L, order.getRepairerId());
        assertEquals("陈国锋", order.getRepairerName());
        assertNotNull(order.getDispatchTime());
        assertEquals(1, order.getStatus());
        // D7：自动指派不发通知，仅人工派单触发
        verify(notifier, never()).notifyRepairer(any(WorkOrder.class), any(Repairer.class));
    }

    @Test
    void unmatchedEventStaysPendingWithoutAssigneeFields() {
        EventRecord event = offlineEvent();
        when(orderMapper.selectCount(any())).thenReturn(0L);
        when(ruleMapper.selectList(any())).thenReturn(Collections.emptyList());

        service.autoCreateFromEvent(event);

        ArgumentCaptor<WorkOrder> captor = ArgumentCaptor.forClass(WorkOrder.class);
        verify(orderMapper).insert(captor.capture());
        WorkOrder order = captor.getValue();
        assertEquals(0, order.getStatus());
        assertNull(order.getRepairerId());
        assertNull(order.getRepairerName());
        assertNull(order.getDispatchTime());
        // 未命中维修人员：不触发通知
        verify(notifier, never()).notifyRepairer(any(), any());
    }

    @Test
    void manualDispatchNotifiesRepairerWithoutTransaction() {
        WorkOrder order = new WorkOrder();
        order.setId(77L);
        order.setTenantId(34L);
        order.setOrderNo("WO-77");
        order.setStatus(0);
        when(orderMapper.selectById(77L)).thenReturn(order);

        Repairer repairer = repairer(2, 22L);
        repairer.setId(26L);
        repairer.setTenantId(34L);
        repairer.setName("陈国锋");
        when(repairerMapper.selectById(26L)).thenReturn(repairer);
        when(sysUserMapper.selectById(22L)).thenReturn(user(1));

        service.dispatch(77L, 26L, "尽快处理");

        verify(orderMapper).updateById(any(WorkOrder.class));
        verify(notifier).notifyRepairer(any(WorkOrder.class), any(Repairer.class));
    }

    @Test
    void manualDispatchStillSucceedsWhenNotifyThrows() {
        // M-3：notifyTask 内 catch 只记日志——通知抛异常不得让派单失败
        WorkOrder order = new WorkOrder();
        order.setId(78L);
        order.setTenantId(34L);
        order.setOrderNo("WO-78");
        order.setStatus(0);
        when(orderMapper.selectById(78L)).thenReturn(order);

        Repairer repairer = repairer(1, 22L);
        repairer.setId(26L);
        repairer.setTenantId(34L);
        repairer.setName("陈国锋");
        when(repairerMapper.selectById(26L)).thenReturn(repairer);
        when(sysUserMapper.selectById(22L)).thenReturn(user(1));
        doThrow(new RuntimeException("通知通道不可用")).when(notifier)
                .notifyRepairer(any(WorkOrder.class), any(Repairer.class));

        assertDoesNotThrow(() -> service.dispatch(78L, 26L, null));

        verify(orderMapper).updateById(any(WorkOrder.class));
        verify(notifier).notifyRepairer(any(WorkOrder.class), any(Repairer.class));
    }

    private EventRecord offlineEvent() {
        EventRecord event = new EventRecord();
        event.setId(1L);
        event.setTenantId(34L);
        event.setEventType("device_offline");
        event.setDeviceIp("192.168.254.120");
        event.setDeviceName("仓库1");
        event.setDeviceType("camera");
        event.setSeverity("critical");
        event.setContent("设备离线");
        return event;
    }
}
