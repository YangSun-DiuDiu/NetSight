# 消息通知三模块职责重划 v5 实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 把 NetSight 消息通知的「渠道 / 模板 / 规则」三模块重切为——渠道只管发送参数、模板按渠道类型内聚「内容 + 变量定义 + 接收人策略」、规则只绑定业务类型（event_type）一对一模板；严格单渠道，一次性删除短信代码注册表与规则旧列。

**Architecture:** 规则经 `(tenant_id, event_type)` 唯一、以 `scene_code + channel_type` 逻辑定位唯一模板行，模板行绑具体 `channel_id` 实例；模板新增 `variables_json`（短信变量权威）与 `receiver_strategy_json`（fixed/tenant_broadcast/dynamic + mergeMode）；派发统一走 `MessageDispatchService`，接收人解析下沉到模板策略；`SmsMessageRenderer` 改为只渲染模板 JSON；v1.4.4 SQL 完成回填、收口与 DROP。

**Tech Stack:** 后端 Spring Boot 4 / Java 21 / MyBatis-Plus / MySQL 8 / Redis；Jackson 3.x（包名 `tools.jackson`），消息层 JSON 多用 Hutool（`cn.hutool.json`）；测试 JUnit5 + Mockito（纯单测，无 Spring 容器）。前端 Vue 2.6 + Element UI 2.15 + vue-cli 4，Node16 构建，无前端测试框架。

**Spec:** `docs/消息通知三模块职责重划方案-v5-20261208.md`（v1.0 定稿，D1–D7 已拍板）。本计划从该 spec 推导，执行者须同时读 spec 与本计划。

---

## Global Constraints

- **工作树（唯一可写代码位置）**：`D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support`，分支 `feature/wechat-mp-full-support`（基线 HEAD `eec91c5`，已与 origin 一致）。主仓库 `D:\gitee\gitee\NetSight1.0`（master）**只读勿动**；`E:\gitee\NetSight1.0` 已不存在。
- **工具链（Windows PowerShell，命令用 PowerShell 语法）**：
  - JDK：`D:\DevTools\jdk-21`；Maven：`D:\DevTools\apache-maven-3.9.6\bin\mvn.cmd`。
  - 前端构建 Node16：`D:\DevTools\node16`（`npm run build:prod`）；系统 Node v22 仅用于跑前端纯函数临时验证脚本，不用于构建。
  - PowerShell 7 可用 `&&`；若宿主是 5.1 则用 `;` 分行。`-Dtest=A,B` 逗号列表整体加引号；`@{u}` 需引号。
- **后端包根**：`com.netsight.modules.alert`（实体 `entity`、Mapper `mapper`、服务 `service`、派发 `message`、渲染 `message.render`、控制器 `controller`）。
- **JSON 库口径**：实体/Controller 透传用 `tools.jackson.databind.ObjectMapper`（Spring Bean，构造器注入）；消息契约解析（`variables_json`/`receiver_strategy_json`/`render_spec_json`）统一用 Hutool `JSONUtil`/`JSONObject`/`JSONArray`（静态、无注入），与 `SpecText`、`MessageTemplateResolver` 现状一致。
- **测试风格（必须沿用）**：`@ExtendWith(MockitoExtension.class)` 纯 Mockito；被测 Service 用 `new XxxService(...)` 手动构造，**构造参数顺序 = `final` 字段声明顺序**。新增 `final` 依赖后，所有手动 `new` 该 Service 的测试必须同步补 mock，否则编译失败。
- **多租户**：异步线程无登录态，跨表查询显式带 `tenantId` 并沿用 `@InterceptorIgnore(tenantLine = "true")`；登录态 Controller 沿用 `SecurityUtils.getTenantId()` / `isSuperAdmin()` 口径。
- **提交规范**：每个 Task 结束独立 commit，中文 conventional commit（如 `feat(notify): 模板新增变量与接收人策略字段`）；部署完成后默认 `git push origin feature/wechat-mp-full-support`，无需再问。
- **115 测试环境（部署/只读核对专用）**：`115.159.194.149:22` root；密码只走环境变量 `$env:NAMS_SSH_PASSWORD`（或 `SSH_PASSWORD`），**禁止落盘/写进脚本/提交**；MySQL `sadmin/Chinaunicom@1358` 库 `netsight`（`127.0.0.1:3306`）；Redis `127.0.0.1:6379` 无密码（裸 `redis-cli` 须显式 `-h 127.0.0.1 -p 6379`）。后端 `/opt/nams-server`（8080，profile=staging，`netsight-server.jar`，`start.sh/stop.sh/app.pid`），前端 `/opt/nams-ui/dist`（nginx 80，`/prod-api/` 反代 127.0.0.1:8080）。
- **115 留痕（强制）**：旧 jar/dist 备份到 `/opt/nams-server/backups/`（带时间戳与 `v5` 标签），并在 `/opt/nams-server/RELEASES.md` 追加台账（部署时间、分支、commit、变更说明、jar md5、备份文件名、健康检查结果、迁移执行结果）。
- **禁止触碰**：旧机 `192.168.1.55`、生产 `1.94.26.126`。
- **D1–D7 硬约束**：严格单渠道（无双触达，双渠道诉求拆业务类型）；规则存 `scene_code + channel_type` 精确匹配（不做族归一）；模板维持绑具体 `channel_id`；业务类型在规则页下拉选择、后端枚举权威；短信变量权威在模板 `variables_json`；动态接收人默认 override、可选 merge；迁移回填后一次性 DROP 旧列并物理删除 `SmsTemplateRegistry`，不留过渡列/胶水字段。
- **前后端同批次发布**：规则实体删除 `receiverStrategyJson` 后，旧前端提交该字段依赖 Jackson 默认忽略未知属性（Spring Boot 默认 `fail-on-unknown-properties=false`，`tools.jackson` 3.x 同默认）；仍须同批次上线，不保留兼容字段。

---

## File Structure（文件地图）

### 后端新增
| 文件 | 职责 |
|---|---|
| `netsight-server/src/main/java/com/netsight/modules/alert/message/NotificationBusinessType.java` | 可配规则业务类型枚举（code/name/sceneCode/configurable），D4 唯一权威 |
| `netsight-server/src/main/java/com/netsight/modules/alert/message/ReceiverStrategy.java` | `receiver_strategy_json` 纯函数解析/校验（type/mergeMode/contactIds），三处复用 |
| `netsight-server/src/main/java/com/netsight/modules/alert/dto/BusinessTypeVO.java` | business-types 接口返回结构（也可用 `Map<String,Object>`，二选一，推荐 VO 更清晰） |
| `netsight-server/sql/netsight-upgrade-v1.4.4-notify-responsibility-v5.sql` | 加列→回填→收口→DROP→复验，幂等可重跑 |

### 后端修改
| 文件 | 改动要点 |
|---|---|
| `entity/NotificationTemplate.java` | +`variablesJson`、+`receiverStrategyJson` |
| `entity/NotificationRule.java` | +`channelType`；旧 `receiverStrategyJson` 在 Task 8 与全部引用同批删除（Task 1 先保留以保证每 Task 可编译） |
| `mapper/NotificationTemplateMapper.java` | +`selectBySceneAndChannel`、`selectEnabledByScene`、`countEnabledSameSceneType` |
| `service/NotificationTemplateService.java` | 唯一性改 `(tenant,code,channelType)`；变量/接收人 JSON 校验；删除引用拦截；注入 `NotificationContactService`、`NotificationRuleMapper` |
| `service/NotificationRuleService.java` | 业务类型枚举校验、scene 后端映射、channelType 模板存在校验；注入 `NotificationTemplateMapper`（Task 3 四参）+ `NotifyChannelMapper`（Task 4 五参）；`parseContactIds` 在 Task 8 随字段删除 |
| `service/NotificationContactService.java` | +`parseFixedContactIds`、`resolveReceiversForTemplate`（fixed/tenant_broadcast/dynamic + override/merge） |
| `message/MessageDispatchService.java` | +`dispatchByTemplate`；`dispatchByScene` 多渠道选行；接收人分支改模板策略；手动 `dispatch` 显式 override |
| `message/MessageTemplateResolver.java` | `merge()` 透传两个新 JSON 字段（**关键缺口，见 Task 6**） |
| `message/MessageDictionaryService.java` | 删 `overlayRegistry`/注册表分支，`listVariables` 恢复纯 DB 合并 |
| `message/render/SmsMessageRenderer.java` | 模板号取 `render_spec_json.providerTemplateCode`、变量遍历 `variables_json`；删注册表依赖 |
| `service/EventCenterService.java` | 规则→`(scene,channelType)` 定位模板→`dispatchByTemplate`；删规则接收人解析；场景映射改引用枚举 |
| `modules/workorder/service/WorkOrderService.java` | `collectCandidateRepairers` 候选来源改模板 `receiver_strategy_json`；删私有 `parseContactIds(String)`；注入 `NotificationTemplateMapper` |
| `controller/NotificationRuleController.java` | +`GET /alert/rule/business-types` |

### 后端删除
- `message/SmsTemplateRegistry.java`（物理删除；无独立测试类，引用方为 `SmsMessageRenderer`、`MessageDictionaryService` 及对应测试）。

### 后端测试（新增/修改）
- 新增：`NotificationBusinessTypeTest`、`ReceiverStrategyTest`。
- 修改：`NotificationTemplateServiceTest`、`NotificationRuleServiceTest`、`NotificationContactServiceTest`、`MessageDispatchServiceTest`、`MessageTemplateResolverTest`、`MessageDictionaryServiceTest`、`EventCenterServiceReceiveEventTest`（3 处构造）、`WorkOrderServiceTest`（构造补 mock + 候选用例）、`RendererTest`/`SmsMessageRendererTest`（若存在）。

### 前端修改
| 文件 | 改动 |
|---|---|
| `netsight-ui/src/utils/messageVars.js` | +`parseVariablesJson`/`stringifyVariablesJson`/`validateTemplateVariables`/`buildReceiverSummary` |
| `netsight-ui/src/api/alert/rule.js` | +`businessTypes()`；更新提交口径注释 |
| `netsight-ui/src/views/alert/rule/index.vue` | 三段式（业务类型→模板→规则名/条件）；删接收人；列表改模板列 |
| `netsight-ui/src/views/alert/template/index.vue` | 接收人分区 + 短信变量编辑器 + 供应商模板号 + 列表摘要列 |
| `netsight-ui/src/views/alert/event/index.vue` | **不改代码**，仅回归（渠道单选、联系人多选、pushplus 免联系人已符合） |

---

# P1 数据模型与契约（后端）

## Task 1: 实体字段 + Mapper 查询 + 业务类型枚举

**Files:**
- Modify: `netsight-server/src/main/java/com/netsight/modules/alert/entity/NotificationTemplate.java`
- Modify: `netsight-server/src/main/java/com/netsight/modules/alert/entity/NotificationRule.java`
- Modify: `netsight-server/src/main/java/com/netsight/modules/alert/mapper/NotificationTemplateMapper.java`
- Create: `netsight-server/src/main/java/com/netsight/modules/alert/message/NotificationBusinessType.java`
- Create: `netsight-server/src/main/java/com/netsight/modules/alert/message/ReceiverStrategy.java`
- Test: `netsight-server/src/test/java/com/netsight/modules/alert/message/NotificationBusinessTypeTest.java`
- Test: `netsight-server/src/test/java/com/netsight/modules/alert/message/ReceiverStrategyTest.java`

**Interfaces:**
- Produces:
  - `NotificationTemplate#getVariablesJson()/setVariablesJson(String)`、`getReceiverStrategyJson()/setReceiverStrategyJson(String)`（Lombok `@Data` 自动生成）。
  - `NotificationRule#getChannelType()/setChannelType(String)`。**本 Task 保留旧 `receiverStrategyJson` 字段与 getter**（EventCenter/WorkOrder/RuleService 旧引用仍在编译），该字段在 Task 8 与全部引用点同一编译单元删除，避免中间 Task 编译断裂。
  - `NotificationTemplateMapper#selectBySceneAndChannel(Long tenantId,String sceneCode,String channelType):NotificationTemplate`
  - `NotificationTemplateMapper#selectEnabledByScene(Long tenantId,String sceneCode):List<NotificationTemplate>`
  - `NotificationTemplateMapper#countEnabledSameSceneType(Long tenantId,String templateCode,String channelType,Long excludeId):long`
  - `NotificationBusinessType`：`code/name/sceneCode/configurable` 四元组；`static Optional<NotificationBusinessType> fromCode(String)`、`static List<NotificationBusinessType> configurable()`、`static String sceneOf(String code)`。
  - `ReceiverStrategy`：常量 `FIXED/TENANT_BROADCAST/DYNAMIC/OVERRIDE/MERGE`；`static String type(String json)`、`static String mergeMode(String json)`、`static List<Long> fixedContactIds(String json)`、`static boolean isValidType(String)`。

- [ ] **Step 1: 先写失败测试 `NotificationBusinessTypeTest`**

```java
package com.netsight.modules.alert.message;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class NotificationBusinessTypeTest {

    @Test
    void configurableContainsSevenPushableTypesAndExcludesGatewayAndManual() {
        List<NotificationBusinessType> all = NotificationBusinessType.configurable();
        List<String> codes = all.stream().map(NotificationBusinessType::getCode).toList();
        assertEquals(7, codes.size());
        assertTrue(codes.contains("device_offline"));
        assertTrue(codes.contains("device_line_abnormal"));
        assertTrue(codes.contains("device_recovered"));
        assertTrue(codes.contains("device_cpu_high"));
        assertTrue(codes.contains("device_mem_high"));
        assertTrue(codes.contains("stock_low"));
        assertTrue(codes.contains("order_dispatch"));
        assertFalse(codes.contains("gateway_offline"));
        assertFalse(codes.contains("gateway_recovered"));
        assertFalse(codes.contains("manual_notify"));
    }

    @Test
    void sceneOfMapsEventTypeToSceneCode() {
        assertEquals("tpl_device_offline", NotificationBusinessType.sceneOf("device_offline"));
        assertEquals("tpl_order_dispatch", NotificationBusinessType.sceneOf("order_dispatch"));
        assertNull(NotificationBusinessType.sceneOf("gateway_offline"));
        assertNull(NotificationBusinessType.sceneOf("not_exist"));
    }

    @Test
    void fromCodeReturnsEmptyForUnknown() {
        assertTrue(NotificationBusinessType.fromCode("xxx").isEmpty());
        assertEquals("设备离线", NotificationBusinessType.fromCode("device_offline").orElseThrow().getName());
    }
}
```

- [ ] **Step 2: 写失败测试 `ReceiverStrategyTest`**

```java
package com.netsight.modules.alert.message;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class ReceiverStrategyTest {

    @Test
    void parsesFixedContactIdsFromNumbersAndStrings() {
        String json = "{\"type\":\"fixed\",\"contactIds\":[12,15,\"18\"],\"mergeMode\":\"override\"}";
        assertEquals(List.of(12L, 15L, 18L), ReceiverStrategy.fixedContactIds(json));
        assertEquals("fixed", ReceiverStrategy.type(json));
        assertEquals("override", ReceiverStrategy.mergeMode(json));
    }

    @Test
    void mergeModeDefaultsOverrideAndAcceptsMerge() {
        assertEquals("override", ReceiverStrategy.mergeMode("{\"type\":\"fixed\",\"contactIds\":[1]}"));
        assertEquals("merge", ReceiverStrategy.mergeMode("{\"mergeMode\":\"merge\"}"));
    }

    @Test
    void malformedJsonReturnsEmptyInsteadOfThrowing() {
        assertEquals(List.of(), ReceiverStrategy.fixedContactIds("{bad json"));
        assertNull(ReceiverStrategy.type(null));
        assertFalse(ReceiverStrategy.isValidType("weird"));
        assertTrue(ReceiverStrategy.isValidType("tenant_broadcast"));
    }
}
```

- [ ] **Step 3: 运行测试确认编译失败（类不存在）**

```powershell
cd D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support\netsight-server
& "D:\DevTools\apache-maven-3.9.6\bin\mvn.cmd" -q -Dtest="NotificationBusinessTypeTest,ReceiverStrategyTest" test
```
Expected: 编译失败，`找不到符号 NotificationBusinessType / ReceiverStrategy`。

- [ ] **Step 4: 实现 `NotificationBusinessType`**

```java
package com.netsight.modules.alert.message;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * 可配置通知规则的业务类型字典（D4）。
 * code=event_type 触发键；sceneCode=内容场景（message_scene.scene_code，等同模板 template_code）。
 * configurable=false 的类型仅落库/手动触发，不允许在规则页配置。
 */
public enum NotificationBusinessType {

    DEVICE_OFFLINE("device_offline", "设备离线", "tpl_device_offline", true),
    DEVICE_LINE_ABNORMAL("device_line_abnormal", "链路异常", "tpl_device_line", true),
    DEVICE_RECOVERED("device_recovered", "故障恢复", "tpl_device_recovered", true),
    DEVICE_CPU_HIGH("device_cpu_high", "CPU过高", "tpl_device_cpu_high", true),
    DEVICE_MEM_HIGH("device_mem_high", "内存过高", "tpl_device_mem_high", true),
    STOCK_LOW("stock_low", "库存预警", "tpl_stock_low", true),
    ORDER_DISPATCH("order_dispatch", "工单派发", "tpl_order_dispatch", true),
    GATEWAY_OFFLINE("gateway_offline", "网关离线", null, false),
    GATEWAY_RECOVERED("gateway_recovered", "网关恢复", null, false),
    MANUAL_NOTIFY("manual_notify", "手动通知", "tpl_manual", false);

    private final String code;
    private final String name;
    private final String sceneCode;
    private final boolean configurable;

    NotificationBusinessType(String code, String name, String sceneCode, boolean configurable) {
        this.code = code;
        this.name = name;
        this.sceneCode = sceneCode;
        this.configurable = configurable;
    }

    public String getCode() { return code; }
    public String getName() { return name; }
    public String getSceneCode() { return sceneCode; }
    public boolean isConfigurable() { return configurable; }

    public static Optional<NotificationBusinessType> fromCode(String code) {
        if (code == null || code.isBlank()) {
            return Optional.empty();
        }
        return Arrays.stream(values()).filter(e -> e.code.equals(code)).findFirst();
    }

    public static List<NotificationBusinessType> configurable() {
        return Arrays.stream(values()).filter(NotificationBusinessType::isConfigurable).toList();
    }

    /** 事件类型 → 内容场景；未登记/不可配返回 null（调用方决定兜底 tpl_manual）。 */
    public static String sceneOf(String code) {
        return fromCode(code).map(NotificationBusinessType::getSceneCode).orElse(null);
    }
}
```

- [ ] **Step 5: 实现 `ReceiverStrategy`（Hutool 纯函数）**

```java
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
```

- [ ] **Step 6: 改两个实体**

`NotificationTemplate.java` 在 `renderSpecJson` 字段后、`specVersion` 前插入：

```java
    /** 模板变量定义 JSON（短信权威）：[{source,provider,varType,required,example,description,sort}] */
    private String variablesJson;

    /** 接收人策略 JSON：fixed 联系人组 / tenant_broadcast 租户群发 / dynamic 调用方传入 */
    private String receiverStrategyJson;
```

`NotificationRule.java`：**本 Task 只新增、不删除**——保留第 30–31 行 `receiverStrategyJson` 字段（Task 8 统一删除）；在 `sceneCode` 字段后新增：

```java
    /** 绑定的模板渠道类型（与 notification_template.channel_type 精确匹配，如 aliyun_sms/wechat/pushplus） */
    private String channelType;
```

- [ ] **Step 7: 给 `NotificationTemplateMapper` 增加三个方法**（追加到接口内，沿用 `@InterceptorIgnore(tenantLine="true")` 与 `@Select` 风格）

```java
    /**
     * 按场景 + 渠道类型定位唯一启用模板行（规则链路 / 直派兜底）。
     * 同 (tenant,template_code,channel_type) 启用行由应用层唯一性保证唯一；ORDER BY id 兜底。
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT * FROM notification_template WHERE tenant_id = #{tenantId} " +
            "AND template_code = #{sceneCode} AND channel_type = #{channelType} " +
            "AND channel_id IS NOT NULL AND enabled = 1 AND del_flag = 0 ORDER BY id ASC LIMIT 1")
    NotificationTemplate selectBySceneAndChannel(@Param("tenantId") Long tenantId,
                                                @Param("sceneCode") String sceneCode,
                                                @Param("channelType") String channelType);

    /** 列出租户某场景下全部启用且绑定实例的模板行（业务类型字典接口 / 直派选行用）。 */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT * FROM notification_template WHERE tenant_id = #{tenantId} " +
            "AND template_code = #{sceneCode} AND channel_id IS NOT NULL " +
            "AND enabled = 1 AND del_flag = 0 ORDER BY id ASC")
    List<NotificationTemplate> selectEnabledByScene(@Param("tenantId") Long tenantId,
                                                    @Param("sceneCode") String sceneCode);

    /** 统计同场景同渠道类型的启用模板行数（应用层唯一性校验，排除自身；excludeId 传 0 表示新增）。 */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT COUNT(1) FROM notification_template WHERE tenant_id = #{tenantId} " +
            "AND template_code = #{templateCode} AND channel_type = #{channelType} " +
            "AND enabled = 1 AND del_flag = 0 AND id <> #{excludeId}")
    long countEnabledSameSceneType(@Param("tenantId") Long tenantId,
                                   @Param("templateCode") String templateCode,
                                   @Param("channelType") String channelType,
                                   @Param("excludeId") Long excludeId);
```

- [ ] **Step 8: 运行测试确认通过 + 编译整个模块**

```powershell
& "D:\DevTools\apache-maven-3.9.6\bin\mvn.cmd" -q -Dtest="NotificationBusinessTypeTest,ReceiverStrategyTest" test
& "D:\DevTools\apache-maven-3.9.6\bin\mvn.cmd" -q -pl netsight-server compile
```
Expected: 两个测试类全绿；`compile` BUILD SUCCESS（本 Task 只新增字段/方法，旧 `receiverStrategyJson` 与 `parseContactIds` 均保留，main 与既有测试应全部可编译；若有既有测试因新增 Mapper 方法无关的原因失败，记录但不阻塞，Task 3/8 收口）。

- [ ] **Step 9: 提交**

```powershell
git add netsight-server/src/main/java/com/netsight/modules/alert/message/NotificationBusinessType.java `
  netsight-server/src/main/java/com/netsight/modules/alert/message/ReceiverStrategy.java `
  netsight-server/src/main/java/com/netsight/modules/alert/entity/NotificationTemplate.java `
  netsight-server/src/main/java/com/netsight/modules/alert/entity/NotificationRule.java `
  netsight-server/src/main/java/com/netsight/modules/alert/mapper/NotificationTemplateMapper.java `
  netsight-server/src/test/java/com/netsight/modules/alert/message/
git commit -m "feat(notify): v5 实体/Mapper/业务类型枚举/接收人策略工具"
```

---

## Task 2: 模板 JSON 契约校验 + 唯一性收紧 + 删除引用拦截

**Files:**
- Modify: `netsight-server/src/main/java/com/netsight/modules/alert/service/NotificationTemplateService.java`
- Test: `netsight-server/src/test/java/com/netsight/modules/alert/service/NotificationTemplateServiceTest.java`

**Interfaces:**
- Consumes: `NotificationTemplateMapper#countEnabledSameSceneType`、`NotificationContactService#resolveContacts(List<Long>,Long)`、`NotificationRuleMapper`（新增注入）、`MessageRendererRegistry.familyOf(String)`（静态族归一）。
- Produces（Service 内私有方法，供本类 add/update/delete 调用）：
  - `private void validateVariablesJson(String channelType, String variablesJson)`
  - `private void validateReceiverStrategy(String channelType, String receiverStrategyJson, Long tenantId)`
  - `private void assertNoEnabledRuleReference(NotificationTemplate exist)`

- [ ] **Step 1: 先写失败测试（在 `NotificationTemplateServiceTest` 追加；构造器改为 5 参）**

现有 `setUp()` 第 45–46 行：

```java
service = new NotificationTemplateService(
        templateMapper, JsonMapper.builder().build(), notifyChannelService);
```

改为（新增 `contactService`、`ruleMapper` 两个 `@Mock` 字段并传入；字段声明顺序须与 Service 新构造器一致）：

```java
@Mock private NotificationContactService contactService;
@Mock private NotificationRuleMapper ruleMapper;

@BeforeEach
void setUp() {
    service = new NotificationTemplateService(
            templateMapper, JsonMapper.builder().build(), notifyChannelService,
            contactService, ruleMapper);
}
```

追加用例（核心断言，其余按同模式补全）：

```java
@Test
void rejectsDuplicateEnabledTemplateSameSceneAndChannelType() {
    when(templateMapper.countEnabledSameSceneType(any(), any(), any(), anyLong())).thenReturn(1L);
    NotificationTemplate t = wechatTemplate("{}");
    t.setChannelType("wechat");
    ServiceException ex = assertThrows(ServiceException.class, () -> service.addTemplate(t));
    assertTrue(ex.getMessage().contains("该场景在该渠道类型下已有启用模板"));
    verify(templateMapper, never()).insert(any());
}

@Test
void acceptsSameSceneDifferentChannelType() {
    when(templateMapper.countEnabledSameSceneType(any(), any(), any(), anyLong())).thenReturn(0L);
    when(notifyChannelService.assertChannelUsable(any(), any())).thenReturn(true);
    NotificationTemplate t = wechatTemplate("{}");
    t.setChannelType("wechat");
    service.addTemplate(t);
    verify(templateMapper).insert(any(NotificationTemplate.class));
}

@Test
void rejectsDuplicateSourceInSmsVariablesJson() {
    NotificationTemplate t = smsTemplate();
    t.setVariablesJson("[{\"source\":\"device_name\",\"provider\":\"deviceName\",\"required\":1},"
            + "{\"source\":\"device_name\",\"provider\":\"deviceIp\",\"required\":1}]");
    ServiceException ex = assertThrows(ServiceException.class, () -> service.addTemplate(t));
    assertTrue(ex.getMessage().contains("source 重复"));
}

@Test
void rejectsInvalidProviderName() {
    NotificationTemplate t = smsTemplate();
    t.setVariablesJson("[{\"source\":\"device_name\",\"provider\":\"1bad\",\"required\":1}]");
    assertThrows(ServiceException.class, () -> service.addTemplate(t));
}

@Test
void rejectsFixedReceiverWithMissingContact() {
    when(contactService.resolveContacts(anyList(), any())).thenReturn(List.of());
    NotificationTemplate t = smsTemplate();
    t.setReceiverStrategyJson("{\"type\":\"fixed\",\"contactIds\":[99],\"mergeMode\":\"override\"}");
    ServiceException ex = assertThrows(ServiceException.class, () -> service.addTemplate(t));
    assertTrue(ex.getMessage().contains("接收人不存在或已停用"));
}

@Test
void rejectsTenantBroadcastOnSmsChannel() {
    NotificationTemplate t = smsTemplate();
    t.setReceiverStrategyJson("{\"type\":\"tenant_broadcast\"}");
    assertThrows(ServiceException.class, () -> service.addTemplate(t));
}

@Test
void blocksDeleteWhenReferencedByEnabledRule() {
    NotificationTemplate exist = wechatTemplate("{}");
    exist.setId(5L);
    when(templateMapper.selectById(5L)).thenReturn(exist);
    when(ruleMapper.selectCount(any())).thenReturn(1L);
    ServiceException ex = assertThrows(ServiceException.class, () -> service.deleteTemplate(5L));
    assertTrue(ex.getMessage().contains("被启用规则引用"));
    verify(templateMapper, never()).deleteById(anyLong());
}

private NotificationTemplate smsTemplate() {
    NotificationTemplate t = new NotificationTemplate();
    t.setTenantId(7L);
    t.setTemplateCode("tpl_device_offline");
    t.setChannelType("aliyun_sms");
    t.setChannelId(3L);
    t.setContent("{{device_name}}");
    t.setRenderSpecJson("{\"providerTemplateCode\":\"SMS_1\"}");
    return t;
}
```

> 说明：`wechatTemplate(...)` 工厂已存在（测试文件第 54 行），复用；`smsTemplate()` 为新增工厂。`assertChannelUsable` 是 void 方法，Mockito 默认 doNothing，无需 stub（除非要验证异常）。

- [ ] **Step 2: 运行确认红**

```powershell
& "D:\DevTools\apache-maven-3.9.6\bin\mvn.cmd" -q -Dtest="NotificationTemplateServiceTest" test
```
Expected: 编译失败（构造器参数数量不匹配 / 新方法不存在）。

- [ ] **Step 3: 改 `NotificationTemplateService`**

新增 import 与字段（字段声明顺序即构造器顺序，务必与测试一致）：

```java
import com.netsight.modules.alert.entity.NotificationRule;
import com.netsight.modules.alert.mapper.NotificationRuleMapper;
import com.netsight.modules.alert.message.ReceiverStrategy;
import com.netsight.modules.alert.message.MessageRendererRegistry;
import com.netsight.modules.alert.service.NotificationContactService;
import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
```

```java
    private final NotificationTemplateMapper templateMapper;
    private final ObjectMapper objectMapper;
    private final NotifyChannelService notifyChannelService;
    private final NotificationContactService contactService;
    private final NotificationRuleMapper ruleMapper;
```

`addTemplate` 改造（替换现有第 63–80 行方法体中的唯一性计数段，并在渠道校验后追加 JSON 校验）：

```java
    public void addTemplate(NotificationTemplate template) {
        if (template.getChannelId() == null) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "模板必须绑定通道实例（channelId 不能为空）");
        }
        validateWechatContent(template.getChannelType(), template.getContent());
        if (template.getTenantId() == null) {
            template.setTenantId(SecurityUtils.getTenantId());
        }
        notifyChannelService.assertChannelUsable(template.getChannelId(), template.getTenantId());
        validateVariablesJson(template.getChannelType(), template.getVariablesJson());
        validateReceiverStrategy(template.getChannelType(), template.getReceiverStrategyJson(), template.getTenantId());
        long duplicate = templateMapper.countEnabledSameSceneType(
                template.getTenantId(), template.getTemplateCode(), template.getChannelType(), 0L);
        if (duplicate > 0) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(),
                    "该场景在该渠道类型下已有启用模板，请修改原模板或停用后再建");
        }
        templateMapper.insert(template);
    }
```

`updateTemplate` 改造：在 `assertChannelUsable` 后追加同样两个校验；唯一性段替换为：

```java
        long duplicate = templateMapper.countEnabledSameSceneType(
                exist.getTenantId(), effectiveCode, channelType, template.getId());
        if (duplicate > 0) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(),
                    "该场景在该渠道类型下已有启用模板，请修改原模板或停用后再建");
        }
```

`deleteTemplate` 在 `checkTenantPermission` 后、`deleteById` 前加：

```java
        assertNoEnabledRuleReference(exist);
```

新增三个私有方法：

```java
    /** 短信族变量定义校验；非短信族不允许写 variables_json（微信变量在 content 描述符 fields 中）。 */
    private void validateVariablesJson(String channelType, String variablesJson) {
        boolean smsFamily = "sms".equals(MessageRendererRegistry.familyOf(channelType));
        if (!StringUtils.hasText(variablesJson)) {
            return;
        }
        if (!smsFamily) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "仅短信模板支持变量定义 variables_json");
        }
        JSONArray arr;
        try {
            arr = JSONUtil.parseArray(variablesJson);
        } catch (Exception e) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "变量定义必须是合法 JSON 数组");
        }
        Set<String> sources = new HashSet<>();
        Set<String> providers = new HashSet<>();
        Set<Object> sorts = new HashSet<>();
        for (Object o : arr) {
            if (!(o instanceof JSONObject v)) {
                throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "变量定义每一项必须是对象");
            }
            String source = v.getStr("source");
            String provider = v.getStr("provider");
            if (!StringUtils.hasText(source) || !source.matches("[a-z][a-z0-9_]*")) {
                throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "变量 source 必须为 snake_case 且非空: " + source);
            }
            if (!sources.add(source)) {
                throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "变量 source 重复: " + source);
            }
            if (!StringUtils.hasText(provider) || !provider.matches("[A-Za-z][A-Za-z0-9_]*")) {
                throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "变量 provider 必须字母开头且非空: " + provider);
            }
            if (!providers.add(provider)) {
                throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "变量 provider 重复: " + provider);
            }
            Integer required = v.getInt("required", 0);
            if (required == null || (required != 0 && required != 1)) {
                throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "变量 required 只能为 0 或 1: " + source);
            }
            Object sort = v.get("sort");
            if (sort != null && !sorts.add(sort)) {
                throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "变量 sort 重复: " + sort);
            }
        }
    }

    /** 接收人策略结构与业务约束校验。 */
    private void validateReceiverStrategy(String channelType, String strategyJson, Long tenantId) {
        if (!StringUtils.hasText(strategyJson)) {
            return;
        }
        String type = ReceiverStrategy.type(strategyJson);
        if (!ReceiverStrategy.isValidType(type)) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "接收人策略 type 非法: " + type);
        }
        if (ReceiverStrategy.TENANT_BROADCAST.equals(type)
                && !"pushplus".equals(MessageRendererRegistry.familyOf(channelType))) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "租户群发仅 PushPlus 渠道支持");
        }
        if (ReceiverStrategy.FIXED.equals(type)) {
            List<Long> ids = ReceiverStrategy.fixedContactIds(strategyJson);
            if (ids.isEmpty()) {
                throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "固定接收人组 contactIds 不能为空");
            }
            List<NotificationContact> contacts = contactService.resolveContacts(ids, tenantId);
            if (contacts.size() != ids.size()) {
                throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "接收人不存在或已停用，请重新选择");
            }
        }
    }

    /** 删除前拦截：仍被启用规则按 (scene_code, channel_type) 引用。 */
    private void assertNoEnabledRuleReference(NotificationTemplate exist) {
        Long count = ruleMapper.selectCount(new LambdaQueryWrapper<NotificationRule>()
                .eq(NotificationRule::getTenantId, exist.getTenantId())
                .eq(NotificationRule::getSceneCode, exist.getTemplateCode())
                .eq(NotificationRule::getChannelType, exist.getChannelType())
                .eq(NotificationRule::getEnabled, 1));
        if (count != null && count > 0) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(),
                    "该模板被启用规则引用，请先改绑或停用规则后再删除");
        }
    }
```

> 注意：`NotificationContact` 需 import（`com.netsight.modules.alert.entity.NotificationContact`）；`MessageRendererRegistry.familyOf` 是静态方法（现有 `MessageDispatchService` 已这样调用）。`LambdaQueryWrapper` 已在该类 import。

- [ ] **Step 4: 运行测试确认绿**

```powershell
& "D:\DevTools\apache-maven-3.9.6\bin\mvn.cmd" -q -Dtest="NotificationTemplateServiceTest" test
```
Expected: 全部通过（含既有微信校验用例；若既有 `addTemplate` 用例未 stub `countEnabledSameSceneType`，Mockito 默认返回 0L，不影响）。

- [ ] **Step 5: 提交**

```powershell
git add netsight-server/src/main/java/com/netsight/modules/alert/service/NotificationTemplateService.java `
  netsight-server/src/test/java/com/netsight/modules/alert/service/NotificationTemplateServiceTest.java
git commit -m "feat(notify): 模板变量/接收人JSON校验、(场景,渠道类型)唯一与删除引用拦截"
```

---

## Task 3: 规则服务改造（业务类型枚举 + scene 映射 + 渠道模板校验）

**Files:**
- Modify: `netsight-server/src/main/java/com/netsight/modules/alert/service/NotificationRuleService.java`
- Test: `netsight-server/src/test/java/com/netsight/modules/alert/service/NotificationRuleServiceTest.java`

**Interfaces:**
- Consumes: `NotificationBusinessType`、`NotificationTemplateMapper#selectBySceneAndChannel`、`NotificationSceneMapper#selectById`（既有）。
- Produces: `addRule(NotificationRule)` / `updateRule(NotificationRule)` 新校验链。**本 Task 保留** `parseContactIds(NotificationRule)` 方法（EventCenterService 仍在调用，提前删除会导致 Task 3 结束 main 编译断裂）；它在 Task 8 随 `NotificationRule.receiverStrategyJson` 字段与 EventCenter 调用点一起物理删除。

- [ ] **Step 1: 先改测试构造器并补失败用例**

`NotificationRuleServiceTest` 第 41 行构造由 3 参改 4 参（新增 `templateMapper` mock，字段声明顺序与 Service 一致）：

```java
@Mock private NotificationRuleMapper ruleMapper;
@Mock private NotificationSceneMapper sceneMapper;
@Mock private NotificationTemplateMapper templateMapper;
private NotificationRuleService service;

@BeforeEach
void setUp() {
    service = new NotificationRuleService(ruleMapper, sceneMapper,
            new ObjectMapper(), templateMapper);
}
```

追加用例：

```java
@Test
void rejectsNonConfigurableBusinessType() {
    NotificationRule rule = baseRule("manual_notify", "tpl_manual", "wechat");
    ServiceException ex = assertThrows(ServiceException.class, () -> service.addRule(rule));
    assertTrue(ex.getMessage().contains("不支持规则配置"));
}

@Test
void rejectsUnknownEventType() {
    NotificationRule rule = baseRule("whatever", "tpl_x", "wechat");
    assertThrows(ServiceException.class, () -> service.addRule(rule));
}

@Test
void rejectsSceneMismatchWithEventTypeMapping() {
    // device_offline 映射 tpl_device_offline，前端传错 scene 必须被后端拒绝
    NotificationRule rule = baseRule("device_offline", "tpl_order_dispatch", "wechat");
    ServiceException ex = assertThrows(ServiceException.class, () -> service.addRule(rule));
    assertTrue(ex.getMessage().contains("场景编码与业务类型不匹配"));
}

@Test
void rejectsWhenNoTemplateForSceneAndChannel() {
    when(sceneMapper.selectById(anyString())).thenReturn(enabledScene());
    when(templateMapper.selectBySceneAndChannel(any(), anyString(), anyString())).thenReturn(null);
    NotificationRule rule = baseRule("device_offline", "tpl_device_offline", "aliyun_sms");
    ServiceException ex = assertThrows(ServiceException.class, () -> service.addRule(rule));
    assertTrue(ex.getMessage().contains("没有可用模板"));
}

@Test
void acceptsValidRuleAndPersistsChannelType() {
    when(sceneMapper.selectById(anyString())).thenReturn(enabledScene());
    when(templateMapper.selectBySceneAndChannel(any(), anyString(), anyString()))
            .thenReturn(new NotificationTemplate());
    when(ruleMapper.selectCount(any())).thenReturn(0L);
    NotificationRule rule = baseRule("device_offline", "tpl_device_offline", "wechat");
    service.addRule(rule);
    assertEquals("wechat", rule.getChannelType());
    verify(ruleMapper).insert(rule);
}

@Test
void duplicateEnabledMessageUsesBusinessTypeWording() {
    when(sceneMapper.selectById(anyString())).thenReturn(enabledScene());
    when(templateMapper.selectBySceneAndChannel(any(), anyString(), anyString()))
            .thenReturn(new NotificationTemplate());
    when(ruleMapper.selectCount(any())).thenReturn(1L);
    NotificationRule rule = baseRule("device_offline", "tpl_device_offline", "wechat");
    ServiceException ex = assertThrows(ServiceException.class, () -> service.addRule(rule));
    assertTrue(ex.getMessage().contains("该业务类型已存在启用规则"));
}

private NotificationRule baseRule(String eventType, String sceneCode, String channelType) {
    NotificationRule r = new NotificationRule();
    r.setTenantId(7L);
    r.setRuleName("测试规则");
    r.setEventType(eventType);
    r.setSceneCode(sceneCode);
    r.setChannelType(channelType);
    r.setConditionJson("{}");
    r.setEnabled(1);
    return r;
}

private NotificationScene enabledScene() {
    NotificationScene s = new NotificationScene();
    s.setSceneCode("tpl_device_offline");
    s.setEnabled(1);
    return s;
}
```

> 既有 `rejectsBlankSceneCode` / `rejectsMissingScene` / `rejectsDisabledScene` / `rejectsDuplicateEnabledRuleInSameTenant` 用例保留：前三者仍应通过（空 scene 在映射校验前/后均报错，注意校验顺序见 Step 2，空 scene 先报"场景编码与业务类型不匹配"或"不能为空"，断言用 `assertThrows` 即可，若断言具体文案需同步放宽为 `contains("场景")`）；重复用例的断言文案改为"该业务类型已存在启用规则"。

- [ ] **Step 2: 运行确认红**

```powershell
& "D:\DevTools\apache-maven-3.9.6\bin\mvn.cmd" -q -Dtest="NotificationRuleServiceTest" test
```
Expected: 编译失败（构造器 4 参不存在 / `getChannelType` 已在 Task 1 存在但校验逻辑未实现）。

- [ ] **Step 3: 改 `NotificationRuleService`**

字段区（第 33–35 行）追加：

```java
    private final NotificationRuleMapper ruleMapper;
    private final NotificationSceneMapper sceneMapper;
    private final ObjectMapper objectMapper;
    private final NotificationTemplateMapper templateMapper;
```

新增 import：

```java
import com.netsight.modules.alert.entity.NotificationTemplate;
import com.netsight.modules.alert.mapper.NotificationTemplateMapper;
import com.netsight.modules.alert.message.NotificationBusinessType;
```

把 `addRule` 方法体替换为统一校验链（`updateRule` 同构，excludeId 传 `rule.getId()`）：

```java
    public void addRule(NotificationRule rule) {
        if (rule.getTenantId() == null) {
            rule.setTenantId(SecurityUtils.getTenantId());
        }
        validateBusinessBinding(rule, 0L);
        ruleMapper.insert(rule);
    }

    public void updateRule(NotificationRule rule) {
        if (rule.getId() == null) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "规则ID不能为空");
        }
        NotificationRule exist = ruleMapper.selectById(rule.getId());
        if (exist == null) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "通知规则不存在");
        }
        checkTenantPermission(exist);
        rule.setTenantId(exist.getTenantId());
        validateBusinessBinding(rule, rule.getId());
        ruleMapper.updateById(rule);
    }

    /**
     * v5 规则绑定校验（D2/D4）：
     * 1) event_type 必须是可配置业务类型枚举；
     * 2) scene_code 必须等于枚举映射场景（后端权威，不信任前端）；
     * 3) 场景字典存在且启用；
     * 4) channel_type 必填且该 (租户,场景,渠道类型) 存在启用模板；
     * 5) 同 (租户,event_type) 至多一条启用规则（D1 严格单渠道）。
     */
    private void validateBusinessBinding(NotificationRule rule, Long excludeId) {
        NotificationBusinessType businessType = NotificationBusinessType.fromCode(rule.getEventType())
                .orElseThrow(() -> new ServiceException(ResultCode.PARAM_ERROR.getCode(),
                        "不支持的业务类型: " + rule.getEventType()));
        if (!businessType.isConfigurable()) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(),
                    "该业务类型不支持在规则页配置: " + rule.getEventType());
        }
        String mappedScene = businessType.getSceneCode();
        if (!StringUtils.hasText(rule.getSceneCode()) || !mappedScene.equals(rule.getSceneCode())) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(),
                    "场景编码与业务类型不匹配，应为 " + mappedScene);
        }
        validateScene(rule.getSceneCode());
        if (!StringUtils.hasText(rule.getChannelType())) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "请选择通知渠道类型");
        }
        NotificationTemplate template = templateMapper.selectBySceneAndChannel(
                rule.getTenantId(), rule.getSceneCode(), rule.getChannelType());
        if (template == null) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(),
                    "该业务类型在该渠道下没有可用模板，请先在消息模板页配置");
        }
        validateDuplicateEnabled(rule.getTenantId(), rule.getEventType(), excludeId);
    }
```

`validateDuplicateEnabled` 内报错文案改为：

```java
        throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "该业务类型已存在启用规则");
```

**本 Task 不删** `parseContactIds(NotificationRule rule)`（原第 114–141 行）：新校验链不再调用它，但 EventCenterService 旧链路仍调用，提前删除会让 main 编译失败。保留该方法（未被调用仅产生 warning，不影响编译），`parseCondition` 保留；物理删除统一在 Task 8。

- [ ] **Step 4: 运行测试确认绿**

```powershell
& "D:\DevTools\apache-maven-3.9.6\bin\mvn.cmd" -q -Dtest="NotificationRuleServiceTest" test
```
Expected: 全绿；若既有 `rejectsBlankSceneCode` 断言旧文案，按 Step 1 备注放宽。

- [ ] **Step 5: 提交**

```powershell
git add netsight-server/src/main/java/com/netsight/modules/alert/service/NotificationRuleService.java `
  netsight-server/src/test/java/com/netsight/modules/alert/service/NotificationRuleServiceTest.java
git commit -m "feat(notify): 规则绑定业务类型枚举与场景/渠道模板校验"
```

---

## Task 4: 业务类型字典接口 `GET /alert/rule/business-types`

**Files:**
- Modify: `netsight-server/src/main/java/com/netsight/modules/alert/service/NotificationRuleService.java`
- Modify: `netsight-server/src/main/java/com/netsight/modules/alert/controller/NotificationRuleController.java`
- Test: `netsight-server/src/test/java/com/netsight/modules/alert/service/NotificationRuleServiceTest.java`

**Interfaces:**
- Consumes: `NotificationBusinessType.configurable()`、`NotificationTemplateMapper#selectEnabledByScene`、`NotifyChannelMapper#selectBatchIds`（新增注入）、`NotificationSceneMapper#selectById`。
- Produces:
  - `NotificationRuleService#listBusinessTypes(Long tenantId):List<Map<String,Object>>`，每项 `{eventType,eventTypeName,sceneCode,sceneName,templates:[{templateId,templateName,channelType,channelId,channelName}]}`。
  - `GET /alert/rule/business-types?tenantId=`（权限 `alert:rule:list`）。

- [ ] **Step 1: 先写失败测试**

`NotificationRuleServiceTest` 构造器由 4 参变 5 参（末尾加 `channelMapper`）：

```java
@Mock private NotifyChannelMapper channelMapper;
// ...
service = new NotificationRuleService(ruleMapper, sceneMapper,
        new ObjectMapper(), templateMapper, channelMapper);
```

```java
@Test
void businessTypesOnlyReturnsConfigurableAndTheirEnabledTemplates() {
    NotificationScene scene = new NotificationScene();
    scene.setSceneCode("tpl_device_offline");
    scene.setSceneName("设备离线");
    when(sceneMapper.selectById("tpl_device_offline")).thenReturn(scene);

    NotificationTemplate sms = new NotificationTemplate();
    sms.setId(1L); sms.setTemplateName("设备离线短信"); sms.setChannelType("aliyun_sms"); sms.setChannelId(10L);
    NotificationTemplate wx = new NotificationTemplate();
    wx.setId(2L); wx.setTemplateName("设备离线微信"); wx.setChannelType("wechat"); wx.setChannelId(20L);
    when(templateMapper.selectEnabledByScene(eq(7L), anyString())).thenReturn(List.of(sms, wx));

    NotifyChannel ch10 = new NotifyChannel(); ch10.setId(10L); ch10.setChannelName("阿里云短信-生产");
    NotifyChannel ch20 = new NotifyChannel(); ch20.setId(20L); ch20.setChannelName("公众号-主号");
    when(channelMapper.selectBatchIds(anyCollection())).thenReturn(List.of(ch10, ch20));

    List<Map<String, Object>> result = service.listBusinessTypes(7L);

    // 7 个可配业务类型，且不含 gateway/manual
    assertEquals(7, result.size());
    Map<String, Object> offline = result.stream()
            .filter(m -> "device_offline".equals(m.get("eventType"))).findFirst().orElseThrow();
    assertEquals("设备离线", offline.get("eventTypeName"));
    assertEquals("tpl_device_offline", offline.get("sceneCode"));
    @SuppressWarnings("unchecked")
    List<Map<String, Object>> templates = (List<Map<String, Object>>) offline.get("templates");
    assertEquals(2, templates.size());
    assertEquals("阿里云短信-生产", templates.get(0).get("channelName"));
    assertEquals("公众号-主号", templates.get(1).get("channelName"));
}
```

- [ ] **Step 2: 运行确认红**

```powershell
& "D:\DevTools\apache-maven-3.9.6\bin\mvn.cmd" -q -Dtest="NotificationRuleServiceTest#businessTypesOnlyReturnsConfigurableAndTheirEnabledTemplates" test
```
Expected: 编译失败（`listBusinessTypes` 不存在 / 构造器 5 参）。

- [ ] **Step 3: 实现 Service 方法**

字段区追加 `private final NotifyChannelMapper channelMapper;`，import：

```java
import com.netsight.modules.alert.entity.NotifyChannel;
import com.netsight.modules.alert.mapper.NotifyChannelMapper;
import java.util.*;
import java.util.stream.Collectors;
```

```java
    /**
     * 规则页「业务类型」下拉数据源（D4）：仅可配置类型；每个类型列出该场景下启用且绑定实例的模板行。
     * 渠道实例名批量查询，避免 N+1；渠道被停用/删除时该模板仍返回，channelName 为空由前端兜底显示 channelId。
     */
    public List<Map<String, Object>> listBusinessTypes(Long tenantId) {
        Long tid = tenantId != null ? tenantId : SecurityUtils.getTenantId();
        List<Map<String, Object>> result = new ArrayList<>();
        for (NotificationBusinessType bt : NotificationBusinessType.configurable()) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("eventType", bt.getCode());
            item.put("eventTypeName", bt.getName());
            item.put("sceneCode", bt.getSceneCode());
            NotificationScene scene = sceneMapper.selectById(bt.getSceneCode());
            item.put("sceneName", scene != null && StringUtils.hasText(scene.getSceneName())
                    ? scene.getSceneName() : bt.getSceneCode());

            List<NotificationTemplate> rows = templateMapper.selectEnabledByScene(tid, bt.getSceneCode());
            Map<Long, String> channelNames = loadChannelNames(rows);
            List<Map<String, Object>> templates = new ArrayList<>();
            for (NotificationTemplate t : rows) {
                Map<String, Object> opt = new LinkedHashMap<>();
                opt.put("templateId", t.getId());
                opt.put("templateName", t.getTemplateName());
                opt.put("channelType", t.getChannelType());
                opt.put("channelId", t.getChannelId());
                opt.put("channelName", channelNames.getOrDefault(t.getChannelId(), ""));
                templates.add(opt);
            }
            item.put("templates", templates);
            result.add(item);
        }
        return result;
    }

    private Map<Long, String> loadChannelNames(List<NotificationTemplate> rows) {
        List<Long> ids = rows.stream().map(NotificationTemplate::getChannelId)
                .filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return Collections.emptyMap();
        }
        return channelMapper.selectBatchIds(ids).stream()
                .collect(Collectors.toMap(NotifyChannel::getId, NotifyChannel::getChannelName, (a, b) -> a));
    }
```

> 多租户说明：`channelMapper.selectBatchIds` 走租户插件，登录态普通租户自动加 `tenant_id`；超管查看指定 `tenantId` 时租户插件对超管放行（与 `pageTemplate` 超管跨租户口径一致）。若实测超管查不到，改用 `notifyChannelService.resolveChannels(ids, tid)`（返回含 channelName 且显式按 tid 校验），但需在 RuleService 注入 `NotifyChannelService`，二选一以实测为准。

- [ ] **Step 4: Controller 增加端点**

在 `NotificationRuleController` 的 `@GetMapping("/list")` 之前插入（注意与 `@GetMapping("/{id}")` 无冲突——本控制器没有 `/{id}` GET）：

```java
    /** 规则页业务类型下拉：可配置业务类型 + 各场景可用模板（D4）。 */
    @PreAuthorize("hasRole('super_admin') or hasAuthority('alert:rule:list')")
    @GetMapping("/business-types")
    public R<List<Map<String, Object>>> businessTypes(@RequestParam(required = false) Long tenantId) {
        return R.ok(ruleService.listBusinessTypes(tenantId));
    }
```

import `java.util.List`、`java.util.Map`（若未含）。

- [ ] **Step 5: 运行测试 + 编译**

```powershell
& "D:\DevTools\apache-maven-3.9.6\bin\mvn.cmd" -q -Dtest="NotificationRuleServiceTest" test
& "D:\DevTools\apache-maven-3.9.6\bin\mvn.cmd" -q -pl netsight-server compile
```
Expected: 全绿、BUILD SUCCESS。

- [ ] **Step 6: 提交**

```powershell
git add netsight-server/src/main/java/com/netsight/modules/alert/service/NotificationRuleService.java `
  netsight-server/src/main/java/com/netsight/modules/alert/controller/NotificationRuleController.java `
  netsight-server/src/test/java/com/netsight/modules/alert/service/NotificationRuleServiceTest.java
git commit -m "feat(notify): 规则业务类型字典接口返回可配类型与可用模板"
```

---

# P2 派发链路与短信模板化（后端）

## Task 5: 模板接收人策略解析（NotificationContactService）

**Files:**
- Modify: `netsight-server/src/main/java/com/netsight/modules/alert/service/NotificationContactService.java`
- Test: `netsight-server/src/test/java/com/netsight/modules/alert/service/NotificationContactServiceTest.java`

**Interfaces:**
- Consumes: `ReceiverStrategy`（Task 1）、`MessageRendererRegistry.familyOf(String)`、既有 `resolveContacts(List<Long>,Long)`、`resolveReceiversByChannel(List<NotificationContact>,String,String)`。
- Produces:
  - `List<Long> parseFixedContactIds(String strategyJson)`（薄封装，供 WorkOrderService 复用）。
  - `List<String> resolveReceiversForTemplate(NotificationTemplate template, List<NotificationContact> dynamicContacts, Long tenantId, String instanceChannelType, String appId)`。

> 关键口径：入参 `instanceChannelType` 是**通道实例类型**（可能 `aliyun_sms`/`wechat_mp`），而 `resolveReceiversByChannel` 只认字面 `sms/wechat/pushplus`，故本方法内部先用 `MessageRendererRegistry.familyOf` 归一，再解析地址（顺带修正旧链路把 `aliyun_sms` 当未知通道走 mobile 兜底、`wechat_mp` 漏解析 openid 的隐患）。

- [ ] **Step 1: 先写失败测试**

`NotificationContactServiceTest` 现有构造 `new NotificationContactService(contactMapper)` 单参不变，追加：

```java
@Test
void fixedStrategyResolvesStaticContactsByFamily() {
    NotificationTemplate tpl = new NotificationTemplate();
    tpl.setChannelType("aliyun_sms");
    tpl.setReceiverStrategyJson("{\"type\":\"fixed\",\"contactIds\":[1,2]}");
    when(contactMapper.selectList(any())).thenReturn(List.of(
            contact(1L, "13800000001", null), contact(2L, "13800000002", null)));

    List<String> receivers = service.resolveReceiversForTemplate(
            tpl, List.of(), 7L, "aliyun_sms", null);

    assertEquals(List.of("13800000001", "13800000002"), receivers);
}

@Test
void dynamicContactsOverrideStaticGroupByDefault() {
    NotificationTemplate tpl = new NotificationTemplate();
    tpl.setChannelType("sms");
    tpl.setReceiverStrategyJson("{\"type\":\"fixed\",\"contactIds\":[1,2],\"mergeMode\":\"override\"}");
    when(contactMapper.selectList(any())).thenReturn(List.of(contact(1L, "13800000001", null)));
    NotificationContact dynamic = contact(9L, "13900000009", null);

    List<String> receivers = service.resolveReceiversForTemplate(
            tpl, List.of(dynamic), 7L, "sms", null);

    assertEquals(List.of("13900000009"), receivers);
}

@Test
void mergeModeUnionsDynamicAndStaticDedupByMobile() {
    NotificationTemplate tpl = new NotificationTemplate();
    tpl.setChannelType("sms");
    tpl.setReceiverStrategyJson("{\"type\":\"fixed\",\"contactIds\":[1],\"mergeMode\":\"merge\"}");
    when(contactMapper.selectList(any())).thenReturn(List.of(contact(1L, "13800000001", null)));
    NotificationContact dynamic = contact(9L, "13800000001", null); // 同手机号去重
    NotificationContact other = contact(10L, "13900000010", null);

    List<String> receivers = service.resolveReceiversForTemplate(
            tpl, List.of(dynamic, other), 7L, "sms", null);

    assertEquals(2, receivers.size());
    assertTrue(receivers.contains("13800000001"));
    assertTrue(receivers.contains("13900000010"));
}

@Test
void tenantBroadcastPushplusReturnsEmptyReceivers() {
    NotificationTemplate tpl = new NotificationTemplate();
    tpl.setChannelType("pushplus");
    tpl.setReceiverStrategyJson("{\"type\":\"tenant_broadcast\"}");
    List<String> receivers = service.resolveReceiversForTemplate(
            tpl, List.of(), 7L, "pushplus", null);
    assertTrue(receivers.isEmpty());
    verify(contactMapper, never()).selectList(any());
}

@Test
void dynamicStrategyWithoutDynamicContactsReturnsEmpty() {
    NotificationTemplate tpl = new NotificationTemplate();
    tpl.setChannelType("sms");
    tpl.setReceiverStrategyJson("{\"type\":\"dynamic\"}");
    assertTrue(service.resolveReceiversForTemplate(tpl, List.of(), 7L, "sms", null).isEmpty());
}

private NotificationContact contact(Long id, String mobile, String openid) {
    NotificationContact c = new NotificationContact();
    c.setId(id);
    c.setTenantId(7L);
    c.setMobile(mobile);
    c.setWechatOpenid(openid);
    c.setStatus(1);
    return c;
}
```

- [ ] **Step 2: 运行确认红**

```powershell
& "D:\DevTools\apache-maven-3.9.6\bin\mvn.cmd" -q -Dtest="NotificationContactServiceTest" test
```
Expected: 编译失败（`resolveReceiversForTemplate` 不存在）。

- [ ] **Step 3: 实现**

import 补充：

```java
import com.netsight.modules.alert.entity.NotificationTemplate;
import com.netsight.modules.alert.message.MessageRendererRegistry;
import com.netsight.modules.alert.message.ReceiverStrategy;
import java.util.ArrayList;
```

类内追加（`resolveReceiversByChannel` 之后）：

```java
    /** 薄封装：供工单自动派单等非派发链路复用同一套 fixed.contactIds 解析（容错脏 JSON）。 */
    public List<Long> parseFixedContactIds(String strategyJson) {
        return ReceiverStrategy.fixedContactIds(strategyJson);
    }

    /**
     * 按模板接收人策略解析最终投递地址（D6）。
     * <ul>
     *   <li>fixed：解析模板静态联系人组；tenant_broadcast/dynamic：静态组为空；</li>
     *   <li>dynamicContacts 非空时：mergeMode=merge 取动态+静态并集去重，否则 override 只用动态；</li>
     *   <li>dynamicContacts 为空时：用静态组（规则告警 fixed 场景）；</li>
     *   <li>最后按通道族（sms/wechat/pushplus）解析 mobile/openid，pushplus 恒为空（租户 token 群发）。</li>
     * </ul>
     */
    public List<String> resolveReceiversForTemplate(NotificationTemplate template,
                                                    List<NotificationContact> dynamicContacts,
                                                    Long tenantId, String instanceChannelType, String appId) {
        if (template == null) {
            return Collections.emptyList();
        }
        String family = MessageRendererRegistry.familyOf(instanceChannelType);
        if (!StringUtils.hasText(family)) {
            family = instanceChannelType;
        }

        String type = ReceiverStrategy.type(template.getReceiverStrategyJson());
        List<NotificationContact> staticContacts = new ArrayList<>();
        if (ReceiverStrategy.FIXED.equals(type)) {
            staticContacts.addAll(resolveContacts(
                    ReceiverStrategy.fixedContactIds(template.getReceiverStrategyJson()), tenantId));
        }

        List<NotificationContact> dynamic = dynamicContacts == null ? List.of() : dynamicContacts;
        List<NotificationContact> merged;
        if (!dynamic.isEmpty()) {
            if (ReceiverStrategy.MERGE.equals(ReceiverStrategy.mergeMode(template.getReceiverStrategyJson()))) {
                merged = mergeContacts(staticContacts, dynamic);
            } else {
                merged = new ArrayList<>(dynamic);
            }
        } else {
            merged = staticContacts;
        }
        return resolveReceiversByChannel(merged, family, appId);
    }

    /** 动态+静态并集去重：优先按主键，其次手机号/openid，避免临时联系人（无 id）重复。 */
    private List<NotificationContact> mergeContacts(List<NotificationContact> staticContacts,
                                                    List<NotificationContact> dynamicContacts) {
        LinkedHashMap<String, NotificationContact> byKey = new LinkedHashMap<>();
        for (NotificationContact c : staticContacts) {
            byKey.putIfAbsent(contactKey(c), c);
        }
        for (NotificationContact c : dynamicContacts) {
            byKey.putIfAbsent(contactKey(c), c);
        }
        return new ArrayList<>(byKey.values());
    }

    private String contactKey(NotificationContact c) {
        if (c.getId() != null) {
            return "id:" + c.getId();
        }
        if (StringUtils.hasText(c.getMobile())) {
            return "m:" + c.getMobile();
        }
        if (StringUtils.hasText(c.getWechatOpenid())) {
            return "w:" + c.getWechatOpenid();
        }
        return "obj:" + System.identityHashCode(c);
    }
```

- [ ] **Step 4: 运行确认绿 + 提交**

```powershell
& "D:\DevTools\apache-maven-3.9.6\bin\mvn.cmd" -q -Dtest="NotificationContactServiceTest" test
git add netsight-server/src/main/java/com/netsight/modules/alert/service/NotificationContactService.java `
  netsight-server/src/test/java/com/netsight/modules/alert/service/NotificationContactServiceTest.java
git commit -m "feat(notify): 模板接收人策略解析 fixed/租户群发/动态override-merge"
```

---

## Task 6: 派发服务改造 + 模板合并透传两个新字段

**Files:**
- Modify: `netsight-server/src/main/java/com/netsight/modules/alert/message/MessageTemplateResolver.java`
- Modify: `netsight-server/src/main/java/com/netsight/modules/alert/message/MessageDispatchService.java`
- Test: `netsight-server/src/test/java/com/netsight/modules/alert/message/MessageTemplateResolverTest.java`
- Test: `netsight-server/src/test/java/com/netsight/modules/alert/message/MessageDispatchServiceTest.java`

**Interfaces:**
- Produces:
  - `MessageDispatchService#dispatchByRule(MessageContext ctx,String sceneCode,String channelType,List<NotificationContact> dynamicContacts):List<NotificationLog>`（规则链路入口，内部按 `(tenant,scene,channelType)` 查模板）。
  - `MessageDispatchService#dispatchByTemplate(MessageContext ctx,NotificationTemplate template,List<NotificationContact> dynamicContacts):List<NotificationLog>`（模板已定位的统一入口）。
  - 私有 `chooseSceneTemplate(List<NotificationTemplate>,List<NotificationContact>)`（直派多渠道选行）。
- Changes: `dispatchByScene` 改为 `selectEnabledByScene` + 选行 + `dispatchByTemplate`；`dispatch`/`dispatchOne` 手动链路先解析显式接收人并以 `receiverOverride` 传入（不读模板静态组）；`dispatchOneChannelWithTemplate` 接收人分支改调 `resolveReceiversForTemplate`。

- [ ] **Step 1: 先写失败测试**

`MessageTemplateResolverTest` 追加（验证 merge 透传，防止新字段在合并后丢失）：

```java
@Test
void mergePassesThroughVariablesAndReceiverStrategyFromOverride() {
    NotificationTemplate override = new NotificationTemplate();
    override.setTenantId(7L);
    override.setTemplateCode("tpl_device_offline");
    override.setChannelType("aliyun_sms");
    override.setChannelId(3L);
    override.setContent("{{device_name}}");
    override.setVariablesJson("[{\"source\":\"device_name\",\"provider\":\"deviceName\",\"required\":1}]");
    override.setReceiverStrategyJson("{\"type\":\"fixed\",\"contactIds\":[1]}");
    when(templateMapper.selectBaseline(anyString(), anyString())).thenReturn(null);

    NotificationTemplate merged = resolver.mergeWithBaseline(override);

    assertNotNull(merged.getVariablesJson());
    assertTrue(merged.getVariablesJson().contains("device_name"));
    assertTrue(merged.getReceiverStrategyJson().contains("fixed"));
}
```

`MessageDispatchServiceTest` 追加（构造器 8 参不变；`contactService` 为 `@Mock`，新用例需 stub `resolveReceiversForTemplate`）：

```java
@Test
void dispatchByRuleLoadsTemplateBySceneAndChannelAndDispatches() {
    MessageContext ctx = ctx();
    NotificationTemplate tpl = smsTemplateWithStrategy();
    when(templateMapper.selectBySceneAndChannel(eq(7L), eq("tpl_device_offline"), eq("aliyun_sms")))
            .thenReturn(tpl);
    when(notifyChannelService.resolveChannels(anyList(), any())).thenReturn(List.of(smsChannel()));
    when(templateResolver.mergeWithBaseline(any())).thenReturn(tpl);
    when(contactService.resolveReceiversForTemplate(any(), anyList(), any(), anyString(), any()))
            .thenReturn(List.of("13800000001"));

    List<NotificationLog> logs = service.dispatchByRule(
            ctx, "tpl_device_offline", "aliyun_sms", List.of());

    assertEquals(1, logs.size());
    verify(channelRegistry).get("aliyun_sms");
}

@Test
void dispatchByRuleWritesFailureLogWhenTemplateMissing() {
    when(templateMapper.selectBySceneAndChannel(any(), anyString(), anyString())).thenReturn(null);
    List<NotificationLog> logs = service.dispatchByRule(
            ctx(), "tpl_device_offline", "aliyun_sms", List.of());
    assertEquals(1, logs.size());
    assertEquals(0, logs.get(0).getSuccess());
    assertTrue(logs.get(0).getErrorMsg().contains("规则绑定模板不存在"));
    verify(channelRegistry, never()).get(anyString());
}

@Test
void manualDispatchUsesExplicitContactsWithoutTemplateStaticGroup() {
    // 手动链路：操作员所选联系人被解析为显式 receiverOverride，不调用模板策略解析
    when(notifyChannelService.resolveChannels(anyList(), any())).thenReturn(List.of(smsChannel()));
    when(contactService.resolveReceiversByChannel(anyList(), eq("aliyun_sms"), any()))
            .thenReturn(List.of("13900000009"));
    when(templateResolver.resolve(any(), anyString(), anyString(), any())).thenReturn(smsTemplateWithStrategy());
    when(channelRegistry.get(anyString())).thenReturn(senderSuccess());

    service.dispatch(ctx(), List.of(contact(9L, "13900000009")), List.of(100L));

    verify(contactService, never()).resolveReceiversForTemplate(any(), anyList(), any(), anyString(), any());
}
```

> 测试辅助：`smsTemplateWithStrategy()` 复用现有 `smsTemplate()` 工厂并补 `variablesJson`/`receiverStrategyJson`/`renderSpecJson`；`smsChannel()` 返回含 `channelId/channelType=aliyun_sms/config(signName)` 的 Map；`senderSuccess()` 返回成功 `SendResult`（可复用现有用例的构造）。若现有测试已存在同名工厂，直接扩展而非新建。

- [ ] **Step 2: 运行确认红**

```powershell
& "D:\DevTools\apache-maven-3.9.6\bin\mvn.cmd" -q -Dtest="MessageTemplateResolverTest,MessageDispatchServiceTest" test
```
Expected: 编译失败（`dispatchByRule`/`dispatchByTemplate` 不存在；merge 不透传导致断言失败）。

- [ ] **Step 3: 改 `MessageTemplateResolver.merge` 透传两字段**

在 `merged.setEnabled(1);`（第 79 行）之前插入：

```java
        // v5：变量定义与接收人策略随租户模板行内聚透传，不与基线做字段级合并（方案 §11.7）。
        // source 已在方法开头确定为 override 优先、否则 baseline；租户行存在时以租户行为准（可能为 null，迁移后短信行均有值）。
        merged.setVariablesJson(source.getVariablesJson());
        merged.setReceiverStrategyJson(source.getReceiverStrategyJson());
```

- [ ] **Step 4: 改 `MessageDispatchService`**

**(a) 手动 `dispatch`（第 65–81 行）**：把 `logs.add(dispatchOneChannel(...))` 改为先解析显式接收人再走 6 参重载：

```java
        Map<String, Object> ch = channels.get(0);
        String channelType = String.valueOf(ch.get("channelType"));
        Long channelId = channelIdOf(ch);
        @SuppressWarnings("unchecked")
        Map<String, Object> config = ch.get("config") instanceof Map<?, ?> m
                ? (Map<String, Object>) m : null;
        // 手动通知：操作员所选联系人强制作为接收人（显式 override），不读模板静态组、不叠加抄送
        List<String> explicitReceivers =
                contactService.resolveReceiversByChannel(safeContacts, channelType, appIdOf(config));
        logs.add(dispatchOneChannel(ctx, safeContacts, ch, channelType, channelId, explicitReceivers));
        return logs;
```

**(b) `dispatchOne`（第 91–107 行）**：同样在拿到 `ch` 后解析 explicit 并调用 6 参重载：

```java
        Map<String, Object> ch = channels.get(0);
        String channelType = String.valueOf(ch.get("channelType"));
        Long resolvedChannelId = channelIdOf(ch);
        @SuppressWarnings("unchecked")
        Map<String, Object> config = ch.get("config") instanceof Map<?, ?> m
                ? (Map<String, Object>) m : null;
        List<String> explicitReceivers =
                contactService.resolveReceiversByChannel(contacts, channelType, appIdOf(config));
        return dispatchOneChannel(ctx, contacts, ch, channelType, resolvedChannelId, explicitReceivers);
```

**(c) 替换 `dispatchByScene`（第 118–146 行）** 为「选行 + 统一入口」：

```java
    public List<NotificationLog> dispatchByScene(MessageContext ctx, List<NotificationContact> contacts) {
        if (ctx == null) {
            return new ArrayList<>();
        }
        List<NotificationContact> safeContacts = contacts == null ? List.of() : contacts;
        List<NotificationLog> logs = new ArrayList<>();
        List<NotificationTemplate> rows =
                templateMapper.selectEnabledByScene(ctx.getTenantId(), ctx.getScene());
        if (rows == null || rows.isEmpty()) {
            logs.add(missingTemplateLog(ctx));
            return logs;
        }
        NotificationTemplate chosen = chooseSceneTemplate(rows, safeContacts);
        return dispatchByTemplate(ctx, chosen, safeContacts);
    }

    /**
     * 直派业务（工单/点检）同场景多渠道模板时选行：
     * 动态联系人有手机号优先 sms 族、有 openid 优先 wechat 族；都不匹配按 sms > wechat > pushplus；
     * 同族多行取 id 最小（selectEnabledByScene 已 ORDER BY id ASC）。
     */
    private NotificationTemplate chooseSceneTemplate(List<NotificationTemplate> rows,
                                                     List<NotificationContact> contacts) {
        if (rows.size() == 1) {
            return rows.get(0);
        }
        boolean hasMobile = contacts.stream().anyMatch(c -> c.getMobile() != null && !c.getMobile().isBlank());
        boolean hasOpenid = contacts.stream().anyMatch(c -> c.getWechatOpenid() != null && !c.getWechatOpenid().isBlank());
        List<String> preference = new ArrayList<>();
        if (hasMobile) {
            preference.add("sms");
        }
        if (hasOpenid) {
            preference.add("wechat");
        }
        preference.add("sms");
        preference.add("wechat");
        preference.add("pushplus");
        for (String family : preference) {
            for (NotificationTemplate t : rows) {
                if (family.equals(MessageRendererRegistry.familyOf(t.getChannelType()))) {
                    return t;
                }
            }
        }
        return rows.get(0);
    }
```

**(d) 新增 `dispatchByRule` 与 `dispatchByTemplate`**（放在 `dispatchByScene` 之后、`dispatchDirect` 之前）：

```java
    /**
     * 规则链路入口（D2）：按规则的 scene_code + channel_type 精确定位唯一启用模板行，
     * 再走统一模板派发；模板缺失落一条 success=0 失败日志，不调用发送器。
     */
    public List<NotificationLog> dispatchByRule(MessageContext ctx, String sceneCode, String channelType,
                                                 List<NotificationContact> dynamicContacts) {
        if (ctx == null) {
            return new ArrayList<>();
        }
        NotificationTemplate tpl = templateMapper.selectBySceneAndChannel(
                ctx.getTenantId(), sceneCode, channelType);
        if (tpl == null || tpl.getChannelId() == null) {
            List<NotificationLog> logs = new ArrayList<>();
            logs.add(failLog(ctx, channelType, null,
                    "规则绑定模板不存在或已停用: " + sceneCode + "/" + channelType));
            return logs;
        }
        return dispatchByTemplate(ctx, tpl, dynamicContacts);
    }

    /**
     * 模板已定位的统一派发入口：基线合并 → 解析绑定实例 → 族一致性校验 → 单通道编排。
     * 接收人由模板 receiver_strategy_json 与 dynamicContacts 共同决定（receiverOverride=null）。
     */
    public List<NotificationLog> dispatchByTemplate(MessageContext ctx, NotificationTemplate template,
                                                  List<NotificationContact> dynamicContacts) {
        List<NotificationLog> logs = new ArrayList<>();
        if (ctx == null) {
            return logs;
        }
        if (template == null || template.getChannelId() == null) {
            logs.add(missingTemplateLog(ctx));
            return logs;
        }
        Long channelId = template.getChannelId();
        String family = template.getChannelType();
        Map<String, Object> ch = resolveBoundChannel(ctx, family, channelId, logs);
        if (ch == null) {
            return logs;
        }
        String instanceType = String.valueOf(ch.get("channelType"));
        if (!familyMatches(family, instanceType)) {
            logs.add(failLog(ctx, instanceType, channelId,
                    "模板通道类型[" + family + "]与通道实例类型[" + instanceType + "]不一致，拒绝派发"));
            return logs;
        }
        NotificationTemplate merged = templateResolver.mergeWithBaseline(template);
        List<NotificationContact> dyn = dynamicContacts == null ? List.of() : dynamicContacts;
        logs.add(dispatchOneChannelWithTemplate(ctx, dyn, ch, instanceType, channelId, null, merged));
        return logs;
    }
```

**(e) `dispatchOneChannelWithTemplate` 接收人分支（第 266–269 行）替换为**：

```java
        // 4. 组装统一发送请求；显式覆盖（验证码/手动）最高优先，否则按模板接收人策略解析
        List<String> receivers;
        if (receiverOverride != null) {
            receivers = receiverOverride;
        } else {
            receivers = contactService.resolveReceiversForTemplate(
                    template, contacts, ctx.getTenantId(), channelType, appIdOf(config));
        }
```

> `dispatchDirect`（第 156–183 行）保持不变：它以 `safeReceivers`（非 null，空 list 也非 null）作为 `receiverOverride`，验证码手机号最高优先，不读模板静态组。其内部仍用 `selectSceneTemplate` 选模板——v5 验证码场景 `tpl_login_code` 通常仅一个短信行，可保留；若要严格按渠道，可在 Task 14 后改为 `selectBySceneAndChannel`，但非必须（单渠道）。

- [ ] **Step 5: 适配既有测试并运行**

```powershell
& "D:\DevTools\apache-maven-3.9.6\bin\mvn.cmd" -q -Dtest="MessageTemplateResolverTest,MessageDispatchServiceTest" test
```
Expected: 全绿。若既有 `dispatchByScene` 用例 stub 了 `templateMapper.selectSceneTemplate(...)`，改为 `selectEnabledByScene(...)` 返回单元素列表；若用例断言 `resolveReceiversByChannel` 被调用（规则/场景链路），改为断言 `resolveReceiversForTemplate`；手动 `dispatch` 用例仍断言 `resolveReceiversByChannel`（显式路径）。

- [ ] **Step 6: 提交**

```powershell
git add netsight-server/src/main/java/com/netsight/modules/alert/message/MessageTemplateResolver.java `
  netsight-server/src/main/java/com/netsight/modules/alert/message/MessageDispatchService.java `
  netsight-server/src/test/java/com/netsight/modules/alert/message/
git commit -m "feat(notify): 派发统一走模板策略，规则按场景+渠道定位，手动显式接收人"
```

---

## Task 7: 短信渲染器模板化 + 删除注册表 + 字典去覆盖层

**Files:**
- Modify: `netsight-server/src/main/java/com/netsight/modules/alert/message/render/SmsMessageRenderer.java`
- Modify: `netsight-server/src/main/java/com/netsight/modules/alert/message/MessageDictionaryService.java`（注意：在 `message` 包，不是 `service` 包）
- Delete: `netsight-server/src/main/java/com/netsight/modules/alert/message/SmsTemplateRegistry.java`
- Test: `netsight-server/src/test/java/com/netsight/modules/alert/message/MessageDictionaryServiceTest.java`
- Test: `netsight-server/src/test/java/com/netsight/modules/alert/message/render/` 下渲染器测试（若引用注册表则改）

**Interfaces:**
- Produces: `SmsMessageRenderer` 仅依赖 `template.renderSpecJson.providerTemplateCode` 与 `template.variablesJson`；删除 `SmsTemplateRegistry` 全部引用。

- [ ] **Step 1: 先改/补失败测试**

`MessageDictionaryServiceTest`：
- 删除 `registryOverlayDrivesVarsOrderAndRequiredForSmsScene` 等所有依赖 `SmsTemplateRegistry`/`overlayRegistry` 的用例（grep `SmsTemplateRegistry`、`overlay`、`sourceOf("registry")`）。
- 保留并确保纯 DB 合并用例通过：公共 `*` → 场景 `varGroup` → 场景编码，按 `varName` 去重保序、`sortNo` 升序（构造器 6 参不变）。
- 新增一个用例：`listVariables` 对短信场景也只返回 DB 字典（不再出现 `sourceOf=registry` 的骨架）。

渲染器测试（若存在 `RendererTest`/`SmsMessageRendererTest`）：把"注册表提供模板号/变量"的夹具改为构造 `NotificationTemplate`：

```java
NotificationTemplate tpl = new NotificationTemplate();
tpl.setContent("{{device_name}} 离线");
tpl.setRenderSpecJson("{\"providerTemplateCode\":\"SMS_512231197\"}");
tpl.setVariablesJson("[{\"source\":\"device_name\",\"provider\":\"deviceName\",\"required\":1}]");
Map<String,Object> cfg = Map.of("signName", "联通监控");
```

并新增：
- `variablesJson` 为空 → 渲染抛 `MessageRenderException`（"未定义短信变量"）；
- `renderSpecJson` 无 `providerTemplateCode` → 抛"短信模板号未配置"（不再回落 `channelConfig.templateCode`）；
- 必填变量缺失 → 抛"缺失变量"，且不调用 sender（渲染器层）。

- [ ] **Step 2: 运行确认红**

```powershell
& "D:\DevTools\apache-maven-3.9.6\bin\mvn.cmd" -q -Dtest="MessageDictionaryServiceTest,RendererTest" test
```
Expected: 编译失败（`SmsTemplateRegistry` 仍被引用但即将删除 / 新行为断言失败）。

- [ ] **Step 3: 重写 `SmsMessageRenderer`**（整文件替换）

```java
package com.netsight.modules.alert.message.render;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import com.netsight.modules.alert.entity.NotificationTemplate;
import com.netsight.modules.alert.message.MessageContext;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 短信渲染器（阿里云 / 腾讯云共用一套逻辑）。
 * <p>v5：模板号与变量定义全部来自模板行内聚字段（D5）：
 * <ul>
 *   <li>供应商模板号：render_spec_json.providerTemplateCode（不再有代码注册表、不回落通道配置）；</li>
 *   <li>变量清单：variables_json 有序数组 [{source,provider,required,...}]，source 为上下文键、provider 为供应商参数键；</li>
 *   <li>签名 signName 仍来自通道实例配置。</li>
 * </ul>
 * 必填变量为空阻断发送；可选变量为空不放入 paramMap。
 */
@Component
public class SmsMessageRenderer implements MessageRenderer {

    @Override
    public String channelType() {
        return "sms";
    }

    @Override
    public RenderedMessage render(MessageContext ctx, NotificationTemplate template, Map<String, Object> channelConfig) {
        String templateCode = SpecText.parseObject(template.getRenderSpecJson()).getStr("providerTemplateCode");
        if (StrUtil.isBlank(templateCode)) {
            throw new MessageRenderException("短信模板号未配置: 场景 " + ctx.getScene());
        }
        String signName = text(channelConfig == null ? null : channelConfig.get("signName"));
        if (StrUtil.isBlank(signName)) {
            throw new MessageRenderException("短信签名(signName)未配置");
        }

        List<SmsVarDef> vars = parseVars(template.getVariablesJson());
        if (vars.isEmpty()) {
            throw new MessageRenderException("模板未定义短信变量(variables_json为空): 场景 " + ctx.getScene());
        }

        Map<String, String> resolved = new LinkedHashMap<>();
        List<String> missingVars = new ArrayList<>();
        for (SmsVarDef var : vars) {
            String value = ctx.getVar(var.source());
            if (StrUtil.isBlank(value)) {
                if (var.required() == 1) {
                    missingVars.add(var.source());
                }
                continue;
            }
            resolved.put(var.provider(), value);
        }
        if (!missingVars.isEmpty()) {
            throw new MessageRenderException("缺失变量: " + String.join(",", missingVars));
        }

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("templateCode", templateCode);
        payload.put("signName", signName);
        payload.put("paramMap", resolved);

        return RenderedMessage.builder()
                .channelType(channelType())
                .title(ctx.getTitle())
                .content(SpecText.render(template.getContent(), ctx))
                .providerTemplateCode(templateCode)
                .payload(payload)
                .missingVars(missingVars)
                .build();
    }

    private List<SmsVarDef> parseVars(String variablesJson) {
        List<SmsVarDef> list = new ArrayList<>();
        if (StrUtil.isBlank(variablesJson)) {
            return list;
        }
        JSONArray arr = JSONArray.parseArray(variablesJson);
        for (Object o : arr) {
            if (!(o instanceof JSONObject j)) {
                continue;
            }
            String source = j.getStr("source");
            String provider = j.getStr("provider");
            if (StrUtil.isBlank(source) || StrUtil.isBlank(provider)) {
                continue;
            }
            Integer required = j.getInt("required", 0);
            list.add(new SmsVarDef(source, provider, required == null ? 0 : required));
        }
        return list;
    }

    private static String text(Object v) {
        return v == null ? null : String.valueOf(v);
    }

    /** 短信变量定义（source=上下文键，provider=供应商参数键，required=1 必填）。 */
    private record SmsVarDef(String source, String provider, int required) {
    }
}
```

- [ ] **Step 4: 清理 `MessageDictionaryService`**

- `listVariables` 方法体（第 59–75 行）删除第 60–63 行注册表分支，方法体直接从 `List<MessageVariable> out = new ArrayList<>();` 开始（保留第 64–74 行 DB 合并）。
- 删除方法 `overlayRegistry`（77–100）、`resolveGroupCode`（102–112）、`loadDbVariables`（114–126）、`collectInto`（128–134）。
- 删除后若 `LinkedHashMap`/`Map`/`HashSet` 等 import 变为未使用，一并清理（`Map` 仍被 `preview`/`fail`/`resolveChannelConfig` 使用，保留；`LinkedHashMap` 仍被 preview 使用，保留）。
- 类 Javadoc 中"注册表已登记场景以注册表为骨架"的描述删除，改为"变量字典统一来自 DB：公共 → 变量组 → 场景编码"。

- [ ] **Step 5: 物理删除注册表并全局确认无引用**

```powershell
Remove-Item "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support\netsight-server\src\main\java\com\netsight\modules\alert\message\SmsTemplateRegistry.java"
```

```powershell
# 全仓残留检查（应无输出；若有，逐个改为模板字段来源）
Select-String -Path "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support\netsight-server\src\**\*.java" -Pattern "SmsTemplateRegistry|overlayRegistry|registryVars"
```

- [ ] **Step 6: 运行相关测试 + 全量编译**

```powershell
& "D:\DevTools\apache-maven-3.9.6\bin\mvn.cmd" -q -Dtest="MessageDictionaryServiceTest,RendererTest,MessageDispatchServiceTest" test
& "D:\DevTools\apache-maven-3.9.6\bin\mvn.cmd" -q -pl netsight-server compile
```
Expected: 全绿、BUILD SUCCESS。

- [ ] **Step 7: 提交**

```powershell
git add -A netsight-server/src/main/java/com/netsight/modules/alert/message/ `
  netsight-server/src/test/java/com/netsight/modules/alert/message/
git commit -m "refactor(notify): 短信变量与模板号收口到模板JSON，物理删除SmsTemplateRegistry"
```

---

## Task 8: EventCenter 规则链路接线 + WorkOrder 自动派单候选来源迁移

**Files:**
- Modify: `netsight-server/src/main/java/com/netsight/modules/alert/service/EventCenterService.java`
- Modify: `netsight-server/src/main/java/com/netsight/modules/workorder/service/WorkOrderService.java`
- Test: `netsight-server/src/test/java/com/netsight/modules/alert/service/EventCenterServiceReceiveEventTest.java`
- Test: `netsight-server/src/test/java/com/netsight/modules/workorder/service/WorkOrderServiceTest.java`

> 构造器影响（已逐行核对，避免误改）：
> - **EventCenterService 保留 `contactService` 字段**——`dispatchManual`（第 263 行）手动通知仍需 `resolveContacts`；因此其 10 参构造器**不变**，`EventCenterServiceReceiveEventTest` 第 49/90/177 三处 `new EventCenterService(...)` **无需改参数**。规则链路改为调用 Task 6 新增的 `dispatchService.dispatchByRule(...)`（`MessageDispatchService` 已自带 `templateMapper`），EventCenter **不新增依赖**。
> - **WorkOrderService 新增 1 个 final 依赖 `NotificationTemplateMapper`**（字段声明在 `redisTemplate` 之后），构造器由 11 参变 12 参，`WorkOrderServiceTest` 第 82 行 `new WorkOrderService(...)` 末尾必须补 mock。
> - `WorkOrderNotifier` / `InspectionNotifier` 仍调 `dispatchByScene(ctx, contacts)`，该方法签名在 Task 6 保留（内部改为选行+`dispatchByTemplate`），**Notifier 零改动**。

- [ ] **Step 1: 先改测试（红）**

`EventCenterServiceReceiveEventTest`：
- 三处构造保持原样（10 参）。
- 把规则链路用例中对 `dispatchService.dispatchByScene(...)` 的 `verify`/`when` 改为 `dispatchByRule(...)`，参数匹配：`eq(ctx)`、`eq(rule.getSceneCode())`、`eq(rule.getChannelType())`、`anyList()`。
- 新增用例：

```java
@Test
void matchedRuleDispatchesByRuleSceneAndChannelWithoutRuleContacts() {
    // 构造一条 eventType=device_offline、sceneCode=tpl_device_offline、channelType=wechat 的启用规则
    // 触发 asyncProcess（沿用现有 afterCommit/同步调用方式），验证：
    verify(dispatchService).dispatchByRule(
            any(MessageContext.class), eq("tpl_device_offline"), eq("wechat"), anyList());
    // 规则链路不再调用 ruleService.parseContactIds / contactService.resolveContacts
    verify(ruleService, never()).parseContactIds(any());
    verify(contactService, never()).resolveContacts(anyList(), any());
}
```

> 注意：`dispatchManual` 路径仍会调用 `contactService.resolveContacts`，上面的 `never()` 断言只针对"规则匹配 asyncProcess"用例；手动通知用例不要加该断言。

`WorkOrderServiceTest`：
- 新增 `@Mock private NotificationTemplateMapper templateMapper;`，第 82 行构造末尾补 `templateMapper`（第 12 参）。
- 新增候选来源用例：

```java
@Test
void candidateRepairersComeFromTemplateReceiverStrategy() {
    NotificationRule rule = new NotificationRule();
    rule.setId(1L);
    rule.setTenantId(7L);
    rule.setEventType("device_offline");
    rule.setSceneCode("tpl_device_offline");
    rule.setChannelType("sms");
    when(ruleMapper.selectList(any())).thenReturn(List.of(rule));

    NotificationTemplate tpl = new NotificationTemplate();
    tpl.setTenantId(7L);
    tpl.setTemplateCode("tpl_device_offline");
    tpl.setChannelType("sms");
    tpl.setReceiverStrategyJson("{\"type\":\"fixed\",\"contactIds\":[11]}");
    when(templateMapper.selectBySceneAndChannel(eq(7L), eq("tpl_device_offline"), eq("sms")))
            .thenReturn(tpl);

    NotificationContact contact = new NotificationContact();
    contact.setId(11L);
    contact.setTenantId(7L);
    contact.setMobile("13800000011");
    contact.setStatus(1);
    when(contactMapper.selectOne(any())).thenReturn(contact);

    Repairer repairer = new Repairer();
    repairer.setId(99L);
    repairer.setTenantId(7L);
    repairer.setPhone("13800000011");
    repairer.setStatus(1);
    when(repairerMapper.selectOne(any())).thenReturn(repairer);

    EventRecord event = new EventRecord();
    event.setTenantId(7L);
    event.setEventType("device_offline");

    List<Repairer> candidates = service.collectCandidateRepairers(event);
    assertEquals(1, candidates.size());
    assertEquals(99L, candidates.get(0).getId());
    // 不再读规则 receiverStrategyJson（实体已无该字段，编译期即保证）
}

@Test
void candidateEmptyWhenTemplateMissing() {
    NotificationRule rule = new NotificationRule();
    rule.setTenantId(7L);
    rule.setEventType("device_offline");
    rule.setSceneCode("tpl_device_offline");
    rule.setChannelType("sms");
    when(ruleMapper.selectList(any())).thenReturn(List.of(rule));
    when(templateMapper.selectBySceneAndChannel(any(), anyString(), anyString())).thenReturn(null);

    assertTrue(service.collectCandidateRepairers(new EventRecord() {{
        setTenantId(7L); setEventType("device_offline");
    }}).isEmpty());
    verify(contactMapper, never()).selectOne(any());
}
```

- [ ] **Step 2: 运行确认红**

```powershell
& "D:\DevTools\apache-maven-3.9.6\bin\mvn.cmd" -q -Dtest="EventCenterServiceReceiveEventTest,WorkOrderServiceTest" test
```
Expected: 编译失败（`dispatchByRule` 已在 Task 6 存在，但 EventCenter 仍调 `dispatchByScene`；WorkOrder 构造器/新方法不匹配）。

- [ ] **Step 3: 改 `EventCenterService.asyncProcess`**

删除第 205–208 行（含注释）：

```java
            // 解析接收人：按联系人 ID 查联系人（异步线程无租户上下文，显式带事件租户防跨租户），
            // 派发时由派发链路按通道分别解析 mobile/openid，pushplus 忽略接收人按租户 token 群发。
            List<Long> contactIds = ruleService.parseContactIds(rule);
            List<NotificationContact> contacts = contactService.resolveContacts(contactIds, event.getTenantId());
```

把第 223–226 行替换为：

```java
            // 4. 路由分发：规则 scene_code + channel_type 精确定位模板；接收人由模板 receiver_strategy_json 决定
            String scene = resolveScene(rule.getSceneCode(), event.getEventType());
            MessageContext ctx = buildMessageContext(event, scene);
            String ruleScene = StringUtils.hasText(rule.getSceneCode()) ? rule.getSceneCode() : scene;
            List<NotificationLog> logs = dispatchService.dispatchByRule(
                    ctx, ruleScene, rule.getChannelType(), List.of());
```

> 去重段（第 210–221 行）位置与逻辑不变，仍在派发前；`dispatchManual`（257–274）与 `resolveScene`（299–309）保持不变。`EVENT_SCENE_MAP` 保留作为 scene 兜底（与 `NotificationBusinessType.sceneOf` 等价，不强制在本任务替换，避免扩大改动面）。

- [ ] **Step 4: 改 `WorkOrderService`**

import 与字段：

```java
import com.netsight.modules.alert.entity.NotificationTemplate;
import com.netsight.modules.alert.mapper.NotificationTemplateMapper;
import com.netsight.modules.alert.message.ReceiverStrategy;
```

字段区（第 75 行 `redisTemplate` 之后）追加：

```java
    private final NotificationTemplateMapper templateMapper;
```

`collectCandidateRepairers` 第 373 行替换：

```java
        for (NotificationRule rule : rules) {
            for (Long contactId : resolveRuleContactIds(event.getTenantId(), rule)) {
```

在 `collectCandidateRepairers` 方法之后新增：

```java
    /**
     * v5：自动派单候选联系人改从规则绑定模板的 receiver_strategy_json.fixed.contactIds 取
     * （规则不再持有接收人）。模板缺失 / 策略非 fixed / 脏 JSON 均返回空，不阻断建单。
     */
    private List<Long> resolveRuleContactIds(Long tenantId, NotificationRule rule) {
        if (!StringUtils.hasText(rule.getSceneCode()) || !StringUtils.hasText(rule.getChannelType())) {
            return List.of();
        }
        NotificationTemplate template = templateMapper.selectBySceneAndChannel(
                tenantId, rule.getSceneCode(), rule.getChannelType());
        if (template == null) {
            return List.of();
        }
        return ReceiverStrategy.fixedContactIds(template.getReceiverStrategyJson());
    }
```

**删除**旧私有方法 `parseContactIds(String json)`（第 422–444 行，含 Javadoc 与正则实现）。

- [ ] **Step 5: 删除收口（本 Task 是规则旧接收人字段的唯一删除编译单元）**

完成 EventCenter/WorkOrder 改造后，先全仓搜索两个符号，确认所有 main 引用都已改完，再删除字段与方法：

```powershell
Select-String -Path "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support\netsight-server\src\main\java\**\*.java" -Pattern "getReceiverStrategyJson\(\)|parseContactIds"
```

1. 删除 `NotificationRule.java` 的 `receiverStrategyJson` 字段及其注释（Task 1 保留至今）。
2. 删除 `NotificationRuleService.java` 的 `parseContactIds(NotificationRule rule)` 方法（Task 3 保留至今）；确认 `parseCondition` 仍保留。
3. 同步删除/改写测试中对它们的引用：
   - `NotificationRuleServiceTest` 中若有 `parseContactIds` 专用用例，删除该用例（方法已不存在）；构造器保持 Task 4 的 5 参。
   - `EventCenterServiceReceiveEventTest` 中 `verify(ruleService, never()).parseContactIds(any())` 断言随方法删除一并移除（只保留 `verify(dispatchService).dispatchByRule(...)`）。
   - 任何 `new NotificationRule()` 后 `setReceiverStrategyJson(...)` 的测试/代码改为不设置该字段（规则不再持有接收人）。
4. 检查 Mapper XML/注解是否显式 SELECT 规则表 `receiver_strategy_json` 列（Task 14 DROP 数据库列前必须清零；模板表的同名列保留，按表别名区分）：

```powershell
Select-String -Path "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support\netsight-server\src\main\resources\**\*.xml" -Pattern "receiver_strategy_json"
```

- [ ] **Step 6: 全量编译 + 运行测试确认绿**

```powershell
cd D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support\netsight-server
& "D:\DevTools\apache-maven-3.9.6\bin\mvn.cmd" -q -pl netsight-server compile
& "D:\DevTools\apache-maven-3.9.6\bin\mvn.cmd" -q -Dtest="EventCenterServiceReceiveEventTest,WorkOrderServiceTest,NotificationRuleServiceTest" test
```
Expected: `compile` BUILD SUCCESS（删除字段后全模块无残留引用）；三个测试类全绿。若 `EventCenterServiceReceiveEventTest` 因 mock `dispatchService` 返回 null 导致 `logs.stream()` NPE，确认 Mockito 对 `List` 返回空集合（默认 `ReturnsEmptyValues`）；若测试用 `RETURNS_DEEP_STUBS` 或显式 stub，补 `when(dispatchService.dispatchByRule(any(),anyString(),anyString(),anyList())).thenReturn(List.of())`。

- [ ] **Step 7: 提交**

```powershell
git add netsight-server/src/main/java/com/netsight/modules/alert/service/EventCenterService.java `
  netsight-server/src/main/java/com/netsight/modules/alert/service/NotificationRuleService.java `
  netsight-server/src/main/java/com/netsight/modules/alert/entity/NotificationRule.java `
  netsight-server/src/main/java/com/netsight/modules/workorder/service/WorkOrderService.java `
  netsight-server/src/test/java/com/netsight/modules/alert/service/EventCenterServiceReceiveEventTest.java `
  netsight-server/src/test/java/com/netsight/modules/alert/service/NotificationRuleServiceTest.java `
  netsight-server/src/test/java/com/netsight/modules/workorder/service/WorkOrderServiceTest.java
git commit -m "feat(notify): 规则链路改按模板策略派发，工单候选改从模板接收人取，下线规则接收人字段"
```

---

## Task 9: 后端全量回归与打包

**Files:** 无新增（验证任务）。

- [ ] **Step 1: 全量单测**

```powershell
cd D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support\netsight-server
& "D:\DevTools\apache-maven-3.9.6\bin\mvn.cmd" clean test
```
记录 `Tests run: X, Failures: 0, Errors: 0, Skipped: Y`。若有失败：
- 构造器不匹配 → 按 `final` 字段顺序补 mock（重点：`NotificationRuleServiceTest` 4→5 参、`NotificationTemplateServiceTest` 5 参、`WorkOrderServiceTest` 12 参；`EventCenterServiceReceiveEventTest` 10 参不变）。
- 旧断言引用已删字段/方法（`getReceiverStrategyJson`、`parseContactIds`、`SmsTemplateRegistry`、`overlayRegistry`）→ 按新契约改写，不得回退实现。

- [ ] **Step 2: 打包（跳过测试，测试已在 Step 1 全量跑过）**

```powershell
& "D:\DevTools\apache-maven-3.9.6\bin\mvn.cmd" clean package -DskipTests
```
Expected: `BUILD SUCCESS`，产物 `target/netsight-server.jar`（以实际 finalName 为准）。

- [ ] **Step 3: 残留静态检查（应无 main 代码命中）**

```powershell
Select-String -Path "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support\netsight-server\src\main\java\**\*.java" `
  -Pattern "SmsTemplateRegistry|overlayRegistry|ruleService.parseContactIds|getReceiverStrategyJson\(\)"
```
Expected: 无输出（`NotificationRule` 已无该 getter；模板自身的 `getReceiverStrategyJson()` 是合法的，注意区分：若命中 `template.getReceiverStrategyJson()` 属正常，仅规则实体的调用应清零）。

- [ ] **Step 4: 如有修复则提交**

```powershell
git add -A netsight-server/src
git commit -m "test(notify): v5 后端全量回归修复"
```

---

# P3 前端三页改造（Vue2 + Element UI）

> 前端无测试框架（`package.json` 仅有 `dev/build:prod/build:stage/preview`）。纯函数用 Node 临时脚本验证；页面以 `npm run build:prod` 编译通过 + 接口联调/手工冒烟为准，**不编造前端单测**。构建必须用 Node16：`$env:Path="D:\DevTools\node16;$env:Path"`。

## Task 10: `messageVars.js` 新增四个纯函数 + Node 验证

**Files:**
- Modify: `netsight-ui/src/utils/messageVars.js`
- Test（临时，不入库）: agent 工作区 `verify-messageVars.mjs`

**Interfaces:**
- Produces:
  - `parseVariablesJson(json):Array`（容错解析，非法/空返回 `[]`）
  - `stringifyVariablesJson(list):string`（规范化为有序数组 JSON，补 sort/默认值）
  - `validateTemplateVariables(list):string[]`（返回错误信息数组，空数组=通过）
  - `buildReceiverSummary(strategyJson, contactOptions):string`（列表接收人摘要）

- [ ] **Step 1: 在 `messageVars.js` 末尾追加四个函数**

```js
// ===== v5：模板变量定义 / 接收人策略（与后端契约一致）=====

/** 容错解析模板 variables_json；非法 JSON / 非数组一律返回 []。 */
export function parseVariablesJson(json) {
  if (!json) return []
  if (Array.isArray(json)) return json
  try {
    const arr = JSON.parse(json)
    return Array.isArray(arr) ? arr : []
  } catch (e) {
    return []
  }
}

/** 把编辑中的变量数组规范化为后端 variables_json 字符串（sort 缺省按序补）。 */
export function stringifyVariablesJson(list) {
  const arr = (list || []).map((v, i) => ({
    source: v.source || '',
    provider: v.provider || '',
    varType: v.varType || 'string',
    required: v.required ? 1 : 0,
    example: v.example || '',
    description: v.description || '',
    sort: v.sort != null && v.sort !== '' ? Number(v.sort) : i + 1
  }))
  return JSON.stringify(arr)
}

/** 校验变量定义，返回中文错误数组（空数组表示通过）。规则与后端 validateVariablesJson 对齐。 */
export function validateTemplateVariables(list) {
  const errors = []
  const sources = new Set()
  const providers = new Set()
  const sorts = new Set()
  ;(list || []).forEach((v, i) => {
    const where = '第' + (i + 1) + '行'
    if (!v.source) {
      errors.push(where + '：变量 source 不能为空')
    } else if (!/^[a-z][a-z0-9_]*$/.test(v.source)) {
      errors.push(where + '：source 必须为 snake_case 小写字母开头（当前：' + v.source + '）')
    } else if (sources.has(v.source)) {
      errors.push(where + '：source 重复（' + v.source + '）')
    }
    sources.add(v.source)

    if (!v.provider) {
      errors.push(where + '：供应商变量名 provider 不能为空')
    } else if (!/^[A-Za-z][A-Za-z0-9_]*$/.test(v.provider)) {
      errors.push(where + '：provider 必须字母开头（当前：' + v.provider + '）')
    } else if (providers.has(v.provider)) {
      errors.push(where + '：provider 重复（' + v.provider + '）')
    }
    providers.add(v.provider)

    if (v.sort !== '' && v.sort != null) {
      if (sorts.has(v.sort)) errors.push(where + '：排序 sort 重复（' + v.sort + '）')
      sorts.add(v.sort)
    }
  })
  return errors
}

/** 列表「接收人」列摘要：fixed 显示姓名（最多 3 个），tenant_broadcast/dynamic 显示策略。 */
export function buildReceiverSummary(strategyJson, contactOptions) {
  let s = {}
  try {
    s = JSON.parse(strategyJson || '{}')
  } catch (e) {
    return '-'
  }
  if (s.type === 'tenant_broadcast') return '租户群发'
  if (s.type === 'dynamic') {
    return '动态接收人' + (s.mergeMode === 'merge' ? '（+静态抄送）' : '')
  }
  if (s.type === 'fixed') {
    const ids = s.contactIds || []
    if (!ids.length) return '未配置接收人'
    if (contactOptions && contactOptions.length) {
      const names = ids.map(id => {
        const c = contactOptions.find(o => o.id === id)
        return c ? c.name : '#' + id
      })
      return names.length <= 3 ? names.join('、') : names.slice(0, 3).join('、') + ' 等' + names.length + '人'
    }
    return ids.length + ' 人'
  }
  return '-'
}
```

- [ ] **Step 2: 用 Node 临时脚本验证（不入库）**

```powershell
$tmp = Join-Path $env:TEMP 'mvars-v5'
New-Item -ItemType Directory -Force $tmp | Out-Null
Copy-Item "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support\netsight-ui\src\utils\messageVars.js" (Join-Path $tmp 'messageVars.mjs') -Force
@'
import { parseVariablesJson, stringifyVariablesJson, validateTemplateVariables, buildReceiverSummary } from './messageVars.mjs'
import assert from 'node:assert'
assert.deepEqual(parseVariablesJson('[{"source":"a"}]').length, 1)
assert.deepEqual(parseVariablesJson('bad'), [])
assert.deepEqual(parseVariablesJson(''), [])
const bad = validateTemplateVariables([{source:'A',provider:'1x'},{source:'A',provider:'p'}])
assert.ok(bad.length >= 3, '应报 source 大写/重复、provider 非法')
const ok = validateTemplateVariables([{source:'device_name',provider:'deviceName',required:1,sort:1}])
assert.deepEqual(ok, [])
const json = stringifyVariablesJson([{source:'a',provider:'p'}])
assert.equal(JSON.parse(json)[0].required, 0)
assert.equal(JSON.parse(json)[0].sort, 1)
assert.equal(buildReceiverSummary('{"type":"tenant_broadcast"}', []), '租户群发')
assert.equal(buildReceiverSummary('{"type":"dynamic","mergeMode":"merge"}', []), '动态接收人（+静态抄送）')
assert.equal(buildReceiverSummary('{"type":"fixed","contactIds":[1,2]}', [{id:1,name:'张三'},{id:2,name:'李四'}]), '张三、李四')
console.log('messageVars v5 checks passed')
'@ | Set-Content -Encoding UTF8 (Join-Path $tmp 'verify.mjs')
node (Join-Path $tmp 'verify.mjs')
```
Expected: 打印 `messageVars v5 checks passed`（系统 Node v22 即可，仅验证纯函数，不参与构建）。

- [ ] **Step 3: 提交**

```powershell
git add netsight-ui/src/utils/messageVars.js
git commit -m "feat(notify-ui): 模板变量与接收人策略纯函数"
```

---

## Task 11: 规则页三段式改造（业务类型 → 模板 → 规则名/条件）

**Files:**
- Modify: `netsight-ui/src/api/alert/rule.js`
- Modify: `netsight-ui/src/views/alert/rule/index.vue`

**Interfaces:**
- Consumes: `GET /alert/rule/business-types`（Task 4）、`@/api/alert/channel` 的 `channelOptions`（实例名映射，可选）。
- Produces: 规则表单 payload `{id,ruleName,eventType,sceneCode,channelType,conditionJson,enabled}`；列表新增「通知模板」列，删除「接收人」列。

- [ ] **Step 1: `api/alert/rule.js` 增加接口**

在现有 `listRule` 附近追加（保留既有函数与文件头注释，更新第 4 行提交口径注释为新字段）：

```js
// 业务类型下拉：可配置业务类型 + 各场景可用模板（D4）
export function businessTypes (tenantId) {
  return request({
    url: '/alert/rule/business-types',
    method: 'get',
    params: tenantId ? { tenantId } : {}
  })
}
```

- [ ] **Step 2: 改 `rule/index.vue` 弹窗表单（替换原 83–127 行表单）**

把 `<el-form ...>` 内的表单项替换为以下三段式（保留 `ruleName`、`conditionJson`、`enabled`，删除事件类型硬编码下拉、场景下拉、接收人多选）：

```html
<el-form-item label="业务类型" prop="eventType">
  <el-select v-model="ruleForm.eventType" placeholder="请选择需要通知的业务类型" style="width:100%"
             @change="onBusinessTypeChange">
    <el-option v-for="b in businessTypes" :key="b.eventType"
               :label="b.eventTypeName + '（' + b.sceneName + '）'" :value="b.eventType" />
  </el-select>
</el-form-item>

<el-form-item label="通知模板" prop="templateId">
  <el-select v-model="ruleForm.templateId" placeholder="请先选择业务类型，再选择该渠道下的启用模板"
             style="width:100%" @change="onTemplateChange">
    <el-option v-for="t in currentTemplates" :key="t.templateId"
               :label="t.templateName + ' · ' + channelTypeText(t.channelType) + (t.channelName ? ' · ' + t.channelName : '')"
               :value="t.templateId" />
  </el-select>
  <div v-if="ruleForm.eventType && currentTemplates.length === 0" class="form-tip">
    <el-alert type="warning" :closable="false" show-icon
              title="该业务类型在所选场景下暂无启用模板，请先到「消息模板」页配置并绑定渠道实例" />
  </div>
</el-form-item>

<el-form-item label="规则名称" prop="ruleName">
  <el-input v-model="ruleForm.ruleName" placeholder="例如：设备离线-短信通知" />
</el-form-item>

<el-form-item label="触发条件" prop="conditionJson">
  <el-select v-model="ruleForm.conditionSeverity" placeholder="不限制（全部触发）" clearable style="width:100%">
    <el-option label="严重（critical）" value="critical" />
    <el-option label="警告（warning）" value="warning" />
    <el-option label="提示（info）" value="info" />
  </el-select>
  <div class="form-tip">条件为可选；留空表示该业务类型所有事件均触发。</div>
</el-form-item>

<el-form-item label="是否启用">
  <el-switch v-model="ruleForm.enabled" :active-value="1" :inactive-value="0" />
</el-form-item>
```

> 说明：`conditionSeverity` 是前端辅助字段，提交时序列化为 `conditionJson`（见 Step 4），不直接提交。

- [ ] **Step 3: 改列表列（替换原第 57 行「接收人」列）**

删除：

```html
<el-table-column label="接收人" align="center" min-width="160">
  <template slot-scope="scope">{{ contactIdsText(scope.row.receiverStrategyJson) }}</template>
</el-table-column>
```

新增「通知模板」列（放在「业务类型」列之后）：

```html
<el-table-column label="通知模板" align="center" min-width="200">
  <template slot-scope="scope">{{ templateText(scope.row) }}</template>
</el-table-column>
```

列表「业务类型」列继续用 `eventTypeText(scope.row.eventType)`（保留方法，但映射表补全 7 个可配类型 + gateway/manual 文案）。

- [ ] **Step 4: 改 `<script>` data / computed / methods**

`data()` 中：
- 删除 `eventTypeOptions`（原 159–168 硬编码）、`eventSceneMap`（169–178）、`contactOptions`。
- `ruleForm` 初始改为：

```js
ruleForm: {
  id: undefined,
  ruleName: '',
  eventType: '',
  sceneCode: '',
  channelType: '',
  templateId: undefined,
  conditionJson: '{}',
  conditionSeverity: '',
  enabled: 1
},
businessTypes: [],
channelOptions: [],
```

新增 `computed`（若组件已有 `computed` 则合并）：

```js
computed: {
  currentBusinessType () {
    return this.businessTypes.find(b => b.eventType === this.ruleForm.eventType) || null
  },
  currentTemplates () {
    return this.currentBusinessType ? this.currentBusinessType.templates : []
  }
},
```

`created()` 改为：

```js
created () {
  this.getList()
  this.loadBusinessTypes()
  this.loadChannels()
},
```

新增/替换方法（删除 `loadContacts`、`contactIds`、`contactIdsText`、`onEventTypeChange`）：

```js
loadBusinessTypes () {
  businessTypes().then(res => {
    this.businessTypes = res.data || []
  })
},
loadChannels () {
  channelOptions().then(res => {
    this.channelOptions = res.data || []
  }).catch(() => { this.channelOptions = [] })
},
onBusinessTypeChange () {
  // 切换业务类型：清空模板选择，sceneCode 由接口字典带出（后端仍会校验，不信任前端）
  this.ruleForm.templateId = undefined
  this.ruleForm.channelType = ''
  this.ruleForm.sceneCode = this.currentBusinessType ? this.currentBusinessType.sceneCode : ''
},
onTemplateChange (templateId) {
  const t = this.currentTemplates.find(x => x.templateId === templateId)
  if (t) {
    this.ruleForm.channelType = t.channelType
    this.ruleForm.sceneCode = this.currentBusinessType.sceneCode
  }
},
channelTypeText (type) {
  const map = {
    aliyun_sms: '阿里云短信', tencent_sms: '腾讯云短信', sms: '短信',
    wechat: '微信公众号', wechat_mp: '微信公众号', pushplus: 'PushPlus'
  }
  return map[type] || type
},
templateText (row) {
  // 列表行只有 sceneCode+channelType，从已加载的业务类型字典反查模板名/实例名
  const bt = this.businessTypes.find(b => b.sceneCode === row.sceneCode)
  if (!bt) return row.sceneCode + ' / ' + (row.channelType || '-')
  const t = (bt.templates || []).find(x => x.channelType === row.channelType)
  if (!t) return row.sceneCode + ' / ' + this.channelTypeText(row.channelType)
  return t.templateName + '（' + this.channelTypeText(t.channelType) +
    (t.channelName ? '·' + t.channelName : '') + '）'
},
eventTypeText (code) {
  const map = {
    device_offline: '设备离线', device_line_abnormal: '链路异常', device_recovered: '故障恢复',
    device_cpu_high: 'CPU过高', device_mem_high: '内存过高', stock_low: '库存预警',
    order_dispatch: '工单派发', gateway_offline: '网关离线（仅落库）',
    gateway_recovered: '网关恢复（仅落库）', manual_notify: '手动通知'
  }
  return map[code] || code
},
```

`handleAdd` 重置改为：

```js
handleAdd () {
  this.resetForm()
  this.open = true
  this.title = '新增通知规则'
},
resetForm () {
  this.ruleForm = {
    id: undefined, ruleName: '', eventType: '', sceneCode: '', channelType: '',
    templateId: undefined, conditionJson: '{}', conditionSeverity: '', enabled: 1
  }
  this.resetFormValidate()
},
```

`handleUpdate`（替换原第 245 行解析 receiverStrategyJson 的逻辑）：

```js
handleUpdate (row) {
  this.resetForm()
  this.loadBusinessTypes().then(() => {
    this.ruleForm.id = row.id
    this.ruleForm.ruleName = row.ruleName
    this.ruleForm.eventType = row.eventType
    this.ruleForm.sceneCode = row.sceneCode
    this.ruleForm.channelType = row.channelType
    this.ruleForm.enabled = row.enabled
    try {
      const cond = JSON.parse(row.conditionJson || '{}')
      this.ruleForm.conditionSeverity = cond.severity || ''
    } catch (e) {
      this.ruleForm.conditionSeverity = ''
    }
    // 反查 templateId：sceneCode + channelType 命中当前业务类型下的模板
    const bt = this.businessTypes.find(b => b.eventType === row.eventType)
    if (bt) {
      const t = (bt.templates || []).find(x => x.channelType === row.channelType)
      this.ruleForm.templateId = t ? t.templateId : undefined
    }
    this.open = true
    this.title = '修改通知规则'
  })
},
```

`submitForm` payload（替换原第 273–276 行含 receiverStrategyJson 的提交）：

```js
submitForm () {
  this.$refs.ruleForm.validate(valid => {
    if (!valid) return
    if (!this.ruleForm.templateId) {
      this.$modal.msgError('请选择通知模板')
      return
    }
    const conditionJson = this.ruleForm.conditionSeverity
      ? JSON.stringify({ severity: this.ruleForm.conditionSeverity })
      : '{}'
    const payload = {
      id: this.ruleForm.id,
      ruleName: this.ruleForm.ruleName,
      eventType: this.ruleForm.eventType,
      sceneCode: this.ruleForm.sceneCode,
      channelType: this.ruleForm.channelType,
      conditionJson,
      enabled: this.ruleForm.enabled
    }
    if (payload.id != null) {
      updateRule(payload).then(() => {
        this.$modal.msgSuccess('修改成功')
        this.open = false
        this.getList()
      })
    } else {
      addRule(payload).then(() => {
        this.$modal.msgSuccess('新增成功')
        this.open = false
        this.getList()
      })
    }
  })
},
```

`rules` 校验改为：

```js
rules: {
  ruleName: [{ required: true, message: '规则名称不能为空', trigger: 'blur' }],
  eventType: [{ required: true, message: '请选择业务类型', trigger: 'change' }],
  templateId: [{ required: true, message: '请选择通知模板', trigger: 'change' }]
},
```

- [ ] **Step 5: 确认 import**

文件顶部确保：

```js
import { listRule, addRule, updateRule, delRule, businessTypes } from '@/api/alert/rule'
import { channelOptions } from '@/api/alert/channel'
```

（`channelOptions` 若在 `@/api/alert/channel` 导出名不同，以该文件实际导出为准；规则页主要用它做实例名兜底，缺失时 `channelName` 由后端 business-types 直接返回，不阻塞。）

- [ ] **Step 6: 提交**

```powershell
git add netsight-ui/src/api/alert/rule.js netsight-ui/src/views/alert/rule/index.vue
git commit -m "feat(notify-ui): 规则页改业务类型-模板三段式，移除规则接收人"
```

---

## Task 12: 模板页接收人分区 + 短信变量编辑器 + 供应商模板号

**Files:**
- Modify: `netsight-ui/src/views/alert/template/index.vue`（约 1048 行，960px 弹窗，`tpl-section` 分区卡片）

**Interfaces:**
- Consumes: `@/api/alert/contact` 的联系人下拉（沿用现有 `listContact`/`contactOptions` 加载方式，若模板页尚未引入则新增）、`listTemplateVariables`（字典填充）、`channelOptions`（已有）。
- Produces: 提交体在原 6 字段基础上增加 `variablesJson`、`receiverStrategyJson`、`renderSpecJson`（均为 JSON 字符串）；列表新增「接收人」「变量数」两列。

> 设计要点：`templateForm` 仍作为唯一提交对象（`submitRequest` 直接透传，见现有第 617–625 行），三个 JSON 字段在提交前由结构化编辑态序列化写入；编辑回显时 `JSON.parse` 到结构化态。

- [ ] **Step 1: 列表新增两列**

在模板列表 `el-table` 中（建议放在「渠道类型」列之后、「状态」列之前）插入：

```html
<el-table-column label="接收人" align="center" min-width="150">
  <template slot-scope="scope">
    {{ buildReceiverSummary(scope.row.receiverStrategyJson, contactOptions) }}
  </template>
</el-table-column>
<el-table-column label="短信变量" align="center" width="90">
  <template slot-scope="scope">
    <span v-if="isSmsType(scope.row.channelType)">{{ parseVariablesJson(scope.row.variablesJson).length }} 个</span>
    <span v-else>-</span>
  </template>
</el-table-column>
```

- [ ] **Step 2: 弹窗新增两个 `tpl-section` 分区**

在「基础信息」分区之后、「模板内容」分区之前插入（接收人分区）：

```html
<div class="tpl-section">
  <div class="tpl-section__title">接收人策略</div>
  <el-form-item label="接收方式">
    <el-radio-group v-model="receiverMode" @change="onReceiverModeChange">
      <el-radio label="fixed">固定联系人组</el-radio>
      <el-radio label="dynamic">调用方动态传入</el-radio>
      <el-radio label="tenant_broadcast" :disabled="!isPushplusType(templateForm.channelType)">
        租户群发（仅 PushPlus）
      </el-radio>
    </el-radio-group>
    <div class="form-tip">
      规则告警默认用「固定联系人组」；工单/点检/验证码等由业务传入接收人的场景用「动态传入」。
    </div>
  </el-form-item>

  <el-form-item v-if="receiverMode === 'fixed'" label="联系人">
    <el-select v-model="receiverForm.contactIds" multiple filterable collapse-tags
               placeholder="选择该模板的固定接收联系人" style="width:100%">
      <el-option v-for="c in contactOptions" :key="c.id"
                 :label="c.name + (c.mobile ? '（' + c.mobile + '）' : '')" :value="c.id" />
    </el-select>
  </el-form-item>

  <el-form-item v-if="receiverMode === 'dynamic' || receiverMode === 'fixed'" label="动态合并">
    <el-radio-group v-model="receiverForm.mergeMode">
      <el-radio label="override">动态优先（默认，动态非空时只用动态）</el-radio>
      <el-radio label="merge">动态 + 固定组并集去重</el-radio>
    </el-radio-group>
  </el-form-item>

  <el-alert v-if="receiverMode === 'tenant_broadcast'" type="success" :closable="false" show-icon
            title="PushPlus 按租户 token 一对多群发，无需选择联系人；该策略仅 PushPlus 渠道可用。" />
</div>
```

短信变量分区（仅短信族显示）：

```html
<div class="tpl-section" v-if="isSmsType(templateForm.channelType)">
  <div class="tpl-section__title">短信变量与供应商模板</div>

  <el-form-item label="供应商模板号">
    <el-input v-model="providerTemplateCode" placeholder="如 SMS_512231197（阿里云/腾讯云审核通过的模板 Code）" />
    <div class="form-tip">模板号在短信供应商控制台申请；留空保存后模板进入「待运营配置」，不会实际发送。</div>
  </el-form-item>

  <el-form-item label="变量定义">
    <div style="width:100%">
      <el-table :data="smsVarList" size="mini" border style="width:100%">
        <el-table-column label="source 上下文键" min-width="150">
          <template slot-scope="scope">
            <el-select v-model="scope.row.source" filterable allow-create default-first-option
                       placeholder="如 device_name" size="mini" style="width:100%">
              <el-option v-for="v in variableList" :key="v.varName"
                         :label="v.varName + (v.description ? '（' + v.description + '）' : '')"
                         :value="v.varName" />
            </el-select>
          </template>
        </el-table-column>
        <el-table-column label="provider 供应商参数" min-width="140">
          <template slot-scope="scope">
            <el-input v-model="scope.row.provider" size="mini" placeholder="如 deviceName" />
          </template>
        </el-table-column>
        <el-table-column label="类型" width="100">
          <template slot-scope="scope">
            <el-select v-model="scope.row.varType" size="mini">
              <el-option label="字符串" value="string" />
              <el-option label="数字" value="number" />
              <el-option label="时间" value="datetime" />
            </el-select>
          </template>
        </el-table-column>
        <el-table-column label="必填" width="70" align="center">
          <template slot-scope="scope">
            <el-switch v-model="scope.row.required" :active-value="1" :inactive-value="0" size="mini" />
          </template>
        </el-table-column>
        <el-table-column label="示例" min-width="110">
          <template slot-scope="scope">
            <el-input v-model="scope.row.example" size="mini" placeholder="示例值" />
          </template>
        </el-table-column>
        <el-table-column label="说明" min-width="140">
          <template slot-scope="scope">
            <el-input v-model="scope.row.description" size="mini" placeholder="变量含义" />
          </template>
        </el-table-column>
        <el-table-column label="排序" width="80">
          <template slot-scope="scope">
            <el-input-number v-model="scope.row.sort" :min="1" :controls="false" size="mini" style="width:60px" />
          </template>
        </el-table-column>
        <el-table-column label="操作" width="70" align="center">
          <template slot-scope="scope">
            <el-button type="text" size="mini" style="color:#f56c6c" @click="removeSmsVar(scope.$index)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>

      <div style="margin-top:8px">
        <el-button size="mini" icon="el-icon-plus" @click="addSmsVar">新增变量</el-button>
        <el-button size="mini" icon="el-icon-magic-stick" @click="fillVarsFromDictionary">从字典填充缺失变量</el-button>
      </div>
      <el-alert v-for="(err, i) in smsVarErrors" :key="i" type="error" :closable="false" show-icon
                :title="err" style="margin-top:6px" />
    </div>
  </el-form-item>
</div>
```

- [ ] **Step 3: `data()` 增加编辑态**

在现有 `templateForm`（第 369–377 行）后追加：

```js
// v5 结构化编辑态（提交时序列化进 templateForm 的三个 JSON 字符串字段）
smsVarList: [],
receiverMode: 'fixed',
receiverForm: { contactIds: [], mergeMode: 'override' },
providerTemplateCode: '',
contactOptions: [],
smsVarErrors: [],
```

`templateForm` 初始对象补三个字段（保持与后端实体一致，避免提交时丢字段）：

```js
templateForm: {
  id: undefined,
  templateCode: '',
  templateName: '',
  channelType: '',
  channelId: undefined,
  content: '',
  enabled: 1,
  variablesJson: '',
  receiverStrategyJson: '',
  renderSpecJson: ''
},
```

- [ ] **Step 4: 新增 methods**

```js
isSmsType (type) {
  return !!type && (type === 'sms' || type.indexOf('sms') >= 0)
},
isPushplusType (type) {
  return type === 'pushplus'
},
loadContacts () {
  // 沿用项目联系人下拉接口；若模板页已引入则复用，否则新增 import { listContact } from '@/api/alert/contact'
  listContact({ pageNum: 1, pageSize: 500, status: 1 }).then(res => {
    this.contactOptions = (res.rows || res.data || []).filter(c => c.status === 1)
  }).catch(() => { this.contactOptions = [] })
},
addSmsVar () {
  const nextSort = this.smsVarList.length + 1
  this.smsVarList.push({ source: '', provider: '', varType: 'string', required: 1, example: '', description: '', sort: nextSort })
},
removeSmsVar (index) {
  this.smsVarList.splice(index, 1)
},
fillVarsFromDictionary () {
  // 把当前场景字典里尚未加入的变量追加到表格（source 取 varName，provider 默认驼峰化）
  const exist = new Set(this.smsVarList.map(v => v.source))
  ;(this.variableList || []).forEach(v => {
    if (!exist.has(v.varName)) {
      this.smsVarList.push({
        source: v.varName,
        provider: this.toProviderName(v.varName),
        varType: v.varType || 'string',
        required: 0,
        example: v.example || '',
        description: v.description || '',
        sort: this.smsVarList.length + 1
      })
    }
  })
},
toProviderName (snake) {
  return String(snake || '').replace(/_([a-z])/g, (_, c) => c.toUpperCase())
},
onReceiverModeChange (mode) {
  if (mode === 'tenant_broadcast') {
    this.receiverForm.contactIds = []
  }
},
buildReceiverStrategy () {
  if (this.receiverMode === 'tenant_broadcast') {
    return JSON.stringify({ type: 'tenant_broadcast' })
  }
  if (this.receiverMode === 'dynamic') {
    return JSON.stringify({ type: 'dynamic', mergeMode: this.receiverForm.mergeMode || 'override' })
  }
  return JSON.stringify({
    type: 'fixed',
    contactIds: this.receiverForm.contactIds || [],
    mergeMode: this.receiverForm.mergeMode || 'override'
  })
},
```

- [ ] **Step 5: `handleAdd` / `handleUpdate` 初始化与回填**

`handleAdd`（第 549 行）在 reset 后补充：

```js
this.smsVarList = []
this.receiverMode = 'fixed'
this.receiverForm = { contactIds: [], mergeMode: 'override' }
this.providerTemplateCode = ''
this.smsVarErrors = []
this.loadContacts()
```

`handleUpdate`（第 560–598 行）在现有字段回填后追加：

```js
// v5 回填
this.smsVarList = parseVariablesJson(row.variablesJson)
try {
  const strategy = JSON.parse(row.receiverStrategyJson || '{}')
  this.receiverMode = strategy.type || 'fixed'
  this.receiverForm = {
    contactIds: strategy.contactIds || [],
    mergeMode: strategy.mergeMode || 'override'
  }
} catch (e) {
  this.receiverMode = 'fixed'
  this.receiverForm = { contactIds: [], mergeMode: 'override' }
}
try {
  const spec = JSON.parse(row.renderSpecJson || '{}')
  this.providerTemplateCode = spec.providerTemplateCode || ''
} catch (e) {
  this.providerTemplateCode = ''
}
this.loadContacts()
```

- [ ] **Step 6: `submitRequest` 提交前序列化 + 校验**

在现有 `submitRequest`（第 617–625 行，直接透传 `templateForm`）开头插入序列化逻辑（`submitForm` 第 599–616 行的微信 content 构建保持不变，最终仍调用 `submitRequest`）：

```js
submitRequest () {
  // 短信族：校验并序列化变量定义
  if (this.isSmsType(this.templateForm.channelType)) {
    this.smsVarErrors = validateTemplateVariables(this.smsVarList)
    if (this.smsVarErrors.length) {
      this.$modal.msgError('短信变量定义有误，请检查表格中标红项')
      return
    }
    this.templateForm.variablesJson = stringifyVariablesJson(this.smsVarList)
    // 保留 renderSpecJson 既有键（如 paramMap），仅写入/更新 providerTemplateCode
    let spec = {}
    try { spec = JSON.parse(this.templateForm.renderSpecJson || '{}') } catch (e) { spec = {} }
    spec.providerTemplateCode = this.providerTemplateCode || ''
    this.templateForm.renderSpecJson = JSON.stringify(spec)
  } else {
    // 非短信族不写变量定义（微信变量在 content 描述符 fields 中）
    this.templateForm.variablesJson = ''
  }
  // 接收人策略（所有渠道类型都提交；pushplus 自动为 tenant_broadcast）
  if (this.isPushplusType(this.templateForm.channelType)) {
    this.receiverMode = 'tenant_broadcast'
  }
  this.templateForm.receiverStrategyJson = this.buildReceiverStrategy()

  // —— 以下为原有 add/update 调用，保持不变 ——
  // ...原有 this.templateForm.id ? updateTemplate(this.templateForm) : addTemplate(this.templateForm)
}
```

> 注意：`templateForm` 是响应式对象，直接赋 JSON 字符串即可随原请求体提交；后端 `NotificationTemplate` 新增的两个 String 字段与 `renderSpecJson` 均能接收。

- [ ] **Step 7: 切换渠道时重置族相关编辑态**

在现有 `onChannelChange`（约第 483 行，设置 `channelType` 处）末尾追加：

```js
// 切换渠道实例后，短信变量/接收人策略按新族重置，避免跨族残留
this.smsVarErrors = []
if (!this.isSmsType(this.templateForm.channelType)) {
  this.smsVarList = []
}
if (this.isPushplusType(this.templateForm.channelType)) {
  this.receiverMode = 'tenant_broadcast'
} else if (this.receiverMode === 'tenant_broadcast') {
  this.receiverMode = 'fixed'
}
```

- [ ] **Step 8: import 纯函数**

文件顶部 `@/utils/messageVars` 的 import（现有第 1 行附近已引入 `groupVariables/isRequired/...`）补充：

```js
import {
  groupVariables, isRequired, extractPlaceholders, renderTemplateLocally,
  buildSampleVars, FALLBACK_VARIABLES,
  parseVariablesJson, stringifyVariablesJson, validateTemplateVariables, buildReceiverSummary
} from '@/utils/messageVars'
```

- [ ] **Step 9: 提交**

```powershell
git add netsight-ui/src/views/alert/template/index.vue
git commit -m "feat(notify-ui): 模板页接收人策略与短信变量编辑器、供应商模板号"
```

---

## Task 13: 事件页回归（不改代码）+ 前端生产构建

**Files:**
- 仅验证：`netsight-ui/src/views/alert/event/index.vue`（手动通知弹窗，第 101–121 行）。

- [ ] **Step 1: 静态核对事件页已符合 v5 手动链路**

确认以下现状（无需修改，若发现不符再单独提改动）：
- 通知通道 `el-select v-model="manualForm.channels"` **无 `multiple`**（单选，第 112–115 行），提交时 `channels: [this.manualForm.channels]` 单元素数组（第 252–256 行）——与后端 `dispatch` 只取 `channels.get(0)` 一致。
- 接收人 `multiple`（第 106–109 行），`submitManual` 对 pushplus 不强制联系人（第 245–247 行）。
- 手动链路经 Task 6 改造后，操作员所选联系人以显式 `receiverOverride` 传入，不读模板静态组。

- [ ] **Step 2: Node16 生产构建**

```powershell
$env:Path = "D:\DevTools\node16;$env:Path"
cd D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support\netsight-ui
node -v   # 应为 v16.x
npm run build:prod
```
Expected: `Build complete`，`dist/` 生成；无 ESLint/编译错误（warning 可接受）。若报 `messageVars` 导出缺失，回 Task 10 核对导出。

- [ ] **Step 3: 提交（若构建产生 dist 之外的源码修复）**

```powershell
git add -A netsight-ui/src
git commit -m "fix(notify-ui): v5 前端构建修复"
```

---

# P4 迁移脚本、115 核对与最终回归

## Task 14: 编写 v1.4.4 迁移脚本（加列→回填→收口→复验→DROP，幂等可重跑）

**Files:**
- Create: `netsight-server/sql/netsight-upgrade-v1.4.4-notify-responsibility-v5.sql`

**Interfaces:** 无 Java 接口；脚本在 115 MySQL 8.0.46 执行，兼容 `mysql --default-character-set=utf8mb4 < file` 导入（使用 `DELIMITER` 存储过程做幂等）。

> 执行顺序（与方案 §7.10 一致，落地时把 DROP 拆为最后一段人工确认后执行）：**段 1 加列 → 段 2-5 回填 → 段 6 收口 → 段 7 复验（人工看）→ 段 8 DROP（确认后单独执行）**。回填只写空值行，可重跑；DROP 用 information_schema 判断，v1.4.3 已删的列自动跳过。

- [ ] **Step 1: 先读 `netsight-server/sql/v1.4.3-notify-1to1.sql` 对齐既有幂等写法与表名/列名**，确认 `notification_rule` 是否有 `del_flag`、`notification_template` 列名（`render_spec_json`/`needs_config`/`create_time`）与本计划一致；若有出入以实际表结构为准修正脚本。

- [ ] **Step 2: 写脚本段 1（幂等加列）**

```sql
-- =====================================================================
-- v1.4.4 消息通知三模块职责重划（v5）：加列 / 回填 / 收口 / 复验 / DROP
-- 目标库：netsight（115）。执行：mysql -h127.0.0.1 -usadmin -p netsight
-- 建议：先执行段 1-7 并人工核对段 7，再执行段 8 DROP。
-- =====================================================================

DROP PROCEDURE IF EXISTS v5_add_col;
DELIMITER $$
CREATE PROCEDURE v5_add_col(IN p_table VARCHAR(64), IN p_col VARCHAR(64), IN p_ddl VARCHAR(1000))
BEGIN
  IF NOT EXISTS (SELECT 1 FROM information_schema.COLUMNS
                WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = p_table AND COLUMN_NAME = p_col) THEN
    SET @sql = p_ddl;
    PREPARE st FROM @sql; EXECUTE st; DEALLOCATE PREPARE st;
  END IF;
END$$
DELIMITER ;

CALL v5_add_col('notification_template','variables_json',
  'ALTER TABLE notification_template ADD COLUMN variables_json TEXT NULL COMMENT ''模板变量定义JSON（短信权威，有序数组）'' AFTER render_spec_json');
CALL v5_add_col('notification_template','receiver_strategy_json',
  'ALTER TABLE notification_template ADD COLUMN receiver_strategy_json TEXT NULL COMMENT ''接收人策略JSON fixed/tenant_broadcast/dynamic'' AFTER variables_json');
CALL v5_add_col('notification_rule','channel_type',
  'ALTER TABLE notification_rule ADD COLUMN channel_type VARCHAR(32) NULL COMMENT ''绑定模板渠道类型（精确匹配模板行原值）'' AFTER scene_code');

DROP PROCEDURE IF EXISTS v5_add_col;
```

- [ ] **Step 3: 写脚本段 2-3（§12 种子 + 变量/模板号回填）**

```sql
-- 段 2：§12 迁移种子（10 场景；设备 5 场景模板号待运营选定，先置 NULL，变量契约照写）
DROP TEMPORARY TABLE IF EXISTS tmp_v5_sms_seed;
CREATE TEMPORARY TABLE tmp_v5_sms_seed (
  template_code VARCHAR(64) PRIMARY KEY,
  provider_template_code VARCHAR(64) NULL,
  variables_json TEXT NOT NULL
);
INSERT INTO tmp_v5_sms_seed(template_code, provider_template_code, variables_json) VALUES
('tpl_login_code','SMS_512231197',
 '[{"source":"code","provider":"code","varType":"string","required":1,"example":"123456","description":"验证码","sort":1}]'),
('tpl_device_offline',NULL,
 '[{"source":"device_name","provider":"deviceName","varType":"string","required":1,"example":"核心交换机","description":"设备名称","sort":1},{"source":"device_ip","provider":"deviceIp","varType":"string","required":1,"example":"10.0.0.1","description":"设备IP","sort":2},{"source":"time","provider":"time","varType":"datetime","required":1,"example":"2026-12-08 10:00:00","description":"发生时间","sort":3},{"source":"location","provider":"location","varType":"string","required":0,"example":"宁波机房","description":"位置","sort":4},{"source":"tenant_name","provider":"tenantName","varType":"string","required":0,"example":"某某公司","description":"租户名称","sort":5}]'),
('tpl_device_recovered',NULL,
 '[{"source":"device_name","provider":"deviceName","varType":"string","required":1,"example":"核心交换机","description":"设备名称","sort":1},{"source":"device_ip","provider":"deviceIp","varType":"string","required":1,"example":"10.0.0.1","description":"设备IP","sort":2},{"source":"time","provider":"time","varType":"datetime","required":1,"example":"2026-12-08 10:05:00","description":"恢复时间","sort":3},{"source":"location","provider":"location","varType":"string","required":0,"example":"宁波机房","description":"位置","sort":4},{"source":"tenant_name","provider":"tenantName","varType":"string","required":0,"example":"某某公司","description":"租户名称","sort":5}]'),
('tpl_device_cpu_high',NULL,
 '[{"source":"device_name","provider":"deviceName","varType":"string","required":1,"example":"核心交换机","description":"设备名称","sort":1},{"source":"device_ip","provider":"deviceIp","varType":"string","required":1,"example":"10.0.0.1","description":"设备IP","sort":2},{"source":"time","provider":"time","varType":"datetime","required":1,"example":"2026-12-08 10:00:00","description":"发生时间","sort":3},{"source":"location","provider":"location","varType":"string","required":0,"example":"宁波机房","description":"位置","sort":4},{"source":"tenant_name","provider":"tenantName","varType":"string","required":0,"example":"某某公司","description":"租户名称","sort":5}]'),
('tpl_device_line',NULL,
 '[{"source":"device_name","provider":"deviceName","varType":"string","required":1,"example":"核心交换机","description":"设备名称","sort":1},{"source":"device_ip","provider":"deviceIp","varType":"string","required":1,"example":"10.0.0.1","description":"设备IP","sort":2},{"source":"time","provider":"time","varType":"datetime","required":1,"example":"2026-12-08 10:00:00","description":"发生时间","sort":3},{"source":"location","provider":"location","varType":"string","required":0,"example":"宁波机房","description":"位置","sort":4},{"source":"tenant_name","provider":"tenantName","varType":"string","required":0,"example":"某某公司","description":"租户名称","sort":5}]'),
('tpl_device_mem_high',NULL,
 '[{"source":"device_name","provider":"deviceName","varType":"string","required":1,"example":"核心交换机","description":"设备名称","sort":1},{"source":"device_ip","provider":"deviceIp","varType":"string","required":1,"example":"10.0.0.1","description":"设备IP","sort":2},{"source":"time","provider":"time","varType":"datetime","required":1,"example":"2026-12-08 10:00:00","description":"发生时间","sort":3},{"source":"location","provider":"location","varType":"string","required":0,"example":"宁波机房","description":"位置","sort":4},{"source":"tenant_name","provider":"tenantName","varType":"string","required":0,"example":"某某公司","description":"租户名称","sort":5}]'),
('tpl_inspection_dispatch','SMS_512780741',
 '[{"source":"plan_name","provider":"planName","varType":"string","required":1,"example":"12月巡检","description":"计划名称","sort":1},{"source":"plan_date","provider":"planDate","varType":"string","required":1,"example":"2026-12-10","description":"计划日期","sort":2},{"source":"device_count","provider":"deviceCount","varType":"number","required":1,"example":"12","description":"设备数量","sort":3}]'),
('tpl_order_dispatch',NULL,
 '[{"source":"order_no","provider":"orderNo","varType":"string","required":1,"example":"WO20261208001","description":"工单号","sort":1},{"source":"repairer_name","provider":"repairerName","varType":"string","required":1,"example":"张工","description":"维修人","sort":2},{"source":"device_name","provider":"deviceName","varType":"string","required":1,"example":"核心交换机","description":"设备名称","sort":3},{"source":"device_ip","provider":"deviceIp","varType":"string","required":1,"example":"10.0.0.1","description":"设备IP","sort":4}]'),
('tpl_stock_low',NULL,
 '[{"source":"part_name","provider":"partName","varType":"string","required":1,"example":"光模块","description":"备件名称","sort":1},{"source":"quantity","provider":"quantity","varType":"number","required":1,"example":"2","description":"库存数量","sort":2},{"source":"location","provider":"location","varType":"string","required":0,"example":"宁波库房","description":"库位","sort":3}]'),
('tpl_manual',NULL,
 '[{"source":"content","provider":"content","varType":"string","required":1,"example":"请尽快处理","description":"通知正文","sort":1}]');

-- 段 3：仅回填空 variables_json 的短信族模板行；模板号用 JSON_SET 保留 render_spec_json 既有键（如 paramMap）
UPDATE notification_template t
JOIN tmp_v5_sms_seed s ON t.template_code = s.template_code
SET t.variables_json = s.variables_json,
    t.render_spec_json = CASE
      WHEN s.provider_template_code IS NOT NULL AND s.provider_template_code <> ''
      THEN JSON_SET(COALESCE(NULLIF(t.render_spec_json,''), JSON_OBJECT()),
                    '$.providerTemplateCode', s.provider_template_code)
      ELSE t.render_spec_json
    END
WHERE (t.variables_json IS NULL OR t.variables_json = '')
  AND (t.channel_type = 'sms' OR t.channel_type LIKE '%sms%');
```

- [ ] **Step 4: 写脚本段 4（规则 channel_type 回填，两级优先级）**

```sql
-- 段 4a：旧 template_id 列若仍存在（v1.4.3 第6段未执行），优先关联模板取 channel_type
DROP PROCEDURE IF EXISTS v5_run_if_col;
DELIMITER $$
CREATE PROCEDURE v5_run_if_col(IN p_table VARCHAR(64), IN p_col VARCHAR(64), IN p_sql TEXT)
BEGIN
  IF EXISTS (SELECT 1 FROM information_schema.COLUMNS
             WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = p_table AND COLUMN_NAME = p_col) THEN
    SET @s = p_sql; PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;
  END IF;
END$$
DELIMITER ;

CALL v5_run_if_col('notification_rule','template_id',
 'UPDATE notification_rule r JOIN notification_template t ON r.template_id = t.id
  SET r.channel_type = t.channel_type
  WHERE r.channel_type IS NULL AND r.template_id IS NOT NULL');

-- 段 4b：仍为空的规则，按 scene_code 取该场景启用主行（族优先级 sms>wechat>pushplus，id 最小）
UPDATE notification_rule r
JOIN (
  SELECT tenant_id, template_code, channel_type,
         ROW_NUMBER() OVER (PARTITION BY tenant_id, template_code ORDER BY
           CASE WHEN channel_type LIKE '%sms%' THEN 1
                WHEN channel_type LIKE 'wechat%' THEN 2
                WHEN channel_type = 'pushplus' THEN 3 ELSE 4 END, id ASC) rn
  FROM notification_template
  WHERE enabled = 1 AND channel_id IS NOT NULL AND del_flag = 0
) m ON m.tenant_id = r.tenant_id AND m.template_code = r.scene_code AND m.rn = 1
SET r.channel_type = m.channel_type
WHERE r.channel_type IS NULL;

-- 段 4c：仍为 NULL 的启用规则列入人工清单（不自动删规则，新后端对其落失败日志）
SELECT id, tenant_id, event_type, scene_code, channel_type, rule_name
FROM notification_rule WHERE enabled = 1 AND channel_type IS NULL;
```

- [ ] **Step 5: 写脚本段 5（接收人回填：规则→模板，并集去重 + 策略补默认）**

```sql
-- 段 5a：展开规则旧 receiver_strategy_json.contactIds（MySQL 8 JSON_TABLE）
DROP TEMPORARY TABLE IF EXISTS tmp_v5_rule_contacts;
CREATE TEMPORARY TABLE tmp_v5_rule_contacts AS
SELECT r.id AS rule_id, r.tenant_id, r.scene_code, r.channel_type, jt.contact_id
FROM notification_rule r
JOIN JSON_TABLE(r.receiver_strategy_json, '$.contactIds[*]'
  COLUMNS (contact_id BIGINT PATH '$')) jt
WHERE r.receiver_strategy_json LIKE '%"contactIds"%'
  AND r.channel_type IS NOT NULL AND r.scene_code IS NOT NULL;

-- 段 5b：每个 (tenant,scene,channel) 取模板主行，同模板多规则 contactIds 聚合去重
DROP TEMPORARY TABLE IF EXISTS tmp_v5_tpl_contacts;
CREATE TEMPORARY TABLE tmp_v5_tpl_contacts AS
SELECT m.template_id, m.tenant_id, m.template_code, m.channel_type,
       GROUP_CONCAT(DISTINCT c.contact_id ORDER BY c.contact_id SEPARATOR ',') AS ids_csv
FROM (
  SELECT t.id AS template_id, t.tenant_id, t.template_code, t.channel_type,
         ROW_NUMBER() OVER (PARTITION BY t.tenant_id, t.template_code, t.channel_type ORDER BY
           CASE WHEN t.enabled = 1 THEN 0 ELSE 1 END,
           CASE WHEN t.channel_id IS NOT NULL THEN 0 ELSE 1 END,
           CASE WHEN t.channel_type LIKE '%sms%' THEN 1
                WHEN t.channel_type LIKE 'wechat%' THEN 2
                WHEN t.channel_type = 'pushplus' THEN 3 ELSE 4 END,
           t.create_time ASC, t.id ASC) rn
  FROM notification_template t WHERE t.del_flag = 0
) m
JOIN tmp_v5_rule_contacts c
  ON c.tenant_id = m.tenant_id AND c.scene_code = m.template_code AND c.channel_type = m.channel_type
WHERE m.rn = 1
GROUP BY m.template_id, m.tenant_id, m.template_code, m.channel_type;

-- 段 5c：写回模板 fixed 策略（仅当模板尚无策略，避免覆盖已配置）
UPDATE notification_template t
JOIN tmp_v5_tpl_contacts c ON c.template_id = t.id
SET t.receiver_strategy_json = JSON_OBJECT('type','fixed',
      'contactIds', CAST(CONCAT('[', c.ids_csv, ']') AS JSON),
      'mergeMode','override')
WHERE (t.receiver_strategy_json IS NULL OR t.receiver_strategy_json = '');

-- 段 5d：PushPlus 模板默认租户群发；业务直派三场景无静态组时默认 dynamic（override 语义：动态优先）
UPDATE notification_template
SET receiver_strategy_json = JSON_OBJECT('type','tenant_broadcast')
WHERE channel_type = 'pushplus' AND (receiver_strategy_json IS NULL OR receiver_strategy_json = '');

UPDATE notification_template
SET receiver_strategy_json = JSON_OBJECT('type','dynamic','mergeMode','override')
WHERE template_code IN ('tpl_order_dispatch','tpl_inspection_dispatch','tpl_login_code')
  AND (receiver_strategy_json IS NULL OR receiver_strategy_json = '');
```

- [ ] **Step 6: 写脚本段 6（收口唯一性）**

```sql
-- 段 6a：模板同 (tenant,template_code,channel_type) 多启用行，保留主行，其余停用
UPDATE notification_template t
JOIN (
  SELECT id, ROW_NUMBER() OVER (PARTITION BY tenant_id, template_code, channel_type ORDER BY
    CASE WHEN enabled = 1 THEN 0 ELSE 1 END,
    CASE WHEN channel_id IS NOT NULL THEN 0 ELSE 1 END,
    CASE WHEN c.id IS NOT NULL THEN 0 ELSE 1 END,
    CASE WHEN channel_type LIKE '%sms%' THEN 1
         WHEN channel_type LIKE 'wechat%' THEN 2
         WHEN channel_type = 'pushplus' THEN 3 ELSE 4 END,
    create_time ASC, id ASC) rn
  FROM notification_template t
  LEFT JOIN notify_channel c ON c.id = t.channel_id AND c.enabled = 1
  WHERE t.del_flag = 0
) m ON m.id = t.id
SET t.enabled = 0
WHERE m.rn > 1 AND t.enabled = 1;

-- 段 6b：规则同 (tenant,event_type) 多启用规则，保留 id 最大（最新），其余停用
UPDATE notification_rule r
JOIN (
  SELECT id, ROW_NUMBER() OVER (PARTITION BY tenant_id, event_type ORDER BY id DESC) rn
  FROM notification_rule
  WHERE enabled = 1 AND del_flag = 0
) m ON m.id = r.id
SET r.enabled = 0
WHERE m.rn > 1;
```

> 若 `notification_rule` 无 `del_flag` 列，段 6b 去掉 `AND del_flag = 0`（Task 15 核对后确定）。

- [ ] **Step 7: 写脚本段 7（复验查询，DROP 前人工核对）**

```sql
-- 7.1 未回填 channel_type 的启用规则（应为 0，或全部在段 4c 人工清单）
SELECT id, tenant_id, event_type, scene_code, channel_type FROM notification_rule WHERE enabled = 1 AND channel_type IS NULL;
-- 7.2 短信模板 variables_json 为空且未标 needs_config（应为 0；待运营模板号的行应 needs_config=1）
SELECT id, tenant_id, template_code, channel_type, needs_config FROM notification_template
WHERE channel_type LIKE '%sms%' AND (variables_json IS NULL OR variables_json = '')
  AND (needs_config IS NULL OR needs_config = 0);
-- 7.3 重复启用规则（应 0 行）
SELECT tenant_id, event_type, COUNT(*) c FROM notification_rule WHERE enabled = 1
GROUP BY tenant_id, event_type HAVING c > 1;
-- 7.4 重复启用模板（应 0 行）
SELECT tenant_id, template_code, channel_type, COUNT(*) c FROM notification_template
WHERE enabled = 1 AND del_flag = 0 GROUP BY tenant_id, template_code, channel_type HAVING c > 1;
-- 7.5 规则旧接收人已迁移但模板策略为空的异常清单（应 0 行；DROP 前执行）
SELECT r.id, r.tenant_id, r.scene_code, r.channel_type
FROM notification_rule r
WHERE r.enabled = 1 AND r.receiver_strategy_json LIKE '%"contactIds"%'
  AND NOT EXISTS (SELECT 1 FROM notification_template t
                  WHERE t.tenant_id = r.tenant_id AND t.template_code = r.scene_code
                    AND t.channel_type = r.channel_type AND t.receiver_strategy_json IS NOT NULL);
-- 7.6 迁移后模板策略分布（人工概览）
SELECT channel_type,
       JSON_UNQUOTE(JSON_EXTRACT(receiver_strategy_json,'$.type')) AS strategy,
       COUNT(*) cnt
FROM notification_template WHERE del_flag = 0
GROUP BY channel_type, strategy ORDER BY channel_type, strategy;
```

- [ ] **Step 8: 写脚本段 8（DROP 旧列，默认注释，确认后执行）**

```sql
-- =====================================================================
-- 段 8：仅在段 7 全部通过、且已完成 mysqldump 备份后，取消注释执行。
-- 幂等：列不存在自动跳过（v1.4.3 第6段若已删 template_id/channels_json 不报错）。
-- =====================================================================
-- DROP PROCEDURE IF EXISTS v5_drop_col;
-- DELIMITER $$
-- CREATE PROCEDURE v5_drop_col(IN p_table VARCHAR(64), IN p_col VARCHAR(64))
-- BEGIN
--   IF EXISTS (SELECT 1 FROM information_schema.COLUMNS
--              WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = p_table AND COLUMN_NAME = p_col) THEN
--     SET @s = CONCAT('ALTER TABLE `', p_table, '` DROP COLUMN `', p_col, '`');
--     PREPARE st FROM @s; EXECUTE st; DEALLOCATE PREPARE st;
--   END IF;
-- END$$
-- DELIMITER ;
-- CALL v5_drop_col('notification_rule','template_id');
-- CALL v5_drop_col('notification_rule','channels_json');
-- CALL v5_drop_col('notification_rule','receiver_strategy_json');
-- DROP PROCEDURE IF EXISTS v5_drop_col;
```

- [ ] **Step 9: 本地静态自检**

```powershell
# 脚本仅在 115 执行；本地用 MySQL 语法粗检（若本机无 mysql 客户端可跳过，以 115 dry-run 为准）
Select-String -Path "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support\netsight-server\sql\netsight-upgrade-v1.4.4-notify-responsibility-v5.sql" -Pattern "TODO|TBD|占位"
```
Expected: 无 TODO/占位。提交脚本（迁移脚本随代码入库，但**不在本地执行**）。

```powershell
git add netsight-server/sql/netsight-upgrade-v1.4.4-notify-responsibility-v5.sql
git commit -m "feat(notify): v1.4.4 迁移脚本 加列回填收口复验DROP"
```

---

## Task 15: 115 只读核对 + mysqldump 备份（迁移前必做）

**Files:** 复用/扩展 agent 工作区 `probe_115_readonly.py`（不入库）；远程备份目录 `/opt/nams-server/backups/`。

- [ ] **Step 1: 写/更新只读核对脚本（paramiko，密码走 `$env:NAMS_SSH_PASSWORD`，禁止硬编码）**

```python
# probe_v5_readonly.py —— 在 Windows agent 工作区运行；仅 SELECT + mysqldump，不写业务库
import os, paramiko, sys
HOST, USER = "115.159.194.149", "root"
PWD = os.environ["NAMS_SSH_PASSWORD"]
MYSQL = "mysql -h127.0.0.1 -usadmin -pChinaunicom@1358 --default-character-set=utf8mb4 netsight -e"
cli = paramiko.SSHClient(); cli.set_missing_host_key_policy(paramiko.AutoAddPolicy())
cli.connect(HOST, 22, USER, PWD, timeout=15)

def run(sql):
    cmd = f'{MYSQL} "{sql.replace(chr(34), chr(92)+chr(34))}"'
    _, out, err = cli.exec_command(cmd)
    o, e = out.read().decode("utf-8", "replace"), err.read().decode("utf-8", "replace")
    print(o)
    if e.strip() and "Using a password" not in e:
        print("ERR:", e)

# 1) 规则旧列与 scene_code 覆盖
run("SELECT COLUMN_NAME FROM information_schema.COLUMNS WHERE TABLE_SCHEMA='netsight' AND TABLE_NAME='notification_rule' AND COLUMN_NAME IN ('template_id','channels_json','receiver_strategy_json','scene_code','channel_type');")
run("SELECT COUNT(*) total, SUM(scene_code IS NULL OR scene_code='') missing_scene FROM notification_rule WHERE enabled=1;")
# 2) 模板同键多行 + 短信行现状
run("SELECT tenant_id,template_code,channel_type,COUNT(*) c FROM notification_template WHERE del_flag=0 GROUP BY tenant_id,template_code,channel_type HAVING c>1;")
run("SELECT id,tenant_id,template_code,channel_type,channel_id,enabled,needs_config,LEFT(render_spec_json,120) spec FROM notification_template WHERE channel_type LIKE '%sms%' AND del_flag=0 ORDER BY template_code,id;")
# 3) 字典与场景
run("SELECT scene_code,scene_name,enabled,var_group FROM message_scene ORDER BY scene_code;")
run("SELECT scene_code,COUNT(*) vars FROM message_variable GROUP BY scene_code ORDER BY scene_code;")
# 4) 注册表 6 场景对应模板行是否存在
run("SELECT template_code,COUNT(*) rows_cnt FROM notification_template WHERE template_code IN ('tpl_login_code','tpl_device_offline','tpl_device_recovered','tpl_device_cpu_high','tpl_device_line','tpl_device_mem_high','tpl_inspection_dispatch','tpl_order_dispatch','tpl_stock_low','tpl_manual') AND del_flag=0 GROUP BY template_code;")
# 5) 规则旧接收人分布
run("SELECT id,tenant_id,event_type,scene_code,channel_type,LEFT(receiver_strategy_json,200) rj FROM notification_rule WHERE receiver_strategy_json LIKE '%contactIds%' AND enabled=1;")
cli.close()
```

- [ ] **Step 2: 运行并保存核对输出**

```powershell
$env:NAMS_SSH_PASSWORD = Read-Host "输入115 root密码" -AsSecureString | ConvertFrom-SecureString -AsPlainText
python "C:\Users\Administrator\AppData\Local\Doubao\User Data\Default\.doubao\agent_mode\workspace\.sessions\38440864212325378\agents\m_0cwEsntEbZw\probe_v5_readonly.py"
```
（密码也可由用户在环境变量中预置；脚本不落盘密码。）逐项核对方案 §7.1 六项，把"模板同键多行清单、规则旧列是否存在、缺失场景、待人工清单"记录到部署笔记。

- [ ] **Step 3: mysqldump 备份 4 表（带时间戳，远程执行）**

```python
# 在同一 paramiko 会话追加（或单独脚本）；MYSQL_PWD 避免密码出现在进程参数
stamp = "20261208-" + __import__("datetime").datetime.now().strftime("%H%M%S")
bak = f"/opt/nams-server/backups/v5-pre-{stamp}.sql"
cmd = (f"MYSQL_PWD='Chinaunicom@1358' mysqldump -h127.0.0.1 -usadmin --single-transaction "
       f"--default-character-set=utf8mb4 netsight notification_rule notification_template "
       f"notify_channel message_variable > {bak} && ls -lh {bak} && "
       f"MYSQL_PWD='Chinaunicom@1358' mysql -h127.0.0.1 -usadmin netsight -e "
       f"\"SELECT COUNT(*) rule_cnt FROM notification_rule; SELECT COUNT(*) tpl_cnt FROM notification_template;\"")
_, out, err = cli.exec_command(cmd)
print(out.read().decode("utf-8","replace"), err.read().decode("utf-8","replace"))
```
验收：备份文件非空（建议 >100KB），备份内 `notification_rule`/`notification_template` 行数与线上一致；把备份文件名记入 RELEASES 台账。

- [ ] **Step 4: 若核对发现与脚本假设不符（如 rule 无 del_flag、表名不同、缺场景）**，先修订 Task 14 脚本并重新提交，再进入 Task 16/17，不得带疑迁移。

---

## Task 16: 最终全量回归（后端测试 + 打包 + 前端构建 + 残留/未知字段确认）

**Files:** 无新增（验证任务）。

- [ ] **Step 1: 后端全量测试与打包**

```powershell
cd D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support\netsight-server
& "D:\DevTools\apache-maven-3.9.6\bin\mvn.cmd" clean test
& "D:\DevTools\apache-maven-3.9.6\bin\mvn.cmd" clean package -DskipTests
```
记录 `Tests run/Failures/Errors/Skipped` 与 jar 路径、md5。

- [ ] **Step 2: 前端生产构建（Node16）**

```powershell
$env:Path = "D:\DevTools\node16;$env:Path"
cd D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support\netsight-ui
npm run build:prod
```

- [ ] **Step 3: 残留静态检查（main 代码应无命中）**

```powershell
Select-String -Path "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support\netsight-server\src\main\java\**\*.java" `
  -Pattern "SmsTemplateRegistry|overlayRegistry|channelConfig.get\(.templateCode.\)|ruleService.parseContactIds"
Select-String -Path "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support\netsight-ui\src\**\*.vue","D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support\netsight-ui\src\**\*.js" `
  -Pattern "receiverStrategyJson"
# Mapper XML 显式列检查：Task 14 DROP 规则旧列前必须清零；模板表 notification_template 的同名列保留
Select-String -Path "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support\netsight-server\src\main\resources\**\*.xml" `
  -Pattern "receiver_strategy_json"
```
Expected: 后端 Java 无命中；前端仅 `template/index.vue`（模板自身字段）与 `api/alert/rule.js` 注释命中，`rule/index.vue` 不应再有 `receiverStrategyJson`；XML 命中须全部属于模板表 `notification_template`（规则表 `notification_rule` 不得再显式 SELECT 该列，否则 Task 14 DROP 后运行时报错）。

- [ ] **Step 4: 确认 Jackson 对旧前端多余字段的处理（方案 §11.6）**

检查后端 Jackson 配置是否关闭未知属性失败：

```powershell
Select-String -Path "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support\netsight-server\src\main\resources\**\*.yml","D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support\netsight-server\src\main\resources\**\*.yaml","D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support\netsight-server\src\main\java\**\*.java" `
  -Pattern "fail-on-unknown-properties|FAIL_ON_UNKNOWN_PROPERTIES|failOnUnknownProperties"
```
- 若未显式开启（Spring Boot/Jackson 3 默认 `false`），旧前端提交的 `receiverStrategyJson` 会被忽略，可接受；
- 若显式开启，必须前后端同批次部署（Task 17 先部署后端再立即部署前端，或同窗口），并在台账注明。

- [ ] **Step 5: 提交回归修复（如有）并推送**

```powershell
git add -A netsight-server/src netsight-ui/src
git commit -m "test(notify): v5 全量回归修复"
git push origin feature/wechat-mp-full-support
```

---

# P5 115 部署、冒烟与留痕

## Task 17: 备份 → 迁移 → 部署 → 冒烟 → 台账 → 推送

**Files:** 远程 `/opt/nams-server/`、`/opt/nams-ui/dist`、`/opt/nams-server/RELEASES.md`；本地产物 `netsight-server/target/netsight-server.jar`、`netsight-ui/dist/`。

- [ ] **Step 1: 部署前产物与版本确认**

```powershell
cd D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support
git rev-parse --short HEAD
Get-FileHash .\netsight-server\target\netsight-server.jar -Algorithm MD5
```
记录 commit 短哈希与 jar md5（写入台账）。确认 Task 16 全绿、Task 15 备份可读。

- [ ] **Step 2: 远程备份旧 jar 与旧 dist（带 v5 时间戳）**

用 paramiko（密码 env）执行：

```bash
STAMP=$(date +%Y%m%d-%H%M%S)
mkdir -p /opt/nams-server/backups /opt/nams-ui/backups
cp /opt/nams-server/netsight-server.jar /opt/nams-server/backups/netsight-server.jar.bak-v5-$STAMP
cp -r /opt/nams-ui/dist /opt/nams-ui/backups/dist.bak-v5-$STAMP
ls -lh /opt/nams-server/backups/netsight-server.jar.bak-v5-$STAMP
```

- [ ] **Step 3: 上传迁移脚本与产物（SFTP）**

```python
# deploy_v5.py 要点（paramiko SFTP）：
# 1) put netsight-upgrade-v1.4.4-notify-responsibility-v5.sql -> /tmp/nams-v5/v1.4.4.sql
# 2) put netsight-server/target/netsight-server.jar -> /tmp/nams-v5/netsight-server.jar
# 3) 递归上传 netsight-ui/dist/* -> /tmp/nams-v5/dist/
```

- [ ] **Step 4: 停后端 → 执行迁移段 1-7 → 人工核对 → 段 8 DROP**

```bash
cd /opt/nams-server && ./stop.sh || true
# 段 1-7（不含 DROP）
MYSQL_PWD='Chinaunicom@1358' mysql -h127.0.0.1 -usadmin --default-character-set=utf8mb4 netsight < /tmp/nams-v5/v1.4.4.sql
# 人工核对输出：段 4c 人工清单、段 7.1-7.5 均为 0/预期；确认后单独执行段 8（取消脚本注释或粘贴段8）
```
> 若段 7.1 存在非 0 的未回填规则、或段 7.3/7.4 重复不为 0，**停止部署**，按 Task 15 清单人工处理后重跑（脚本幂等）。DROP 不可逆，必须在备份可读、复验通过后执行。

- [ ] **Step 5: 部署新 jar 与新 dist 并启动**

```bash
cp /tmp/nams-v5/netsight-server.jar /opt/nams-server/netsight-server.jar
cd /opt/nams-server && ./start.sh
# 前端：先清空旧 dist 再拷贝（保留目录本身）
rm -rf /opt/nams-ui/dist/* && cp -r /tmp/nams-v5/dist/* /opt/nams-ui/dist/
```

- [ ] **Step 6: 健康检查**

```bash
sleep 25
tail -n 80 /opt/nams-server/app.log
curl -s -o /dev/null -w "backend:%{http_code}\n" http://127.0.0.1:8080/actuator/health
curl -s -o /dev/null -w "ui:%{http_code}\n" http://127.0.0.1/
# 登录态接口冒烟（admin 18667800006，验证码从 Redis 读）
# POST /auth/sms-code?phone=18667800006 后：
redis-cli -h 127.0.0.1 -p 6379 GET netsight:sms:code:18667800006
```
Expected: 后端日志无启动异常、`backend:200`（或健康端点放行返回 200）、`ui:200`；登录拿到 token。

- [ ] **Step 7: 按方案 §8.3 冒烟矩阵逐项验证（14 项）**

| # | 场景 | 操作 | 预期 |
|---|---|---|---|
| 1 | 设备离线短信 | 配 `device_offline` 规则（aliyun_sms 模板+固定组）触发 | 按 `(scene,aliyun_sms)` 定位模板，接收人来自模板静态组，变量/模板号一致，单条成功日志 |
| 2 | 设备离线微信 | 另一租户/业务类型配 `wechat` | 按 openid 发送，appId 过滤正确 |
| 3 | 设备恢复 | 触发 `device_recovered` | 清去重键后可再次通知 |
| 4 | 工单派单 | 工单自动派单 `WorkOrderNotifier` | 只发维修人（dynamic override），不叠加静态组；merge 模式抄送值班组 |
| 5 | 点检派单 | `InspectionNotifier` | 只发执行人 |
| 6 | 登录验证码 | `RealSmsCodeSender` | 显式手机号送达，`code` 正确，不读模板静态组 |
| 7 | 手动通知 | 事件页选渠道实例+联系人发送 | 按所选渠道实例定位模板、按所选联系人发送 |
| 8 | PushPlus 群发 | pushplus 模板 | 租户 token 群发，receiver 为空也发送 |
| 9 | 负向缺变量 | 短信模板缺必填变量 | 失败日志"缺失变量"，不调用供应商 |
| 10 | 负向缺模板号 | `providerTemplateCode` 空 | "短信模板号未配置/待运营配置"失败日志 |
| 11 | 负向规则无模板 | 停用规则绑定模板 | "规则绑定模板不存在或已停用"失败日志 |
| 12 | 负向重复规则 | 同业务类型保存第二条启用规则 | 后端拦截"该业务类型已存在启用规则" |
| 13 | 负向重复模板 | 同场景同渠道保存第二条启用模板 | 后端拦截"该场景在该渠道类型下已有启用模板" |
| 14 | 负向微信未绑 openid | 微信 fixed 组含未绑定联系人 | 跳过并 warn，其余正常 |

接口级快速验证（登录 token 后）：
- `GET /alert/rule/business-types` 返回 7 个可配类型，每个含 `templates` 数组（含 channelType/channelName）。
- `GET /alert/rule/list` 列表行含 `channelType`、不再有 `receiverStrategyJson`。
- `GET /alert/template/list` 短信模板行含 `variablesJson`/`receiverStrategyJson`。
- 前端三页（规则/模板/事件）在浏览器实际操作一遍：规则三段式、模板变量表格与接收人分区、事件手动通知。

- [ ] **Step 8: 写 RELEASES.md 台账（强制留痕）**

在 `/opt/nams-server/RELEASES.md` 顶部追加（用 paramiko 或 SSH heredoc，字段齐全）：

```markdown
## v5 消息通知职责重划（2026-12-08）
- 部署时间：<实际时间>
- 分支/commit：feature/wechat-mp-full-support @ <short sha>
- 变更说明：渠道/模板/规则职责重划；模板内聚 variables_json 与 receiver_strategy_json；规则按 scene+channel_type 定位；删除 SmsTemplateRegistry 与规则旧列（v1.4.4）
- jar md5：<md5>；jar 大小：<bytes>
- 备份文件：/opt/nams-server/backups/netsight-server.jar.bak-v5-<stamp>；前端 /opt/nams-ui/backups/dist.bak-v5-<stamp>；DB 备份 /opt/nams-server/backups/v5-pre-<stamp>.sql
- 迁移结果：段1-7 通过（未回填规则 N 条/重复规则 0/重复模板 0）；段8 DROP 已执行/未执行（注明）
- 健康检查：backend 200 / ui 200 / 冒烟 14 项通过 N 项，失败项与处置
```

- [ ] **Step 9: git 提交并推送（默认，无需提醒）**

```powershell
cd D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support
git add -A
git commit -m "chore(notify): v5 部署留痕与迁移脚本"
git push origin feature/wechat-mp-full-support
```
若遇 TLS 吊销检查错误，复用 `http.sslBackend=openssl` 与 `C:\Users\Administrator\github-chain.pem`（勿再走 schannel 老路）。

---

# 计划自检（writing-plans Self-Review）

1. **Spec 覆盖**：D1 严格单渠道（Task 3 唯一校验 + Task 6 单模板派发 + Task 14 规则收口）；D2 `scene_code+channel_type` 定位（Task 1/3/6/8/14）；D3 模板绑 `channel_id`（Task 2 强制 + 既有）；D4 业务类型枚举+字典接口+前端三段式（Task 1/3/4/11）；D5 `variables_json` 短信权威（Task 1/2/7/12/14）；D6 接收人策略 + override/merge（Task 5/6/12/14）；D7 一次性 DROP + 物理删注册表（Task 7/14/17）。方案 §5 后端 5.1–5.9、§6 前端三页、§7 迁移、§8 测试/冒烟、§9 回滚、§10 P1–P5 均有对应 Task。
2. **占位符检查**：所有后端 Task 给出真实签名与关键实现代码；SQL 种子按方案 §12 写全 10 场景；前端给出完整新增函数与关键方法。仅 115 实际表结构/数据分布需 Task 15 只读核对（属方案 §7.1 强制前置，非占位）。
3. **类型/构造器一致性**：已逐行核对 `NotificationTemplateService`（5 参）、`NotificationRuleService`（5 参）、`NotificationContactService`（单参不变）、`MessageDispatchService`（8 参不变）、`MessageDictionaryService`（6 参不变）、`EventCenterService`（10 参不变，保留 contactService）、`WorkOrderService`（12 参）；测试构造点已在各 Task 标明。Jackson 为 3.x `tools.jackson`，消息 JSON 用 Hutool。**删除时序（编译单元）**：规则旧字段 `receiverStrategyJson` 与 `RuleService.parseContactIds` 不在 Task 1/3 删除，而在 Task 8 与 EventCenter/WorkOrder 引用点同一编译单元删除，保证每个 Task 结束 `mvn compile` 通过；Task 14 DROP 数据库列前由 Task 8 Step 5 与 Task 16 检查 Mapper XML 无规则表显式引用。
4. **已知方案漏项已补**：`MessageTemplateResolver.merge()` 透传两个新字段（Task 6）；`WorkOrderService.collectCandidateRepairers` 候选来源迁移（Task 8）；手动通知显式 override 不叠加静态组（Task 6/13）；迁移顺序中模板主行子查询避免并集写偏（Task 14）。

# Execution Handoff（请选择执行方式）

本计划共 17 个 Task（P1–P5），每个 Task 独立可测、独立提交。请选择：

- **方式 A（推荐）Subagent-Driven Development**：由主代理按 Task 逐个派发子代理实现，每个 Task 完成后做审查与测试把关，适合这种跨后端/前端/SQL/部署的大改。
- **方式 B Inline Execution**：在当前会话由我按计划顺序连续实现，每个 Task 跑测试、提交，遇到决策点再与你确认。

> 无论哪种方式，P5（Task 15/17）连接 115 与执行 DROP 前都会先把只读核对结果与 dry-run 清单给你确认；代码实现阶段不触碰 115、不执行迁移。

