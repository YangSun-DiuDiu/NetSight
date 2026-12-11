package com.netsight.modules.alert.service;

import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 通知接收人策略解析器（兼容新老两种存储格式）。
 *
 * <p>新格式为严格 JSON：{@code {"type":"fixed","contactIds":[1,2]}}；
 * 历史数据存在 JS 对象字面量风格的非标准 JSON：{@code {type: fixed, contactIds: [1]}}
 * （键名未加引号，Jackson 严格解析会抛异常并被上层吞成空接收人，导致规则命中但无人可发）。
 *
 * <p>策略体结构固定且极小，这里用宽松正则统一提取：contactIds 键名的引号可选，
 * 数组元素支持数字或带引号数字；严格 JSON 与历史格式均可命中，避免反序列化异常打断事件/工单链路。
 */
public final class NotificationStrategyParser {

    /** 匹配 contactIds 数组：键名引号可选，捕获方括号内的原始元素串。 */
    private static final Pattern CONTACT_IDS_PATTERN =
            Pattern.compile("\"?contactIds\"?\\s*:\\s*\\[([^\\]]*)]");

    private NotificationStrategyParser() {
    }

    /**
     * 从接收人策略文本中提取联系人 ID 列表（保持出现顺序、去空白）。
     *
     * @param raw receiver_strategy_json 原始文本，可为 null/空白
     * @return 联系人 ID 列表；无 contactIds、空数组或无法解析时返回空列表（不返回 null）
     */
    public static List<Long> parseContactIds(String raw) {
        if (!StringUtils.hasText(raw)) {
            return List.of();
        }
        List<Long> ids = new ArrayList<>();
        Matcher matcher = CONTACT_IDS_PATTERN.matcher(raw);
        if (!matcher.find()) {
            return ids;
        }
        String body = matcher.group(1);
        if (!StringUtils.hasText(body)) {
            return ids;
        }
        for (String part : body.split(",")) {
            // 兼容 ["1"] / ['1'] 这类带引号元素，去掉首尾成对引号后再按纯数字解析
            String token = part.trim().replaceAll("^[\"']|[\"']$", "");
            if (token.matches("\\d+")) {
                ids.add(Long.valueOf(token));
            }
        }
        return ids;
    }
}
