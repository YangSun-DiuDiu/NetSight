package com.netsight.modules.message.scene;

import com.netsight.modules.message.config.MessagePlatformProperties;
import jakarta.annotation.PostConstruct;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.yaml.snakeyaml.Yaml;
import tools.jackson.databind.ObjectMapper;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 场景目录：从 YAML 加载平台场景与变量契约，启动时校验，运行时只读。
 * <p>场景码、变量名全部数据化，Java 里不写死模板号或变量名。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SceneCatalog {

    private static final Pattern SCENE_CODE = Pattern.compile("^[A-Z][A-Z0-9_]{2,63}$");
    private static final Set<String> RECEIVE_TYPES = Set.of("MOBILE", "OPENID");
    private static final Set<String> VAR_TYPES = Set.of("STRING", "INT", "DECIMAL", "BOOL");

    private final MessagePlatformProperties properties;
    private final ResourceLoader resourceLoader;
    private final ObjectMapper objectMapper;

    private volatile Map<String, SceneDefinition> scenes = Map.of();

    @PostConstruct
    public void load() {
        Resource resource = resourceLoader.getResource(properties.getSceneCatalog());
        if (!resource.exists()) {
            throw new IllegalStateException("消息场景目录不存在: " + properties.getSceneCatalog());
        }
        Map<String, Object> root;
        try (InputStream in = resource.getInputStream()) {
            Object loaded = new Yaml().load(in);
            if (!(loaded instanceof Map<?, ?> map)) {
                throw new IllegalStateException("消息场景目录格式非法: " + properties.getSceneCatalog());
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> casted = (Map<String, Object>) map;
            root = casted;
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("读取消息场景目录失败: " + e.getMessage(), e);
        }

        SceneCatalogFile file = objectMapper.convertValue(root, SceneCatalogFile.class);
        if (file == null || file.getScenes() == null || file.getScenes().isEmpty()) {
            throw new IllegalStateException("消息场景目录为空");
        }
        Map<String, SceneDefinition> map = new LinkedHashMap<>();
        for (SceneDefinition def : file.getScenes()) {
            validate(def);
            if (map.putIfAbsent(def.getCode(), def) != null) {
                throw new IllegalStateException("消息场景码重复: " + def.getCode());
            }
        }
        this.scenes = Map.copyOf(map);
        log.info("消息场景目录加载完成，共 {} 个场景: {}", scenes.size(), scenes.keySet());
    }

    public SceneDefinition require(String code) {
        SceneDefinition def = scenes.get(code);
        if (def == null) {
            throw new LocalSceneException("LOCAL_SCENE_UNKNOWN", "平台场景未在本地目录声明: " + code);
        }
        return def;
    }

    public SceneDefinition find(String code) {
        return code == null ? null : scenes.get(code);
    }

    public List<SceneDefinition> all() {
        return List.copyOf(scenes.values());
    }

    private void validate(SceneDefinition def) {
        if (def == null || !StringUtils.hasText(def.getCode())) {
            throw new IllegalStateException("消息场景码不能为空");
        }
        if (!SCENE_CODE.matcher(def.getCode()).matches()) {
            throw new IllegalStateException("消息场景码不符合平台规则 ^[A-Z][A-Z0-9_]{2,63}$: " + def.getCode());
        }
        if (!StringUtils.hasText(def.getBizType())) {
            throw new IllegalStateException("消息场景缺少 bizType: " + def.getCode());
        }
        if (!RECEIVE_TYPES.contains(def.getReceiveType())) {
            throw new IllegalStateException("消息场景 receiveType 非法: " + def.getCode() + " -> " + def.getReceiveType());
        }
        List<SceneVariable> vars = def.getVariables() == null ? List.of() : def.getVariables();
        List<SceneVariable> checked = new ArrayList<>();
        for (SceneVariable v : vars) {
            if (v == null || !StringUtils.hasText(v.getName()) || !StringUtils.hasText(v.getSource())) {
                throw new IllegalStateException("消息场景变量缺少 name/source: " + def.getCode());
            }
            if (!VAR_TYPES.contains(v.getType())) {
                throw new IllegalStateException("消息场景变量类型非法: " + def.getCode() + "." + v.getName());
            }
            if (checked.stream().anyMatch(x -> x.getName().equals(v.getName()))) {
                throw new IllegalStateException("消息场景变量重复: " + def.getCode() + "." + v.getName());
            }
            checked.add(v);
        }
        def.setVariables(checked);
    }

    @Data
    public static class SceneCatalogFile {
        private List<SceneDefinition> scenes = new ArrayList<>();
    }
}
