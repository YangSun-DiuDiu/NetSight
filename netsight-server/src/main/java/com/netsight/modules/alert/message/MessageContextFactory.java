package com.netsight.modules.alert.message;

import com.netsight.modules.system.entity.SysTenant;
import com.netsight.modules.system.mapper.SysTenantMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;

/**
 * 消息上下文工厂：把业务对象翻译成统一 MessageContext，并补齐公共变量。
 * 上下文只存规范 snake_case 值；camelCase/历史别名由读取层兜底。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class MessageContextFactory {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final SysTenantMapper tenantMapper;

    public MessageContext create(String scene, Long tenantId, String bizId, String title,
                                 String severity, String jumpUrl, Map<String, String> vars) {
        Map<String, String> enriched = new HashMap<>(vars == null ? Map.of() : vars);
        enrich(enriched, tenantId, severity);

        return MessageContext.builder(scene, tenantId, bizId)
                .title(title == null ? "" : title)
                .severity(severity == null ? "" : severity)
                .jumpUrl(jumpUrl == null ? "" : jumpUrl)
                .putAll(enriched)
                .build();
    }

    private void enrich(Map<String, String> vars, Long tenantId, String severity) {
        vars.putIfAbsent("tenant_name", resolveTenantName(tenantId));
        vars.putIfAbsent("severity_text", severityText(severity));
        vars.putIfAbsent("event_state", severity == null ? "" : severity);
        vars.putIfAbsent("time", LocalDateTime.now().format(TIME_FMT));
    }

    private String resolveTenantName(Long tenantId) {
        if (tenantId == null) {
            return "";
        }
        try {
            SysTenant tenant = tenantMapper.selectById(tenantId);
            return tenant == null || tenant.getTenantName() == null ? "" : tenant.getTenantName();
        } catch (Exception e) {
            log.warn("解析租户名称失败 tenantId={}: {}", tenantId, e.getMessage());
            return "";
        }
    }

    private static String severityText(String severity) {
        if (severity == null || severity.isBlank()) {
            return "一般";
        }
        return switch (severity.toLowerCase()) {
            case "critical", "fatal", "emergency" -> "严重";
            case "warning", "warn", "major" -> "重要";
            case "resolved", "ok", "recovered" -> "已恢复";
            default -> "一般";
        };
    }
}
