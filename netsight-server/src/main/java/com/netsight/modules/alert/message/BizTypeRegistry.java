package com.netsight.modules.alert.message;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 消息业务类型白名单（替代 message_scene 字典表）。
 * 仅三类：设备离线通知、工单派单通知、登录验证码；事件中心只处理设备离线。
 */
public final class BizTypeRegistry {

    public static final String DEVICE_OFFLINE = "device_offline";
    public static final String ORDER_DISPATCH = "order_dispatch";
    public static final String LOGIN_CODE = "login_code";

    private static final Set<String> ALL = Set.of(DEVICE_OFFLINE, ORDER_DISPATCH, LOGIN_CODE);

    /** 原始事件类型 → 业务类型归一化（网关离线并入设备离线）。 */
    private static final Map<String, String> EVENT_ALIAS = Map.of(
            "gateway_offline", DEVICE_OFFLINE);

    private static final Map<String, List<String>> FAMILIES = Map.of(
            DEVICE_OFFLINE, List.of("sms", "wechat", "pushplus"),
            ORDER_DISPATCH, List.of("sms", "wechat", "pushplus"),
            LOGIN_CODE, List.of("sms"));

    private BizTypeRegistry() {
    }

    public static List<String> all() {
        return List.copyOf(ALL);
    }

    public static boolean isSupported(String bizType) {
        return bizType != null && ALL.contains(bizType);
    }

    /** 事件类型归一化：命中别名或本身是受支持业务类型时返回规范编码，否则 null（不通知）。 */
    public static String bizTypeOf(String eventType) {
        if (eventType == null) {
            return null;
        }
        String aliased = EVENT_ALIAS.get(eventType);
        if (aliased != null) {
            return aliased;
        }
        return ALL.contains(eventType) ? eventType : null;
    }

    public static List<String> allowedFamilies(String bizType) {
        if (bizType == null) {
            return List.of();
        }
        return FAMILIES.getOrDefault(bizType, List.of());
    }

    public static boolean isSystemBuiltin(String bizType) {
        return LOGIN_CODE.equals(bizType);
    }
}
