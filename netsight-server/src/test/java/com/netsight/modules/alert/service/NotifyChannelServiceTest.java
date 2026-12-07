package com.netsight.modules.alert.service;

import com.netsight.common.exception.ServiceException;
import com.netsight.modules.alert.channel.ChannelRegistry;
import com.netsight.modules.alert.channel.NotificationChannelSender;
import com.netsight.modules.alert.channel.SendRequest;
import com.netsight.modules.alert.channel.SendResult;
import com.netsight.modules.alert.entity.NotifyChannel;
import com.netsight.modules.alert.mapper.NotifyChannelMapper;
import com.netsight.common.util.TokenCrypto;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NotifyChannelServiceTest {

    @Mock
    private NotifyChannelMapper channelMapper;

    @Mock
    private ChannelRegistry channelRegistry;

    @Mock
    private TokenCrypto tokenCrypto;

    private NotifyChannelService service;

    @BeforeEach
    void setUp() {
        service = new NotifyChannelService(
                channelMapper, JsonMapper.builder().build(), tokenCrypto, channelRegistry);
    }

    private NotifyChannel channel(Long id, Long tenantId, String appId, int enabled) {
        NotifyChannel c = new NotifyChannel();
        c.setId(id);
        c.setTenantId(tenantId);
        c.setChannelType("wechat");
        c.setChannelName("服务号-" + id);
        c.setEnabled(enabled);
        c.setConfigJson("{\"appId\":\"" + appId + "\",\"appSecret\":\"secret\"}");
        return c;
    }

    @Test
    void resolveChannelsRejectsChannelOfAnotherTenant() {
        when(channelMapper.selectById(7L)).thenReturn(channel(7L, 7L, "wx-shared", 1));

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.resolveChannels(List.of(7L), 1L));

        assertEquals("通道不属于当前租户，拒绝使用", exception.getMessage());
    }

    @Test
    void resolveChannelsRejectsMissingChannel() {
        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.resolveChannels(List.of(7L), 1L));

        assertEquals("通道不存在或不属于当前租户，拒绝使用", exception.getMessage());
    }

    @Test
    void resolveChannelsSkipsDisabledOwnChannel() {
        when(channelMapper.selectById(20L)).thenReturn(channel(20L, 1L, "wx-shared", 0));

        List<Map<String, Object>> result = service.resolveChannels(List.of(20L), 1L);

        assertEquals(0, result.size());
    }

    @Test
    void resolveChannelsReturnsOwnChannel() {
        when(channelMapper.selectById(20L)).thenReturn(channel(20L, 1L, "wx-shared", 1));

        List<Map<String, Object>> result = service.resolveChannels(List.of(20L), 1L);

        assertEquals(1, result.size());
        assertEquals(20L, result.get(0).get("channelId"));
        assertEquals(1L, result.get(0).get("tenantId"));
        assertEquals("wx-shared", ((Map<?, ?>) result.get(0).get("config")).get("appId"));
    }

    @Test
    void assertChannelUsableRejectsChannelOfAnotherTenant() {
        when(channelMapper.selectById(7L)).thenReturn(channel(7L, 7L, "wx-shared", 1));

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.assertChannelUsable(7L, 1L));

        assertEquals("绑定的通道不存在、未启用或不属于当前租户", exception.getMessage());
    }

    @Test
    void requireOAuthChannelRejectsExplicitChannelOfAnotherTenant() {
        when(channelMapper.selectById(7L)).thenReturn(channel(7L, 7L, "wx-shared", 1));

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.requireOAuthChannel(7L, 1L));

        assertEquals("微信公众号通道不属于当前租户", exception.getMessage());
    }

    @Test
    void requireOAuthChannelDefaultSameAppIdPicksSmallestId() {
        when(channelMapper.selectList(any())).thenReturn(List.of(
                channel(20L, 1L, "wx-shared", 1),
                channel(21L, 1L, "wx-shared", 1)));

        Map<String, Object> result = service.requireOAuthChannel(null, 1L);

        assertEquals(20L, result.get("channelId"));
        assertEquals("wx-shared", ((Map<?, ?>) result.get("config")).get("appId"));
    }

    @Test
    void requireOAuthChannelDefaultDifferentAppIdsAreRejected() {
        when(channelMapper.selectList(any())).thenReturn(List.of(
                channel(20L, 1L, "wx-a", 1),
                channel(21L, 1L, "wx-b", 1)));

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.requireOAuthChannel(null, 1L));

        assertEquals("存在多个微信服务号，请显式指定 OAuth 通道 ID", exception.getMessage());
    }

    @Test
    void requireTenantWechatChannelIdSameAppIdPicksSmallestId() {
        when(channelMapper.selectList(any())).thenReturn(List.of(
                channel(20L, 1L, "wx-shared", 1),
                channel(21L, 1L, "wx-shared", 1)));

        assertEquals(20L, service.requireTenantWechatChannelId(1L));
    }

    @Test
    void requireTenantWechatChannelIdDifferentAppIdsAreRejected() {
        when(channelMapper.selectList(any())).thenReturn(List.of(
                channel(20L, 1L, "wx-a", 1),
                channel(21L, 1L, "wx-b", 1)));

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.requireTenantWechatChannelId(1L));

        assertEquals("该租户存在多个微信服务号，请指定 channelId", exception.getMessage());
    }

    @Test
    void prodRejectsChannelConfigWithMockModeTrue() {
        ReflectionTestUtils.setField(service, "activeProfile", "prod");
        NotifyChannel c = channel(20L, 1L, "wx-shared", 1);
        c.setConfigJson("{\"appId\":\"wx-shared\",\"appSecret\":\"secret\",\"mockMode\":true}");
        when(channelMapper.selectById(20L)).thenReturn(c);

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.resolveChannels(List.of(20L), 1L));

        assertEquals("生产环境禁止使用已开启模拟发送的渠道：服务号-20", exception.getMessage());
    }

    @Test
    void prodRejectsSavingChannelWithMockModeTrue() {
        ReflectionTestUtils.setField(service, "activeProfile", "prod");
        NotifyChannel c = channel(null, 1L, "wx-shared", 1);
        c.setConfigJson("{\"appId\":\"wx-shared\",\"appSecret\":\"secret\",\"mockMode\":true}");

        ServiceException exception = assertThrows(ServiceException.class, () -> service.add(c));

        assertEquals("生产环境禁止开启模拟发送（mockMode=true）", exception.getMessage());
    }

    @Test
    void prodChannelMetaHidesMockModeField() {
        ReflectionTestUtils.setField(service, "activeProfile", "prod");

        Map<String, Object> wechatMeta = service.listChannelMeta().stream()
                .filter(m -> "wechat".equals(m.get("type")))
                .findFirst().orElseThrow();
        @SuppressWarnings("unchecked")
        List<Map<String, String>> fields = (List<Map<String, String>>) wechatMeta.get("fields");

        assertEquals(0, fields.stream().filter(f -> "mockMode".equals(f.get("key"))).count());
    }

    @Test
    void smsMetaDoesNotExposeProviderTemplateCodeOrVarNames() {
        Map<String, Object> aliyun = service.listChannelMeta().stream()
                .filter(m -> "aliyun_sms".equals(m.get("type"))).findFirst().orElseThrow();
        Map<String, Object> tencent = service.listChannelMeta().stream()
                .filter(m -> "tencent_sms".equals(m.get("type"))).findFirst().orElseThrow();
        @SuppressWarnings("unchecked")
        List<Map<String, String>> aliyunFields = (List<Map<String, String>>) aliyun.get("fields");
        @SuppressWarnings("unchecked")
        List<Map<String, String>> tencentFields = (List<Map<String, String>>) tencent.get("fields");

        assertTrue(aliyunFields.stream().noneMatch(f -> "templateCode".equals(f.get("key"))));
        assertTrue(aliyunFields.stream().noneMatch(f -> "templateVarNames".equals(f.get("key"))));
        assertTrue(tencentFields.stream().noneMatch(f -> "templateId".equals(f.get("key"))));
        // 签名与凭据字段保留
        assertTrue(aliyunFields.stream().anyMatch(f -> "signName".equals(f.get("key"))));
        assertTrue(tencentFields.stream().anyMatch(f -> "signName".equals(f.get("key"))));
    }

    // ==================== 渠道连通性测试：显式测试目标 ====================

    private NotifyChannel smsChannel(Long id) {
        NotifyChannel c = new NotifyChannel();
        c.setId(id);
        c.setTenantId(0L);
        c.setChannelType("aliyun_sms");
        c.setChannelName("短信-测试");
        c.setEnabled(1);
        c.setConfigJson("{\"accessKeyId\":\"ak\",\"accessKeySecret\":\"sk\","
                + "\"signName\":\"NetSight\",\"templateCode\":\"SMS_1\"}");
        return c;
    }

    @Test
    void testChannelRejectsBlankPhoneWithoutSending() {
        when(channelMapper.selectById(30L)).thenReturn(smsChannel(30L));
        NotificationChannelSender sender = mock(NotificationChannelSender.class);
        when(channelRegistry.get("aliyun_sms")).thenReturn(sender);

        Map<String, Object> out = service.testChannel(30L, "  ");

        assertEquals(false, out.get("success"));
        assertEquals("请填写接收测试短信的手机号", out.get("errorMsg"));
        verify(sender, never()).send(any());
    }

    @Test
    void testChannelRejectsInvalidPhoneWithoutSending() {
        when(channelMapper.selectById(30L)).thenReturn(smsChannel(30L));
        NotificationChannelSender sender = mock(NotificationChannelSender.class);
        when(channelRegistry.get("aliyun_sms")).thenReturn(sender);

        Map<String, Object> out = service.testChannel(30L, "12345");

        assertEquals(false, out.get("success"));
        assertEquals("手机号格式不正确，应为 11 位大陆手机号", out.get("errorMsg"));
        verify(sender, never()).send(any());
    }

    @Test
    void testChannelSendsToExplicitPhoneAndMasksIt() {
        when(channelMapper.selectById(30L)).thenReturn(smsChannel(30L));
        NotificationChannelSender sender = mock(NotificationChannelSender.class);
        when(channelRegistry.get("aliyun_sms")).thenReturn(sender);
        when(sender.send(any())).thenReturn(SendResult.builder().success(true).costTime(12L).build());

        Map<String, Object> out = service.testChannel(30L, "13800138000");

        ArgumentCaptor<SendRequest> captor = ArgumentCaptor.forClass(SendRequest.class);
        verify(sender).send(captor.capture());
        assertEquals(List.of("13800138000"), captor.getValue().getReceiverList());
        assertEquals(true, out.get("success"));
        assertEquals("138****8000", out.get("maskedTarget"));
    }

    @Test
    void testPushplusUsesExplicitTokenOnlyForThisRequest() {
        NotifyChannel c = new NotifyChannel();
        c.setId(31L);
        c.setTenantId(0L);
        c.setChannelType("pushplus");
        c.setChannelName("PushPlus-测试");
        c.setEnabled(1);
        c.setConfigJson("{\"token\":\"old-token-value-1234\"}");
        when(channelMapper.selectById(31L)).thenReturn(c);
        NotificationChannelSender sender = mock(NotificationChannelSender.class);
        when(channelRegistry.get("pushplus")).thenReturn(sender);
        when(sender.send(any())).thenReturn(SendResult.builder().success(true).costTime(8L).build());

        Map<String, Object> out = service.testChannel(31L, "abcdef1234567890abcdef1234567890");

        ArgumentCaptor<SendRequest> captor = ArgumentCaptor.forClass(SendRequest.class);
        verify(sender).send(captor.capture());
        assertEquals("abcdef1234567890abcdef1234567890",
                captor.getValue().getChannelConfig().get("token"));
        assertEquals("已填写", out.get("maskedTarget"));
    }
}

