package com.netsight.modules.alert.message;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 消息业务类型白名单。
 * <p>四类：设备离线、工单派单、点检任务通知、登录验证码；事件中心只处理设备离线。
 * <p>业务类型只负责"找哪个场景"，模板与渠道由外部消息平台持有。
 */
public final class BizTypeRegistry {

    public static final String DEVICE_OFFLINE = "device_offline";
    public static final String ORDER_DISPATCH = "order_dispatch";
    public static final String INSPECTION_NOTICE = "inspection_notice";
    public static final String LOGIN_CODE = "login_code";

    private static final Set<String> ALL = Set.of(DEVICE_OFFLINE, ORDER_DISPATCH, INSPECTION_NOTICE, LOGIN_CODE);

    /** 原始事件类型 → 业务类型归一化（网关离线并入设备离线）。 */
    private static final Map<String, String> EVENT_ALIAS = Map.of(
            "gateway_offline", DEVICE_OFFLINE);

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
}
