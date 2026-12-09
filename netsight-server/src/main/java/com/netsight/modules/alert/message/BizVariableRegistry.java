package com.netsight.modules.alert.message;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 三业务类型的模板变量元数据（替代 message_variable 表与 SmsTemplateRegistry 场景条目）。
 * key 为模板占位符权威名（snake_case），前端变量面板与短信渲染校验共用。
 */
public final class BizVariableRegistry {

    public record VariableDef(String key, String label, String type, String example,
                              String description, boolean required) {
    }

    private static final Map<String, List<VariableDef>> VARIABLES = new LinkedHashMap<>();

    static {
        VARIABLES.put("device_offline", List.of(
                new VariableDef("device_name", "设备名称", "string", "核心交换机-01", "离线设备名称", true),
                new VariableDef("device_ip", "设备 IP", "string", "192.168.1.10", "离线设备管理 IP", true),
                new VariableDef("device_type", "设备类型", "string", "交换机", "设备类别", false),
                new VariableDef("location", "安装位置", "string", "慈溪机房 A 柜", "设备位置", false),
                new VariableDef("severity_text", "级别文案", "string", "严重", "告警级别中文", false),
                new VariableDef("tenant_name", "租户名称", "string", "联通慈溪", "所属租户", false),
                new VariableDef("time", "发生时间", "string", "2026-12-09 10:00:00", "事件发生时间", true)
        ));
        VARIABLES.put("order_dispatch", List.of(
                new VariableDef("order_no", "工单编号", "string", "WO20261209001", "派单工单编号", true),
                new VariableDef("repairer_name", "维修人", "string", "张三", "被指派维修人姓名", true),
                new VariableDef("fault_desc", "故障描述", "string", "设备离线", "故障摘要", false),
                new VariableDef("device_name", "设备名称", "string", "核心交换机-01", "工单关联设备", false),
                new VariableDef("device_ip", "设备 IP", "string", "192.168.1.10", "工单关联设备 IP", false),
                new VariableDef("device_type", "设备类型", "string", "交换机", "设备类别", false),
                new VariableDef("location", "安装位置", "string", "慈溪机房 A 柜", "设备位置", false),
                new VariableDef("content", "工单内容", "string", "请尽快处理", "工单描述/备注", false),
                new VariableDef("tenant_name", "租户名称", "string", "联通慈溪", "所属租户", false),
                new VariableDef("time", "派单时间", "string", "2026-12-09 10:05:00", "派单时间", true)
        ));
        VARIABLES.put("login_code", List.of(
                new VariableDef("code", "验证码", "string", "123456", "短信验证码", true),
                new VariableDef("expire_minutes", "有效期(分钟)", "number", "5", "验证码有效时长", true),
                new VariableDef("phone_masked", "脱敏手机号", "string", "138****8000", "接收手机号脱敏", false)
        ));
    }

    private BizVariableRegistry() {
    }

    public static List<VariableDef> variables(String bizType) {
        return VARIABLES.getOrDefault(bizType, List.of());
    }

    public static Set<String> keys(String bizType) {
        return variables(bizType).stream().map(VariableDef::key).collect(Collectors.toUnmodifiableSet());
    }
}
