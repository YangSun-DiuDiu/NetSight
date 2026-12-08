package com.netsight.modules.alert.message;

import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;

import java.util.ArrayList;
import java.util.List;

/**
 * 模板 receiver_strategy_json 契约解析（D6）。纯函数、无 Spring 依赖，
 * 供模板校验、派发接收人解析、工单候选来源三处复用。
 * 契约：
 *  fixed            {"type":"fixed","contactIds":[1,2],"mergeMode":"override"}
 *  tenant_broadcast {"type":"tenant_broadcast"}
 *  dynamic          {"type":"dynamic","mergeMode":"override"}
 */
public final class ReceiverStrategy {

    public static final String FIXED = "fixed";
    public static final String TENANT_BROADCAST = "tenant_broadcast";
    public static final String DYNAMIC = "dynamic";
    public static final String OVERRIDE = "override";
    public static final String MERGE = "merge";

    private ReceiverStrategy() {
    }

    public static boolean isValidType(String type) {
        return FIXED.equals(type) || TENANT_BROADCAST.equals(type) || DYNAMIC.equals(type);
    }

    public static String type(String json) {
        try {
            return JSONUtil.parseObj(json).getStr("type");
        } catch (Exception e) {
            return null;
        }
    }

    /** mergeMode 仅认 merge，其余（含空/非法）一律 override（默认动态优先）。 */
    public static String mergeMode(String json) {
        try {
            String mode = JSONUtil.parseObj(json).getStr("mergeMode");
            return MERGE.equals(mode) ? MERGE : OVERRIDE;
        } catch (Exception e) {
            return OVERRIDE;
        }
    }

    /** 容错解析 fixed.contactIds；脏数据/空串返回空列表，绝不抛异常打断主流程。 */
    public static List<Long> fixedContactIds(String json) {
        List<Long> ids = new ArrayList<>();
        if (json == null || json.isBlank()) {
            return ids;
        }
        try {
            JSONObject obj = JSONUtil.parseObj(json);
            JSONArray arr = obj.getJSONArray("contactIds");
            if (arr == null) {
                return ids;
            }
            for (Object o : arr) {
                if (o instanceof Number n) {
                    ids.add(n.longValue());
                } else if (o != null && o.toString().matches("\\d+")) {
                    ids.add(Long.valueOf(o.toString()));
                }
            }
        } catch (Exception ignored) {
            // 脏 JSON 按无接收人处理
        }
        return ids;
    }
}
