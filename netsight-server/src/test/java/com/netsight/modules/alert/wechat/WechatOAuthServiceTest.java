package com.netsight.modules.alert.wechat;

import com.netsight.modules.alert.wechat.http.WechatHttpClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * 微信 OAuth 只依赖 sys_config 的授权凭据，与消息渠道完全解耦。
 */
@ExtendWith(MockitoExtension.class)
class WechatOAuthServiceTest {

    @Mock private WechatOAuthConfigService configService;
    @Mock private WechatHttpClient httpClient;
    @Mock private WechatBindingService bindingService;
    @Mock private StringRedisTemplate redis;
    @Mock private ValueOperations<String, String> valueOps;

    private WechatOAuthService service;

    @BeforeEach
    void setUp() {
        service = new WechatOAuthService(
                configService, httpClient, bindingService, redis, JsonMapper.builder().build());
    }

    @Test
    void startUsesConfiguredAppIdAndBaseUrl() {
        when(configService.appId()).thenReturn("wx-tenant-1");
        when(configService.publicBaseUrl()).thenReturn("https://api.example.com/prod-api");
        when(redis.opsForValue()).thenReturn(valueOps);

        WechatOAuthService.StartResult result = service.start("/m/login", "login", null, 1L);

        assertTrue(result.getUrl().contains("appid=wx-tenant-1"));
        assertTrue(result.getUrl().contains(
                "redirect_uri=https%3A%2F%2Fapi.example.com%2Fprod-api%2Fwechat%2Foauth%2Fcallback"));
        assertEquals("", result.getTicket());
    }

    @Test
    void startRejectsWhenAppIdMissing() {
        when(configService.appId()).thenReturn("");

        assertThrows(RuntimeException.class,
                () -> service.start("/m/login", "login", null, 1L));
    }

    @Test
    void callbackMapsMissingSecretToChannelConfig() {
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.get(anyString())).thenReturn(
                "{\"mode\":\"bind\",\"redirect\":\"/alert/contact\","
                        + "\"tenantId\":1,\"contactId\":3,\"pollTicket\":\"poll\"}");
        when(redis.delete(anyString())).thenReturn(true);
        when(configService.appId()).thenReturn("wx-1");
        when(configService.appSecret()).thenReturn("");

        String redirect = service.callback("code", "state");

        assertEquals("/alert/contact?wechatBindError=CHANNEL_CONFIG", redirect);
    }
}
