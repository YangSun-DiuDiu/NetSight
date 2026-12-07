package com.netsight.modules.alert.message;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 短信固定模板注册表（平台锁定，租户不可修改）。
 * <p>一段审核通过的阿里云/腾讯云物理模板对应一个 {@link Entry}：固定模板号 + 该模板声明的占位符有序列表。
 * 渲染器只有一个（{@code SmsMessageRenderer}），区分模板的是本注册表条目，而不是多个渲染器实现。
 * <ul>
 *     <li>{@code templateCode} 为空表示该场景组尚未申请固定模板号，渲染时回落存量通道实例配置的模板号（仅过渡兼容）；</li>
 *     <li>占位符 {@code required=true} 取值为空时阻断发送；可选变量为空则不放入下发参数，避免向模板多传/空传变量；</li>
 *     <li>新增业务模块时，先在 {@code message_variable} 字典登记变量，再在本注册表补条目，无需改动渲染器。</li>
 * </ul>
 */
public final class SmsTemplateRegistry {

    private SmsTemplateRegistry() {
    }

    /** 单个占位符：供应商变量名 → 上下文规范变量名（snake_case）。 */
    public record SmsVar(String provider, String source, boolean required) {
    }

    /** 固定模板条目：模板号 + 有序占位符列表 + 备注。 */
    public record Entry(String templateCode, List<SmsVar> vars, String remark) {
    }

    private static SmsVar var(String provider, String source, boolean required) {
        return new SmsVar(provider, source, required);
    }

    /** 设备告警组：设备离线/恢复/CPU/内存/外线异常。可选变量为空时不下发。 */
    private static final Entry DEVICE_ALERT = new Entry(
            null,
            List.of(
                    var("deviceName", "device_name", true),
                    var("deviceIp", "device_ip", true),
                    var("time", "time", true),
                    var("location", "location", false),
                    var("tenantName", "tenant_name", false)),
            "设备告警；固定模板号待业务在存量 SMS_512061244 / SMS_512755790 间选定后回填");

    /** 点检派单组。 */
    private static final Entry INSPECTION = new Entry(
            "SMS_512780741",
            List.of(
                    var("planName", "plan_name", true),
                    var("planDate", "plan_date", true),
                    var("deviceCount", "device_count", true)),
            "点检任务通知");

    /** 登录验证码组：验证码模板仅允许 1 个变量。 */
    private static final Entry AUTH_CODE = new Entry(
            "SMS_512231197",
            List.of(var("code", "code", true)),
            "登录验证码；验证码模板仅支持一个变量");

    /** 工单派单组：固定模板号待申请。 */
    private static final Entry ORDER_DISPATCH = new Entry(
            null,
            List.of(
                    var("orderNo", "order_no", true),
                    var("repairerName", "repairer_name", true),
                    var("deviceName", "device_name", true),
                    var("deviceIp", "device_ip", true)),
            "工单派单；固定模板号待申请");

    /** 备件库存预警组：固定模板号待申请。 */
    private static final Entry STOCK_LOW = new Entry(
            null,
            List.of(
                    var("partName", "part_name", true),
                    var("quantity", "quantity", true),
                    var("location", "location", false)),
            "备件库存预警；固定模板号待申请");

    /** 手动通知组：固定模板号待申请。 */
    private static final Entry MANUAL = new Entry(
            null,
            List.of(var("content", "content", true)),
            "手动通知；固定模板号待申请");

    private static final Map<String, Entry> SCENE_MAP = Map.ofEntries(
            Map.entry("tpl_login_code", AUTH_CODE),
            Map.entry("tpl_device_offline", DEVICE_ALERT),
            Map.entry("tpl_device_recovered", DEVICE_ALERT),
            Map.entry("tpl_device_cpu_high", DEVICE_ALERT),
            Map.entry("tpl_device_line", DEVICE_ALERT),
            Map.entry("tpl_device_mem_high", DEVICE_ALERT),
            Map.entry("tpl_inspection_dispatch", INSPECTION),
            Map.entry("tpl_order_dispatch", ORDER_DISPATCH),
            Map.entry("tpl_stock_low", STOCK_LOW),
            Map.entry("tpl_manual", MANUAL));

    /** 按场景编码解析固定模板条目；未登记场景返回空，由渲染器走存量兼容回落。 */
    public static Optional<Entry> resolve(String sceneCode) {
        if (sceneCode == null || sceneCode.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(SCENE_MAP.get(sceneCode));
    }

    /** 供字典覆盖层使用：返回条目有序占位符；未登记场景返回空列表。 */
    public static List<SmsVar> varsOf(String sceneCode) {
        return resolve(sceneCode).map(Entry::vars).orElse(List.of());
    }
}
