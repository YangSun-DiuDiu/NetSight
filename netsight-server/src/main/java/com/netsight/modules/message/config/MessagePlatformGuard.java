package com.netsight.modules.message.config;

import com.netsight.modules.message.scene.SceneCatalog;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * 启动期部署闸：把"配置错了"从线上事故降级为启动失败。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MessagePlatformGuard {

    private final MessagePlatformProperties properties;
    private final SceneCatalog catalog;
    private final Environment environment;

    @PostConstruct
    public void check() {
        List<String> profiles = Arrays.asList(environment.getActiveProfiles());
        boolean prod = profiles.contains("prod");

        if (properties.isMock() && prod) {
            throw new IllegalStateException("生产环境禁止 netsight.message-platform.mock=true");
        }
        if (!properties.isEnabled()) {
            log.warn("消息平台总开关关闭（netsight.message-platform.enabled=false），所有业务短信将只落失败日志、不发送");
            return;
        }
        if (properties.isMock()) {
            log.warn("消息平台处于 mock 模式，仅记录日志，不会真实发送（activeProfiles={}）", profiles);
            return;
        }
        if (!StringUtils.hasText(properties.getBaseUrl())) {
            throw new IllegalStateException("netsight.message-platform.enabled=true 时必须配置 base-url");
        }

        Map<String, String> defaultScenes = properties.getDefaultScenes();
        if (defaultScenes == null || defaultScenes.isEmpty()) {
            throw new IllegalStateException("netsight.message-platform.default-scenes 为空，业务链路将无法解析场景");
        }
        defaultScenes.forEach((bizType, code) -> {
            if (!StringUtils.hasText(code)) {
                throw new IllegalStateException("业务类型[" + bizType + "]的场景码为空");
            }
            if (catalog.find(code.trim()) == null) {
                throw new IllegalStateException("业务类型[" + bizType + "]指向的场景[" + code + "]未在场景目录中声明");
            }
        });

        log.info("消息平台就绪 baseUrl={} 场景数={} 业务映射={}",
                properties.getBaseUrl(), catalog.all().size(), defaultScenes);
    }
}
