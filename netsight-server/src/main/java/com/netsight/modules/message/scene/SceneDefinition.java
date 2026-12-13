package com.netsight.modules.message.scene;

import lombok.Data;

import java.util.ArrayList;
import java.util.List;

/**
 * 平台场景定义（来自 message-platform-scene-catalog.yml）。
 */
@Data
public class SceneDefinition {

    /** 平台场景码，形如 AUTH_SMS_CODE。 */
    private String code;

    /** NetSight 业务类型（BizTypeRegistry）。 */
    private String bizType;

    /** MOBILE / OPENID。 */
    private String receiveType = "MOBILE";

    private String description;

    private List<SceneVariable> variables = new ArrayList<>();
}
