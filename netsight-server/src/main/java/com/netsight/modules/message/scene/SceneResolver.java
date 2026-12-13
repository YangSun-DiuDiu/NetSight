package com.netsight.modules.message.scene;

import com.netsight.modules.message.config.MessagePlatformProperties;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * 场景解析：业务类型 → 全局场景码。
 * <p>租户不可选场景；tenantId 不参与路由，只随报文透传用于平台溯源。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SceneResolver {

    private final MessagePlatformProperties properties;
    private final SceneCatalog catalog;

    /**
     * 解析业务类型对应场景；未配置（空值）返回 null，由调用方决定是否落失败日志。
     */
    public SceneDefinition resolveOrNull(String bizType) {
        String code = properties.getDefaultScenes() == null ? null : properties.getDefaultScenes().get(bizType);
        if (!StringUtils.hasText(code)) {
            return null;
        }
        SceneDefinition def = catalog.require(code.trim());
        if (!bizType.equals(def.getBizType())) {
            throw new LocalSceneException("LOCAL_SCENE_INVALID",
                    "场景[" + code + "]声明的 bizType[" + def.getBizType() + "]与业务类型[" + bizType + "]不一致");
        }
        return def;
    }

    /**
     * 解析业务类型对应场景；未配置直接抛 LOCAL_SCENE_UNKNOWN。
     */
    public SceneDefinition require(String bizType) {
        SceneDefinition def = resolveOrNull(bizType);
        if (def == null) {
            throw new LocalSceneException("LOCAL_SCENE_UNKNOWN", "业务类型[" + bizType + "]未配置全局场景");
        }
        return def;
    }
}
