package com.netsight.modules.alert.service;

import com.netsight.modules.alert.entity.EventRecord;
import com.netsight.modules.alert.entity.NotificationRule;
import com.netsight.modules.alert.entity.NotificationTemplate;
import com.netsight.modules.alert.mapper.EventRecordMapper;
import com.netsight.modules.alert.mapper.NotificationTemplateMapper;
import com.netsight.modules.alert.message.MessageContext;
import com.netsight.modules.alert.message.MessageDispatchService;
import com.netsight.modules.system.mapper.SysTenantMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atMost;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.lenient;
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
        NotificationTemplateMapper templateMapper = mock(NotificationTemplateMapper.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<EventCenterService> selfProvider = mock(ObjectProvider.class);
        EventCenterService self = mock(EventCenterService.class);
        when(selfProvider.getObject()).thenReturn(self);

        EventCenterService service = new EventCenterService(eventMapper, ruleService,
                logService, redisTemplate, eventPublisher, objectMapper, tenantMapper, contactService,
                dispatchService, selfProvider, templateMapper);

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
    void gatewayOfflineNormalizesAndMatchesDeviceOfflineRule() {
        EventRecord event = matchedEvent("gateway_offline");
        AsyncResult result = runAsyncProcess(event, rule(55L, "device_offline"));

        assertEquals("device_offline", result.ctx.getBizType());
        verify(result.dispatch).dispatchWithTemplate(
                any(MessageContext.class), any(NotificationTemplate.class), anyList());
    }

    @Test
    void unsupportedEventTypeNeverDispatches() {
        EventRecord event = matchedEvent("device_recovered");
        AsyncResult result = runAsyncProcess(event, rule(55L, "device_offline"));

        assertNull(result.ctx);
        verify(result.dispatch, never()).dispatchWithTemplate(
                any(MessageContext.class), any(NotificationTemplate.class), anyList());
        verify(result.dispatch, never()).recordFailure(any(MessageContext.class), anyString());
    }

    @Test
    void missingBoundTemplateWritesFailureLogAndNeverSends() {
        EventRecord event = matchedEvent("device_offline");
        AsyncResult result = runAsyncProcess(event, rule(55L, "device_offline"), false, null);

        assertNull(result.ctx);
        verify(result.dispatch).recordFailure(any(MessageContext.class), anyString());
        verify(result.dispatch, never()).dispatchWithTemplate(
                any(MessageContext.class), any(NotificationTemplate.class), anyList());
    }

    @Test
    void dedupHitSkipsDispatch() {
        EventRecord event = matchedEvent("device_offline");
        event.setBizId("DEDUP-1");
        AsyncResult result = runAsyncProcess(event, rule(55L, "device_offline"), true);

        assertNull(result.ctx);
        verify(result.dispatch, never()).dispatchWithTemplate(
                any(MessageContext.class), any(NotificationTemplate.class), anyList());
    }

    // ---------- 辅助装配 ----------

    private EventRecord matchedEvent(String eventType) {
        EventRecord event = new EventRecord();
        event.setId(88L);
        event.setTenantId(7L);
        event.setEventType(eventType);
        return event;
    }

    private NotificationRule rule(Long templateId, String eventType) {
        NotificationRule rule = new NotificationRule();
        rule.setId(3L);
        rule.setTenantId(7L);
        rule.setEventType(eventType);
        rule.setTemplateId(templateId);
        return rule;
    }

    /** helper 装配结果：ctx 为派发捕获的上下文（未派发时为 null），dispatch 为局部 mock 供断言。 */
    private static class AsyncResult {
        final MessageContext ctx;
        final MessageDispatchService dispatch;

        AsyncResult(MessageContext ctx, MessageDispatchService dispatch) {
            this.ctx = ctx;
            this.dispatch = dispatch;
        }
    }

    /** 默认：模板可用、去重未命中。 */
    private AsyncResult runAsyncProcess(EventRecord event, NotificationRule rule) {
        return runAsyncProcess(event, rule, false, boundOfflineTemplate());
    }

    /** dedupHit=true 模拟 24h 内已发送（setIfAbsent 返回 false）。 */
    private AsyncResult runAsyncProcess(EventRecord event, NotificationRule rule, boolean dedupHit) {
        return runAsyncProcess(event, rule, dedupHit, boundOfflineTemplate());
    }

    /** 全参：template 传 null 模拟规则绑定模板缺失。 */
    private AsyncResult runAsyncProcess(EventRecord event, NotificationRule rule,
                                         boolean dedupHit, NotificationTemplate template) {
        EventRecordMapper eventMapper = mock(EventRecordMapper.class);
        NotificationRuleService ruleService = mock(NotificationRuleService.class);
        NotificationLogService logService = mock(NotificationLogService.class);
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);
        ObjectMapper objectMapper = mock(ObjectMapper.class);
        SysTenantMapper tenantMapper = mock(SysTenantMapper.class);
        NotificationContactService contactService = mock(NotificationContactService.class);
        MessageDispatchService dispatchService = mock(MessageDispatchService.class);
        NotificationTemplateMapper templateMapper = mock(NotificationTemplateMapper.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<EventCenterService> selfProvider = mock(ObjectProvider.class);

        lenient().when(eventMapper.selectById(event.getId())).thenReturn(event);
        lenient().when(ruleService.listEnabledRules(7L)).thenReturn(List.of(rule));
        lenient().when(ruleService.parseContactIds(rule)).thenReturn(List.of());
        lenient().when(contactService.resolveContacts(anyList(), anyLong())).thenReturn(List.of());
        lenient().when(templateMapper.selectByIdIgnoreTenant(anyLong(), anyLong())).thenReturn(template); // R12 两参
        lenient().when(dispatchService.dispatchWithTemplate(
                any(MessageContext.class), any(NotificationTemplate.class), anyList()))
                .thenReturn(List.of());

        if (event.getBizId() != null && !event.getBizId().isBlank()) {
            @SuppressWarnings("unchecked")
            ValueOperations<String, String> ops = mock(ValueOperations.class);
            when(redisTemplate.opsForValue()).thenReturn(ops);
            when(ops.setIfAbsent(anyString(), anyString(), any(Duration.class)))
                    .thenReturn(!dedupHit);
        }

        EventCenterService service = new EventCenterService(eventMapper, ruleService,
                logService, redisTemplate, eventPublisher, objectMapper, tenantMapper, contactService,
                dispatchService, selfProvider, templateMapper);
        service.asyncProcess(event.getId());

        ArgumentCaptor<MessageContext> captor = ArgumentCaptor.forClass(MessageContext.class);
        // atMost(1)：未发生派发（去重命中/模板缺失/不支持类型）时不抛错；无捕获值时返回 null，
        // 由各用例自行 verify never/recordFailure；发生派发时捕获 ctx。
        verify(dispatchService, atMost(1)).dispatchWithTemplate(
                captor.capture(), any(NotificationTemplate.class), anyList());
        List<MessageContext> capturedContexts = captor.getAllValues();
        MessageContext capturedContext = capturedContexts.isEmpty() ? null : capturedContexts.get(0);
        return new AsyncResult(capturedContext, dispatchService);
    }

    private NotificationTemplate boundOfflineTemplate() {
        NotificationTemplate tpl = new NotificationTemplate();
        tpl.setId(55L);
        tpl.setTenantId(7L);
        tpl.setTemplateCode("device_offline");
        tpl.setChannelType("sms");
        tpl.setChannelId(100L);
        tpl.setEnabled(1);
        return tpl;
    }
}
