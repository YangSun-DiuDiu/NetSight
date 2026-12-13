package com.netsight.modules.message.scene;

import lombok.Getter;

/**
 * 本地场景/变量错误：不调用平台，直接落失败日志。
 */
@Getter
public class LocalSceneException extends RuntimeException {

    /** LOCAL_SCENE_UNKNOWN / LOCAL_SCENE_INVALID / LOCAL_VAR_MISSING / LOCAL_VAR_INVALID / LOCAL_CONFIG_MISSING */
    private final String code;

    public LocalSceneException(String code, String message) {
        super(message);
        this.code = code;
    }
}
