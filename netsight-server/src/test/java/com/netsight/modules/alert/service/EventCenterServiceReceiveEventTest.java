package com.netsight.modules.alert.service;

import com.netsight.modules.alert.entity.EventRecord;
import com.netsight.modules.alert.entity.NotificationRule;
import com.netsight.modules.alert.mapper.EventRecordMapper;
import com.netsight.modules.alert.message.MessageContext;
import com.netsight.modules.alert.message.MessageDispatchService;
import com.netsight.modules.system.mapper.SysTenantMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class EventCenterServiceReceiveEventTest {

    @Test
    void asyncProcessRunsAfterTransactionCommit() {
        EventRecordMapper eventMapper = mock(EventRecordMapper.class);
        NotificationRuleService ruleService = mock(NotificationRuleService.class);
        NotificationLogService logService = mock(NotificationLogService.class);
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);
        ObjectMapper objectMapper = mock(ObjectMapper.class);
        SysTenantMapper tenantMapper = mock(SysTenantMapper.class);
        NotificationContactService contactService = mock(NotificationContactService.class);
        MessageDispatchService dispatchService = mock(MessageDispatchService.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<EventCenterService> selfProvider = mock(ObjectProvider.class);
        EventCenterService self = mock(EventCenterService.class);
        when(selfProvider.getObject()).thenReturn(self);

        EventCenterService service = new EventCenterService(eventMapper, ruleService,
                logService, redisTemplate, eventPublisher, objectMapper, tenantMapper, contactService,
                dispatchService, selfProvider);

        EventRecord event = new EventRecord();
        event.setTenantId(7L);
        event.setEventType("device_offline");
        event.setBizId("WXVERIFY-RACE");
        event.setId(99L);
        doReturn(1).when(eventMapper).insert(event);

        TransactionSynchronizationManager.initSynchronization();
        try {
            service.receiveEvent(event);

            // 事务提交前不得触发异步处理，否则异步线程可能读不到未提交的事件
            verify(self, never()).asyncProcess(anyLong());

            for (TransactionSynchronization synchronization : TransactionSynchronizationManager.getSynchronizations()) {
                synchronization.afterCommit();
            }
            verify(self).asyncProcess(99L);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void manualEventRoutesToUnifiedDispatch() {
        EventRecordMapper eventMapper = mock(EventRecordMapper.class);
        NotificationRuleService ruleService = mock(NotificationRuleService.class);
        NotificationLogService logService = mock(NotificationLogService.class);
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);
        ObjectMapper objectMapper = mock(ObjectMapper.class);
        SysTenantMapper tenantMapper = mock(SysTenantMapper.class);
        NotificationContactService contactService = mock(NotificationContactService.class);
        MessageDispatchService dispatchService = mock(MessageDispatchService.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<EventCenterService> selfProvider = mock(ObjectProvider.class);

        EventCenterService service = new EventCenterService(eventMapper, ruleService,
                logService, redisTemplate, eventPublisher, objectMapper, tenantMapper, contactService,
                dispatchService, selfProvider);

        when(contactService.resolveContacts(anyList(), anyLong())).thenReturn(List.of());
        when(dispatchService.dispatch(any(MessageContext.class), anyList(), anyList()))
                .thenReturn(List.of());

        List<Long> channels = List.of(5L);
        service.manualEvent(7L, "manual_notify", "BIZ-1", "今晚 22:00 割接", List.of(2L), channels);

        ArgumentCaptor<MessageContext> captor = ArgumentCaptor.forClass(MessageContext.class);
        verify(dispatchService).dispatch(captor.capture(), anyList(), eq(channels));
        MessageContext ctx = captor.getValue();
        assertEquals("tpl_manual", ctx.getScene());
        assertEquals("今晚 22:00 割接", ctx.getVar("content"));
        assertEquals("BIZ-1", ctx.getBizId());
    }

    @Test
    void stockLowEventRoutesToDispatchBySceneWithMappedScene() {
        EventRecord event = matchedEvent("stock_low");
        MessageContext ctx = runAsyncProcess(event, rule(null, event.getEventType()));
        assertEquals("tpl_stock_low", ctx.getScene());
    }

    @Test
    void orderDispatchEventRoutesToDispatchBySceneWithMappedScene() {
        EventRecord event = matchedEvent("order_dispatch");
        MessageContext ctx = runAsyncProcess(event, rule(null, event.getEventType()));
        assertEquals("tpl_order_dispatch", ctx.getScene());
    }

    @Test
    void ruleSceneCodeOverridesEventTypeMapping() {
        EventRecord event = matchedEvent("device_offline");
        MessageContext ctx = runAsyncProcess(event, rule("tpl_custom_scene", event.getEventType()));
        assertEquals("tpl_custom_scene", ctx.getScene());
    }

    @Test
    void unknownEventTypeFallsBackToManualScene() {
        EventRecord event = matchedEvent("some_unknown_event");
        MessageContext ctx = runAsyncProcess(event, rule(null, event.getEventType()));
        assertEquals("tpl_manual", ctx.getScene());
    }

    // ---------- 辅助装配 ----------

    private EventRecord matchedEvent(String eventType) {
        EventRecord event = new EventRecord();
        event.setId(88L);
        event.setTenantId(7L);
        event.setEventType(eventType);
        return event;
    }

    private NotificationRule rule(String sceneCode, String eventType) {
        NotificationRule rule = new NotificationRule();
        rule.setId(3L);
        rule.setTenantId(7L);
        rule.setEventType(eventType);
        rule.setSceneCode(sceneCode);
        return rule;
    }

    /** 直接在实例上同步执行 asyncProcess，捕获统一派发链路收到的上下文。 */
    private MessageContext runAsyncProcess(EventRecord event, NotificationRule rule) {
        EventRecordMapper eventMapper = mock(EventRecordMapper.class);
        NotificationRuleService ruleService = mock(NotificationRuleService.class);
        NotificationLogService logService = mock(NotificationLogService.class);
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);
        ObjectMapper objectMapper = mock(ObjectMapper.class);
        SysTenantMapper tenantMapper = mock(SysTenantMapper.class);
        NotificationContactService contactService = mock(NotificationContactService.class);
        MessageDispatchService dispatchService = mock(MessageDispatchService.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<EventCenterService> selfProvider = mock(ObjectProvider.class);

        when(eventMapper.selectById(event.getId())).thenReturn(event);
        when(ruleService.listEnabledRules(7L)).thenReturn(List.of(rule));
        when(ruleService.parseContactIds(rule)).thenReturn(List.of());
        when(contactService.resolveContacts(anyList(), anyLong())).thenReturn(List.of());
        when(dispatchService.dispatchByScene(any(MessageContext.class), anyList()))
                .thenReturn(List.of());

        EventCenterService service = new EventCenterService(eventMapper, ruleService,
                logService, redisTemplate, eventPublisher, objectMapper, tenantMapper, contactService,
                dispatchService, selfProvider);
        service.asyncProcess(event.getId());

        ArgumentCaptor<MessageContext> captor = ArgumentCaptor.forClass(MessageContext.class);
        verify(dispatchService).dispatchByScene(captor.capture(), anyList());
        return captor.getValue();
    }
}
