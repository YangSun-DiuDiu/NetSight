package com.netsight.modules.alert.service;

import com.netsight.modules.alert.entity.EventRecord;
import com.netsight.modules.alert.entity.NotificationRule;
import com.netsight.modules.alert.mapper.EventRecordMapper;
import com.netsight.modules.alert.message.MessageContext;
import com.netsight.modules.alert.message.MessageDispatchService;
import com.netsight.modules.message.scene.LocalSceneException;
import com.netsight.modules.message.scene.SceneDefinition;
import com.netsight.modules.message.scene.SceneResolver;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.atMost;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 事件中心：归一化 → 场景解析 → 去重 → 平台派发；不再有任何模板/渠道依赖。
 */
class EventCenterServiceReceiveEventTest {

    @Test
    void asyncProcessRunsAfterTransactionCommit() {
        EventRecordMapper eventMapper = mock(EventRecordMapper.class);
        EventRecord event = new EventRecord();
        event.setTenantId(7L);
        event.setEventType("device_offline");
        event.setBizId("WXVERIFY-RACE");
        event.setId(99L);
        doReturn(1).when(eventMapper).insert(event);
        @SuppressWarnings("unchecked")
        ObjectProvider<EventCenterService> selfProvider = mock(ObjectProvider.class);
        EventCenterService self = mock(EventCenterService.class);
        when(selfProvider.getObject()).thenReturn(self);
        EventCenterService service = newService(eventMapper, mock(NotificationRuleService.class),
                mock(StringRedisTemplate.class), mock(NotificationContactService.class),
                mock(MessageDispatchService.class), mock(SceneResolver.class), selfProvider);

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
    void gatewayOfflineNormalizesAndDispatchesThroughScene() {
        EventRecord event = matchedEvent("gateway_offline");
        AsyncResult result = runAsyncProcess(event, rule("device_offline"), false, true, scene());

        assertEquals("device_offline", result.ctx.getBizType());
        verify(result.sceneResolver).require("device_offline");
        verify(result.dispatch).dispatch(any(MessageContext.class), eq(result.scene), anyList());
    }

    @Test
    void unsupportedEventTypeNeverDispatches() {
        EventRecord event = matchedEvent("device_recovered");
        AsyncResult result = runAsyncProcess(event, rule("device_offline"), false, true, scene());

        assertNull(result.ctx);
        verify(result.dispatch, never()).dispatch(any(MessageContext.class), any(SceneDefinition.class), anyList());
        verify(result.dispatch, never()).recordFailure(any(MessageContext.class), any(), anyString(), anyString());
    }

    @Test
    void missingSceneWritesFailureLogAndNeverSends() {
        EventRecord event = matchedEvent("device_offline");
        AsyncResult result = runAsyncProcess(event, rule("device_offline"), false, false, null);

        assertNull(result.ctx);
        ArgumentCaptor<MessageContext> failureCaptor = ArgumentCaptor.forClass(MessageContext.class);
        verify(result.dispatch).recordFailure(failureCaptor.capture(), any(), eq("LOCAL_SCENE_UNKNOWN"), anyString());
        MessageContext failureCtx = failureCaptor.getValue();
        assertNotNull(failureCtx);
        assertEquals("device_offline", failureCtx.getBizType());
        assertEquals(7L, failureCtx.getTenantId());
        verify(result.dispatch, never()).dispatch(any(MessageContext.class), any(SceneDefinition.class), anyList());
    }

    @Test
    void dedupHitSkipsDispatch() {
        EventRecord event = matchedEvent("device_offline");
        event.setBizId("DEDUP-1");
        AsyncResult result = runAsyncProcess(event, rule("device_offline"), true, true, scene());

        assertNull(result.ctx);
        verify(result.ops).setIfAbsent(
                eq("netsight:event:dedup:DEDUP-1:device_offline"),
                eq("1"),
                eq(Duration.ofHours(24)));
        verify(result.dispatch, never()).dispatch(any(MessageContext.class), any(SceneDefinition.class), anyList());
    }

    @Test
    void customSendIntervalUsesRuleMinutesAsDedupTtl() {
        EventRecord event = matchedEvent("device_offline");
        event.setBizId("DEDUP-30");
        NotificationRule rule = rule("device_offline");
        rule.setSendIntervalMinutes(30);
        AsyncResult result = runAsyncProcess(event, rule, true, true, scene());

        assertNull(result.ctx);
        verify(result.ops).setIfAbsent(
                eq("netsight:event:dedup:DEDUP-30:device_offline"),
                eq("1"),
                eq(Duration.ofMinutes(30)));
        verify(result.dispatch, never()).dispatch(any(MessageContext.class), any(SceneDefinition.class), anyList());
    }

    @Test
    void zeroSendIntervalSkipsDedupGateAndDispatchesEveryTime() {
        EventRecord event = matchedEvent("device_offline");
        event.setBizId("DEDUP-0");
        NotificationRule rule = rule("device_offline");
        rule.setSendIntervalMinutes(0);
        AsyncResult result = runAsyncProcess(event, rule, true, true, scene());

        verify(result.ops, never()).setIfAbsent(anyString(), anyString(), any(Duration.class));
        verify(result.dispatch).dispatch(any(MessageContext.class), eq(result.scene), anyList());
    }

    @Test
    void orderDispatchBizTypeNeverEntersRuleMatching() {
        assertNonDeviceOfflineBizTypeNeverEntersRuleMatching("order_dispatch", "ORD-1");
    }

    @Test
    void loginCodeBizTypeNeverEntersRuleMatching() {
        assertNonDeviceOfflineBizTypeNeverEntersRuleMatching("login_code", "LOGIN-1");
    }

    @Test
    void deviceRecoveredClearsDedupKeysAndNeverDispatches() {
        EventRecord event = matchedEvent("device_recovered");
        event.setBizId("REC-1");
        AsyncResult result = runAsyncProcess(event, rule("device_offline"), false, true, scene());

        verifyRecoveryKeys(result.redisTemplate, "REC-1");
        assertNull(result.ctx);
        verify(result.dispatch, never()).dispatch(any(MessageContext.class), any(SceneDefinition.class), anyList());
        verify(result.dispatch, never()).recordFailure(any(MessageContext.class), any(), anyString(), anyString());
    }

    @Test
    void gatewayRecoveredClearsDedupKeysAndNeverDispatches() {
        EventRecord event = matchedEvent("gateway_recovered");
        event.setBizId("REC-2");
        AsyncResult result = runAsyncProcess(event, rule("device_offline"), false, true, scene());

        verifyRecoveryKeys(result.redisTemplate, "REC-2");
        assertNull(result.ctx);
        verify(result.dispatch, never()).dispatch(any(MessageContext.class), any(SceneDefinition.class), anyList());
    }

    @Test
    void resolvedDeviceRecoveredAlsoClearsFiringDedupKey() {
        EventRecord event = matchedEvent("device_recovered");
        event.setBizId("resolved_732934488");
        AsyncResult result = runAsyncProcess(event, rule("device_offline"), false, true, scene());

        verify(result.redisTemplate, times(1)).delete("netsight:event:dedup:firing_732934488:device_offline");
        verify(result.redisTemplate, times(1)).delete("netsight:event:dedup:resolved_732934488:device_offline");
        assertNull(result.ctx);
        verify(result.dispatch, never()).dispatch(any(MessageContext.class), any(SceneDefinition.class), anyList());
    }

    @Test
    void gatewayRecoveredAlsoClearsGatewayOfflineDedupKey() {
        EventRecord event = matchedEvent("gateway_recovered");
        event.setBizId("gateway:GW19920261122192456:gateway_recovered");
        AsyncResult result = runAsyncProcess(event, rule("device_offline"), false, true, scene());

        verify(result.redisTemplate, times(1))
                .delete("netsight:event:dedup:gateway:GW19920261122192456:offline:device_offline");
        verify(result.redisTemplate, times(1))
                .delete("netsight:event:dedup:gateway:GW19920261122192456:gateway_recovered:device_offline");
        assertNull(result.ctx);
        verify(result.dispatch, never()).dispatch(any(MessageContext.class), any(SceneDefinition.class), anyList());
    }

    // ---------- 辅助装配 ----------

    private void assertNonDeviceOfflineBizTypeNeverEntersRuleMatching(String eventType, String bizId) {
        EventRecord event = matchedEvent(eventType);
        event.setBizId(bizId);
        AsyncResult result = runAsyncProcess(event, rule(eventType), false, true, scene());

        verify(result.ruleService, never()).listEnabledRules(anyLong());
        verify(result.sceneResolver, never()).require(anyString());
        verify(result.dispatch, never()).dispatch(any(MessageContext.class), any(SceneDefinition.class), anyList());
        verify(result.dispatch, never()).recordFailure(any(MessageContext.class), any(), anyString(), anyString());

        ArgumentCaptor<EventRecord> updateCaptor = ArgumentCaptor.forClass(EventRecord.class);
        verify(result.eventMapper, atLeastOnce()).updateById(updateCaptor.capture());
        boolean hasSentStatus = updateCaptor.getAllValues().stream()
                .anyMatch(update -> "sent".equals(update.getStatus()));
        assertTrue(hasSentStatus, "非 device_offline 业务类型应回写 sent 状态");
    }

    private void verifyRecoveryKeys(StringRedisTemplate redisTemplate, String bizId) {
        verify(redisTemplate, times(1)).delete("netsight:event:dedup:" + bizId + ":device_offline");
        verify(redisTemplate, times(1)).delete("netsight:event:dedup:" + bizId + ":device_line_abnormal");
        verify(redisTemplate, times(1)).delete("netsight:event:dedup:" + bizId + ":gateway_offline");
    }

    private EventRecord matchedEvent(String eventType) {
        EventRecord event = new EventRecord();
        event.setId(88L);
        event.setTenantId(7L);
        event.setEventType(eventType);
        return event;
    }

    private NotificationRule rule(String eventType) {
        NotificationRule rule = new NotificationRule();
        rule.setId(3L);
        rule.setTenantId(7L);
        rule.setEventType(eventType);
        return rule;
    }

    private SceneDefinition scene() {
        return new SceneDefinition();
    }

    private static class AsyncResult {
        final MessageContext ctx;
        final MessageDispatchService dispatch;
        final EventRecordMapper eventMapper;
        final NotificationRuleService ruleService;
        final SceneResolver sceneResolver;
        final StringRedisTemplate redisTemplate;
        final ValueOperations<String, String> ops;
        final SceneDefinition scene;

        AsyncResult(MessageContext ctx, MessageDispatchService dispatch, EventRecordMapper eventMapper,
                    NotificationRuleService ruleService, SceneResolver sceneResolver,
                    StringRedisTemplate redisTemplate, ValueOperations<String, String> ops,
                    SceneDefinition scene) {
            this.ctx = ctx;
            this.dispatch = dispatch;
            this.eventMapper = eventMapper;
            this.ruleService = ruleService;
            this.sceneResolver = sceneResolver;
            this.redisTemplate = redisTemplate;
            this.ops = ops;
            this.scene = scene;
        }
    }

    private AsyncResult runAsyncProcess(EventRecord event, NotificationRule rule, boolean dedupHit,
                                        boolean sceneAvailable, SceneDefinition scene) {
        EventRecordMapper eventMapper = mock(EventRecordMapper.class);
        NotificationRuleService ruleService = mock(NotificationRuleService.class);
        NotificationLogService logService = mock(NotificationLogService.class);
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);
        ObjectMapper objectMapper = mock(ObjectMapper.class);
        SysTenantMapper tenantMapper = mock(SysTenantMapper.class);
        NotificationContactService contactService = mock(NotificationContactService.class);
        MessageDispatchService dispatchService = mock(MessageDispatchService.class);
        SceneResolver sceneResolver = mock(SceneResolver.class);

        lenient().when(eventMapper.selectById(event.getId())).thenReturn(event);
        lenient().when(ruleService.listEnabledRules(7L)).thenReturn(List.of(rule));
        lenient().when(ruleService.parseContactIds(rule)).thenReturn(List.of());
        lenient().when(contactService.resolveContacts(anyList(), anyLong())).thenReturn(List.of());
        if (sceneAvailable) {
            lenient().when(sceneResolver.require(anyString())).thenReturn(scene);
        } else {
            lenient().when(sceneResolver.require(anyString()))
                    .thenThrow(new LocalSceneException("LOCAL_SCENE_UNKNOWN", "场景未配置"));
        }
        lenient().when(dispatchService.dispatch(any(MessageContext.class), any(SceneDefinition.class), anyList()))
                .thenReturn(List.of());

        ValueOperations<String, String> ops = null;
        if (event.getBizId() != null && !event.getBizId().isBlank()) {
            @SuppressWarnings("unchecked")
            ValueOperations<String, String> mockedOps = mock(ValueOperations.class);
            ops = mockedOps;
            lenient().when(redisTemplate.opsForValue()).thenReturn(ops);
            lenient().when(ops.setIfAbsent(anyString(), anyString(), any(Duration.class)))
                    .thenReturn(!dedupHit);
        }

        EventCenterService service = newService(eventMapper, ruleService, redisTemplate,
                contactService, dispatchService, sceneResolver, mockObjectProvider(null));
        service.asyncProcess(event.getId());

        ArgumentCaptor<MessageContext> captor = ArgumentCaptor.forClass(MessageContext.class);
        verify(dispatchService, atMost(1)).dispatch(captor.capture(), any(SceneDefinition.class), anyList());
        List<MessageContext> capturedContexts = captor.getAllValues();
        MessageContext capturedContext = capturedContexts.isEmpty() ? null : capturedContexts.get(0);
        return new AsyncResult(capturedContext, dispatchService, eventMapper, ruleService,
                sceneResolver, redisTemplate, ops, scene);
    }

    private EventCenterService newService(EventRecordMapper eventMapper, NotificationRuleService ruleService,
                                          StringRedisTemplate redisTemplate,
                                          NotificationContactService contactService,
                                          MessageDispatchService dispatchService,
                                          SceneResolver sceneResolver,
                                          ObjectProvider<EventCenterService> selfProvider) {
        return new EventCenterService(eventMapper, ruleService, mock(NotificationLogService.class),
                redisTemplate, mock(ApplicationEventPublisher.class), mock(ObjectMapper.class),
                mock(SysTenantMapper.class), contactService, dispatchService, sceneResolver, selfProvider);
    }

    @SuppressWarnings("unchecked")
    private ObjectProvider<EventCenterService> mockObjectProvider(EventCenterService self) {
        ObjectProvider<EventCenterService> provider = mock(ObjectProvider.class);
        if (self != null) {
            when(provider.getObject()).thenReturn(self);
        }
        return provider;
    }
}
