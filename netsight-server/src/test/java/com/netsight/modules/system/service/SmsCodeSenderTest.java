package com.netsight.modules.system.service;

import com.netsight.modules.alert.entity.NotificationLog;
import com.netsight.modules.alert.message.MessageDispatchService;
import com.netsight.common.exception.ServiceException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 登录验证码发送：只依赖外部消息平台派发结果，不再有本地渠道兜底。
 */
@ExtendWith(MockitoExtension.class)
class SmsCodeSenderTest {

    @Mock private StringRedisTemplate redisTemplate;
    @Mock private MessageDispatchService dispatchService;

    @Test
    void mockSenderAlwaysReturnsConfiguredCodeAndRelaxedLimit() {
        MockSmsCodeSender sender = new MockSmsCodeSender();
        ReflectionTestUtils.setField(sender, "mockCode", "654321");

        assertEquals("654321", sender.generateCode());
        assertEquals(10, sender.rateLimitSeconds());
        sender.send("13800000000", "654321", "netsight:sms:code:13800000000");
    }

    @Test
    void realSenderGeneratesSixDigitCodeAndUsesProductionLimit() {
        RealSmsCodeSender sender = new RealSmsCodeSender(redisTemplate, dispatchService);

        assertTrue(sender.generateCode().matches("\\d{6}"));
        assertEquals(60, sender.rateLimitSeconds());
    }

    @Test
    void acceptedByPlatformKeepsCode() {
        NotificationLog accepted = new NotificationLog();
        accepted.setSuccess(1);
        when(dispatchService.dispatchDirect(any(), eq(List.of("13800000000"))))
                .thenReturn(List.of(accepted));

        RealSmsCodeSender sender = new RealSmsCodeSender(redisTemplate, dispatchService);
        sender.send("13800000000", "123456", "netsight:sms:code:13800000000");

        ArgumentCaptor<com.netsight.modules.alert.message.MessageContext> captor =
                ArgumentCaptor.forClass(com.netsight.modules.alert.message.MessageContext.class);
        verify(dispatchService).dispatchDirect(captor.capture(), eq(List.of("13800000000")));
        assertEquals("123456", captor.getValue().getVar("code"));
        verify(redisTemplate, never()).delete(any(String.class));
    }

    @Test
    void bizIdIsUniquePerSendSoPlatformIdempotencyDoesNotSwallowNewCode() {
        NotificationLog accepted = new NotificationLog();
        accepted.setSuccess(1);
        when(dispatchService.dispatchDirect(any(), eq(List.of("13800000000"))))
                .thenReturn(List.of(accepted));

        RealSmsCodeSender sender = new RealSmsCodeSender(redisTemplate, dispatchService);
        sender.send("13800000000", "111111", "netsight:sms:code:13800000000");
        sender.send("13800000000", "222222", "netsight:sms:code:13800000000");

        ArgumentCaptor<com.netsight.modules.alert.message.MessageContext> captor =
                ArgumentCaptor.forClass(com.netsight.modules.alert.message.MessageContext.class);
        verify(dispatchService, org.mockito.Mockito.times(2)).dispatchDirect(captor.capture(), eq(List.of("13800000000")));
        String first = captor.getAllValues().get(0).getBizId();
        String second = captor.getAllValues().get(1).getBizId();
        assertTrue(first.startsWith("13800000000:"));
        assertTrue(second.startsWith("13800000000:"));
        org.junit.jupiter.api.Assertions.assertNotEquals(first, second);
    }

    @Test
    void rejectedByPlatformClearsCodeAndThrows() {
        NotificationLog failed = new NotificationLog();
        failed.setSuccess(0);
        failed.setErrorMsg("400004 缺少必填变量");
        when(dispatchService.dispatchDirect(any(), any())).thenReturn(List.of(failed));

        RealSmsCodeSender sender = new RealSmsCodeSender(redisTemplate, dispatchService);

        assertThrows(ServiceException.class,
                () -> sender.send("13800000000", "123456", "netsight:sms:code:13800000000"));
        verify(redisTemplate).delete("netsight:sms:code:13800000000");
    }

    @Test
    void emptyResultClearsCodeAndThrows() {
        when(dispatchService.dispatchDirect(any(), any())).thenReturn(List.of());

        RealSmsCodeSender sender = new RealSmsCodeSender(redisTemplate, dispatchService);

        assertThrows(ServiceException.class,
                () -> sender.send("13800000000", "123456", "netsight:sms:code:13800000000"));
        verify(redisTemplate).delete("netsight:sms:code:13800000000");
    }
}
