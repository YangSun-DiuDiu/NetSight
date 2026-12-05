package com.netsight.modules.alert.service;

import com.netsight.modules.alert.entity.EventRecord;
import com.netsight.modules.alert.entity.NotificationContact;
import com.netsight.modules.alert.entity.NotificationLog;
import com.netsight.modules.alert.mapper.EventRecordMapper;
import com.netsight.modules.alert.message.MessageContext;
import com.netsight.modules.alert.message.MessageDispatchService;
import com.netsight.modules.system.mapper.SysTenantMapper;
import org.junit.jupiter.api.Test;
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
import static org.mockito.ArgumentMatchers.anyMap;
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
        NotificationChannelService channelService = mock(NotificationChannelService.class);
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

        EventCenterService service = new EventCenterService(eventMapper, ruleService, channelService,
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
        NotificationChannelService channelService = mock(NotificationChannelService.class);
        NotificationLogService logService = mock(NotificationLogService.class);
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);
        ObjectMapper objectMapper = mock(ObjectMapper.class);
        SysTenantMapper tenantMapper = mock(SysTenantMapper.class);
        NotificationContactService contactService = mock(NotificationContactService.class);
        MessageDispatchService dispatchService = mock(MessageDispatchService.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<EventCenterService> selfProvider = mock(ObjectProvider.class);

        EventCenterService service = new EventCenterService(eventMapper, ruleService, channelService,
                logService, redisTemplate, eventPublisher, objectMapper, tenantMapper, contactService,
                dispatchService, selfProvider);

        when(contactService.resolveContacts(anyList(), anyLong())).thenReturn(List.of());
        when(dispatchService.dispatch(any(MessageContext.class), anyList(), anyList()))
                .thenReturn(List.of());

        List<Long> channels = List.of(5L);
        service.manualEvent(7L, "manual_notify", "BIZ-1", "今晚 22:00 割接", List.of(2L), channels);

        org.mockito.ArgumentCaptor<MessageContext> captor =
                org.mockito.ArgumentCaptor.forClass(MessageContext.class);
        verify(dispatchService).dispatch(captor.capture(), anyList(), eq(channels));
        MessageContext ctx = captor.getValue();
        assertEquals("tpl_manual", ctx.getScene());
        assertEquals("今晚 22:00 割接", ctx.getVar("content"));
        assertEquals("BIZ-1", ctx.getBizId());
        // 手动入口不得再回落旧通道中心链路
        verify(channelService, never()).dispatch(any(), any(), anyList(), anyList(), anyMap(), any());
    }
}
