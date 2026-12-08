package com.netsight.modules.alert.message;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * 可配置通知规则的业务类型字典（D4）。
 * code=event_type 触发键；sceneCode=内容场景（message_scene.scene_code，等同模板 template_code）。
 * configurable=false 的类型仅落库/手动触发，不允许在规则页配置。
 */
public enum NotificationBusinessType {

    DEVICE_OFFLINE("device_offline", "设备离线", "tpl_device_offline", true),
    DEVICE_LINE_ABNORMAL("device_line_abnormal", "链路异常", "tpl_device_line", true),
    DEVICE_RECOVERED("device_recovered", "故障恢复", "tpl_device_recovered", true),
    DEVICE_CPU_HIGH("device_cpu_high", "CPU过高", "tpl_device_cpu_high", true),
    DEVICE_MEM_HIGH("device_mem_high", "内存过高", "tpl_device_mem_high", true),
    STOCK_LOW("stock_low", "库存预警", "tpl_stock_low", true),
    ORDER_DISPATCH("order_dispatch", "工单派发", "tpl_order_dispatch", true),
    GATEWAY_OFFLINE("gateway_offline", "网关离线", null, false),
    GATEWAY_RECOVERED("gateway_recovered", "网关恢复", null, false),
    MANUAL_NOTIFY("manual_notify", "手动通知", "tpl_manual", false);

    private final String code;
    private final String name;
    private final String sceneCode;
    private final boolean configurable;

    NotificationBusinessType(String code, String name, String sceneCode, boolean configurable) {
        this.code = code;
        this.name = name;
        this.sceneCode = sceneCode;
        this.configurable = configurable;
    }

    public String getCode() { return code; }
    public String getName() { return name; }
    public String getSceneCode() { return sceneCode; }
    public boolean isConfigurable() { return configurable; }

    public static Optional<NotificationBusinessType> fromCode(String code) {
        if (code == null || code.isBlank()) {
            return Optional.empty();
        }
        return Arrays.stream(values()).filter(e -> e.code.equals(code)).findFirst();
    }

    public static List<NotificationBusinessType> configurable() {
        return Arrays.stream(values()).filter(NotificationBusinessType::isConfigurable).toList();
    }

    /** 事件类型 → 内容场景；未登记/不可配返回 null（调用方决定兜底 tpl_manual）。 */
    public static String sceneOf(String code) {
        return fromCode(code).map(NotificationBusinessType::getSceneCode).orElse(null);
    }
}
