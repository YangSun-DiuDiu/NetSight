# 消息通知模块极简改造 v6 实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 把 NetSight 消息通知模块收敛为「渠道 → 模板 → 规则」三骨架的 1:1:1 单渠道模型，只保留设备离线自动通知与人工派单通知，删除手动发送、渠道测试、scene 字典、其余事件通知与自动派单通知。

**Architecture:** 规则通过 `notification_rule.template_id` 绑定唯一模板行，模板行通过 `channel_id` 绑定唯一渠道实例；事件中心只做设备离线归一化、规则匹配、24h 去重与按模板单次派发；派单通知仅由人工派单 afterCommit 触发；`notification_log` 是唯一运行期验证手段。迁移脚本 `netsight-upgrade-v1.5.0-notify-simplify-v6.sql` 幂等执行，部署闸：迁移校验通过前不部署新 jar。

**Tech Stack:** 后端 Spring Boot 4.0.8 / Java 21 / MyBatis-Plus / MySQL 8 / Redis；JUnit5 + Mockito 纯单测（手动 new，构造参数顺序 = final 字段声明顺序；Jackson 3.x 包名 `tools.jackson.*`；消息 JSON 统一 Hutool `cn.hutool.json.*`）；前端 Vue2 + Element UI + Node16。

**Spec:** `docs/superpowers/specs/2026-12-09-notify-simplify-v6-design.md`（v6.1 定稿，commit `acc131e`）。执行者必须先读 spec 全文与本计划，再读每个任务标注的真实文件（行号基于 HEAD `acc131e`，漂移时以方法名/字段名为准）。

## Global Constraints

- 工作树：`D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support`，分支 `feature/wechat-mp-full-support`；**不动 main/master/branch1.0**。
- 后端构建：`cd "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support\netsight-server"; & "D:\DevTools\apache-maven-3.9.6\bin\mvn.cmd" -q test`（根目录无聚合 pom，必须先 cd 到 netsight-server）；打包用 `clean package -DskipTests`。
- 前端构建：`cd "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support\netsight-ui"; $env:Path = "D:\DevTools\node16;" + $env:Path; npm run build:prod`。
- Git：只精确 `git add <本次文件>`，**禁止 `git add -A`**（工作树有未跟踪并行项 `deploy/_wechat/inspect_*.py`、点检文档、`zlm-config-sample.ini` 等）；提交信息用 `feat(notify): ...` / `refactor(notify): ...` / `test(notify): ...` / `chore(notify): ...` 中文描述。**部署完成后才 push**（用户偏好：每次版本部署完成后默认 git 提交并推送 GitHub，无需提醒；未部署前本地 commit 不 push）。
- 115 测试环境：`115.159.194.149:22` root/Chinaunicom@1358；后端 `/opt/nams-server`（8080，profile=staging，jar `netsight-server.jar`，start.sh/stop.sh/app.pid/app.log/backups/RELEASES.md）；前端 `/opt/nams-ui/dist`（nginx 80，`/prod-api/` 反代 127.0.0.1:8080）；MySQL 8.0.46 `sadmin/Chinaunicom@1358` 库 `netsight`（mysqldump 用 `MYSQL_PWD`，导入 `--default-character-set=utf8mb4`）；Redis 7.0.15 无密码。旧机 192.168.1.55、生产 1.94.26.126 禁止触碰。
- 每次部署 115：旧 jar 备份到 `/opt/nams-server/backups/`（时间戳 + `v6-simplify` 标签），`/opt/nams-server/RELEASES.md` 追加台账（时间、分支、commit、变更说明、jar md5、备份文件名、迁移脚本与校验结果、健康检查）。
- 迁移脚本必须幂等（`information_schema` 守卫 + `PREPARE/EXECUTE`），先在本地开发库演练，再在 115 备份后执行；**迁移 8.5 校验查询未全部通过前禁止部署新 jar**。
- 后端所有异步线程无登录态：跨租户查询 Mapper 方法必须 `@InterceptorIgnore(tenantLine="true")` + 显式 `tenantId` 参数。
- 不保留兼容接口/死代码：删除的接口、字段、方法、前端 API 必须同步删除调用方与测试，grep 无残留。
- 渠道类型白名单仅 `aliyun_sms`（短信族 `sms`）、`wechat`（公众号模板消息，兼 OAuth）、`pushplus`；模板 `channel_type` 只允许族类型 `sms/wechat/pushplus`。
- 业务类型白名单仅 `device_offline`、`order_dispatch`、`login_code`；模板编码去 `tpl_` 前缀；`notification_log.scene_code` 改名 `biz_type`。
- 规则 1:1:1：一条规则绑定一个模板（`template_id` 必填），一个模板绑定一个渠道实例（`channel_id` 必填），事件只发送一次，不做 fan-out。
- D7：自动建单自动指派**不发**派单通知；仅人工派单 `WorkOrderService.dispatch` 发通知。
- 点检任务本体（#168/#169/#171-174）不动，仅删 `InspectionNotifier` 与两处调用（#170 取消）。

## File Structure（目标结构）

**新增**

- `netsight-server/src/main/java/com/netsight/modules/alert/message/BizTypeRegistry.java` — 业务类型白名单/事件归一化/渠道族/系统内置标记。
- `netsight-server/src/main/java/com/netsight/modules/alert/message/BizVariableRegistry.java` — 三业务变量元数据（替代 message_variable 表）。
- `netsight-server/src/test/java/com/netsight/modules/alert/message/BizTypeRegistryTest.java`
- `netsight-server/src/test/java/com/netsight/modules/alert/message/BizVariableRegistryTest.java`
- `netsight-server/sql/netsight-upgrade-v1.5.0-notify-simplify-v6.sql`

**修改（后端）**

- `alert/entity/NotificationRule.java`（+`templateId`，删 `conditionJson/sceneCode/channelType`）
- `alert/entity/NotificationLog.java`（`sceneCode`→`bizType`）
- `alert/entity/NotificationTemplate.java`（删 v5 未建列的 `variablesJson/receiverStrategyJson`）
- `alert/message/MessageContext.java`、`MessagePreviewRequest.java`、`MessageTemplateResolver.java`、`SmsTemplateRegistry.java`、`MessageDictionaryService.java`
- `alert/mapper/NotificationTemplateMapper.java`（`selectSceneTemplate`→`selectBoundTemplate`，新增 `selectByIdIgnoreTenant`，删 `countEnabledSameSceneType` 等无调用方法）
- `alert/service/NotificationRuleService.java`（模板绑定校验，删 scene/condition）
- `alert/service/NotificationTemplateService.java`（bizType/族校验、删除保护、内置模板保护）
- `alert/service/EventCenterService.java`（删手动发送与条件匹配，规则模板单次发送）
- `alert/message/MessageDispatchService.java`（`dispatchByBizType` + `dispatchWithTemplate` + `recordFailure`，删手动入口）
- `alert/controller/AlertEventController.java`、`NotifyChannelController.java`、`NotificationTemplateController.java`
- `alert/service/NotifyChannelService.java`（CHANNEL_META 三族，删 testChannel 系列）
- `alert/service/AlertPushService.java`、`spare/service/SparePartService.java`、`inspection/service/InspectionService.java`、`workorder/service/WorkOrderService.java`、`workorder/service/WorkOrderNotifier.java`、`system/service/RealSmsCodeSender.java`
- `config/MybatisPlusConfig.java`（删两字典表租户白名单）

**删除（后端）**

- `alert/entity/MessageScene.java`、`alert/entity/MessageVariable.java`、`alert/mapper/MessageSceneMapper.java`、`alert/mapper/MessageVariableMapper.java`
- 8 个 Sender：`channel/TencentSmsChannelSender.java`、`DingtalkChannelSender.java`、`WechatWorkChannelSender.java`、`WechatAppChannelSender.java`、`FeishuChannelSender.java`、`ServerChanChannelSender.java`、`EmailChannelSender.java`、`WebhookChannelSender.java`
- `inspection/service/InspectionNotifier.java`
- v5 遗留：`alert/message/NotificationBusinessType.java`、`alert/message/ReceiverStrategy.java`（grep 确认无主代码引用后删）
- 测试：`InspectionNotifierTest.java`、`MessageDictionaryServiceTest.java`、`NotificationBusinessTypeTest.java`（其余测试按任务改造）

**修改（前端）**

- `src/api/alert/event.js`、`channel.js`、`template.js`、`rule.js`（注释）
- `src/views/alert/rule/index.vue`（模板选择器）、`template/index.vue`（业务类型+变量面板）、`channel/index.vue`（删测试）、`event/index.vue`（删手动发送）、`log/index.vue`（筛选收敛）

---

## Task 1: 业务类型与变量注册表（TDD）

**Files:**

- Create: `netsight-server/src/main/java/com/netsight/modules/alert/message/BizTypeRegistry.java`
- Create: `netsight-server/src/main/java/com/netsight/modules/alert/message/BizVariableRegistry.java`
- Test: `netsight-server/src/test/java/com/netsight/modules/alert/message/BizTypeRegistryTest.java`
- Test: `netsight-server/src/test/java/com/netsight/modules/alert/message/BizVariableRegistryTest.java`

**Interfaces:**

- Produces: `BizTypeRegistry.DEVICE_OFFLINE/ORDER_DISPATCH/LOGIN_CODE` 常量；`static boolean isSupported(String)`；`static String bizTypeOf(String eventType)`（`gateway_offline→device_offline`，`device_offline→device_offline`，其余返回 `null`）；`static List<String> allowedFamilies(String bizType)`（device_offline/order_dispatch = `[sms,wechat,pushplus]`，login_code = `[sms]`，未知 = `List.of()`）；`static boolean isSystemBuiltin(String)`（仅 login_code）；`static List<String> all()`。
- Produces: `BizVariableRegistry.VariableDef(String key,String label,String type,String example,String description,boolean required)`；`static List<VariableDef> variables(String bizType)`；`static Set<String> keys(String bizType)`。

- [ ] **Step 1: 写失败测试 `BizTypeRegistryTest`**

```java
package com.netsight.modules.alert.message;

import org.junit.jupiter.api.Test;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class BizTypeRegistryTest {

    @Test
    void offlineEventsNormalizeToDeviceOffline() {
        assertEquals("device_offline", BizTypeRegistry.bizTypeOf("device_offline"));
        assertEquals("device_offline", BizTypeRegistry.bizTypeOf("gateway_offline"));
    }

    @Test
    void unsupportedEventsReturnNull() {
        assertNull(BizTypeRegistry.bizTypeOf("device_recovered"));
        assertNull(BizTypeRegistry.bizTypeOf("user_operation"));
        assertNull(BizTypeRegistry.bizTypeOf("stock_low"));
        assertNull(BizTypeRegistry.bizTypeOf("unknown_alert"));
        assertNull(BizTypeRegistry.bizTypeOf(null));
    }

    @Test
    void supportedWhitelistAndFamilies() {
        assertTrue(BizTypeRegistry.isSupported("device_offline"));
        assertTrue(BizTypeRegistry.isSupported("order_dispatch"));
        assertTrue(BizTypeRegistry.isSupported("login_code"));
        assertFalse(BizTypeRegistry.isSupported("tpl_manual"));
        assertEquals(List.of("sms", "wechat", "pushplus"),
                BizTypeRegistry.allowedFamilies("device_offline"));
        assertEquals(List.of("sms"), BizTypeRegistry.allowedFamilies("login_code"));
        assertTrue(BizTypeRegistry.allowedFamilies("not_exist").isEmpty());
    }

    @Test
    void loginCodeIsSystemBuiltinOnly() {
        assertTrue(BizTypeRegistry.isSystemBuiltin("login_code"));
        assertFalse(BizTypeRegistry.isSystemBuiltin("device_offline"));
        assertFalse(BizTypeRegistry.isSystemBuiltin("order_dispatch"));
    }
}
```

- [ ] **Step 2: 写失败测试 `BizVariableRegistryTest`**

```java
package com.netsight.modules.alert.message;

import org.junit.jupiter.api.Test;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;

class BizVariableRegistryTest {

    @Test
    void offlineVariablesContainRequiredKeys() {
        Set<String> keys = BizVariableRegistry.keys("device_offline");
        assertTrue(keys.containsAll(Set.of(
                "device_name", "device_ip", "device_type", "location",
                "time", "tenant_name", "severity_text")));
    }

    @Test
    void dispatchVariablesContainOrderKeys() {
        Set<String> keys = BizVariableRegistry.keys("order_dispatch");
        assertTrue(keys.containsAll(Set.of(
                "order_no", "repairer_name", "fault_desc", "device_name",
                "device_ip", "device_type", "location", "content",
                "tenant_name", "time")));
    }

    @Test
    void loginCodeVariablesContainCode() {
        Set<String> keys = BizVariableRegistry.keys("login_code");
        assertTrue(keys.containsAll(Set.of("code", "expire_minutes", "phone_masked")));
    }

    @Test
    void unknownBizTypeHasNoVariables() {
        assertTrue(BizVariableRegistry.variables("nope").isEmpty());
    }
}
```

- [ ] **Step 3: 运行测试确认失败**

Run: `cd "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support\netsight-server"; & "D:\DevTools\apache-maven-3.9.6\bin\mvn.cmd" -q test -Dtest=BizTypeRegistryTest,BizVariableRegistryTest`
Expected: 编译失败（类不存在）。

- [ ] **Step 4: 实现 `BizTypeRegistry`**

```java
package com.netsight.modules.alert.message;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 消息业务类型白名单（替代 message_scene 字典表）。
 * 仅三类：设备离线通知、工单派单通知、登录验证码；事件中心只处理设备离线。
 */
public final class BizTypeRegistry {

    public static final String DEVICE_OFFLINE = "device_offline";
    public static final String ORDER_DISPATCH = "order_dispatch";
    public static final String LOGIN_CODE = "login_code";

    private static final Set<String> ALL = Set.of(DEVICE_OFFLINE, ORDER_DISPATCH, LOGIN_CODE);

    /** 原始事件类型 → 业务类型归一化（网关离线并入设备离线）。 */
    private static final Map<String, String> EVENT_ALIAS = Map.of(
            "gateway_offline", DEVICE_OFFLINE);

    private static final Map<String, List<String>> FAMILIES = Map.of(
            DEVICE_OFFLINE, List.of("sms", "wechat", "pushplus"),
            ORDER_DISPATCH, List.of("sms", "wechat", "pushplus"),
            LOGIN_CODE, List.of("sms"));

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

    public static List<String> allowedFamilies(String bizType) {
        return FAMILIES.getOrDefault(bizType, List.of());
    }

    public static boolean isSystemBuiltin(String bizType) {
        return LOGIN_CODE.equals(bizType);
    }
}
```

- [ ] **Step 5: 实现 `BizVariableRegistry`**

```java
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
```

- [ ] **Step 6: 运行测试确认通过**

Run: `cd "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support\netsight-server"; & "D:\DevTools\apache-maven-3.9.6\bin\mvn.cmd" -q test -Dtest=BizTypeRegistryTest,BizVariableRegistryTest`
Expected: Tests run: 8, Failures: 0, Errors: 0（BizTypeRegistryTest 4 + BizVariableRegistryTest 4；2026-12-09 SDD 执行时由 7 更正为 8）。

- [ ] **Step 7: 提交**

```bash
git -C "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support" add netsight-server/src/main/java/com/netsight/modules/alert/message/BizTypeRegistry.java netsight-server/src/main/java/com/netsight/modules/alert/message/BizVariableRegistry.java netsight-server/src/test/java/com/netsight/modules/alert/message/BizTypeRegistryTest.java netsight-server/src/test/java/com/netsight/modules/alert/message/BizVariableRegistryTest.java
git -C "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support" commit -m "feat(notify): 新增业务类型与变量注册表替代 scene 字典"
```

---

## Task 2: 实体与 Mapper 裁剪（规则 templateId / 日志 bizType / 模板瘦身）

**Files:**

- Modify: `netsight-server/src/main/java/com/netsight/modules/alert/entity/NotificationRule.java`
- Modify: `netsight-server/src/main/java/com/netsight/modules/alert/entity/NotificationLog.java`
- Modify: `netsight-server/src/main/java/com/netsight/modules/alert/entity/NotificationTemplate.java`
- Modify: `netsight-server/src/main/java/com/netsight/modules/alert/mapper/NotificationTemplateMapper.java`
- Test: `netsight-server/src/test/java/com/netsight/modules/alert/mapper/NotificationTemplateMapperTest.java`（若已存在则改；不存在则新建，仅验证 SQL 注解可加载，不连库）

**Interfaces:**

- Produces: `NotificationRule.getTemplateId()/setTemplateId(Long)`；`NotificationLog.getBizType()/setBizType(String)`；`NotificationTemplate` 不再有 `variablesJson/receiverStrategyJson`。
- Produces: `NotificationTemplateMapper.selectBoundTemplate(Long tenantId, String bizType)`（原 `selectSceneTemplate` 改名，SQL 不变）；`selectByIdIgnoreTenant(Long id)`（`@InterceptorIgnore`，按主键查未删除模板）；`selectOverrideByChannelId/selectOverrideDefault/selectBaseline` 参数名 `sceneCode→bizType`（SQL 不变）。
- Consumes: Task 1 的 `BizTypeRegistry`（本任务暂不引用，Task 6 起使用）。

- [ ] **Step 1: 改 `NotificationRule` 实体**

整体替换为：

```java
package com.netsight.modules.alert.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.netsight.common.core.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 通知路由规则（自动发送策略）
 * 管理员配置：事件类型（仅 device_offline）→ 接收人策略 → 绑定一个消息模板（1:1）。
 * 渠道由模板行 channel_id 决定，规则不直接选渠道。
 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("notification_rule")
public class NotificationRule extends BaseEntity {

    /** 所属租户ID */
    private Long tenantId;

    /** 规则名称 */
    private String ruleName;

    /** 关联事件类型（v6 仅允许 device_offline） */
    private String eventType;

    /** 绑定的消息模板ID（notification_template.id，1:1，必填） */
    private Long templateId;

    /** 接收人策略 JSON（如 {"type":"fixed","contactIds":[1,2]}） */
    private String receiverStrategyJson;

    /** 是否启用：1启用/0停用 */
    private Integer enabled;
}
```

- [ ] **Step 2: 改 `NotificationLog` 实体**

把字段 `private String sceneCode;`（含注释「场景编码（统一模型 tpl_xxx）」）替换为：

```java
    /** 业务类型编码（device_offline/order_dispatch/login_code） */
    private String bizType;
```

注意：同实体的 `private String templateId;`（注释「实际使用的模板 ID（微信公众号模板 ID）」）**保留不动**——它是第三方模板 ID 字符串，映射 `notification_log.template_id` 列；与规则表的 `template_id BIGINT` 是不同表的不同含义，勿混淆。

- [ ] **Step 3: 改 `NotificationTemplate` 实体**

删除以下两个字段（v5 Task1 引入但 DDL 从未执行，库中无此二列）：

```java
    /** 模板变量定义 JSON（短信权威）：[{source,provider,varType,required,example,description,sort}] */
    private String variablesJson;

    /** 接收人策略 JSON：fixed 联系人组 / tenant_broadcast 租户群发 / dynamic 调用方传入 */
    private String receiverStrategyJson;
```

其余字段（`tenantId/templateCode/templateName/channelType/channelId/content/titleTemplate/renderSpecJson/specVersion/needsConfig/enabled`）保留；把 `templateCode` 注释改为「业务类型编码：device_offline/order_dispatch/login_code（租户内唯一）」。

- [ ] **Step 4: 改 `NotificationTemplateMapper`**

1. `selectSceneTemplate` 改名为 `selectBoundTemplate`，参数 `sceneCode` 改 `bizType`，`@Select` 中 `template_code = #{sceneCode}` 改 `#{bizType}`，注释更新为「按业务类型取该租户绑定通道实例的唯一启用模板行（1:1:1）」。
2. 新增（放在 `selectBoundTemplate` 之后）：

```java
    /**
     * 按主键查模板（异步线程/跨租户校验用）：绕过多租户拦截器，调用方必须自行校验 tenant_id。
     */
    @InterceptorIgnore(tenantLine = "true")
    @Select("SELECT * FROM notification_template WHERE id = #{id} AND del_flag = 0 LIMIT 1")
    NotificationTemplate selectByIdIgnoreTenant(@Param("id") Long id);
```

3. `selectOverrideByChannelId`、`selectOverrideDefault`、`selectBaseline` 三个方法的参数名 `sceneCode` 全部改 `bizType`（`@Param("sceneCode")` 同步改 `@Param("bizType")`，SQL 中 `#{sceneCode}` 改 `#{bizType}`），方法名不变。
4. 删除 `selectEnabledByScene` 与 `countEnabledSameSceneType`。**已全仓 grep 核实（含 test）**：两者除 Mapper 接口声明与 javadoc 外**零调用方**（`countEnabledSameSceneType` 也无调用，唯一性实际由 Service 层 `selectCount` 包装器保证），直接删除。
5. 删除 `selectBySceneAndChannel`。**已全仓 grep 核实（含 test）**：仅 Mapper 接口 85 行声明，零调用方，直接删除（无需改名保留）。

- [ ] **Step 5: 编译验证（此时预期有调用方编译错误，属正常，Task 4-11 修复）**

Run: `cd "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support\netsight-server"; & "D:\DevTools\apache-maven-3.9.6\bin\mvn.cmd" -q compile`
Expected: 编译失败，错误集中在 `getSceneCode/setSceneCode/getConditionJson/getChannelType(规则实体)/selectSceneTemplate` 的调用点（Task 4-11 逐个消除）。若错误数为 0 说明有遗漏调用点，必须 grep 确认。

- [ ] **Step 6: 提交（本任务允许在编译未全绿时提交，提交信息注明 WIP；Task 12 全量绿后再 push）**

```bash
git -C "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support" add netsight-server/src/main/java/com/netsight/modules/alert/entity/NotificationRule.java netsight-server/src/main/java/com/netsight/modules/alert/entity/NotificationLog.java netsight-server/src/main/java/com/netsight/modules/alert/entity/NotificationTemplate.java netsight-server/src/main/java/com/netsight/modules/alert/mapper/NotificationTemplateMapper.java
git -C "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support" commit -m "refactor(notify): 规则加 templateId、日志改 bizType、模板实体瘦身"
```

---

## Task 3: v1.5.0 幂等迁移脚本（加列/回填/删列/清表/种子/校验）

**Files:**

- Create: `netsight-server/sql/netsight-upgrade-v1.5.0-notify-simplify-v6.sql`

**Interfaces:**

- Produces: 115 与本地库可重复执行的迁移脚本；执行后 `notification_rule.template_id` 存在且存量规则回填、`scene_code/condition_json` 已删、`notification_log.biz_type` 存在且历史值已归一、`message_scene/message_variable` 已删、渠道仅 3 类、模板仅 3 业务。

- [ ] **Step 1: 先在本地开发库演练（只读核对现状）**

```powershell
# 用 MySQL 客户端（或 Navicat）连本地开发库，先确认列现状：
# SHOW COLUMNS FROM notification_rule LIKE 'template_id';
# SHOW COLUMNS FROM notification_rule LIKE 'scene_code';
# SHOW COLUMNS FROM notification_log LIKE 'biz_type';
# SELECT channel_type, COUNT(*) FROM notify_channel GROUP BY channel_type;
# SELECT template_code, channel_type, tenant_id, COUNT(*) FROM notification_template WHERE del_flag=0 GROUP BY 1,2,3;
# -- 租户行多族重复（v6 要求同租户同业务至多 1 行，迁移 3.3.1/3.7 会收敛，先留痕）：
# SELECT tenant_id, template_code, COUNT(*) AS cnt, GROUP_CONCAT(id) AS ids
#   FROM notification_template WHERE del_flag=0 AND tenant_id<>0
#  GROUP BY tenant_id, template_code HAVING cnt>1;
# -- 权限 id 核对（本项目无 sys_menu/sys_role_menu，权限表为 sys_permission + sys_role_permission；
# -- 66=手动发送 alert:event:manual、145=渠道测试 alert:channel:test；若不符以实际 perm_key 为准调整第 1 节）：
# SELECT id, perm_name, perm_key FROM sys_permission WHERE id IN (66,145);
```

记录输出，确认 v1.4.3 已执行（`template_id` 列不存在）或未执行（列仍在）两种状态下脚本都幂等。

- [ ] **Step 2: 编写迁移脚本（完整内容如下，逐段执行）**

```sql
-- ============================================================================
-- NetSight v1.5.0 消息通知极简改造（v6.1：1:1:1 单渠道 + 两类通知）
-- 幂等：可重复执行；MySQL 8.0。执行前必须完成全库 mysqldump 备份。
-- 部署闸：本脚本末尾第 9 节校验查询全部符合预期后，才允许部署新 jar。
-- ============================================================================

-- 0. 执行前人工留痕（结果贴入 RELEASES.md）
-- SELECT id, tenant_id, channel_type, channel_name, enabled FROM notify_channel ORDER BY tenant_id, id;
-- SELECT id, tenant_id, template_code, template_name, channel_type, channel_id, enabled FROM notification_template WHERE del_flag=0 ORDER BY tenant_id, template_code;
-- SELECT id, tenant_id, rule_name, event_type, scene_code, enabled FROM notification_rule WHERE del_flag=0;

-- 1. 权限清理：手动发送(id=66, alert:event:manual)、渠道测试(id=145, alert:channel:test)
--    本项目权限体系为 sys_permission + sys_role_permission（无 sys_menu/sys_role_menu）；
--    先删角色-权限关联，再删权限主表；id 与 perm_key 双保险，幂等。
DELETE rp FROM sys_role_permission rp
  JOIN sys_permission p ON p.id = rp.permission_id
 WHERE p.perm_key IN ('alert:event:manual', 'alert:channel:test');
DELETE FROM sys_permission
 WHERE id IN (66, 145)
    OR perm_key IN ('alert:event:manual', 'alert:channel:test');

-- 2. 渠道实例收敛为三族（先执行第 0 节 SELECT 留痕，确认无腾讯云等在用实例）
-- 2.1 历史别名归一：wechat_mp 是 wechat 族旧实例类型（notify_channel 无唯一键，直接更新不撞键）
UPDATE notify_channel SET channel_type = 'wechat' WHERE channel_type = 'wechat_mp';
-- 2.2 删除三族之外的渠道实例（腾讯云短信/钉钉/企微/飞书/Server酱/邮件/Webhook）
DELETE FROM notify_channel WHERE channel_type NOT IN ('aliyun_sms', 'wechat', 'pushplus');

-- 3. 模板数据收敛
-- 3.1 删除非保留业务模板（兼容 tpl_ 前缀与已去前缀两种状态，保证重跑幂等）
DELETE FROM notification_template
WHERE template_code IN (
  'tpl_device_line','tpl_device_recovered','tpl_device_cpu_high','tpl_device_mem_high',
  'tpl_stock_low','tpl_manual','tpl_inspection_dispatch',
  'device_line','device_recovered','device_cpu_high','device_mem_high',
  'stock_low','manual','inspection_dispatch');

-- 3.2 保留业务编码去 tpl_ 前缀（仅三业务）
UPDATE notification_template
SET template_code = SUBSTRING(template_code, 5)
WHERE template_code IN ('tpl_device_offline','tpl_order_dispatch','tpl_login_code');

-- 3.3 归一前先去重（关键：115 模板表唯一键状态未知——v1.1.3 旧键 uk_template_code_channel(tenant_id,template_code,channel_type)
--     与 v1.4.0 新键 uk_template_scene_channel(tenant_id,template_code,channel_id) 可能并存其一；
--     必须先把同 (租户,业务) 的多行收敛为 1 行，再做 channel_type 归一，否则旧键下 UPDATE 归一必撞唯一键）
-- 3.3.1 租户行（tenant_id<>0）：每个 (tenant_id, template_code) 保留最优 1 行——
--       已绑实例且启用优先，其次族优先级 sms>wechat>pushplus，最后 id 升序；其余硬删（部署前已全库备份）
DELETE t FROM notification_template t
JOIN (
  SELECT id,
         ROW_NUMBER() OVER (
           PARTITION BY tenant_id, template_code
           ORDER BY CASE WHEN channel_id IS NOT NULL AND enabled = 1 THEN 0 ELSE 1 END,
                    CASE WHEN channel_type IN ('sms','aliyun_sms','tencent_sms') THEN 0
                         WHEN channel_type IN ('wechat','wechat_mp') THEN 1
                         WHEN channel_type = 'pushplus' THEN 2 ELSE 3 END,
                    id ASC
         ) AS rn
  FROM notification_template
  WHERE tenant_id <> 0 AND del_flag = 0
    AND template_code IN ('device_offline','order_dispatch','login_code')
) k ON k.id = t.id
WHERE k.rn > 1;

-- 3.3.2 基线行（tenant_id=0）：每个 (template_code, 归一族) 保留最优 1 行，
--       保证归一后同业务同族只剩 1 行（基线保留三族 7 行，login_code 多余族在 3.9 清理）
DELETE t FROM notification_template t
JOIN (
  SELECT id,
         ROW_NUMBER() OVER (
           PARTITION BY template_code,
             CASE WHEN channel_type IN ('sms','aliyun_sms','tencent_sms') THEN 'sms'
                  WHEN channel_type IN ('wechat','wechat_mp') THEN 'wechat'
                  WHEN channel_type = 'pushplus' THEN 'pushplus' END
           ORDER BY CASE WHEN channel_id IS NOT NULL AND enabled = 1 THEN 0 ELSE 1 END, id ASC
         ) AS rn
  FROM notification_template
  WHERE tenant_id = 0 AND del_flag = 0
    AND template_code IN ('device_offline','order_dispatch','login_code')
) k ON k.id = t.id
WHERE k.rn > 1;

-- 3.4 模板渠道族归一（spec：模板 channel_type 只存族类型 sms/wechat/pushplus；实例类型经 familyOf 归一）
UPDATE notification_template SET channel_type = 'sms'
WHERE channel_type IN ('aliyun_sms','tencent_sms');
UPDATE notification_template SET channel_type = 'wechat'
WHERE channel_type = 'wechat_mp';

-- 3.5 删除其余已下线渠道族模板（dingtalk/wechat_work/wechat_app/feishu/serverchan/email/webhook）
DELETE FROM notification_template
WHERE channel_type NOT IN ('sms','wechat','pushplus');

-- 3.6 删除绑定了已不存在渠道实例的模板（第 2 节已删除腾讯云等实例；LEFT JOIN 悬空即删，
--     避免模板行 channel_id 指向已删实例导致运行期 assertChannelUsable 失败；部署前已全库备份）
DELETE t FROM notification_template t
LEFT JOIN notify_channel c ON c.id = t.channel_id
WHERE t.channel_id IS NOT NULL AND c.id IS NULL;

-- 3.7 租户行收敛安全网（D1：同租户同业务至多 1 行；3.3.1 已收敛，此处保留为幂等重跑兜底）
--     每个 (tenant_id, template_code) 保留最优一行：已绑实例且启用优先，其次 id 最小；其余硬删
DELETE t FROM notification_template t
JOIN (
  SELECT id,
         ROW_NUMBER() OVER (
           PARTITION BY tenant_id, template_code
           ORDER BY CASE WHEN channel_id IS NOT NULL AND enabled = 1 THEN 0 ELSE 1 END,
                    id ASC
         ) AS rn
  FROM notification_template
  WHERE tenant_id <> 0 AND del_flag = 0
    AND template_code IN ('device_offline','order_dispatch','login_code')
) k ON k.id = t.id
WHERE k.rn > 1;

-- 3.8 幂等补齐 tenant_id=0 基线行：缺失的 (业务,族) 从任意同业务同族存量行复制文案
--     仅复制最小列集（与 copyTemplatesFromDefault 口径一致），不新造文案；
--     ROW_NUMBER 取每组 id 最小行，规避 MySQL 8 ONLY_FULL_GROUP_BY 下非聚合列报错
INSERT INTO notification_template
  (tenant_id, template_code, template_name, channel_type, content,
   spec_version, needs_config, enabled, del_flag, create_time, update_time)
SELECT 0, x.template_code, x.template_name, x.channel_type, x.content,
       2, 0, 1, 0, NOW(), NOW()
FROM (
  SELECT t.template_code, t.channel_type, t.template_name, t.content,
         ROW_NUMBER() OVER (PARTITION BY t.template_code, t.channel_type ORDER BY t.id ASC) AS rn
  FROM notification_template t
  WHERE t.del_flag = 0
    AND t.template_code IN ('device_offline','order_dispatch','login_code')
    AND t.channel_type IN ('sms','wechat','pushplus')
) x
WHERE x.rn = 1
  AND NOT EXISTS (
      SELECT 1 FROM notification_template b
      WHERE b.tenant_id = 0 AND b.del_flag = 0
        AND b.template_code = x.template_code AND b.channel_type = x.channel_type);

-- 3.9 基线 login_code 仅保留 sms 族（spec：登录验证码仅短信）；device_offline/order_dispatch 保留三族
DELETE FROM notification_template
WHERE tenant_id = 0 AND template_code = 'login_code' AND channel_type <> 'sms';

-- 4. 规则收敛与模板绑定（D1：规则 1:1 绑定模板）
-- 4.1 规则收敛（D2：gateway_offline 归一为 device_offline，不删规则；同租户同业务启用规则去重；其余事件类型删除）
-- 4.1.1 网关离线规则归一到设备离线（EventCenter 运行期也会做 bizTypeOf 归一，迁移先把存量规则对齐）
UPDATE notification_rule
SET event_type = 'device_offline', update_time = NOW()
WHERE del_flag = 0 AND event_type = 'gateway_offline';

-- 4.1.2 同租户 device_offline 规则去重：保留最优一条（启用优先、id 最小），其余停用而非硬删，
--       避免同租户多条启用规则导致一次事件重复派发（v1.4.3 曾在应用层停用重复规则，115 执行情况未知，迁移兜底）
UPDATE notification_rule r
JOIN (
  SELECT id,
         ROW_NUMBER() OVER (
           PARTITION BY tenant_id, event_type
           ORDER BY enabled DESC, id ASC
         ) AS rn
  FROM notification_rule
  WHERE del_flag = 0 AND event_type = 'device_offline'
) k ON k.id = r.id
SET r.enabled = 0, r.update_time = NOW()
WHERE k.rn > 1 AND r.enabled = 1;

-- 4.1.3 删除其余事件类型规则（外线异常/CPU/内存/库存/手动等；gateway_offline 已在 4.1.1 归一）
DELETE FROM notification_rule
WHERE del_flag = 0 AND (event_type <> 'device_offline' OR event_type IS NULL);

-- 4.2 幂等加回 template_id 列（v1.4.3 曾物理 DROP）
SET @ddl := (SELECT IF(COUNT(*) = 0,
  'ALTER TABLE notification_rule ADD COLUMN template_id BIGINT DEFAULT NULL COMMENT ''绑定的消息模板ID（notification_template.id，1:1）'' AFTER event_type',
  'SELECT 1')
  FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'notification_rule' AND column_name = 'template_id');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 4.3 存量规则回填 template_id：同租户 device_offline 唯一已绑实例启用模板（ORDER BY id 兜底）
UPDATE notification_rule r
JOIN (
  SELECT tenant_id, MIN(id) AS tid
  FROM notification_template
  WHERE del_flag = 0 AND enabled = 1 AND channel_id IS NOT NULL
    AND template_code = 'device_offline'
  GROUP BY tenant_id
) t ON t.tenant_id = r.tenant_id
SET r.template_id = t.tid
WHERE r.del_flag = 0 AND r.event_type = 'device_offline' AND r.template_id IS NULL;

-- 4.4 幂等删除旧列 scene_code / condition_json（channels_json 已在 v1.4.3 删除，不处理）
SET @ddl := (SELECT IF(COUNT(*) > 0,
  'ALTER TABLE notification_rule DROP COLUMN scene_code', 'SELECT 1')
  FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'notification_rule' AND column_name = 'scene_code');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

SET @ddl := (SELECT IF(COUNT(*) > 0,
  'ALTER TABLE notification_rule DROP COLUMN condition_json', 'SELECT 1')
  FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'notification_rule' AND column_name = 'condition_json');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 5. 发送日志列改名 scene_code → biz_type（D5）
-- 5.1 幂等新增 biz_type
SET @ddl := (SELECT IF(COUNT(*) = 0,
  'ALTER TABLE notification_log ADD COLUMN biz_type VARCHAR(64) DEFAULT NULL COMMENT ''业务类型编码（device_offline/order_dispatch/login_code 等）'' AFTER event_type',
  'SELECT 1')
  FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'notification_log' AND column_name = 'biz_type');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 5.2 历史值归一：去 tpl_ 前缀（保留历史业务值如 stock_low，不删行）
--     幂等守卫：第二遍重跑时 5.3 已 DROP scene_code，直接 UPDATE 会报 Unknown column(1054)，
--     故仅当 scene_code 列仍存在时才 PREPARE 执行
SET @col_exists := (SELECT COUNT(*) FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'notification_log' AND column_name = 'scene_code');
SET @ddl := IF(@col_exists > 0,
  'UPDATE notification_log SET biz_type = CASE WHEN scene_code LIKE ''tpl\_%'' THEN SUBSTRING(scene_code, 5) ELSE scene_code END WHERE biz_type IS NULL AND scene_code IS NOT NULL',
  'SELECT 1');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 5.3 幂等删除旧列
SET @ddl := (SELECT IF(COUNT(*) > 0,
  'ALTER TABLE notification_log DROP COLUMN scene_code', 'SELECT 1')
  FROM information_schema.columns
  WHERE table_schema = DATABASE() AND table_name = 'notification_log' AND column_name = 'scene_code');
PREPARE stmt FROM @ddl; EXECUTE stmt; DEALLOCATE PREPARE stmt;

-- 6. 下线 scene 字典表（备份已在部署前完成）
DROP TABLE IF EXISTS message_scene;
DROP TABLE IF EXISTS message_variable;

-- 7. 租户白名单由代码侧 MybatisPlusConfig 同步删除（无 SQL）

-- 8. 租户 1 补齐：租户 1 缺业务模板时按基线复制（D1：每业务仅 1 行，优先 sms 族；
--    复制行 channel_id 为 NULL，属待绑定草稿，由管理员在模板页绑定实例后才能被规则选用）
INSERT INTO notification_template
  (tenant_id, template_code, template_name, channel_type, content,
   spec_version, needs_config, enabled, del_flag, create_time, update_time)
SELECT 1, x.template_code, x.template_name, x.channel_type, x.content,
       2, 0, 1, 0, NOW(), NOW()
FROM (
  SELECT b.template_code, b.channel_type, b.template_name, b.content,
         ROW_NUMBER() OVER (
           PARTITION BY b.template_code
           ORDER BY CASE b.channel_type WHEN 'sms' THEN 0 WHEN 'wechat' THEN 1 ELSE 2 END, b.id ASC
         ) AS rn
  FROM notification_template b
  WHERE b.tenant_id = 0 AND b.del_flag = 0
    AND b.template_code IN ('device_offline','order_dispatch','login_code')
) x
WHERE x.rn = 1
  AND NOT EXISTS (
      SELECT 1 FROM notification_template t
      WHERE t.tenant_id = 1 AND t.del_flag = 0 AND t.template_code = x.template_code);

-- 9. 迁移后校验（人工执行并留存输出；第 3/6/7 项必须为 0/空）
-- 9.1 渠道仅 3 类
SELECT channel_type, COUNT(*) AS cnt FROM notify_channel GROUP BY channel_type;
-- 9.2 模板：每租户每业务至多 1 行（tenant_id=0 基线除外）
SELECT tenant_id, template_code, COUNT(*) AS cnt
FROM notification_template WHERE del_flag = 0 AND tenant_id <> 0
GROUP BY tenant_id, template_code HAVING cnt > 1;
-- 9.3 规则绑定率（unbound 必须为 0；非 0 时在规则页补绑后再部署）
SELECT event_type, COUNT(*) AS total,
       SUM(template_id IS NOT NULL) AS bound,
       SUM(template_id IS NULL) AS unbound
FROM notification_rule WHERE del_flag = 0 GROUP BY event_type;
-- 9.4 字典表已删（期望 0）
SELECT COUNT(*) AS dict_tables_left FROM information_schema.tables
WHERE table_schema = DATABASE() AND table_name IN ('message_scene','message_variable');
-- 9.5 列状态（old_scene_col=0、rule_template_col=1、log_biz_col=1）
SELECT
 (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='notification_rule' AND column_name='scene_code') AS old_scene_col,
 (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='notification_rule' AND column_name='template_id') AS rule_template_col,
 (SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='notification_log' AND column_name='biz_type') AS log_biz_col;
-- 9.6 启用规则绑定模板有效性（期望 0 行：模板不存在/跨租户/未绑实例/停用/非离线业务）
SELECT r.id, r.tenant_id, r.template_id
FROM notification_rule r
LEFT JOIN notification_template t ON t.id = r.template_id
WHERE r.del_flag = 0 AND r.enabled = 1 AND r.template_id IS NOT NULL
  AND (t.id IS NULL OR t.tenant_id <> r.tenant_id OR t.channel_id IS NULL
       OR t.enabled <> 1 OR t.del_flag <> 0 OR t.template_code <> 'device_offline');
-- 9.7 模板渠道族仅三族（期望 0 行：残留 aliyun_sms/tencent_sms/dingtalk 等实例类型或已删族）
SELECT id, tenant_id, template_code, channel_type
FROM notification_template
WHERE del_flag = 0 AND channel_type NOT IN ('sms','wechat','pushplus');
-- 9.8 基线行数（期望 7：device_offline/order_dispatch 各 sms/wechat/pushplus 3 行 + login_code sms 1 行）
SELECT template_code, channel_type, COUNT(*) AS cnt
FROM notification_template
WHERE tenant_id = 0 AND del_flag = 0
GROUP BY template_code, channel_type ORDER BY template_code, channel_type;
```

- [ ] **Step 3: 本地库执行两遍验证幂等**

第一遍执行后跑第 9 节校验并记录；第二遍直接重跑整个脚本，期望无报错、校验结果不变（`INSERT ... WHERE NOT EXISTS` 与列守卫保证不重复）。

- [ ] **Step 4: 提交脚本**

```bash
git -C "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support" add netsight-server/sql/netsight-upgrade-v1.5.0-notify-simplify-v6.sql
git -C "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support" commit -m "feat(notify): v1.5.0 极简改造幂等迁移脚本"
```

---

## Task 4: 消息上下文/预览请求/解析器/短信契约数据化与字典瘦身（R15/R16）

> **R15 修订（2026-12-09 用户「按推荐执行」拍板，D9）**：本任务原「裁剪 `SmsTemplateRegistry` 为三 Entry」方案**作废**。短信物理模板契约（模板号/供应商变量名/顺序/必填）改为数据化到模板行 `render_spec_json`，**整类删除 `SmsTemplateRegistry`**，新增无状态解析类 `SmsTemplateSpec`，`SmsMessageRenderer` 改为 spec 驱动；同时移除 T1 已提交的 `BizVariableRegistry.VariableDef.required` 字段（必填唯一权威是 spec `vars[].required`）。详见 spec v6.2 第 3.2 节与 D9。

**Files（R15+R16 修订后，共 15 个路径）:**

- Modify: `alert/message/MessageContext.java`
- Modify: `alert/message/MessagePreviewRequest.java`
- Modify: `alert/message/MessageTemplateResolver.java`（形参改名 + `mergeSpec` 对 `vars` 数组的空集合不覆盖）
- Modify: `alert/message/render/SmsMessageRenderer.java`（**重写为读 `template.getRenderSpecJson()`**，`getScene()` 改名连带，否则编译断裂）
- Modify: `alert/message/MessageDictionaryService.java`（仅保留 preview，删字典查询与 `SmsTemplateRegistry` 引用）
- Modify: `alert/message/BizVariableRegistry.java`（**R15 跨 T1 改动**：删 `VariableDef.required` 组件与全部实参）
- Add: `alert/message/render/SmsTemplateSpec.java`（无状态契约模型 + `from(renderSpecJson)` 解析，不含任何模板号常量）
- Delete: `alert/message/SmsTemplateRegistry.java`（整文件删除，`git add` 该路径以暂存删除；R16 时控制器已从磁盘删除该文件，实现者只需 `git add` 暂存删除）
- Modify: `alert/controller/NotificationTemplateController.java`（**R16 从 T8 Step3 前移的最小编译修复**：仅删 `scenes()`/`variables()` 两个字典端点及 `MessageScene`/`MessageVariable` import；保留 `dictionaryService` 字段与 `/preview`；**不**在本任务加 `/biz-variables`，该新端点仍归 T8）
- Test Modify: `alert/message/MessageContextTest.java`、`MessageTemplateResolverTest.java`、`MessageDictionaryServiceTest.java`、`alert/message/render/RendererTest.java`、`alert/message/BizVariableRegistryTest.java`（删 required 断言）
- Test Add: `alert/message/render/SmsTemplateSpecTest.java`
- 不动：`MessageContextFactoryTest`（归 Task 11 随类删除）；`SmsTemplateRegistryTest` 经 Glob 确认不存在，无需处理。

**Interfaces:**

- Produces: `MessageContext.builder(String bizType, Long tenantId, String bizId)`、`MessageContext.getBizType()`；`MessagePreviewRequest.bizType`；`MessageTemplateResolver.resolve(Long tenantId, String bizType, String channelType, Long channelId)` 与 `mergeWithBaseline(NotificationTemplate)`（签名不变仅参数名）；`SmsTemplateSpec.from(String renderSpecJson)` → `SmsTemplateSpec(providerTemplateCode, List<Var>)`，`Var(provider,source,required)`。
- Consumes: Task 1 `BizTypeRegistry`、`BizVariableRegistry.keys(bizType)`（白名单，无 required）；模板实体 `NotificationTemplate.getRenderSpecJson()`（v1.4.0 已建列）。
- **禁止**：任何 Java 常量中出现 `SMS_xxx` 模板号或供应商变量映射；`notify_channel.config_json` 不新增模板号字段。

- [ ] **Step 1: `MessageContext` 改名**

字段 `private final String scene;` → `private final String bizType;`；构造器赋值 `this.scene = b.scene;` → `this.bizType = b.bizType;`；`Builder` 字段与构造参数同步改名；`public static Builder builder(String scene, ...)` → `builder(String bizType, Long tenantId, String bizId)`；类注释「场景编码（tpl_xxx）」改「业务类型编码」。`getVar/vars/Builder.put` 等不变。

- [ ] **Step 2: `MessagePreviewRequest` 改名**

`private String sceneCode;` → `private String bizType;`（Lombok `@Data` 自动生成 `getBizType/setBizType`），注释改「业务类型编码（device_offline/order_dispatch/login_code）」。

- [ ] **Step 3: `MessageTemplateResolver` 参数改名 + `mergeSpec` 支持 `vars` 数组（R15）**

把 `resolve`、`merge` 方法中所有 `sceneCode` 形参改 `bizType`，方法体内 `template_code = #{...}` 对应的 Java 字符串常量与 `selectBaseline/selectOverride*` 调用实参同步改名；SQL 与「租户覆盖优先、tenant_id=0 基线兜底」主逻辑不动。

**R15 唯一合并逻辑改动**：`mergeSpec(base, override)`（约 94-108 行）现有对 `paramMap`/`fields` 的「非空集合整体替换、空集合不覆盖基线」特判，把 `"vars"` 加入同一特判集合——即 override 的 `vars` 为**非空 JSONArray 时整体替换基线 vars；为空数组/缺失时保留基线 vars**（与 `paramMap/fields` 同策略）。标量 `providerTemplateCode` 维持现有通用分支（override 非空白字符串优先，否则基线）。同步更新该方法 javadoc 中「paramMap/fields 整体替换」措辞为「paramMap/fields/vars 整体替换」。**不得**改动 `selectBaseline`、`mergeWithBaseline`、租户过滤与 SQL。

- [ ] **Step 4: 删除 `SmsTemplateRegistry` + 新增 `SmsTemplateSpec` + `BizVariableRegistry` 去 required（R15 核心）**

4.1 **整文件删除** `alert/message/SmsTemplateRegistry.java`（109 行，含 `SmsVar/Entry` record、6 个 Entry 常量、`SCENE_MAP`、`resolve/varsOf`）。删除前全仓 grep `SmsTemplateRegistry` 确认引用仅 `SmsMessageRenderer`（Step 5 重写）与 `MessageDictionaryService`（Step 6 瘦身）两处 main 代码，测试源码零引用（已核：`SmsTemplateRegistryTest` 不存在）；删除后这两处引用必须在本任务内全部消除，不得留下编译断裂。

4.2 **新增** `alert/message/render/SmsTemplateSpec.java`（包 `com.netsight.modules.alert.message.render`，与 `SmsMessageRenderer` 同包；**无 Spring 注解、无任何 `SMS_xxx` 常量**）。逐字结构：

```java
package com.netsight.modules.alert.message.render;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 短信物理模板契约（数据驱动，来源 notification_template.render_spec_json，非代码常量，R15/D9）。
 * 结构：{"providerTemplateCode":"SMS_xxx","vars":[{"provider":"deviceName","source":"device_name","required":true}]}
 * vars 为有序数组，顺序即供应商模板变量顺序；required 是发送时必填唯一权威。
 */
public record SmsTemplateSpec(String providerTemplateCode, List<Var> vars) {

    /** 单个供应商变量映射：provider=供应商变量名，source=平台 snake_case 规范名，required=发送必填。 */
    public record Var(String provider, String source, boolean required) {
    }

    public static SmsTemplateSpec empty() {
        return new SmsTemplateSpec(null, List.of());
    }

    /** 解析模板行 render_spec_json；空白/非法 JSON/无 vars 均返回 empty，不抛异常（由调用方决定拦截口径）。 */
    public static SmsTemplateSpec from(String renderSpecJson) {
        JSONObject obj;
        try {
            // 同包复用 SpecText.parseObject：空白返回空对象，非法 JSON 抛异常由这里吞掉
            obj = SpecText.parseObject(renderSpecJson);
        } catch (Exception e) {
            return empty();
        }
        String code = obj.getStr("providerTemplateCode");
        List<Var> vars = new ArrayList<>();
        JSONArray arr = obj.getJSONArray("vars");
        if (arr != null) {
            for (Object item : arr) {
                if (!(item instanceof JSONObject v)) {
                    continue;
                }
                String provider = v.getStr("provider");
                String source = v.getStr("source");
                if (StrUtil.isNotBlank(provider) && StrUtil.isNotBlank(source)) {
                    // required 缺省/null 按 true（供应商模板变量默认必填）；仅显式 false 为可选
                    Boolean requiredFlag = v.getBool("required");
                    boolean required = requiredFlag == null || requiredFlag;
                    vars.add(new Var(provider.trim(), source.trim(), required));
                }
            }
        }
        return new SmsTemplateSpec(StrUtil.isBlank(code) ? null : code.trim(), List.copyOf(vars));
    }

    public boolean hasTemplateCode() {
        return StrUtil.isNotBlank(providerTemplateCode);
    }
}
```

> 已核对 `SpecText.java`（同包，`parseObject(String)` 用 Hutool `JSONUtil.parseObj`，空白返回空 `JSONObject`），直接复用，不引入第二套 JSON 工具；`getBool` 缺键返回 null，故用 `requiredFlag == null || requiredFlag` 实现「缺省必填」，不依赖带默认值重载。record 结构与方法签名不得改动。

4.3 **修改** `alert/message/BizVariableRegistry.java`（T1 已提交文件，R15 授权跨任务改动）：
- `VariableDef` record 删除最后一个组件 `boolean required`，变为 `record VariableDef(String key, String label, String type, String example, String description)`；
- 20 个 `new VariableDef(...)` 实参全部删掉末尾的 `, true` / `, false`（device 7、order 10、login 3，逐个删，勿漏）；
- 类 javadoc 补一句：「本类仅为业务变量白名单（键/标签/类型/示例/说明）；是否必填由短信模板行 render_spec_json.vars[].required 决定，R15 起本类不再承载 required」；
- `variables/keys` 方法签名与返回不变。

4.4 **同步测试** `src/test/java/com/netsight/modules/alert/message/BizVariableRegistryTest.java`：删除三个用例中所有 `.filter(VariableDef::required)` 及 required 集合断言（18-22、33-37、45-49 行）与 `import ...VariableDef`（若删后无引用）；保留三个用例的 `keys(...)` 全量集合断言与 `unknownBizTypeHasNoVariables`；用例方法名可改为 `offlineVariablesContainExpectedKeys` 等去掉 Required 字样（非必须）。

4.5 **新增测试** `src/test/java/com/netsight/modules/alert/message/render/SmsTemplateSpecTest.java`（纯 JUnit5，不启 Spring）：
- `parsesCodeAndOrderedVars`：给定含 code + 3 个有序 vars（含一个 required=false）的 JSON，断言 `providerTemplateCode`、`vars().size()==3`、顺序与 provider/source/required 逐字段一致；
- `blankOrInvalidJsonReturnsEmpty`：`null`、`""`、`"not-json"` 均返回 `empty()` 且 `hasTemplateCode()==false`、vars 为空；
- `missingRequiredDefaultsTrue`：vars 项省略 required 时 `required()==true`；显式 false 时为 false；
- `blankProviderOrSourceSkipped`：provider 或 source 空白的项被跳过；
- `blankCodeNormalizedToNull`：`providerTemplateCode:"  "` 时 `hasTemplateCode()==false`。

- [ ] **Step 5: 重写 `SmsMessageRenderer` 为 spec 驱动（R15，否则 T4 后编译断裂）**

文件：`alert/message/render/SmsMessageRenderer.java`（91 行）。**整文件重写**，目标行为：

1. 删除 import `SmsTemplateRegistry`/`Entry`/`SmsVar`（6-8 行），改为 import 同包 `SmsTemplateSpec`（同包无需 import 亦可，按现有风格）；保留 `StrUtil`、`NotificationTemplate`、`MessageContext`、`@Component`、`ArrayList/LinkedHashMap/List/Map`。
2. `render(...)` 主体按以下顺序（**不要**再调用任何注册表，**不要**读 `channelConfig.get("templateCode")`）：
   - `SmsTemplateSpec spec = SmsTemplateSpec.from(template.getRenderSpecJson());`
   - `if (!spec.hasTemplateCode()) throw new MessageRenderException("短信供应商模板号未配置，请在消息模板中完善 providerTemplateCode（业务类型: " + ctx.getBizType() + "）");`
   - `String signName = text(channelConfig == null ? null : channelConfig.get("signName"));` 为空抛 `MessageRenderException("短信签名(signName)未配置")`（沿用现文案）。
   - 遍历 `spec.vars()` **按数组顺序**：`String value = ctx.getVar(var.source());` 空白时若 `var.required()` 则把 `var.source()` 加入 missingVars 并 `continue`，可选则 `continue`；非空则 `resolved.put(var.provider(), value)`（LinkedHashMap 保序）。
   - missingVars 非空抛 `MessageRenderException("缺失变量: " + String.join(",", missingVars))`（沿用现文案）。
   - payload 仍为 `{templateCode: spec.providerTemplateCode(), signName, paramMap: resolved}`（**键名 templateCode 保持不变**，`TencentSmsChannelSender:80-85` 已按此读取，Sender 零改动）；`RenderedMessage.builder()...providerTemplateCode(spec.providerTemplateCode())...missingVars(missingVars)` 不变；`content` 仍走 `SpecText.render(template.getContent(), ctx)`。
3. 删除私有方法 `resolveTemplateCode(Entry, Map)`（79-85 行，含 `channelConfig.templateCode` 回落死路径）；保留 `text(Object)`。
4. 类 javadoc 改为说明：模板号与有序变量映射来自模板行 `render_spec_json`（`SmsTemplateSpec`），签名来自渠道实例配置；**不得**再出现 `SmsTemplateRegistry`、「平台固定注册表」「回落通道配置模板号」等表述；「阿里云 / 腾讯云共用」改为「仅阿里云短信」。
5. 全仓 grep `getScene()` 确认其余渲染器（WechatMessageRenderer、PushplusMessageRenderer）无命中（前序已核）；若有遗漏同法改 `getBizType()`。
6. 渲染器**不做** source 白名单校验（保存时 T6 校验；发送时只按 spec 取值），也**不**读 `BizVariableRegistry`，保持渲染链路无额外依赖。

- [ ] **Step 6: `MessageDictionaryService` 瘦身为仅预览**

文件 258 行，真实字段为 `sceneMapper, variableMapper, templateResolver, rendererRegistry, notifyChannelService, objectMapper`（**没有 NotificationTemplateMapper 字段，勿误加**）。R15：删除字典方法后本类不再引用 `SmsTemplateRegistry`（其唯一使用点 `listVariables/overlayRegistry` 随方法删除），`preview` 内真实 `SmsMessageRenderer` 已改为 spec 驱动，夹具须按 Step 7 更新。

1. 删除字典方法：`listScenes()`（48-52）、`listVariables(String)`（59-75）、`overlayRegistry(...)`（78-100）、`resolveGroupCode(...)`（103-112）、`loadDbVariables(...)`（115-126）、`collectInto(...)`（128-134）、`collect(...)`（226-238）、`publicVariablesWrapper()`（240-242）、`variablesWrapper(...)`（244-248）。
2. 删除字段 `sceneMapper`、`variableMapper`（40-41 行）；`@RequiredArgsConstructor` 自动生成的构造器随之变为 4 参 `(templateResolver, rendererRegistry, notifyChannelService, objectMapper)`，**不要手写构造器**。
3. 清理仅被删除方法使用的 import：`LambdaQueryWrapper`、`MessageScene`、`MessageVariable`、`MessageSceneMapper`、`MessageVariableMapper`、`ArrayList`、`Comparator`、`HashSet`、`Set`、`SmsTemplateRegistry`（`LinkedHashMap/List/Map/StringUtils/SecurityUtils/NotificationTemplate/MessageContext/MessagePreviewRequest/MessageRenderer/RenderedMessage/NotifyChannelService/ObjectMapper` 保留；以 IDE 未使用导入提示为准）。
4. `preview(MessagePreviewRequest request)` 保留并把局部变量 `sceneCode` 全部改名为 `bizType`（146 行取值、150 行 `templateResolver.resolve(tenantId, bizType, channelType, request.getChannelId())`、152/155 行 fail 文案、158 行 `MessageContext.builder(bizType, tenantId, bizType)`、170 行 warn 日志）；预览渲染逻辑（查模板→合并→渲染→found/title/content/payloadJson/missingVars）一行不动。**已核实 preview 不引用任何字典变量**（无 buildSampleVars 之类逻辑），无需接入 BizVariableRegistry。
5. `resolveChannelConfig`、`fail`、`toJson` 私有方法保留。

- [ ] **Step 6.5: `NotificationTemplateController` 删字典端点（R16 裁决，从 T8 前移）**

背景：Step 6 删除 `listScenes/listVariables` 后，`NotificationTemplateController` 第 83/93 行（`scenes()`/`variables()`）成为这两个 service 方法的唯一 main 调用方；不删会在 T4 提交里新增 T5/T6/T7 集合之外的编译错误。控制器源码分析（2026-12-10，控制器只读复核）：①全仓 grep 证实这两个端点是 `listScenes/listVariables` 的唯一 main 调用方，测试源码零引用、无 SecurityConfig 引用；②v6 目标设计中场景字典已被 bizType + `BizVariableRegistry` 白名单取代，T8 Step 3 本就计划删除这两个端点并新增 `GET /alert/template/biz-variables`；③前端仅 `views/alert/template/index.vue`（loadScenes/loadVariables，归 T15 替换）与 `views/alert/rule/index.vue`（loadScenes，归 T14 替换）调用，属 T13/T14/T15 一并移除的旧场景字典 UI，分支在 T12 后端全量闸/T18 前端构建前本就不保证前端可用。**结论：该调用非必须，T4 直接删除**（用户 2026-12-10 明确授权「不是必须就直接删除」，并授权删除 SmsTemplateRegistry.java）。

1. 删除 `scenes()` 方法（含其 javadoc「场景字典（启用场景）」、`@GetMapping("/scenes")`、`@PreAuthorize`，约 78-85 行）；
2. 删除 `variables(...)` 方法（含 javadoc、`@GetMapping("/variables")`、`@PreAuthorize`，约 87-94 行）；
3. 删除因此不再使用的 import：`com.netsight.modules.alert.entity.MessageScene`（第 5 行）、`com.netsight.modules.alert.entity.MessageVariable`（第 6 行）；
4. **保留** `private final MessageDictionaryService dictionaryService;` 字段（第 30 行，`preview` 第 102 行仍用）、`preview(...)` 端点（96-103 行）及其余 CRUD；**不要**在本任务新增 `/biz-variables`（归 T8 Step 3），不要动其他 Controller；
5. 删除后该控制器必须 0 编译错误；`git diff` 仅含上述删除，不得顺手改 preview 逻辑或其他端点。

- [ ] **Step 7: 同步测试并验证（R15 spec 驱动）**

7.1 `MessageContextTest`：所有 `MessageContext.builder("tpl_xxx", ...)` 改 `builder("device_offline"/"order_dispatch"/"login_code", ...)`；`getScene()` 断言改 `getBizType()`（58/67 行 `tpl_manual` 用例改 `device_offline`，若断言针对"手动场景"语义则改为断言 bizType 透传）。

7.2 `MessageTemplateResolverTest`：`tpl_device_offline/tpl_order_dispatch/tpl_x` 等实参统一改 `device_offline/order_dispatch/x`（Mapper 桩 `selectOverrideByChannelId/selectBaseline` 的 eq 实参同步），既有断言不变；**新增 1 个 `mergeSpecVars` 用例**：基线 spec 含非空 `vars` 数组，①override 给非空 vars 时整体替换为 override 顺序与内容；②override 给空数组 `vars:[]` 或不含 vars 时保留基线 vars（与 paramMap/fields 同策略）；③override 给非空 `providerTemplateCode` 时覆盖基线、为空时继承基线。

7.3 `MessageDictionaryServiceTest`：**改造而非整文件删除**（4 个 preview 用例保留）：
  - 删除前两个字典用例 `registryOverlayDrivesVarsOrderAndRequiredForSmsScene`（57-93）、`variablesMergedFromDbForUnregisteredScene`（95-105）与 `var(...)` helper（192-198）；
  - 删除 `@Mock MessageSceneMapper sceneMapper`、`@Mock MessageVariableMapper variableMapper`（42-43）及对应 import（MessageScene/MessageVariable/两个 Mapper）；
  - `setUp` 构造器改 4 参：`new MessageDictionaryService(templateResolver, rendererRegistry, notifyChannelService, objectMapper)`；
  - 常量 `SCENE = "tpl_device_offline"` 改 `"device_offline"`；4 个 preview 用例中 `req.setSceneCode(SCENE)` 全部改 `req.setBizType(SCENE)`；`smsTemplate()` 内 `t.setTemplateCode(SCENE)` 随之变为 `device_offline`；
  - **`smsTemplate()` 夹具改为 R15 spec 形态**（旧 `paramMap` 形态不再被渲染器读取）：`renderSpecJson` 设为
    `{"providerTemplateCode":"SMS_512061244","vars":[{"provider":"deviceName","source":"device_name","required":true},{"provider":"deviceIp","source":"device_ip","required":true},{"provider":"time","source":"time","required":true},{"provider":"location","source":"location","required":false},{"provider":"tenantName","source":"tenant_name","required":false}]}`；
    `previewSuccessReturnsRenderedPayload` 的 channel cfg **只放 `signName`，删除 `templateCode` 键**（证明不再走通道回落）；req.vars 已提供 device_name/device_ip/time，断言 `providerTemplateCode=SMS_512061244`、`payloadJson` 含 `templateCode` 与 `deviceName` 保持；
  - `previewMissingTemplate/previewNeedsConfig/previewRenderFailure` 不依赖 spec 内容（renderFailure 用抛异常的 stub renderer），保持。

7.4 `RendererTest`（`src/test/.../alert/message/render/RendererTest.java`）：
  - 所有 `MessageContext.builder("tpl_...", ...)` 首参改规范 bizType：`tpl_device_offline→device_offline`、`tpl_login_code→login_code`、`tpl_manual→device_offline`（微信/PushPlus 用例不关心 bizType 值，统一改 device_offline）、`tpl_unknown_scene→unknown_biz`；若有 `getScene()` 断言改 `getBizType()`。
  - **6 个短信用例全部改为 spec 驱动**（模板号与变量映射只来自 `template(...)` 的 renderSpecJson，channel cfg 仅 signName）：
    1. `smsRendererBuildsProviderParamMapFromRegistryEntry` → 改名 `smsRendererBuildsProviderParamMapFromTemplateSpec`：模板 spec 用上面 device 五变量 JSON（code=SMS_512061244），cfg 仅 `Map.of("signName","思刊")`；断言 providerTemplateCode、paramMap 的 deviceName/deviceIp/time、可选 location/tenantName 为空不进 map、missingVars 空。
    2. `smsRendererUsesRegistryFixedCodeForAuthScene` → `smsRendererUsesCodeAndVarsFromLoginTemplateSpec`：spec=`{"providerTemplateCode":"SMS_512231197","vars":[{"provider":"code","source":"code","required":true}]}`，cfg 仅 signName；断言 code 与 paramMap.code=123456。
    3. `smsRendererFailsWhenRequiredVarMissing`：spec 带 device 三必填 vars + code，ctx 空，cfg 仅 signName；断言抛 `MessageRenderException` 且消息含 `device_name`。
    4. `smsRendererFailsWhenTemplateCodeMissing`：spec=`{}`（无 code），ctx 给 device_name，cfg 仅 signName；断言抛异常且消息含「模板号未配置」。
    5. `smsRendererFailsWhenSignNameMissing`：spec 带 code+vars，cfg 不含 signName；断言抛异常且消息含「signName」。
    6. `smsRendererIgnoresLegacyVarNamesForUnregisteredScene` → `smsRendererDoesNotDeriveVarsFromChannelConfig`：bizType=`unknown_biz`，spec=`{"providerTemplateCode":"SMS_X","vars":[]}`，cfg 含 signName 与遗留 `templateVarNames`；断言成功且 paramMap 为空（证明变量只来自 spec，不从通道配置推导）。
  - 微信/PushPlus 4 个用例逻辑不变，仅按上面改 builder 首参。

7.5 `BizVariableRegistryTest` 按 Step 4.4 删 required 断言；`SmsTemplateSpecTest` 按 Step 4.5 新增。

7.6 **验证口径（R14 红构建 + R15 增量）**：
  1. 先在改动前运行 `mvn -q compile`（`cd netsight-server`，`$env:JAVA_HOME='D:\DevTools\jdk-21'`，Maven 用 `D:\DevTools\apache-maven-3.9.6\bin\mvn.cmd`），把基线错误存到 `.superpowers/sdd/2026-12-09-notify-simplify-v6/task-4-pre-compile.log`（若已存在则覆盖为本次实测）。基线在 `ba280ba` 恰 8 个 main 错误，全在 T5/T6/T7 待重写文件：`EventCenterService.java:224 getSceneCode()`；`NotificationRuleService.java:63/80 getSceneCode()`、`:147/151 getConditionJson()`；`MessageDispatchService.java:125/163 selectSceneTemplate`、`:353 setSceneCode`。
  2. 完成 T4 后再跑 `mvn -q compile` 存 `task-4-post-compile.log`。**T4 拥有的 15 个路径（含 R16 前移的 `NotificationTemplateController.java`）必须 0 错误**；其余错误只允许出现在 `MessageDispatchService.java`(T5)、`NotificationRuleService.java`(T6)、`EventCenterService.java`(T7) 三个文件，且每条都能归因于已知陈旧 API（`selectSceneTemplate/setSceneCode/getSceneCode/getConditionJson`）或本次 T4 有意改名（`MessageContext.getScene→getBizType`、`MessagePreviewRequest.getSceneCode→getBizType` 导致的 `ctx.getScene()` 调用点，集中在 MessageDispatchService）。**R16 后 `NotificationTemplateController.java` 不得再出现在错误清单**（其两个字典端点已在 Step 6.5 删除）。报告中逐文件列出 post 错误行号与归因；**不得**为消错去改 T5/T6/T7 文件，**不得**提交临时 pom/profile。
  3. 行为测试：因 main 全量编译被 T5/T6/T7 阻断，`mvn test -Dtest=...` 无法运行。优先用隔离 javac + JUnit Platform Console 只编译/运行 T4 闭包（`mvn dependency:build-classpath -Dmdep.outputFile=cp.txt` 取依赖；javac `-sourcepath src/main/java` 只拉取 T4 引用到的源文件，T5/T6/T7 不被引用即不编译；测试类用 JUnit5 console launcher 运行 6 个测试类）。把命令与输出存 `task-4-test-run.log`。若隔离闭包被下游断裂类污染或环境缺 console launcher，**如实记 BLOCKED 与证据**，行为覆盖延后 T12 全量测试+打包闸，**禁止谎称 PASS**。
  4. 无论测试是否跑通，都要在报告中给出：post-compile 错误集合、T4 文件 0 错误的证据、隔离测试结果（PASS 数/失败数或 BLOCKED 原因）。

- [ ] **Step 8: 提交（R15 修订，逐字 message）**

仅暂存本任务 15 个路径（含删除 `SmsTemplateRegistry.java`——该文件已由控制器在磁盘删除，`git add` 该路径会暂存删除；**禁止 `git add -A`/`git add .`，禁止带入 spec/plan/其他任务文件**）：

```bash
git -C "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support" add ^
  netsight-server/src/main/java/com/netsight/modules/alert/message/MessageContext.java ^
  netsight-server/src/main/java/com/netsight/modules/alert/message/MessagePreviewRequest.java ^
  netsight-server/src/main/java/com/netsight/modules/alert/message/MessageTemplateResolver.java ^
  netsight-server/src/main/java/com/netsight/modules/alert/message/BizVariableRegistry.java ^
  netsight-server/src/main/java/com/netsight/modules/alert/message/SmsTemplateRegistry.java ^
  netsight-server/src/main/java/com/netsight/modules/alert/message/render/SmsTemplateSpec.java ^
  netsight-server/src/main/java/com/netsight/modules/alert/message/render/SmsMessageRenderer.java ^
  netsight-server/src/main/java/com/netsight/modules/alert/message/MessageDictionaryService.java ^
  netsight-server/src/main/java/com/netsight/modules/alert/controller/NotificationTemplateController.java ^
  netsight-server/src/test/java/com/netsight/modules/alert/message/MessageContextTest.java ^
  netsight-server/src/test/java/com/netsight/modules/alert/message/MessageTemplateResolverTest.java ^
  netsight-server/src/test/java/com/netsight/modules/alert/message/MessageDictionaryServiceTest.java ^
  netsight-server/src/test/java/com/netsight/modules/alert/message/BizVariableRegistryTest.java ^
  netsight-server/src/test/java/com/netsight/modules/alert/message/render/RendererTest.java ^
  netsight-server/src/test/java/com/netsight/modules/alert/message/render/SmsTemplateSpecTest.java
git -C "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support" commit -m "refactor(notify): 统一 bizType 并将短信物理模板契约迁至 render_spec_json"
```

> 上面 `^` 续行是 cmd 写法；若在 PowerShell 执行请用反引号 `` ` `` 续行或写成单行；若用 Git bash 则用 `\` 续行。提交前 `git status` 核对暂存区恰好 15 个路径（1 新增 SmsTemplateSpec、1 删除 SmsTemplateRegistry、1 个 controller 修改、其余修改），`git diff --cached --stat` 与本任务文件清单一致。提交后把 `git rev-parse HEAD` 与 `git show --stat HEAD` 写入报告。**不 push**（R6：T12 全量绿/T22 后统一推送）。

---

## Task 5: MessageDispatchService 单模板派发改造（TDD）

**Files:**

- Modify: `alert/message/MessageDispatchService.java`
- Test: `alert/message/MessageDispatchServiceTest.java`

**Interfaces:**

- Produces:
  - `List<NotificationLog> dispatchByBizType(MessageContext ctx, List<NotificationContact> contacts)` — 按 `ctx.getBizType()` 取本租户唯一绑实例模板行后单次发送（派单/验证码外业务入口）。
  - `List<NotificationLog> dispatchWithTemplate(MessageContext ctx, NotificationTemplate template, List<NotificationContact> contacts)` — 调用方已确定模板（事件中心按规则 templateId 加载），校验→合并→单次发送；返回单元素列表（失败时也是 1 条失败日志）。
  - `NotificationLog recordFailure(MessageContext ctx, String errorMsg)` — 落一条 success=0 失败日志（规则模板缺失/失效时事件中心调用）。
  - `List<NotificationLog> dispatchDirect(MessageContext ctx, List<String> receivers)` 签名不变，内部改 `selectBoundTemplate` + `getBizType()`。
- Deletes: `dispatch(ctx,contacts,channelIds)`、`dispatchOne(ctx,contact,channelId)`、私有 `dispatchOneChannel(...)` 两个重载（仅手动发送使用，Task 7/8 删调用方后无引用）。

> **R17 修订（控制器复核 T4 提交 `d09aa2a` 后，对齐 R15 数据化契约与 R14 红构建双轨；本块优先级高于下方逐字代码中的旧表述）**：
> 1. 下方逐字测试代码的两处短信夹具 `smsTemplate()/loginTemplate()` 仍是 R15 前的 `paramMap` 形态、且把 `signName` 写进了 spec——**已就地改为 `vars[]` 形态**（见代码块）；`channel(...)` 夹具 config **只保留 `appId/signName`，删除 `templateCode`**（R15：通道 config 仅账号凭据 + signName，模板号唯一来自模板行 spec）。
> 2. `contentVarsCarryCamelAliasForLegacyTemplates` 断言的是 `SendRequest.contentVars`，由 `MessageDispatchService` 第 271 行 `MessageVars.withCamelAliases(ctx.getVars())` 从**上下文变量**生成（snake 权威 + camel 只读别名；`MessageVars` 未被 T4 改动），与短信渲染器 spec 映射无关，用例保留且应通过；渲染器 payload 的 `paramMap` 映射已由 T4 `RendererTest` 覆盖，本任务不重复断言。
> 3. **红构建错误锥（R14 双轨）**：T5 删除 `dispatchByScene/dispatch/dispatchOne` 后，`mvn compile` 剩余错误允许且仅允许出现在：`NotificationRuleService.java`(T6)、`EventCenterService.java`(T7，含 :226 `dispatchByScene`、:266 `dispatch`)、`WorkOrderNotifier.java:81`(T10 改 `dispatchByBizType`)、`InspectionNotifier.java:78`(T10 整类删除)，以及引用被删方法的测试文件（T10/T11 处理）。**T5 拥有的 2 个路径（`MessageDispatchService.java`、`MessageDispatchServiceTest.java`）必须 0 错误**；不得为消错修改锥内文件。
> 4. **测试运行方式**：T6/T7/T10 锥未清前 `mvn test -Dtest=MessageDispatchServiceTest` 无法走完整 reactor 编译；沿用 T4 已验证的**隔离 javac 闭包 + JUnit Platform Launcher**（排除红锥下游，仅编译运行本测试类），目标 **14/14 通过**（下方代码块实为 14 个 `@Test`；原计划误写 15，`dispatchWithTemplateNullCtxReturnsEmpty` 已计入 dispatchWithTemplate 的 7 个内，勿重复计数）；另跑 `mvn -q compile` 存 `task-5-post-compile.log`，逐行归因，确认 T5 两路径 0 错误、其余全部落在 R17.3 锥内。
> 5. 删除前 grep 确认 `dispatch/dispatchOne/dispatchOneChannel` 私有重载仅被本类待删方法调用；`dispatchByScene` 外部调用方为 `EventCenterService:226`、`WorkOrderNotifier:81`、`InspectionNotifier:78`（均在锥内，T7/T10 处理）。本任务**不保留兼容 shim**，按计划整体替换，红锥由 T10/T12 收口。

- [ ] **Step 1: 整文件替换 `MessageDispatchServiceTest`（红）**

现有测试 426 行，其中 8 个用例调用待删的 `dispatch/dispatchOne`（smsSuccess、missingTemplate、needsConfig、renderException、unregisteredChannel、pushplusSuccess、dispatchOneReuses、contentVarsCamelAlias），4 个 `dispatchByScene` 用例与 2 个 `dispatchDirect` 用例需改名/改上下文。**直接整体替换为以下 14 个用例的完整文件**（已对照真实 `MessageDispatchService` 457 行与 T4 后 `SmsMessageRenderer` 79 行核对：`resolveBoundChannel` 走 `notifyChannelService.resolveChannels(List.of(channelId), tenantId)`；真实短信渲染器按模板行 `render_spec_json`（`SmsTemplateSpec`：providerTemplateCode + 有序 vars）取模板号与变量映射、signName 从 channel config 取（R15/R17）；`dispatchDirect` 走显式 receivers 覆盖）：

```java
package com.netsight.modules.alert.message;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.netsight.common.exception.ServiceException;
import com.netsight.modules.alert.channel.ChannelRegistry;
import com.netsight.modules.alert.channel.NotificationChannelSender;
import com.netsight.modules.alert.channel.SendRequest;
import com.netsight.modules.alert.channel.SendResult;
import com.netsight.modules.alert.entity.NotificationContact;
import com.netsight.modules.alert.entity.NotificationLog;
import com.netsight.modules.alert.entity.NotificationTemplate;
import com.netsight.modules.alert.mapper.NotificationLogMapper;
import com.netsight.modules.alert.mapper.NotificationTemplateMapper;
import com.netsight.modules.alert.message.render.MessageRenderException;
import com.netsight.modules.alert.message.render.MessageRenderer;
import com.netsight.modules.alert.message.render.PushplusMessageRenderer;
import com.netsight.modules.alert.message.render.RenderedMessage;
import com.netsight.modules.alert.message.render.SmsMessageRenderer;
import com.netsight.modules.alert.service.NotifyChannelService;
import com.netsight.modules.alert.service.NotificationContactService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class MessageDispatchServiceTest {

    private static final Long TENANT_ID = 14L;
    private static final String BIZ = "device_offline";
    private static final String LOGIN_BIZ = "login_code";

    @Mock private MessageTemplateResolver templateResolver;
    @Mock private MessageRendererRegistry rendererRegistry;
    @Mock private ChannelRegistry channelRegistry;
    @Mock private NotifyChannelService notifyChannelService;
    @Mock private NotificationContactService contactService;
    @Mock private NotificationLogMapper logMapper;
    @Mock private NotificationTemplateMapper templateMapper;
    @Mock private NotificationChannelSender smsSender;
    @Mock private NotificationChannelSender pushplusSender;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private MessageDispatchService service;

    @BeforeEach
    void setUp() {
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""), NotificationTemplate.class);
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""), NotificationLog.class);
        service = new MessageDispatchService(
                templateResolver, rendererRegistry, channelRegistry,
                notifyChannelService, contactService, logMapper, objectMapper, templateMapper);
        ReflectionTestUtils.setField(service, "retryIntervals", "0");
        // lenient：null ctx 等提前返回用例不写日志，严格模式下 setUp 桩会报 UnnecessaryStubbing
        lenient().when(logMapper.insert(any(NotificationLog.class))).thenReturn(1);
        lenient().when(templateResolver.mergeWithBaseline(any(NotificationTemplate.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
    }

    // ---------- dispatchByBizType：按业务编码取本租户唯一绑实例模板行 ----------

    @Test
    void dispatchByBizTypeSendsSingleBoundChannel() {
        when(templateMapper.selectBoundTemplate(TENANT_ID, BIZ)).thenReturn(smsTemplate());
        when(notifyChannelService.resolveChannels(List.of(100L), TENANT_ID))
                .thenReturn(List.of(channel(100L, "sms")));
        when(rendererRegistry.resolve(any(NotificationTemplate.class))).thenReturn(new SmsMessageRenderer());
        when(channelRegistry.get("sms")).thenReturn(smsSender);
        when(contactService.resolveReceiversByChannel(anyList(), eq("sms"), any()))
                .thenReturn(List.of("19900000009"));
        when(smsSender.send(any(SendRequest.class))).thenReturn(
                SendResult.builder().success(true).costTime(2L).build());

        List<NotificationLog> logs = service.dispatchByBizType(ctx(), contacts());

        assertEquals(1, logs.size());
        assertEquals(1, logs.get(0).getSuccess());
        verify(smsSender, times(1)).send(any(SendRequest.class));
        verify(templateResolver, never()).resolve(anyLong(), anyString(), anyString(), any());
    }

    @Test
    void dispatchByBizTypeFamilySmsMatchesAliyunSmsInstance() {
        NotificationTemplate sms = smsTemplate();
        sms.setChannelType("sms");
        sms.setChannelId(100L);
        when(templateMapper.selectBoundTemplate(TENANT_ID, BIZ)).thenReturn(sms);
        when(notifyChannelService.resolveChannels(List.of(100L), TENANT_ID))
                .thenReturn(List.of(channel(100L, "aliyun_sms")));
        when(rendererRegistry.resolve(any(NotificationTemplate.class))).thenReturn(new SmsMessageRenderer());
        when(channelRegistry.get("aliyun_sms")).thenReturn(smsSender);
        when(contactService.resolveReceiversByChannel(anyList(), eq("aliyun_sms"), any()))
                .thenReturn(List.of("19900000009"));
        when(smsSender.send(any(SendRequest.class))).thenReturn(
                SendResult.builder().success(true).costTime(2L).build());

        List<NotificationLog> logs = service.dispatchByBizType(ctx(), contacts());

        assertEquals(1, logs.size());
        assertEquals(1, logs.get(0).getSuccess());
        verify(smsSender, times(1)).send(any(SendRequest.class));
        verify(templateResolver, never()).resolve(anyLong(), anyString(), anyString(), any());
    }

    @Test
    void dispatchByBizTypeNoTemplateWritesFailLogAndNeverCallsSender() {
        when(templateMapper.selectBoundTemplate(TENANT_ID, BIZ)).thenReturn(null);

        List<NotificationLog> logs = service.dispatchByBizType(ctx(), contacts());

        assertEquals(1, logs.size());
        assertEquals(0, logs.get(0).getSuccess());
        assertTrue(logs.get(0).getErrorMsg().contains("缺模板"));
        verify(notifyChannelService, never()).resolveChannels(anyList(), eq(TENANT_ID));
        verify(channelRegistry, never()).get(anyString());
        verify(smsSender, never()).send(any(SendRequest.class));
    }

    @Test
    void dispatchByBizTypeNeedsConfigTemplateNeverCallsSender() {
        NotificationTemplate t = smsTemplate();
        t.setChannelId(100L);
        t.setNeedsConfig(1);
        when(templateMapper.selectBoundTemplate(TENANT_ID, BIZ)).thenReturn(t);
        when(notifyChannelService.resolveChannels(List.of(100L), TENANT_ID))
                .thenReturn(List.of(channel(100L, "sms")));

        List<NotificationLog> logs = service.dispatchByBizType(ctx(), contacts());

        assertEquals(1, logs.size());
        assertEquals(0, logs.get(0).getSuccess());
        assertTrue(logs.get(0).getErrorMsg().contains("模板待运营配置"));
        verify(channelRegistry, never()).get(anyString());
        verify(smsSender, never()).send(any(SendRequest.class));
    }

    // ---------- dispatchWithTemplate：事件中心按规则模板行单次派发 ----------

    @Test
    void dispatchWithTemplateSendsGivenTemplateOnce() {
        NotificationTemplate tpl = smsTemplate();
        tpl.setChannelId(100L);
        when(notifyChannelService.resolveChannels(List.of(100L), TENANT_ID))
                .thenReturn(List.of(channel(100L, "aliyun_sms")));
        when(rendererRegistry.resolve(any(NotificationTemplate.class))).thenReturn(new SmsMessageRenderer());
        when(channelRegistry.get("aliyun_sms")).thenReturn(smsSender);
        when(contactService.resolveReceiversByChannel(anyList(), eq("aliyun_sms"), any()))
                .thenReturn(List.of("19900000009"));
        when(smsSender.send(any(SendRequest.class))).thenReturn(
                SendResult.builder().success(true).costTime(1L).build());

        List<NotificationLog> logs = service.dispatchWithTemplate(ctx(), tpl, contacts());

        assertEquals(1, logs.size());
        assertEquals(1, logs.get(0).getSuccess());
        verify(smsSender, times(1)).send(any(SendRequest.class));
        verify(templateMapper, never()).selectBoundTemplate(anyLong(), anyString());
    }

    @Test
    void dispatchWithTemplateRejectsUnboundTemplate() {
        NotificationTemplate tpl = smsTemplate();
        tpl.setChannelId(null);

        List<NotificationLog> logs = service.dispatchWithTemplate(ctx(), tpl, contacts());

        assertEquals(1, logs.size());
        assertEquals(0, logs.get(0).getSuccess());
        assertTrue(logs.get(0).getErrorMsg().contains("缺模板"));
        verify(notifyChannelService, never()).resolveChannels(anyList(), anyLong());
        verifyNoInteractions(smsSender);
    }

    @Test
    void dispatchWithTemplateRejectsFamilyMismatch() {
        NotificationTemplate tpl = smsTemplate();
        tpl.setChannelId(100L); // 模板族 sms，实例却是 pushplus
        when(notifyChannelService.resolveChannels(List.of(100L), TENANT_ID))
                .thenReturn(List.of(channel(100L, "pushplus")));

        List<NotificationLog> logs = service.dispatchWithTemplate(ctx(), tpl, contacts());

        assertEquals(1, logs.size());
        assertEquals(0, logs.get(0).getSuccess());
        assertTrue(logs.get(0).getErrorMsg().contains("不一致"));
        verify(smsSender, never()).send(any(SendRequest.class));
    }

    @Test
    void dispatchWithTemplateRenderExceptionWritesFailLog() {
        NotificationTemplate tpl = smsTemplate();
        tpl.setChannelId(100L);
        MessageRenderer throwing = new MessageRenderer() {
            @Override public String channelType() { return "sms"; }
            @Override public RenderedMessage render(MessageContext c, NotificationTemplate t,
                                                    Map<String, Object> channelConfig) {
                throw new MessageRenderException("渲染异常: 缺少必填字段");
            }
        };
        when(notifyChannelService.resolveChannels(List.of(100L), TENANT_ID))
                .thenReturn(List.of(channel(100L, "sms")));
        when(rendererRegistry.resolve(any(NotificationTemplate.class))).thenReturn(throwing);

        List<NotificationLog> logs = service.dispatchWithTemplate(ctx(), tpl, contacts());

        assertEquals(1, logs.size());
        assertEquals(0, logs.get(0).getSuccess());
        assertTrue(logs.get(0).getErrorMsg().contains("渲染异常"));
        verify(channelRegistry, never()).get(anyString());
        verify(smsSender, never()).send(any(SendRequest.class));
    }

    @Test
    void dispatchWithTemplateUnregisteredChannelWritesFailLog() {
        NotificationTemplate tpl = smsTemplate();
        tpl.setChannelId(100L);
        when(notifyChannelService.resolveChannels(List.of(100L), TENANT_ID))
                .thenReturn(List.of(channel(100L, "sms")));
        when(rendererRegistry.resolve(any(NotificationTemplate.class))).thenReturn(new SmsMessageRenderer());
        when(channelRegistry.get("sms")).thenThrow(new ServiceException("通道不支持"));

        List<NotificationLog> logs = service.dispatchWithTemplate(ctx(), tpl, contacts());

        assertEquals(1, logs.size());
        assertEquals(0, logs.get(0).getSuccess());
        assertTrue(logs.get(0).getErrorMsg().contains("通道未注册"));
        verify(smsSender, never()).send(any(SendRequest.class));
    }

    @Test
    void dispatchWithTemplatePushplusSuccess() {
        NotificationTemplate tpl = pushplusTemplate();
        tpl.setChannelId(200L);
        when(notifyChannelService.resolveChannels(List.of(200L), TENANT_ID))
                .thenReturn(List.of(channel(200L, "pushplus")));
        when(rendererRegistry.resolve(any(NotificationTemplate.class))).thenReturn(new PushplusMessageRenderer());
        when(channelRegistry.get("pushplus")).thenReturn(pushplusSender);
        when(contactService.resolveReceiversByChannel(anyList(), eq("pushplus"), any()))
                .thenReturn(List.of());
        when(pushplusSender.send(any(SendRequest.class))).thenReturn(
                SendResult.builder().success(true).costTime(5L).build());

        List<NotificationLog> logs = service.dispatchWithTemplate(ctx(), tpl, contacts());

        assertEquals(1, logs.size());
        assertEquals(1, logs.get(0).getSuccess());
        verify(pushplusSender, times(1)).send(any(SendRequest.class));
    }

    @Test
    void dispatchWithTemplateNullCtxReturnsEmpty() {
        List<NotificationLog> logs = service.dispatchWithTemplate(null, smsTemplate(), contacts());
        assertTrue(logs.isEmpty());
    }

    // ---------- dispatchDirect：登录验证码等显式接收人入口 ----------

    @Test
    void dispatchDirectUsesExplicitReceiversWithoutContactService() {
        NotificationTemplate t = loginTemplate();
        t.setChannelId(100L);
        when(templateMapper.selectBoundTemplate(TENANT_ID, LOGIN_BIZ)).thenReturn(t);
        when(notifyChannelService.resolveChannels(List.of(100L), TENANT_ID))
                .thenReturn(List.of(channel(100L, "sms")));
        when(rendererRegistry.resolve(any(NotificationTemplate.class))).thenReturn(new SmsMessageRenderer());
        when(channelRegistry.get("sms")).thenReturn(smsSender);
        when(smsSender.send(any(SendRequest.class))).thenReturn(
                SendResult.builder().success(true).costTime(4L).build());

        List<NotificationLog> logs = service.dispatchDirect(loginCtx(), List.of("13800138000"));

        assertEquals(1, logs.size());
        assertEquals(1, logs.get(0).getSuccess());
        verify(contactService, never()).resolveReceiversByChannel(anyList(), anyString(), any());
        ArgumentCaptor<SendRequest> captor = ArgumentCaptor.forClass(SendRequest.class);
        verify(smsSender, times(1)).send(captor.capture());
        assertEquals(List.of("13800138000"), captor.getValue().getReceiverList());
    }

    @Test
    void dispatchDirectNoTemplateWritesFailLogAndNeverCallsSender() {
        when(templateMapper.selectBoundTemplate(TENANT_ID, LOGIN_BIZ)).thenReturn(null);

        List<NotificationLog> logs = service.dispatchDirect(loginCtx(), List.of("13800138000"));

        assertEquals(1, logs.size());
        assertEquals(0, logs.get(0).getSuccess());
        assertTrue(logs.get(0).getErrorMsg().contains("缺模板"));
        verify(channelRegistry, never()).get(anyString());
        verify(smsSender, never()).send(any(SendRequest.class));
    }

    // ---------- 变量 camelCase 只读别名 ----------

    @Test
    void contentVarsCarryCamelAliasForLegacyTemplates() {
        NotificationTemplate tpl = smsTemplate();
        tpl.setChannelId(100L);
        when(notifyChannelService.resolveChannels(List.of(100L), TENANT_ID))
                .thenReturn(List.of(channel(100L, "sms")));
        when(rendererRegistry.resolve(any(NotificationTemplate.class))).thenReturn(new SmsMessageRenderer());
        when(channelRegistry.get("sms")).thenReturn(smsSender);
        when(contactService.resolveReceiversByChannel(anyList(), eq("sms"), any()))
                .thenReturn(List.of("19900000009"));
        when(smsSender.send(any(SendRequest.class))).thenReturn(
                SendResult.builder().success(true).costTime(2L).build());

        MessageContext c = MessageContext.builder(BIZ, TENANT_ID, "biz-a3")
                .put("device_name", "核心交换机-1F")
                .put("device_ip", "192.168.1.1")
                .put("time", "2026-12-05 10:00").build();
        service.dispatchWithTemplate(c, tpl, contacts());

        ArgumentCaptor<SendRequest> captor = ArgumentCaptor.forClass(SendRequest.class);
        verify(smsSender).send(captor.capture());
        Map<String, Object> vars = captor.getValue().getContentVars();
        assertEquals("核心交换机-1F", vars.get("device_name"));
        assertEquals("核心交换机-1F", vars.get("deviceName"));
    }

    // ---------- 测试数据构造 ----------

    private MessageContext ctx() {
        return MessageContext.builder(BIZ, TENANT_ID, "biz-1")
                .title("设备告警")
                .jumpUrl("/m/events/DEV1")
                .put("device_name", "核心交换机-1F")
                .put("device_ip", "192.168.1.1")
                .put("time", "2026-12-05 10:00")
                .build();
    }

    private MessageContext loginCtx() {
        return MessageContext.builder(LOGIN_BIZ, TENANT_ID, "sms-login-1")
                .put("code", "123456")
                .put("expire_minutes", "5")
                .put("phone_masked", "138****8000")
                .build();
    }

    private List<NotificationContact> contacts() {
        NotificationContact contact = new NotificationContact();
        contact.setId(1L);
        contact.setTenantId(TENANT_ID);
        contact.setName("张三");
        contact.setMobile("19900000009");
        contact.setStatus(1);
        return List.of(contact);
    }

    private Map<String, Object> channel(Long channelId, String channelType) {
        Map<String, Object> config = new HashMap<>();
        config.put("appId", "wxapp1");
        config.put("signName", "思刊");
        Map<String, Object> ch = new HashMap<>();
        ch.put("channelId", channelId);
        ch.put("channelType", channelType);
        ch.put("config", config);
        return ch;
    }

    private NotificationTemplate smsTemplate() {
        NotificationTemplate t = new NotificationTemplate();
        t.setTenantId(TENANT_ID);
        t.setTemplateCode(BIZ);
        t.setChannelType("sms");
        t.setSpecVersion(2);
        t.setContent("设备 {{device_name}} 离线");
        t.setRenderSpecJson("{\"providerTemplateCode\":\"SMS_512061244\","
                + "\"vars\":[{\"provider\":\"deviceName\",\"source\":\"device_name\",\"required\":true}]}");
        t.setNeedsConfig(0);
        return t;
    }

    private NotificationTemplate loginTemplate() {
        NotificationTemplate t = new NotificationTemplate();
        t.setTenantId(TENANT_ID);
        t.setTemplateCode(LOGIN_BIZ);
        t.setChannelType("sms");
        t.setSpecVersion(2);
        t.setContent("验证码 {{code}}，5 分钟内有效");
        t.setRenderSpecJson("{\"providerTemplateCode\":\"SMS_512231197\","
                + "\"vars\":[{\"provider\":\"code\",\"source\":\"code\",\"required\":true}]}");
        t.setNeedsConfig(0);
        return t;
    }

    private NotificationTemplate pushplusTemplate() {
        NotificationTemplate t = new NotificationTemplate();
        t.setTenantId(TENANT_ID);
        t.setTemplateCode(BIZ);
        t.setChannelType("pushplus");
        t.setSpecVersion(2);
        t.setContent("设备 {{device_name}} 已离线");
        t.setRenderSpecJson("{\"titleTemplate\":\"{{scene_title}}\",\"format\":\"html\"}");
        t.setNeedsConfig(0);
        return t;
    }
}
```

注意：
- 本文件依赖 Task 4 已完成 `MessageContext.getBizType()`、`SmsTemplateSpec`/`SmsMessageRenderer` 的 render_spec_json 契约（R15：旧 `SmsTemplateRegistry` 已整类删除）与 `MessageRendererRegistry.familyOf` 静态归一；Task 5 实现完成后 14 个用例应全绿（运行方式见 R17.4 隔离闭包，勿直接 `mvn test`）。
- `dispatchDirect` 实现保留其显式 receivers 覆盖分支（`dispatchOneChannelWithTemplate(..., safeReceivers, merged)`），不要改成走 contacts。

- [ ] **Step 2: 运行测试确认失败**

Run: `cd "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support\netsight-server"; & "D:\DevTools\apache-maven-3.9.6\bin\mvn.cmd" -q test -Dtest=MessageDispatchServiceTest`
Expected: 编译失败（`dispatchByBizType/dispatchWithTemplate/recordFailure` 不存在）。

- [ ] **Step 3: 实现改造**

1. 删除 `dispatch`（65-81）、`dispatchOne`（91-107）、私有 `dispatchOneChannel` 两个重载（188-204）。
2. 把 `dispatchByScene`（118-146）整体替换为：

```java
    /**
     * 按业务类型派发：取该租户该业务绑定渠道实例的唯一启用模板行，单次发送。
     * 模板行由业务编码（template_code）解析，通道实例从模板行 channel_id 解析；
     * 模板族类型与实例类型不一致时落失败日志，不猜路由。
     */
    public List<NotificationLog> dispatchByBizType(MessageContext ctx, List<NotificationContact> contacts) {
        if (ctx == null) {
            return new ArrayList<>();
        }
        List<NotificationContact> safeContacts = contacts == null ? List.of() : contacts;
        List<NotificationLog> logs = new ArrayList<>();
        NotificationTemplate tpl =
                templateMapper.selectBoundTemplate(ctx.getTenantId(), ctx.getBizType());
        if (tpl == null || tpl.getChannelId() == null) {
            logs.add(missingTemplateLog(ctx));
            return logs;
        }
        logs.addAll(dispatchWithTemplate(ctx, tpl, safeContacts));
        return logs;
    }

    /**
     * 按调用方已确定的模板行派发（事件中心按规则 templateId 加载后走此入口）。
     * 校验模板绑定实例 → 解析通道 → 族一致性 → 基线合并 → 单通道发送写日志，全程只发一次。
     */
    public List<NotificationLog> dispatchWithTemplate(MessageContext ctx, NotificationTemplate tpl,
                                                     List<NotificationContact> contacts) {
        List<NotificationLog> logs = new ArrayList<>();
        if (ctx == null) {
            // 无上下文无法落日志（baseLog 依赖 ctx 租户），直接返回空列表，避免 NPE
            return logs;
        }
        if (tpl == null || tpl.getChannelId() == null) {
            logs.add(missingTemplateLog(ctx));
            return logs;
        }
        List<NotificationContact> safeContacts = contacts == null ? List.of() : contacts;
        Long channelId = tpl.getChannelId();
        String family = tpl.getChannelType();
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
        NotificationTemplate merged = templateResolver.mergeWithBaseline(tpl);
        logs.add(dispatchOneChannelWithTemplate(ctx, safeContacts, ch, instanceType, channelId, null, merged));
        return logs;
    }

    /** 规则绑定模板缺失/失效等场景：落一条失败日志，不调用发送器。 */
    public NotificationLog recordFailure(MessageContext ctx, String errorMsg) {
        return failLog(ctx, null, null, errorMsg);
    }
```

3. `dispatchDirect`（156-183）中 `selectSceneTemplate(ctx.getTenantId(), ctx.getScene())` 改 `selectBoundTemplate(ctx.getTenantId(), ctx.getBizType())`；其余不变。
4. `baseLog`（350-358）中 `logEntry.setSceneCode(ctx.getScene())` 改 `logEntry.setBizType(ctx.getBizType())`。
5. `missingTemplateLog`（389-396）文案中 `ctx.getScene()` 改 `ctx.getBizType()`。
6. `dispatchOneChannelWithTemplate` 内两处 `ctx.getScene()`（223、232 行错误文案）改 `ctx.getBizType()`；其余发送/重试/快照逻辑不动。
7. 类注释中「手动通知」措辞更新为「规则触发与业务动作触发」。

- [ ] **Step 4: 运行测试确认通过（R17.4：隔离闭包，勿直接 `mvn test`）**

因 T6/T7/T10 红锥未清，完整 reactor 的 `mvn test -Dtest=MessageDispatchServiceTest` 会在主代码编译阶段失败；沿用 T4 的隔离 javac 闭包 + JUnit Platform Launcher 仅编译运行本测试类（排除 R17.3 红锥下游），命令形态参照 `task-4-test-run.log` 与 T4 报告 §4。另跑 `mvn -q compile` 存 `task-5-post-compile.log` 做错误锥归因。
Expected: 隔离 JUnit **14/14 全绿**（dispatchByBizType 4 个、dispatchWithTemplate 7 个含 null ctx 1 个、dispatchDirect 2 个、camelCase 别名 1 个；删除的 8 个旧用例不再存在）；`mvn compile` 中 T5 两路径 0 错误，其余错误全部落在 R17.3 锥内并逐行归因。

- [ ] **Step 5: 提交**

```bash
git -C "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support" add netsight-server/src/main/java/com/netsight/modules/alert/message/MessageDispatchService.java netsight-server/src/test/java/com/netsight/modules/alert/message/MessageDispatchServiceTest.java
git -C "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support" commit -m "refactor(notify): 派发收口为按规则模板单次发送，删除手动派发入口"
```

---

## Task 6: 规则模板绑定校验 + 模板删除保护（TDD）

> **【R19 拆分·T6 不实现】本 R15 增补（短信 spec 保存校验 6 用例）从 T6 拆出，作为 T6b 紧随 T6 评审通过后的独立提交；T6 仅做下方 Step1–6 逐字内容（规则绑定校验 + 模板 bizType/族/删除保护，4 文件）。T6b 派发时控制器另给基于真实 `SmsTemplateSpec`/`BizVariableRegistry` API 的逐字 brief。以下原文保留供 T6b 参考：**
>
> **R15 增补（D9，与本任务同提交或紧随其后）**：`NotificationTemplateService.addTemplate/updateTemplate` 在现有 bizType/族/渠道可用性校验之外，**新增短信 spec 保存校验**（复用 T4 新增的 `SmsTemplateSpec.from`，不新建解析器）：
> 1. 仅对 `channelType='sms'` 且 `specVersion=2`（或 renderSpecJson 非空）的行校验；wechat/pushplus 走各自既有字段校验，不套短信规则。
> 2. 行 `enabled=1`（启用）时 `providerTemplateCode` 必填，为空则拒绝保存并提示「短信供应商模板号未配置：请先在阿里云审核通过后填写 SMS_xxx，或先停用/存为待配置草稿」；`enabled=0` 草稿允许空号，保存时自动置 `needsConfig=1`（若调用方未显式传）。
> 3. `vars[]` 每项：`provider` 非空（供应商变量名）、`source` 非空且必须 ∈ `BizVariableRegistry.keys(templateCode)`（bizType 白名单），否则中文报错定位到第 N 行；`provider` 之间、`source` 之间均不得重复；`required` 缺省按 true 处理（与解析器一致）。
> 4. 未知 JSON 字段忽略（前向兼容），不报错；`vars` 为空数组时按「无映射」处理（启用行仍要求模板号，但不强制至少一个变量——验证码等单变量模板由前端保证，后端不额外拦截）。
> 5. 单测加到 `NotificationTemplateServiceTest`：启用缺号拒绝、草稿缺号可存且 needsConfig=1、source 越界拒绝、provider/source 重复拒绝、合法 spec 通过、wechat 行不受短信规则约束。
> 6. 校验只在保存时；**发送时**的必填缺失拦截仍在 `SmsMessageRenderer`（T4），两者口径一致但不互相替代。

**Files:**

- Modify: `alert/service/NotificationRuleService.java`
- Modify: `alert/service/NotificationTemplateService.java`
- Test: `alert/service/NotificationRuleServiceTest.java`（**已存在 160 行，整文件改造**）
- Test: `alert/service/NotificationTemplateServiceTest.java`（**已存在 222 行，在现有文件上改造**）

**Interfaces:**

- Consumes: Task 1 `BizTypeRegistry`；Task 2 `NotificationTemplateMapper.selectByIdIgnoreTenant`、`NotificationRule.templateId`。
- Produces: `NotificationRuleService.addRule/updateRule` 强制 `templateId` 有效；`NotificationTemplateService.deleteTemplate` 拒绝删除被规则引用/系统内置模板；`addTemplate/updateTemplate` 校验 bizType 与渠道族白名单。

- [ ] **Step 1: 整文件改造 `NotificationRuleServiceTest`（红）**

现有文件 160 行，含 3 个 scene 旧用例与 `@Mock MessageSceneMapper sceneMapper`。**整体替换为以下内容**（构造器 3 参 `ruleMapper, templateMapper, objectMapper`；`loginAs` helper 保留）：

```java
package com.netsight.modules.alert.service;

import com.netsight.common.exception.ServiceException;
import com.netsight.framework.security.LoginUser;
import com.netsight.modules.alert.entity.NotificationRule;
import com.netsight.modules.alert.entity.NotificationTemplate;
import com.netsight.modules.alert.mapper.NotificationRuleMapper;
import com.netsight.modules.alert.mapper.NotificationTemplateMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.ObjectMapper;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NotificationRuleServiceTest {

    @Mock
    private NotificationRuleMapper ruleMapper;

    @Mock
    private NotificationTemplateMapper templateMapper;

    private NotificationRuleService service;

    @BeforeEach
    void setUp() {
        service = new NotificationRuleService(ruleMapper, templateMapper, new ObjectMapper());
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    /** 构造租户 7 的 device_offline 规则；templateId 由用例指定。 */
    private NotificationRule rule(Long templateId) {
        NotificationRule rule = new NotificationRule();
        rule.setTenantId(7L);
        rule.setEventType("device_offline");
        rule.setTemplateId(templateId);
        rule.setEnabled(1);
        rule.setReceiverStrategyJson("{}");
        return rule;
    }

    /** 构造可通过绑定校验的模板：租户 7、device_offline、启用、已绑实例 3。 */
    private NotificationTemplate boundTemplate(Long id, Long tenantId, String code) {
        NotificationTemplate tpl = new NotificationTemplate();
        tpl.setId(id);
        tpl.setTenantId(tenantId);
        tpl.setTemplateCode(code);
        tpl.setEnabled(1);
        tpl.setChannelId(3L);
        return tpl;
    }

    @Test
    void addRuleRejectsMissingTemplateId() {
        NotificationRule rule = rule(null);

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.addRule(rule));

        assertEquals("请选择绑定的消息模板", exception.getMessage());
        verify(ruleMapper, never()).insert(any(NotificationRule.class));
    }

    @Test
    void addRuleRejectsTemplateOfOtherTenant() {
        when(templateMapper.selectByIdIgnoreTenant(9L, 7L))
                .thenReturn(boundTemplate(9L, 999L, "device_offline"));

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.addRule(rule(9L)));

        assertEquals("绑定的模板不存在或不属于当前租户", exception.getMessage());
        verify(ruleMapper, never()).insert(any(NotificationRule.class));
    }

    @Test
    void addRuleRejectsTemplateOfWrongBizType() {
        when(templateMapper.selectByIdIgnoreTenant(9L, 7L))
                .thenReturn(boundTemplate(9L, 7L, "order_dispatch"));

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.addRule(rule(9L)));

        assertEquals("规则只能绑定设备离线通知模板", exception.getMessage());
        verify(ruleMapper, never()).insert(any(NotificationRule.class));
    }

    @Test
    void addRuleRejectsDisabledTemplate() {
        NotificationTemplate tpl = boundTemplate(9L, 7L, "device_offline");
        tpl.setEnabled(0);
        when(templateMapper.selectByIdIgnoreTenant(9L, 7L)).thenReturn(tpl);

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.addRule(rule(9L)));

        assertEquals("绑定的模板已停用，请启用后再保存规则", exception.getMessage());
        verify(ruleMapper, never()).insert(any(NotificationRule.class));
    }

    @Test
    void addRuleRejectsUnboundTemplate() {
        NotificationTemplate tpl = boundTemplate(9L, 7L, "device_offline");
        tpl.setChannelId(null);
        when(templateMapper.selectByIdIgnoreTenant(9L, 7L)).thenReturn(tpl);

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.addRule(rule(9L)));

        assertEquals("绑定的模板未配置渠道实例", exception.getMessage());
        verify(ruleMapper, never()).insert(any(NotificationRule.class));
    }

    @Test
    void addRuleRejectsNonOfflineEventType() {
        NotificationRule rule = rule(9L);
        rule.setEventType("stock_low");

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.addRule(rule));

        assertEquals("当前仅支持设备离线通知规则", exception.getMessage());
        verify(ruleMapper, never()).insert(any(NotificationRule.class));
    }

    @Test
    void rejectsDuplicateEnabledRuleInSameTenant() {
        when(templateMapper.selectByIdIgnoreTenant(9L, 7L))
                .thenReturn(boundTemplate(9L, 7L, "device_offline"));
        when(ruleMapper.selectCount(any())).thenReturn(1L);

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.addRule(rule(9L)));

        assertEquals("该事件类型已存在启用规则", exception.getMessage());
        verify(ruleMapper, never()).insert(any(NotificationRule.class));
    }

    @Test
    void insertsValidRule() {
        when(templateMapper.selectByIdIgnoreTenant(9L, 7L))
                .thenReturn(boundTemplate(9L, 7L, "device_offline"));
        when(ruleMapper.selectCount(any())).thenReturn(0L);

        service.addRule(rule(9L));

        verify(ruleMapper).insert(any(NotificationRule.class));
    }

    @Test
    void updateRejectsCrossTenantAccess() {
        loginAs(1L, false);

        NotificationRule exist = new NotificationRule();
        exist.setId(43L);
        exist.setTenantId(7L);
        when(ruleMapper.selectById(43L)).thenReturn(exist);

        NotificationRule update = rule(9L);
        update.setId(43L);
        assertThrows(ServiceException.class, () -> service.updateRule(update));
        verify(ruleMapper, never()).updateById(any(NotificationRule.class));
    }

    @Test
    void updateExcludesSelfFromDuplicateCheck() {
        loginAs(7L, false);
        NotificationRule exist = new NotificationRule();
        exist.setId(43L);
        exist.setTenantId(7L);
        when(ruleMapper.selectById(43L)).thenReturn(exist);
        when(templateMapper.selectByIdIgnoreTenant(9L, 7L))
                .thenReturn(boundTemplate(9L, 7L, "device_offline"));
        when(ruleMapper.selectCount(any())).thenReturn(0L);

        NotificationRule update = rule(9L);
        update.setId(43L);
        service.updateRule(update);

        assertEquals(7L, update.getTenantId());
        verify(ruleMapper).updateById(update);
    }

    private void loginAs(Long tenantId, boolean superAdmin) {
        LoginUser user = new LoginUser();
        user.setTenantId(tenantId);
        user.setIsSuperAdmin(superAdmin);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, List.of()));
    }
}
```

注意：`updateRejectsCrossTenantAccess` 在 `checkTenantPermission` 处即抛（早于模板校验），故无需 templateMapper 桩；Mockito 严格模式下不要加多余桩。

- [ ] **Step 2: 运行确认失败**

Run: `cd "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support\netsight-server"; & "D:\DevTools\apache-maven-3.9.6\bin\mvn.cmd" -q test -Dtest=NotificationRuleServiceTest`
Expected: 编译失败或断言失败（当前无 templateId 校验）。

- [ ] **Step 3: 实现 `NotificationRuleService` 改造**

1. import 调整：删 `MessageScene/MessageSceneMapper`，加 `NotificationTemplate/NotificationTemplateMapper`、`BizTypeRegistry`。
2. 字段改为：

```java
    private final NotificationRuleMapper ruleMapper;
    private final NotificationTemplateMapper templateMapper;
    private final ObjectMapper objectMapper;
```

3. `addRule` 改为：

```java
    public void addRule(NotificationRule rule) {
        if (rule.getTenantId() == null) {
            rule.setTenantId(SecurityUtils.getTenantId());
        }
        validateEventType(rule.getEventType());
        validateTemplateBinding(rule.getTenantId(), rule.getTemplateId());
        validateDuplicateEnabled(rule.getTenantId(), rule.getEventType(), null);
        if (rule.getEnabled() == null) {
            rule.setEnabled(1);
        }
        ruleMapper.insert(rule);
    }
```

4. `updateRule` 中 `validateScene(rule.getSceneCode())` 替换为：

```java
        validateEventType(rule.getEventType());
        Long effectiveTenant = rule.getTenantId() != null ? rule.getTenantId() : exist.getTenantId();
        validateTemplateBinding(effectiveTenant, rule.getTemplateId());
        validateDuplicateEnabled(effectiveTenant, rule.getEventType(), rule.getId());
```

（保留其后 `rule.setTenantId(exist.getTenantId())` 防越权。）

5. 删除 `validateScene`（161-169 行，add/update 改写后无调用）并新增 `validateEventType`、`validateTemplateBinding`（见下）。**【R18 裁决·覆盖原“保留 parseCondition”】本任务直接删除 `parseCondition`（146-156 行）**：它引用 T2 已删除的 `rule.getConditionJson()`，保留则 NotificationRuleService 自身仍有 2 条编译错误、T6“自身文件 0 错误”闸失效；删除后 EventCenterService.`matchCondition` 会多 1 条 `parseCondition` 找不到的错误，该文件本就在 T7 红锥内（T7 Step2 删 matchCondition/conditionValue 时一并收口），不改变红构建状态。删除后 `TypeReference/Map` import 若仅 parseContactIds 使用则保留（parseContactIds 仍用），以编译告警为准清理。

```java
    /** v6 仅允许设备离线事件规则。 */
    private void validateEventType(String eventType) {
        if (!BizTypeRegistry.DEVICE_OFFLINE.equals(eventType)) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "当前仅支持设备离线通知规则");
        }
    }

    /** 规则必须绑定本租户、启用、已绑渠道实例的 device_offline 模板。 */
    private void validateTemplateBinding(Long tenantId, Long templateId) {
        if (templateId == null) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "请选择绑定的消息模板");
        }
        if (tenantId == null) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "无法确定规则所属租户");
        }
        // R12：selectByIdIgnoreTenant 为两参 (id, tenantId)，SQL 显式带租户等值；调用方仍校验返回行
        NotificationTemplate tpl = templateMapper.selectByIdIgnoreTenant(templateId, tenantId);
        if (tpl == null || !tenantId.equals(tpl.getTenantId())) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "绑定的模板不存在或不属于当前租户");
        }
        if (!BizTypeRegistry.DEVICE_OFFLINE.equals(tpl.getTemplateCode())) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "规则只能绑定设备离线通知模板");
        }
        if (tpl.getEnabled() == null || tpl.getEnabled() != 1) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "绑定的模板已停用，请启用后再保存规则");
        }
        if (tpl.getChannelId() == null) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "绑定的模板未配置渠道实例");
        }
    }
```

6. `parseContactIds`、`validateDuplicateEnabled`、`checkTenantPermission` 原样保留。

- [ ] **Step 4: 模板服务加 bizType/族校验与删除保护**

`NotificationTemplateService` 字段区末尾（38 行 `notifyChannelService` 之后）新增 `private final NotificationRuleMapper ruleMapper;`（Lombok 构造器第 4 参；import `com.netsight.modules.alert.entity.NotificationRule`、`com.netsight.modules.alert.mapper.NotificationRuleMapper`）。

1. `addTemplate`（63-80 行）：在第 66 行 channelId 非空校验之后、第 67 行 `validateWechatContent` 之前插入（先过业务/族白名单，再做微信 JSON 校验，保证现有 4 个 JSON 用例仍在 JSON 校验处抛错）：

```java
        validateBizTypeAndFamily(template.getTemplateCode(), template.getChannelType());
```

2. `updateTemplate`（85-112 行）按以下顺序精确改造（注意真实代码中 `channelType` 局部变量在 108-109 行才声明，而 `assertChannelUsable` 在 107 行，不能在 107 行前直接引用它）：
   - 在 97-98 行 `effectiveCode` 块之后**立即**新增 effectiveChannelType 与系统内置保护：

```java
        String effectiveChannelType = StringUtils.hasText(template.getChannelType())
                ? template.getChannelType() : exist.getChannelType();
        // 系统内置模板（login_code）：编码与渠道族锁定，防止改坏登录短信链路
        if (BizTypeRegistry.isSystemBuiltin(effectiveCode)) {
            if (!exist.getTemplateCode().equals(effectiveCode)) {
                throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "系统内置模板编码不可修改");
            }
            if (!exist.getChannelType().equals(effectiveChannelType)) {
                throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "系统内置模板渠道类型不可修改");
            }
        }
        validateBizTypeAndFamily(effectiveCode, effectiveChannelType);
```

   - 107 行 `assertChannelUsable(template.getChannelId(), exist.getTenantId())` 保持不动；
   - 删除原 108-109 行的 `String channelType = ...` 声明（已被 effectiveChannelType 取代），把 110 行改为 `validateWechatContent(effectiveChannelType, template.getContent());`。

3. `deleteTemplate` 在 `checkTenantPermission` 后、`deleteById` 前加：

```java
        if (BizTypeRegistry.isSystemBuiltin(exist.getTemplateCode())) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "系统内置模板不可删除");
        }
        Long bound = ruleMapper.selectCount(new LambdaQueryWrapper<NotificationRule>()
                .eq(NotificationRule::getTemplateId, id));
        if (bound != null && bound > 0) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(),
                    "该模板已被通知规则绑定，请先解除规则绑定后再删除");
        }
```

4. 新增私有方法：

```java
    /** 业务类型必须在白名单；渠道族必须是该业务允许的族。 */
    private void validateBizTypeAndFamily(String templateCode, String channelType) {
        if (!BizTypeRegistry.isSupported(templateCode)) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(), "不支持的模板业务类型: " + templateCode);
        }
        if (!StringUtils.hasText(channelType)
                || !BizTypeRegistry.allowedFamilies(templateCode).contains(channelType)) {
            throw new ServiceException(ResultCode.PARAM_ERROR.getCode(),
                    "模板渠道类型[" + channelType + "]不被业务类型[" + templateCode + "]允许");
        }
    }
```

注意：现有 `addTemplate/updateTemplate` 的 `(tenantId,templateCode)` 唯一性校验保持不变（D1：同租户同业务至多一行）。

- [ ] **Step 5: 改造 `NotificationTemplateServiceTest` 并运行**

现有文件 222 行，在其上改造（不要新建文件）：

1. import 增加 `com.netsight.modules.alert.entity.NotificationRule`、`com.netsight.modules.alert.mapper.NotificationRuleMapper`、`static org.mockito.Mockito.verify`（已有）、`static org.mockito.Mockito.never`（已有）。
2. 新增 mock 字段并改构造器（45-46 行）：

```java
    @Mock
    private NotificationRuleMapper ruleMapper;

    // setUp 内：
    service = new NotificationTemplateService(
            templateMapper, JsonMapper.builder().build(), notifyChannelService, ruleMapper);
```

3. helper `wechatTemplate`（54-62 行）第 59 行 `"tpl_device_offline"` 改 `"device_offline"`。
4. 全文件 5 处旧编码替换：146、176、207 行 `tpl_device_offline`→`device_offline`；184 行 `tpl_order_dispatch`→`order_dispatch`；215 行 `tpl_device_offline`→`device_offline`。
5. 现有 8 个用例的断言与桩**全部保留**（新校验顺序已核对兼容：4 个微信 JSON 用例在 bizType/族校验通过后仍于 JSON 校验处抛错；`updateTemplateLocksExistingTenantBeforeChannelValidation` 的 update 不带 templateCode，effectiveCode 回落 exist 的 device_offline，默认 selectCount 返回 0L，无需补桩）。
6. 在类末尾追加以下 6 个用例（`loginAs` helper 可参照本文件 135-139 行内联写法或抽成私有方法）：

```java
    @Test
    void rejectsUnsupportedBizTypeOnAdd() {
        NotificationTemplate template = wechatTemplate(VALID_WECHAT_CONTENT);
        template.setTemplateCode("stock_low");

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.addTemplate(template));

        assertEquals("不支持的模板业务类型: stock_low", exception.getMessage());
        verify(templateMapper, never()).insert(any(NotificationTemplate.class));
    }

    @Test
    void rejectsFamilyNotAllowedForBizType() {
        NotificationTemplate template = wechatTemplate(VALID_WECHAT_CONTENT);
        template.setTemplateCode("login_code"); // login_code 仅允许 sms

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.addTemplate(template));

        assertEquals("模板渠道类型[wechat]不被业务类型[login_code]允许", exception.getMessage());
    }

    @Test
    void deleteRejectsBuiltinLoginCodeTemplate() {
        loginAs(1L, false);
        NotificationTemplate exist = new NotificationTemplate();
        exist.setId(1L);
        exist.setTenantId(1L);
        exist.setTemplateCode("login_code");
        exist.setChannelType("sms");
        when(templateMapper.selectById(1L)).thenReturn(exist);

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.deleteTemplate(1L));

        assertEquals("系统内置模板不可删除", exception.getMessage());
        verify(templateMapper, never()).deleteById(any());
    }

    @Test
    void deleteRejectsTemplateBoundByRule() {
        loginAs(7L, false);
        NotificationTemplate exist = new NotificationTemplate();
        exist.setId(43L);
        exist.setTenantId(7L);
        exist.setTemplateCode("device_offline");
        exist.setChannelType("wechat");
        when(templateMapper.selectById(43L)).thenReturn(exist);
        when(ruleMapper.selectCount(any())).thenReturn(1L);

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.deleteTemplate(43L));

        assertEquals("该模板已被通知规则绑定，请先解除规则绑定后再删除", exception.getMessage());
        verify(templateMapper, never()).deleteById(any());
    }

    @Test
    void deleteAllowsUnboundTemplate() {
        loginAs(7L, false);
        NotificationTemplate exist = new NotificationTemplate();
        exist.setId(43L);
        exist.setTenantId(7L);
        exist.setTemplateCode("device_offline");
        exist.setChannelType("wechat");
        when(templateMapper.selectById(43L)).thenReturn(exist);
        when(ruleMapper.selectCount(any())).thenReturn(0L);

        service.deleteTemplate(43L);

        verify(templateMapper).deleteById(43L);
    }

    @Test
    void updateRejectsChangingBuiltinTemplateFamily() {
        loginAs(1L, false);
        NotificationTemplate exist = new NotificationTemplate();
        exist.setId(1L);
        exist.setTenantId(1L);
        exist.setTemplateCode("login_code");
        exist.setChannelType("sms");
        exist.setChannelId(3L);
        when(templateMapper.selectById(1L)).thenReturn(exist);

        NotificationTemplate update = new NotificationTemplate();
        update.setId(1L);
        update.setChannelType("wechat");
        update.setChannelId(3L);

        ServiceException exception = assertThrows(ServiceException.class,
                () -> service.updateTemplate(update));

        assertEquals("系统内置模板渠道类型不可修改", exception.getMessage());
        verify(templateMapper, never()).updateById(any(NotificationTemplate.class));
    }
```

（`updateRejectsChangingBuiltinTemplateCode` 与 family 用例同构：update 设 `templateCode("device_offline")`、channelType 保持 sms，断言「系统内置模板编码不可修改」；可按需补第 7 个用例。）

Run（**R20：红锥未清，禁止直接 `mvn test`**——完整 reactor 主源码被 EventCenterService/WorkOrderNotifier/InspectionNotifier 阻断；沿用 T4/T5 隔离 javac 闭包 + JUnit Platform Launcher，仅编译运行这两个测试类，闭包排除 T7/T10 红锥下游，NotificationRuleService/NotificationTemplateService 本任务已修好须纳入闭包；命令范本见 task-5-report.md §3 与 task-5-test-run.log）：
Expected: 隔离 JUnit **Rule 10 + Template 14 全绿**（Rule 逐字代码块实为 10 个 `@Test`：add 8 + update 2，prose 所写“11 用例”为笔误，以代码块为准；Template=既有 8 + 新增 6；无 UnnecessaryStubbing 失败）；另跑 `mvn -q compile` 存 `task-6-post-compile.log`，去重后剩余错误只允许在 EventCenterService（含 R18 新增的 matchCondition→parseCondition 1 条，共 4 条）、WorkOrderNotifier:81、InspectionNotifier:78；T6 4 路径 0 错误。

- [ ] **Step 6: 提交**

```bash
git -C "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support" add netsight-server/src/main/java/com/netsight/modules/alert/service/NotificationRuleService.java netsight-server/src/main/java/com/netsight/modules/alert/service/NotificationTemplateService.java netsight-server/src/test/java/com/netsight/modules/alert/service/NotificationRuleServiceTest.java netsight-server/src/test/java/com/netsight/modules/alert/service/NotificationTemplateServiceTest.java
git -C "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support" commit -m "feat(notify): 规则强制绑定有效模板，模板删除增加引用保护"
```

---

## Task 7: EventCenterService 重写（归一化 + 规则模板单次派发，删手动发送）

**Files:**

- Modify: `netsight-server/src/main/java/com/netsight/modules/alert/service/EventCenterService.java`
- Test: `netsight-server/src/test/java/com/netsight/modules/alert/service/EventCenterServiceReceiveEventTest.java`

**Interfaces:**

- Consumes: Task 1 `BizTypeRegistry`、Task 2 `NotificationTemplateMapper.selectByIdIgnoreTenant`、Task 5 `MessageDispatchService.dispatchWithTemplate/recordFailure`、Task 6 `NotificationRule.templateId`。
- Produces: `asyncProcess` 仅处理 `device_offline`（含 `gateway_offline` 归一化）；按 `rule.templateId` 加载模板并单次派发；删除 `manualEvent/dispatchManual/buildManualContext/resolveScene/matchCondition/conditionValue/EVENT_SCENE_MAP`。

- [ ] **Step 1: 字段与 import**

1. import 增加：
   - `com.netsight.modules.alert.entity.NotificationTemplate`
   - `com.netsight.modules.alert.mapper.NotificationTemplateMapper`
   - `com.netsight.modules.alert.message.BizTypeRegistry`
2. 删除 `EVENT_SCENE_MAP` 常量（62-74 行，含其 javadoc）。
3. 在字段区**最后**（`selfProvider` 之后）新增，保证 Lombok 构造器只在末尾追加参数：

```java
    /** 规则绑定模板加载（异步线程无租户上下文，使用 @InterceptorIgnore 方法并显式校验租户） */
    private final NotificationTemplateMapper templateMapper;
```

- [ ] **Step 2: 删除手动发送与条件匹配方法**

整段删除以下方法（行号基于 HEAD，漂移时按方法签名定位）：

- `manualEvent(...)`（134-156 行，含 javadoc）
- `dispatchManual(...)`（251-274 行）
- `buildManualContext(...)`（276-294 行）
- `resolveScene(...)`（296-309 行）
- `matchCondition(...)`（311-327 行）
- `conditionValue(...)`（329-353 行）

另在本步**同步删除 `NotificationRuleService.parseCondition`（146-156 行）**：它的唯一调用方就是本步删除的 `matchCondition`；Task 6 已特意保留它到本步，避免 T6 验证时主代码编译断裂。删除后若 `NotificationRuleService` 出现未使用 import（如 `ObjectMapper` 仍被 parseContactIds 使用则保留），以编译告警为准清理。

删除后检查 import：`java.util.Map` 仍被 `buildVars`/WS 广播使用，保留；若出现未使用 import（如 `TypeReference` 仍被 `buildVars` 使用则保留），以 IDE/编译告警为准清理。

- [ ] **Step 3: 重写 `asyncProcess`**

把 161-249 行整个方法替换为：

```java
    /**
     * 异步处理事件：恢复清键 → 业务类型归一化 → 规则匹配 → 模板校验 → 去重 → 按规则模板单次派发 → 状态回写
     */
    @Async("eventExecutor")
    public void asyncProcess(Long eventId) {
        EventRecord event = eventMapper.selectById(eventId);
        if (event == null) {
            return;
        }
        try {
            // 0. 发布告警事件（业务模块联动：工单自动生成 / 设备恢复归档等）
            try {
                eventPublisher.publishEvent(new AlertEvent(event));
            } catch (Exception e) {
                log.error("发布告警事件异常 eventId={}: {}", eventId, e.getMessage());
            }

            // 0.5 设备/网关恢复事件：清除该设备离线去重键，确保"恢复后再离线"能再次通知
            if (("device_recovered".equals(event.getEventType())
                    || "gateway_recovered".equals(event.getEventType()))
                    && StringUtils.hasText(event.getBizId())) {
                try {
                    redisTemplate.delete(DEDUP_KEY_PREFIX + event.getBizId() + ":" + BizTypeRegistry.DEVICE_OFFLINE);
                    // 兼容旧版本遗留的外线异常去重键（一次性清理，新链路不再写入）
                    redisTemplate.delete(DEDUP_KEY_PREFIX + event.getBizId() + ":device_line_abnormal");
                    // 兼容旧版本 gateway_offline 原始事件类型键（旧代码用 event.getEventType() 拼键，
                    // 网关离线事件旧键为 :gateway_offline；新链路统一写 :device_offline）
                    redisTemplate.delete(DEDUP_KEY_PREFIX + event.getBizId() + ":gateway_offline");
                    log.info("事件[{}]设备恢复，已清除离线去重键 bizId={}", eventId, event.getBizId());
                } catch (Exception e) {
                    log.warn("清除去重键失败 bizId={}: {}", event.getBizId(), e.getMessage());
                }
            }

            EventRecord update = new EventRecord();
            update.setId(eventId);
            update.setStatus("processing");
            eventMapper.updateById(update);

            // 1. 业务类型归一化：仅设备离线（含网关离线）进入规则匹配；其余事件只入库不发送
            String bizType = BizTypeRegistry.bizTypeOf(event.getEventType());
            if (bizType == null) {
                markEvent(eventId, "sent", null, null);
                log.info("事件[{}]{}不属于通知业务类型，仅记录不发送", eventId, event.getEventType());
                return;
            }

            // 2. 规则匹配：租户内启用规则，event_type 与归一化业务类型相等（v6 无条件匹配）
            List<NotificationRule> rules = ruleService.listEnabledRules(event.getTenantId());
            List<NotificationRule> matched = rules.stream()
                    .filter(r -> bizType.equals(r.getEventType()))
                    .toList();
            if (matched.isEmpty()) {
                markEvent(eventId, "sent", null, null);
                log.info("事件[{}]{}无匹配路由规则，仅记录不发送", eventId, event.getEventType());
                return;
            }
            NotificationRule rule = matched.get(0);

            // 3. 先校验规则绑定模板（失效则落失败日志，不写去重键，便于管理员修复后重试）
            MessageContext ctx = buildMessageContext(event, bizType);
            NotificationTemplate template = rule.getTemplateId() == null ? null
                    : templateMapper.selectByIdIgnoreTenant(rule.getTemplateId(), event.getTenantId()); // R12 两参
            if (!isUsableBoundTemplate(template, event.getTenantId())) {
                String reason = "规则绑定的模板不存在、跨租户、已停用或未配置渠道实例";
                dispatchService.recordFailure(ctx, reason);
                markEvent(eventId, "failed", rule.getId(), rule.getRuleName());
                log.warn("事件[{}]规则[{}]绑定模板失效：{}", eventId, rule.getId(), reason);
                return;
            }

            // 4. 解析接收人（异步线程无租户上下文，显式带事件租户防跨租户）
            List<Long> contactIds = ruleService.parseContactIds(rule);
            List<NotificationContact> contacts = contactService.resolveContacts(contactIds, event.getTenantId());

            // 5. 去重限流：同一 biz_id + 业务类型 24h 内只发送一次
            boolean deduped = false;
            if (StringUtils.hasText(event.getBizId())) {
                String dedupKey = DEDUP_KEY_PREFIX + event.getBizId() + ":" + bizType;
                Boolean first = redisTemplate.opsForValue().setIfAbsent(dedupKey, "1", DEDUP_TTL);
                deduped = first != null && !first;
            }
            if (deduped) {
                markEvent(eventId, "sent", rule.getId(), rule.getRuleName());
                log.info("事件[{}]命中去重（bizId={} 24小时内已发送），跳过发送", eventId, event.getBizId());
                return;
            }

            // 6. 按规则绑定的模板行单次派发（D1：规则→模板→渠道 1:1:1，不遍历多模板）
            List<NotificationLog> logs = dispatchService.dispatchWithTemplate(ctx, template, contacts);

            // 7. 状态回写
            long failCount = logs.stream().filter(l -> l.getSuccess().equals(0)).count();
            String status = failCount == 0 ? "sent" : (failCount == logs.size() ? "failed" : "part_failed");
            markEvent(eventId, status, rule.getId(), rule.getRuleName());
            log.info("事件[{}]{}处理完成，发送日志{}条，失败{}条",
                    eventId, event.getEventType(), logs.size(), failCount);

            // 8. 实时推送：新告警事件广播（大屏/告警中心实时刷新）
            try {
                PushWebSocketHandler.broadcast("event", Map.of(
                        "eventId", eventId, "eventType", event.getEventType(),
                        "severity", event.getSeverity() == null ? "" : event.getSeverity(),
                        "deviceName", event.getDeviceName() == null ? "" : event.getDeviceName(),
                        "deviceIp", event.getDeviceIp() == null ? "" : event.getDeviceIp(),
                        "status", status, "content", event.getContent() == null ? "" : event.getContent()));
            } catch (Exception ignored) {
                // 推送失败不影响主流程
            }
        } catch (Exception e) {
            log.error("事件[{}]异步处理异常: {}", eventId, e.getMessage(), e);
            markEvent(eventId, "failed", null, null);
        }
    }

    /** 规则绑定模板必须：存在、同租户、启用、已绑渠道实例、业务类型为 device_offline。 */
    private boolean isUsableBoundTemplate(NotificationTemplate tpl, Long tenantId) {
        return tpl != null
                && tenantId != null && tenantId.equals(tpl.getTenantId())
                && tpl.getEnabled() != null && tpl.getEnabled() == 1
                && tpl.getChannelId() != null
                && BizTypeRegistry.DEVICE_OFFLINE.equals(tpl.getTemplateCode());
    }
```

- [ ] **Step 4: `buildMessageContext` 参数改名并补 `severity_text`**

把 `private MessageContext buildMessageContext(EventRecord event, String scene)` 改为 `(EventRecord event, String bizType)`，方法体内 `MessageContext.builder(scene, ...)` 改 `MessageContext.builder(bizType, ...)`；其余变量组装逻辑（含 `device_location` 别名过滤）不动。

`buildVars`（358-382 行）只 put 了原始 `severity`（warning/critical/info 英文码），而 `BizVariableRegistry` 的 device_offline 变量含 `severity_text`（中文级别文案，可选变量）。在 `buildMessageContext` 的 `vars.forEach(...)` 之后、`return builder.build()` 之前补一行（`severity_text` 不进 `buildVars`，避免影响其他调用方——该方法仅本类使用，也可直接加在 buildVars 内，二选一）：

```java
        builder.put("severity_text", severityText(event.getSeverity()));
```

并新增私有映射方法（未知值原样透传，空值给空串）：

```java
    /** 告警级别英文码 → 中文文案（模板 {{severity_text}} 占位符使用）。 */
    private String severityText(String severity) {
        if (severity == null) {
            return "";
        }
        return switch (severity) {
            case "critical" -> "严重";
            case "warning" -> "警告";
            case "info" -> "信息";
            default -> severity;
        };
    }
```

（`severity_text` 在注册表中为可选变量，不补不会阻断短信发送，但模板引用该占位符时会渲染为空。）

- [ ] **Step 5: 改造测试 `EventCenterServiceReceiveEventTest`**

1. import 补充：`com.netsight.modules.alert.entity.NotificationTemplate`、`com.netsight.modules.alert.mapper.NotificationTemplateMapper`、`org.springframework.data.redis.core.ValueOperations`、`java.time.Duration`、`static org.mockito.ArgumentMatchers.anyString`、`static org.mockito.Mockito.lenient`、`static org.mockito.Mockito.atMost`；删除仅被 manual 用例使用的 `static org.mockito.ArgumentMatchers.eq`（若编译提示未使用）。
2. **构造器调用共两处**（manual 用例整段删除后；原 90-92 行第三处在被删用例内）：
   - `asyncProcessRunsAfterTransactionCommit`（49-51 行）：先声明 `NotificationTemplateMapper templateMapper = mock(NotificationTemplateMapper.class);`，构造末尾追加第 11 参 `templateMapper`；
   - `runAsyncProcess` helper（177-179 行）：同样追加。
3. 删除 `manualEventRoutesToUnifiedDispatch`（76-107 行）。
4. 删除 `stockLowEventRoutesToDispatchBySceneWithMappedScene`、`orderDispatchEventRoutesToDispatchBySceneWithMappedScene`、`ruleSceneCodeOverridesEventTypeMapping`、`unknownEventTypeFallsBackToManualScene` 四个用例（109-135 行）。
5. `rule(...)` 辅助方法（147-154 行）改为：

```java
    private NotificationRule rule(Long templateId, String eventType) {
        NotificationRule rule = new NotificationRule();
        rule.setId(3L);
        rule.setTenantId(7L);
        rule.setEventType(eventType);
        rule.setTemplateId(templateId);
        return rule;
    }
```

6. 用以下内容替换原 `runAsyncProcess` helper（157-185 行）并新增 `AsyncResult` 结果对象与 `boundOfflineTemplate()`。**关键**：redisTemplate/dispatchService 都是 helper 内局部 mock，测试方法拿不到，故 helper 返回 `AsyncResult`（含捕获的 ctx 与 dispatchService mock），由各用例自行 verify；共享桩一律 `lenient()`，避免提前 return 的用例因未使用桩报 UnnecessaryStubbingException；redis `opsForValue` 仅在事件带 bizId 时桩（去重分支才访问）：

```java
    /** helper 装配结果：ctx 为派发捕获的上下文（未派发时为 null），dispatch 为局部 mock 供断言。 */
    private static class AsyncResult {
        final MessageContext ctx;
        final MessageDispatchService dispatch;
        AsyncResult(MessageContext ctx, MessageDispatchService dispatch) {
            this.ctx = ctx;
            this.dispatch = dispatch;
        }
    }

    /** 默认：模板可用、去重未命中。 */
    private AsyncResult runAsyncProcess(EventRecord event, NotificationRule rule) {
        return runAsyncProcess(event, rule, false, boundOfflineTemplate());
    }

    /** dedupHit=true 模拟 24h 内已发送（setIfAbsent 返回 false）。 */
    private AsyncResult runAsyncProcess(EventRecord event, NotificationRule rule, boolean dedupHit) {
        return runAsyncProcess(event, rule, dedupHit, boundOfflineTemplate());
    }

    /** 全参：template 传 null 模拟规则绑定模板缺失。 */
    private AsyncResult runAsyncProcess(EventRecord event, NotificationRule rule,
                                         boolean dedupHit, NotificationTemplate template) {
        EventRecordMapper eventMapper = mock(EventRecordMapper.class);
        NotificationRuleService ruleService = mock(NotificationRuleService.class);
        NotificationLogService logService = mock(NotificationLogService.class);
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);
        ObjectMapper objectMapper = mock(ObjectMapper.class);
        SysTenantMapper tenantMapper = mock(SysTenantMapper.class);
        NotificationContactService contactService = mock(NotificationContactService.class);
        MessageDispatchService dispatchService = mock(MessageDispatchService.class);
        NotificationTemplateMapper templateMapper = mock(NotificationTemplateMapper.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<EventCenterService> selfProvider = mock(ObjectProvider.class);

        lenient().when(eventMapper.selectById(event.getId())).thenReturn(event);
        lenient().when(ruleService.listEnabledRules(7L)).thenReturn(List.of(rule));
        lenient().when(ruleService.parseContactIds(rule)).thenReturn(List.of());
        lenient().when(contactService.resolveContacts(anyList(), anyLong())).thenReturn(List.of());
        lenient().when(templateMapper.selectByIdIgnoreTenant(anyLong(), anyLong())).thenReturn(template); // R12 两参
        lenient().when(dispatchService.dispatchWithTemplate(
                any(MessageContext.class), any(NotificationTemplate.class), anyList()))
                .thenReturn(List.of());

        if (event.getBizId() != null && !event.getBizId().isBlank()) {
            @SuppressWarnings("unchecked")
            ValueOperations<String, String> ops = mock(ValueOperations.class);
            when(redisTemplate.opsForValue()).thenReturn(ops);
            when(ops.setIfAbsent(anyString(), anyString(), any(Duration.class)))
                    .thenReturn(!dedupHit);
        }

        EventCenterService service = new EventCenterService(eventMapper, ruleService,
                logService, redisTemplate, eventPublisher, objectMapper, tenantMapper, contactService,
                dispatchService, selfProvider, templateMapper);
        service.asyncProcess(event.getId());

        ArgumentCaptor<MessageContext> captor = ArgumentCaptor.forClass(MessageContext.class);
        // atMost(1)：未发生派发（去重命中/模板缺失/不支持类型）时不抛错，captor 无值返回 null，
        // 由各用例自行 verify never/recordFailure；发生派发时捕获 ctx。
        verify(dispatchService, atMost(1)).dispatchWithTemplate(
                captor.capture(), any(NotificationTemplate.class), anyList());
        return new AsyncResult(captor.getValue(), dispatchService);
    }

    private NotificationTemplate boundOfflineTemplate() {
        NotificationTemplate tpl = new NotificationTemplate();
        tpl.setId(55L);
        tpl.setTenantId(7L);
        tpl.setTemplateCode("device_offline");
        tpl.setChannelType("sms");
        tpl.setChannelId(100L);
        tpl.setEnabled(1);
        return tpl;
    }
```

7. 新增以下 4 个用例（直接粘贴；`matchedEvent` helper 保持不变，它不设 bizId）：

```java
    @Test
    void gatewayOfflineNormalizesAndMatchesDeviceOfflineRule() {
        EventRecord event = matchedEvent("gateway_offline");
        AsyncResult result = runAsyncProcess(event, rule(55L, "device_offline"));

        assertEquals("device_offline", result.ctx.getBizType());
        verify(result.dispatch).dispatchWithTemplate(
                any(MessageContext.class), any(NotificationTemplate.class), anyList());
    }

    @Test
    void unsupportedEventTypeNeverDispatches() {
        EventRecord event = matchedEvent("device_recovered");
        AsyncResult result = runAsyncProcess(event, rule(55L, "device_offline"));

        assertNull(result.ctx);
        verify(result.dispatch, never()).dispatchWithTemplate(
                any(MessageContext.class), any(NotificationTemplate.class), anyList());
        verify(result.dispatch, never()).recordFailure(any(MessageContext.class), anyString());
    }

    @Test
    void missingBoundTemplateWritesFailureLogAndNeverSends() {
        EventRecord event = matchedEvent("device_offline");
        AsyncResult result = runAsyncProcess(event, rule(55L, "device_offline"), false, null);

        assertNull(result.ctx);
        verify(result.dispatch).recordFailure(any(MessageContext.class), anyString());
        verify(result.dispatch, never()).dispatchWithTemplate(
                any(MessageContext.class), any(NotificationTemplate.class), anyList());
    }

    @Test
    void dedupHitSkipsDispatch() {
        EventRecord event = matchedEvent("device_offline");
        event.setBizId("DEDUP-1");
        AsyncResult result = runAsyncProcess(event, rule(55L, "device_offline"), true);

        assertNull(result.ctx);
        verify(result.dispatch, never()).dispatchWithTemplate(
                any(MessageContext.class), any(NotificationTemplate.class), anyList());
    }
```

（补 import `static org.junit.jupiter.api.Assertions.assertNull`。`gateway_offline` 事件无 bizId，不走去重；`device_recovered` 无 bizId 时恢复块不触发，bizType 归一为 null 后提前返回。）

8. 保留 `asyncProcessRunsAfterTransactionCommit`（仅构造器追加第 11 参 templateMapper，断言不变）。
9. 若 `EventCenterService` 其他测试（如 `AlertPushService` 相关）因构造器参数编译失败，按编译错误在对应 `new EventCenterService(...)` 末尾补 `templateMapper` mock。

- [ ] **Step 6: 运行测试**

Run: `cd "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support\netsight-server"; & "D:\DevTools\apache-maven-3.9.6\bin\mvn.cmd" -q test -Dtest=EventCenterServiceReceiveEventTest`
Expected: PASS。若 `EventCenterService` 其他调用方（如 `AlertPushService` 之外的测试）因构造器参数编译失败，按编译错误在对应 `new EventCenterService(...)` 末尾补 `templateMapper` mock。

- [ ] **Step 7: 提交**

```bash
git -C "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support" add netsight-server/src/main/java/com/netsight/modules/alert/service/EventCenterService.java netsight-server/src/test/java/com/netsight/modules/alert/service/EventCenterServiceReceiveEventTest.java
git -C "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support" commit -m "refactor(notify): 事件中心按规则模板单次派发，删除手动发送与条件匹配"
```

---

## Task 8: 三个 Controller 裁剪（删手动/测试/scenes，新增 biz-variables）

**Files:**

- Modify: `alert/controller/AlertEventController.java`
- Modify: `alert/controller/NotifyChannelController.java`
- Modify: `alert/controller/NotificationTemplateController.java`

- [ ] **Step 1: `AlertEventController` 删手动发送**

1. 删除 `manual(...)` 方法（60-89 行）、`castStringList`（91-97）、`castLongList`（99-115）。
2. 删除字段 `private final NotifyChannelMapper notifyChannelMapper;`（30 行）及 import：`NotifyChannel`、`NotifyChannelMapper`、`SecurityUtils`、`java.util.List`、`java.util.Map`、`com.netsight.framework.aspectj.Log`、`com.netsight.framework.aspectj.RateLimit`（删除后以编译告警为准，保留仍被 list/operationLog 使用的 import）。
3. 类注释保留「事件中心控制器（告警中心 - 事件记录）」。

- [ ] **Step 2: `NotifyChannelController` 删测试端点**

1. 删除 `test(...)` 方法（86-99 行，含 javadoc 与 `@PostMapping("/{id}/test")`）。
2. 类 javadoc 第 18 行「渠道实例 CRUD + 渠道类型元数据（动态表单）+ 测试发送」改为「渠道实例 CRUD + 渠道类型元数据（动态表单）」。
3. `options()` 方法注释「规则/手动发送选渠道实例用」改为「规则/模板绑定渠道实例下拉用」。

- [ ] **Step 3: `NotificationTemplateController` 加业务变量端点（R16：删字典端点已前移 T4）**

> **R16（2026-12-10 裁决）**：本步第 1 项「删除 `scenes()`/`variables()` 与 `MessageScene`/`MessageVariable` import」已在 **T4 Step 6.5** 提前完成（T4 删 service 字典方法后 controller 成为唯一调用方，为保 T4 编译闸而前移）。T8 派发时先 Read 该控制器确认两端点与 import 已不存在；若仍在则补删。**T8 本步只做下面第 2、3 项（新增 `/biz-variables`）**，不要重复删除、不要回退 T4 改动。

1. ~~删除 `scenes()`（78-85 行）与 `variables(...)`（87-94 行）；删除 import `MessageScene`、`MessageVariable`。~~ **已由 T4 Step 6.5 完成（R16）。**
2. 新增 import：`com.netsight.modules.alert.message.BizVariableRegistry`、`java.util.List`（若已删则重新加）。
3. 在 `preview` 端点之前新增：

```java
    /**
     * 业务类型变量元数据（模板变量面板数据源，替代 message_variable 字典表）
     */
    @PreAuthorize("hasRole('super_admin') or hasAuthority('alert:template:list')")
    @GetMapping("/biz-variables")
    public R<List<BizVariableRegistry.VariableDef>> bizVariables(@RequestParam String bizType) {
        return R.ok(BizVariableRegistry.variables(bizType));
    }
```

4. `preview` 端点保持不变（请求体 `MessagePreviewRequest` 已在 Task 4 改 `bizType`）；`dictionaryService` 字段保留（Task 4 后仅承担 preview）。

- [ ] **Step 4: 编译验证（允许与 Task 9-11 一起在 Task 12 全绿）**

Run: `cd "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support\netsight-server"; & "D:\DevTools\apache-maven-3.9.6\bin\mvn.cmd" -q compile`
Expected: 剩余错误仅来自尚未改造的 `NotifyChannelService.testChannel`、`EventCenterService.manualEvent` 等（Task 9/10 消除）；若出现本任务文件自身的错误必须立即修复。

- [ ] **Step 5: 提交**

```bash
git -C "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support" add netsight-server/src/main/java/com/netsight/modules/alert/controller/AlertEventController.java netsight-server/src/main/java/com/netsight/modules/alert/controller/NotifyChannelController.java netsight-server/src/main/java/com/netsight/modules/alert/controller/NotificationTemplateController.java
git -C "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support" commit -m "refactor(notify): 删除手动发送/渠道测试/scenes 接口，新增业务变量接口"
```

---

## Task 9: NotifyChannelService 三族收敛 + 删除测试发送整组

**Files:**

- Modify: `alert/service/NotifyChannelService.java`
- Test: `alert/service/NotifyChannelServiceTest.java`

- [ ] **Step 1: `CHANNEL_META` 收敛为三族**

把 58-131 行整个 `CHANNEL_META = List.of(...)` 替换为：

```java
    /** 渠道类型元数据（前端动态表单渲染依据）：v6 仅保留短信（阿里云）、微信公众号、PushPlus 三族 */
    private static final List<Map<String, Object>> CHANNEL_META = List.of(
            meta("aliyun_sms", "阿里云短信", List.of(
                    field("accessKeyId", "AccessKey ID", "text", true),
                    field("accessKeySecret", "AccessKey Secret", "password", true),
                    field("signName", "短信签名", "text", true),
                    field("endpoint", "Endpoint", "text", false)
            )),
            // 微信公众号（服务号）模板消息：我方主动推送，接收人为联系人的 wechat_openid；兼 OAuth 登录绑定
            meta("wechat", "微信公众号（模板消息）", List.of(
                    field("appId", "AppID", "text", true),
                    field("appSecret", "AppSecret", "password", true),
                    field("templateId", "默认模板 ID", "text", false),
                    field("url", "点击跳转地址", "text", false,
                            "默认 http://www.netsightplus.cn/m/orders"),
                    field("mockMode", "模拟发送", "switch", false,
                            "仅 dev/test 环境生效；生产环境不提供此开关且禁止开启"),
                    field("rateLimitPerMinute", "每人每分钟上限", "number", false,
                            "默认 4 条/分钟/用户"),
                    field("dedupTtlHours", "去重窗口（小时）", "number", false,
                            "默认 24 小时"),
                    field("timeoutMs", "接口超时（毫秒）", "number", false,
                            "默认 5000"),
                    field("retryIntervals", "重试间隔（毫秒）", "text", false,
                            "默认 1000,2000；最多 3 次尝试"),
                    field("oauthPublicBaseUrl", "OAuth 外部基址", "text", false,
                            "如 https://api.netsightplus.cn/prod-api")
            )),
            meta("pushplus", "PushPlus", List.of(
                    field("token", "PushPlus Token", "password", true),
                    field("topic", "群组编码（可选）", "text", false)
            ))
    );
```

- [ ] **Step 2: 删除测试发送整组**

删除以下常量与方法（行号基于 HEAD，按签名定位）：

- 常量 `MAX_TEST_TARGETS`（232 行）、`TEST_PHONE/TEST_EMAIL/TEST_OPENID/TEST_TOKEN`（234-237 行）
- `testChannel(Long, String)`（246-299 行）
- `validateTestTarget(...)`（304-350 行）
- `resolveTestReceivers(...)`（356-370 行）
- `needsTestTarget(...)`（373-377 行）
- `splitTestTargets(...)`（380-388 行）
- `maskTarget(...)`（391-409 行）
- `testFail(...)`（411-417 行）

删除后清理仅被这些方法使用的 import（如 `java.util.regex.Pattern`，以编译告警为准；`HashMap/ArrayList/List/Map` 仍被 CRUD 与 `resolveChannels` 使用，保留）。**保留**：`listChannelMeta`、CRUD、`parseConfig/decryptConfig`、`resolveChannels`、`assertChannelUsable`、`requireOAuthChannel`、`requireTenantWechatChannelId`、`resolveSystemChannel`、`healthCheck`、AES 加解密。

- [ ] **Step 3: 改造 `NotifyChannelServiceTest`**

1. 删除 4 个 `testChannel*` 用例（237-300 行：`testChannelRejectsBlankPhoneWithoutSending`、`testChannelRejectsInvalidPhoneWithoutSending`、`testChannelSendsToExplicitPhoneAndMasksIt`、`testPushplusUsesExplicitTokenOnlyForThisRequest`）。
2. 新增 meta 白名单用例：

```java
    @Test
    void channelMetaOnlyContainsThreeFamilies() {
        List<String> types = service.listChannelMeta().stream()
                .map(m -> String.valueOf(m.get("type")))
                .toList();
        assertEquals(List.of("aliyun_sms", "wechat", "pushplus"), types);
    }
```

3. 其余 CRUD/加密/`resolveChannels`/OAuth/健康检查用例原样保留；若其中引用了已删渠道类型（如 `tencent_sms` 构造的 meta 断言），改为三族内类型。

- [ ] **Step 4: 运行测试**

Run: `cd "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support\netsight-server"; & "D:\DevTools\apache-maven-3.9.6\bin\mvn.cmd" -q test -Dtest=NotifyChannelServiceTest`
Expected: PASS。

- [ ] **Step 5: 提交**

```bash
git -C "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support" add netsight-server/src/main/java/com/netsight/modules/alert/service/NotifyChannelService.java netsight-server/src/test/java/com/netsight/modules/alert/service/NotifyChannelServiceTest.java
git -C "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support" commit -m "refactor(notify): 渠道元数据收敛三族并删除手动连通性测试"
```

---

## Task 10: 生产者裁剪（工单 D7 / 备件 / 点检 / 告警映射）与测试改造

**Files:**

- Modify: `modules/workorder/service/WorkOrderService.java`、`modules/workorder/service/WorkOrderNotifier.java`、`src/test/.../WorkOrderServiceTest.java`
- Modify: `modules/system/service/RealSmsCodeSender.java`、`src/test/.../system/service/SmsCodeSenderTest.java`（登录短信入口改 bizType）
- Modify: `modules/spare/service/SparePartService.java`
- Modify: `modules/inspection/service/InspectionService.java`；Delete: `InspectionNotifier.java`、`src/test/.../InspectionNotifierTest.java`；Modify: `InspectionServiceRepairTest.java`、`InspectionServiceMergeTest.java`、`InspectionServiceApprovalTest.java`
- Modify: `modules/alert/service/AlertPushService.java`

**决策 D7：自动指派不发通知。** 自动建单路径删除通知块；仅人工派单 `dispatch` 保留通知，并补无事务兜底以便纯 Mockito 单测断言。

- [ ] **Step 1: `WorkOrderService.autoCreateFromEvent` 删除自动派单通知块**

删除 301-325 行整段（从注释 `// 自动命中维修人员时，事务提交后补发派单通知` 到对应 `}`），保留 286-299 行的 assignee 解析/回填/insert/addRecord 与 327-330 行日志、`pushOrder`、return。同步把 281-285 行注释中「命中时同步回填……」之后关于通知的描述删除（保留建单即指派的业务说明）。删除后 `TransactionSynchronization*` import 仍被 Step 2 使用，保留。

- [ ] **Step 2: 人工派单 `dispatch` 补无事务兜底**

把 504-518 行的无条件 `registerSynchronization(...)` 替换为：

```java
        // 2. 自动通知维修人员（短信+公众号+pushplus，order_dispatch 模板）
        // 【加固】通知移出数据库事务：事务提交后再发送；无活动事务（纯单测/直调）时直接执行。
        Runnable notifyTask = () -> {
            try {
                notifier.notifyRepairer(order, repairer);
            } catch (Exception e) {
                log.error("工单[{}]派单通知发送失败（不影响工单状态）: {}", order.getOrderNo(), e.getMessage());
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    notifyTask.run();
                }
            });
        } else {
            notifyTask.run();
        }
```

- [ ] **Step 3: `WorkOrderNotifier` 改业务类型常量与新派发方法**

1. import 增加 `com.netsight.modules.alert.message.BizTypeRegistry`、`java.time.format.DateTimeFormatter`（`java.time.LocalDateTime` 已由 WorkOrder 实体侧使用，本类如需可一并 import）。
2. 类 javadoc 第 35 行「场景 tpl_order_dispatch」改为「业务类型 order_dispatch」；第 36 行「由 WorkOrderService.dispatch / autoCreateFromEvent 的 afterCommit 回调调用」改为「由 WorkOrderService.dispatch 人工派单的 afterCommit 回调调用（D7：自动指派不再发通知）」。
3. 第 67 行：

```java
            MessageContext ctx = MessageContext.builder(BizTypeRegistry.ORDER_DISPATCH, order.getTenantId(), order.getOrderNo())
```

4. 变量块补齐注册表必填的 `time`（BizVariableRegistry order_dispatch 的必填键；`order.getDispatchTime()` 在 dispatch 498 行与自动建单 290 行均已 set，为空时兜底当前时间）。在 `.put("tenant_name", ...)` 之后、`.build()` 之前插入：

```java
                    .put("time", order.getDispatchTime() != null
                            ? order.getDispatchTime().format(TIME_FMT)
                            : LocalDateTime.now().format(TIME_FMT))
```

   并在类字段区（`private final NotificationContactService contactService;` 之后）新增常量：

```java
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
```

5. 第 81 行 `dispatchService.dispatchByScene(ctx, contacts)` 改为 `dispatchService.dispatchByBizType(ctx, contacts)`。
6. 其余联系人解析（手机号→`listByTenantAndPhone`→启用联系人否则临时手机号联系人）与变量组装不动；`fault_desc/device_*` 等可选变量保持现状（空串占位）。

- [ ] **Step 4: `RealSmsCodeSender` 登录短信入口改 bizType（遗漏调用点，必须改）**

文件：`netsight-server/src/main/java/com/netsight/modules/system/service/RealSmsCodeSender.java`（`@Profile("!dev & !test")`，147 行）。

1. import 增加 `com.netsight.modules.alert.message.BizTypeRegistry`。
2. 第 61 行构造上下文的业务编码由旧模板码改为规范业务类型（否则迁移后 `selectBoundTemplate` 查不到 `login_code` 模板，每次登录短信都走 legacySend 旧通道兜底，统一模板链路失效）：

```java
            MessageContext ctx = MessageContext.builder(BizTypeRegistry.LOGIN_CODE, loginTenantId, phone)
```

3. 类 javadoc 第 26 行附近「tpl_login_code」注释与第 77 行 warn 日志中的 `tpl_login_code` 文案同步改为 `login_code`（仅注释/日志文本，不改逻辑）。
4. `dispatchDirect(ctx, receivers)` 调用（第 66 行）签名不变，无需改；`onlyMissingTemplate`（121-123 行，匹配 errorMsg 含「缺模板」）与 `legacySend`（76-118 行）兜底逻辑保留。
5. 测试 `src/test/java/com/netsight/modules/system/service/SmsCodeSenderTest.java`：构造器 4 参顺序不变（`notifyChannelService, channelRegistry, redisTemplate, dispatchService`），5 个用例均 mock `dispatchDirect`，无需改桩；仅把第 113 行桩字符串 `"缺模板: tpl_login_code/通道未绑定"` 改为 `"缺模板: login_code/通道未绑定"`（保持 grep 无旧码残留；匹配逻辑只看「缺模板」子串，断言不变）。`MockSmsCodeSender` 不涉及。

- [ ] **Step 5: `WorkOrderServiceTest` 改造**

1. `autoAssignsMatchingRepairerAndBackfillsNameAndDispatchTime`（242-279 行）：把 277-278 行断言改为：

```java
        // D7：自动指派不发通知，仅人工派单触发
        verify(notifier, never()).notifyRepairer(any(WorkOrder.class), any(Repairer.class));
```

2. **整段删除** `notifyFailureDoesNotRollBackAutoCreatedOrder`（300-332 行，D7 后该路径不再有通知）；若 `doThrow` import 因此无其他使用则删除。
3. `unmatchedEventStaysPendingWithoutAssigneeFields`（281-298 行）保持不变（其 `never()` 断言仍成立）。
4. 在类末尾 `offlineEvent()` 辅助方法前新增人工派单用例（构造器 11 参顺序不变，无需改 setUp；setUp 已设 `isSuperAdmin(false)`、tenantId=34，与 order.tenantId=34 匹配）：

```java
    @Test
    void manualDispatchNotifiesRepairerWithoutTransaction() {
        WorkOrder order = new WorkOrder();
        order.setId(77L);
        order.setTenantId(34L);
        order.setOrderNo("WO-77");
        order.setStatus(0);
        when(orderMapper.selectById(77L)).thenReturn(order);

        Repairer repairer = repairer(2, 22L);
        repairer.setId(26L);
        repairer.setTenantId(34L);
        repairer.setName("陈国锋");
        when(repairerMapper.selectById(26L)).thenReturn(repairer);
        when(sysUserMapper.selectById(22L)).thenReturn(user(1));

        service.dispatch(77L, 26L, "尽快处理");

        verify(orderMapper).updateById(any(WorkOrder.class));
        verify(notifier).notifyRepairer(any(WorkOrder.class), any(Repairer.class));
    }
```

（`repairer(...)` 辅助方法默认 `setId(101L)`，故用例内显式 `setId(26L)` 与 `selectById(26L)` 桩语义一致；`user(1)` 辅助方法固定 id=22L/status=1；`checkTenantOrder` 依赖 setUp 中租户 34 登录态，order.tenantId=34 匹配；`validateRepairerAccount` 对 type=2 且 userId=22 非空走 sysUser 校验，桩已给。无事务上下文时 Step 2 的兜底直接同步执行 `notifier.notifyRepairer`，故 verify 成立。）

- [ ] **Step 6: `SparePartService` 删除低库存预警**

1. 删除调用点：104-105 行（`// 初始即低库存预警（方案10.4）` + `checkLowStockAndNotify(part);`）、224-225 行（`// 出入库后低库存预警...` + 调用）。
2. 整方法删除 `checkLowStockAndNotify`（228-278 行，含 javadoc）。
3. 删除仅该方法使用的字段与 import：`private final EventCenterService eventCenterService;`（51 行）、`private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();`（45 行）、import `EventRecord`（9）、`EventCenterService`（10）、`java.time.LocalDate`（26）、`tools.jackson.databind.ObjectMapper`（若 grep 确认无其他使用）。`LocalDateTime`（27 行，361 行仍用）保留。
4. 全仓 grep `new SparePartService(` 确认无手工构造测试（测试清单中无 SparePartServiceTest，预期无）。

- [ ] **Step 7: `InspectionService` 删除点检通知（本期不做）**

1. 删除字段 `private final InspectionNotifier notifier;`（70 行）。
2. 删除 256-269 行整段通知块（从 `if (TransactionSynchronizationManager.isSynchronizationActive()) {` 到对应闭合 `}`，含 268 行 else 分支的直接调用），保留 `return 1;`（270 行）。
3. 删除 import `InspectionNotifier`（同包无需 import 则删字段即可）、`TransactionSynchronization`（33 行）、`TransactionSynchronizationManager`（34 行）——grep 确认文件内无其他使用后删除。
4. 删除文件 `modules/inspection/service/InspectionNotifier.java` 与测试 `src/test/java/com/netsight/modules/inspection/service/InspectionNotifierTest.java`。
5. 三个测试文件各做同样清理（构造器最后一个参数即 notifier，直接删参数与 `@Mock` 字段）：
   - `InspectionServiceRepairTest.java`：删 61 行 `@Mock private InspectionNotifier notifier;`、68 行构造末尾 `, notifier`；
   - `InspectionServiceMergeTest.java`：删 49 行字段、56 行构造末尾 `, notifier`；
   - `InspectionServiceApprovalTest.java`：删 55 行字段、62 行构造末尾 `, notifier`。
6. grep 全测试树确认无 `InspectionNotifier` 残留（`InspectionApprovalListenerTest` 已确认不引用）。

- [ ] **Step 8: `AlertPushService` 告警名映射收敛**

把 40-52 行 `ALERTNAME_MAP` 替换为仅离线/恢复 4 条：

```java
    private static final Map<String, String> ALERTNAME_MAP = Map.ofEntries(
            Map.entry("网络设备离线故障", "device_offline"),
            Map.entry("设备离线", "device_offline"),
            Map.entry("故障恢复", "device_recovered"),
            Map.entry("告警恢复", "device_recovered")
    );
```

`mapEventType`（170-178 行）逻辑不动：resolved→`device_recovered`；命中 map 取映射；未知 alertname 原样透传（`BizTypeRegistry.bizTypeOf` 返回 null，事件只入库不发送）。

- [ ] **Step 9: 运行相关测试**

Run: `cd "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support\netsight-server"; & "D:\DevTools\apache-maven-3.9.6\bin\mvn.cmd" -q test -Dtest=WorkOrderServiceTest,SmsCodeSenderTest,InspectionServiceRepairTest,InspectionServiceMergeTest,InspectionServiceApprovalTest`
Expected: PASS。

- [ ] **Step 10: 提交**

```bash
git -C "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support" add netsight-server/src/main/java/com/netsight/modules/workorder netsight-server/src/test/java/com/netsight/modules/workorder/service/WorkOrderServiceTest.java netsight-server/src/main/java/com/netsight/modules/system/service/RealSmsCodeSender.java netsight-server/src/test/java/com/netsight/modules/system/service/SmsCodeSenderTest.java netsight-server/src/main/java/com/netsight/modules/spare netsight-server/src/main/java/com/netsight/modules/inspection netsight-server/src/test/java/com/netsight/modules/inspection netsight-server/src/main/java/com/netsight/modules/alert/service/AlertPushService.java
git -C "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support" commit -m "refactor(notify): 自动指派不发通知，删除备件/点检通知生产者，告警映射收敛离线恢复"
```

---

## Task 11: 字典实体/Mapper、8 个废弃 Sender、v5 遗留类删除与白名单清理

**Files:**

- Delete: `alert/entity/MessageScene.java`、`alert/entity/MessageVariable.java`、`alert/mapper/MessageSceneMapper.java`、`alert/mapper/MessageVariableMapper.java`
- Delete: `alert/channel/TencentSmsChannelSender.java`、`DingtalkChannelSender.java`、`WechatWorkChannelSender.java`、`WechatAppChannelSender.java`、`FeishuChannelSender.java`、`ServerChanChannelSender.java`、`EmailChannelSender.java`、`WebhookChannelSender.java` 及 `src/test/.../channel/TencentSmsChannelSenderTest.java`
- Delete: `alert/message/NotificationBusinessType.java`、`alert/message/ReceiverStrategy.java`、`alert/message/MessageContextFactory.java` 及对应测试 `NotificationBusinessTypeTest.java`、`ReceiverStrategyTest.java`、`MessageContextFactoryTest.java`（三者均为主代码零引用的 v5 遗留：MessageContextFactory 全仓 grep 仅类声明与自身测试命中）
- Modify: `config/MybatisPlusConfig.java`

- [ ] **Step 1: 删除字典实体与 Mapper**

删除上述 4 个文件。`MessageDictionaryService` 已在 Task 4 瘦身，不再引用；删除后全仓 grep `MessageScene|MessageVariable` 应只剩 SQL 迁移脚本与历史文档（Java 侧零命中）。

- [ ] **Step 2: 删除 8 个废弃 Sender**

删除上述 8 个主类与 `TencentSmsChannelSenderTest`。`ChannelRegistry` 为 Spring 自动收集 `List<NotificationChannelSender>`（构造器 27 行），**无需改注册代码**；删除文件后启动时自动只剩 `AliyunSmsChannelSender`、`WechatMpChannelSender`、`PushplusChannelSender`、`MockPushplusChannelSender`、`MockWechatMpChannelSender` 五个实现（Mock 仅 dev/test profile 生效）。

- [ ] **Step 3: 删除 v5 遗留类**

`NotificationBusinessType`、`ReceiverStrategy`、`MessageContextFactory` 经 grep 确认主代码零引用（`WorkOrderService`/`NotificationRuleService` 中的命中均为 `getReceiverStrategyJson()` 字段访问，与 `ReceiverStrategy` 类无关；`MessageContextFactory` 仅自身测试引用），连同三个测试删除。注意 `MessageContextFactory` 不参与 T4 改名（T4 只改 `MessageContext` 本身，工厂位置参数虽仍可编译，但随本步整体删除，避免遗留死代码）。

- [ ] **Step 4: MybatisPlusConfig 白名单**

`IGNORE_TABLES`（27-37 行）删除 35-36 行：

```java
            "message_scene",
            "message_variable",
```

（含其上方注释行；保留 `notification_*` 与 `flow_form` 等其余条目。）

- [ ] **Step 5: 全仓残留引用核查（必须逐项 grep 并清零）**

在 `netsight-server/src` 下分别 grep，预期均无 Java 命中（SQL/前端/文档除外）：

```text
MessageScene|MessageVariable|MessageSceneMapper|MessageVariableMapper
TencentSmsChannelSender|DingtalkChannelSender|WechatWorkChannelSender|WechatAppChannelSender|FeishuChannelSender|ServerChanChannelSender|EmailChannelSender|WebhookChannelSender
NotificationBusinessType|ReceiverStrategy|MessageContextFactory
InspectionNotifier|checkLowStockAndNotify
testChannel|manualEvent|dispatchManual|selectSceneTemplate|EVENT_SCENE_MAP
```

另检查两个可能的 Spring 装配测试：`RendererBeanWiringTest`、`ProductionMockGuardTest` 若枚举了被删 Sender/渠道类型，按新三族修正断言（不得删除测试本身，除非其测的是已删功能）。

- [ ] **Step 6: 编译**

Run: `cd "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support\netsight-server"; & "D:\DevTools\apache-maven-3.9.6\bin\mvn.cmd" -q test-compile`
Expected: BUILD SUCCESS。若有遗漏引用，按报错删除/改写，不得用注释掉代码的方式绕过。

- [ ] **Step 7: 提交**

```bash
git -C "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support" add netsight-server/src/main/java/com/netsight/modules/alert/entity/MessageScene.java netsight-server/src/main/java/com/netsight/modules/alert/entity/MessageVariable.java netsight-server/src/main/java/com/netsight/modules/alert/mapper/MessageSceneMapper.java netsight-server/src/main/java/com/netsight/modules/alert/mapper/MessageVariableMapper.java netsight-server/src/main/java/com/netsight/modules/alert/channel netsight-server/src/test/java/com/netsight/modules/alert/channel/TencentSmsChannelSenderTest.java netsight-server/src/main/java/com/netsight/modules/alert/message/NotificationBusinessType.java netsight-server/src/main/java/com/netsight/modules/alert/message/ReceiverStrategy.java netsight-server/src/main/java/com/netsight/modules/alert/message/MessageContextFactory.java netsight-server/src/test/java/com/netsight/modules/alert/message/NotificationBusinessTypeTest.java netsight-server/src/test/java/com/netsight/modules/alert/message/ReceiverStrategyTest.java netsight-server/src/test/java/com/netsight/modules/alert/message/MessageContextFactoryTest.java netsight-server/src/main/java/com/netsight/config/MybatisPlusConfig.java
git -C "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support" commit -m "refactor(notify): 删除场景字典/8个废弃渠道Sender/v5遗留类，清理租户白名单"
```

（若 `git add` 因文件已被 `git rm` 或路径不存在报错，改用 `git add -u netsight-server/src/main/java/com/netsight/modules/alert netsight-server/src/test/java/com/netsight/modules/alert netsight-server/src/main/java/com/netsight/config/MybatisPlusConfig.java` 精确限定目录，**仍禁止 `git add -A`**。）

---

## Task 12: 后端全量测试 + 打包（后端代码收口闸）

**Files:** 无新增，验证任务。

- [ ] **Step 1: 全量单测**

Run: `cd "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support\netsight-server"; & "D:\DevTools\apache-maven-3.9.6\bin\mvn.cmd" test`
Expected: `Tests run: N, Failures: 0, Errors: 0, Skipped: 0`（Skipped 若历史上有可接受，但不得新增）。失败时按 `systematic-debugging` 定位：优先检查构造器参数顺序（EventCenterService 末尾新增 templateMapper、InspectionService 删 notifier、WorkOrderService 未变）、测试中残留的 `dispatchByScene/dispatch(...)` 旧方法 verify。

- [ ] **Step 2: 打包**

Run: `cd "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support\netsight-server"; & "D:\DevTools\apache-maven-3.9.6\bin\mvn.cmd" clean package -DskipTests`
Expected: `target/netsight-server.jar` 生成；记录 jar 大小与 md5：

```powershell
Get-FileHash "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support\netsight-server\target\netsight-server.jar" -Algorithm MD5
```

- [ ] **Step 3: 提交测试修复（如有）**

```bash
git -C "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support" add netsight-server/src/test
git -C "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support" commit -m "test(notify): v6 简化后全量单测修复"
```

- [ ] **Step 4: 后端收口检查清单（逐项打勾，不通过不进前端任务）**

- [ ] `grep -r "sceneCode\|scene_code\|tpl_" netsight-server/src/main/java` 仅剩 SQL/注释中的历史说明，无活跃逻辑；
- [ ] 渠道类型仅 `aliyun_sms/wechat/pushplus` 三族出现在 `CHANNEL_META` 与 Sender 实现；
- [ ] 无 `testChannel/manualEvent/checkLowStockAndNotify/InspectionNotifier` 任何引用；
- [ ] `mvn test` 全绿、jar 可打包。

---

## Task 13: 前端 API 层裁剪（4 个 js）

> **R15 增补（D9）**：①`template.js` 的新增/更新 payload 需原样携带 `renderSpecJson`（结构化对象或 JSON 字符串按后端 `NotificationTemplate.renderSpecJson` 现有反序列化口径，T15 编辑器产出对象、提交前 `JSON.stringify`），**不新增**短信模板号独立接口——契约随模板 CRUD 一起保存；②T8 新增的 `GET /alert/template/biz-variables?bizType=` 返回的 `VariableDef` **不含 `required` 字段**（R15 已从 `BizVariableRegistry` 删除），前端 API 层类型/注释不得再声明 required；③`channel.js` 不新增模板号/变量映射字段（渠道只存凭据+signName）。

**Files:**

- Modify: `netsight-ui/src/api/alert/event.js`、`channel.js`、`template.js`、`rule.js`

- [ ] **Step 1: `event.js` 删手动发送**

删除 14-21 行 `manualSend` 整个导出（含注释）。保留 `listEvent`。

- [ ] **Step 2: `channel.js` 删测试接口**

删除 38-42 行 `testChannel` 导出（含 38-39 行注释）。其余 `getChannelMeta/listChannel/channelOptions/getChannel/addChannel/updateChannel/changeChannelStatus/delChannel` 保留。

- [ ] **Step 3: `template.js` 场景字典换业务变量**

删除 40-55 行 `listTemplateScenes` 与 `listTemplateVariables` 两个导出（含注释），替换为：

```js
// 业务类型变量元数据（模板变量面板数据源，替代 message_scene/message_variable 字典表）
export function listBizVariables(bizType) {
  return request({
    url: '/alert/template/biz-variables',
    method: 'get',
    params: { bizType }
  }).then(res => res.data)
}
```

`listTemplate/addTemplate/updateTemplate/delTemplate/previewTemplate` 保留；`previewTemplate` 注释中「按场景/通道」改为「按业务类型/通道」。

- [ ] **Step 4: `rule.js` 注释口径修正**

把 3-5 行注释：

```js
// 通知路由规则（自动发送策略）
// 提交口径：ruleName / eventType / sceneCode / conditionJson / receiverStrategyJson / enabled；
// 规则不再绑定模板行（templateId）与渠道列表（channelsJson）。
```

改为：

```js
// 通知路由规则（自动发送策略）
// 提交口径：ruleName / eventType / templateId / receiverStrategyJson / enabled；
// v6：一个规则通过 templateId 绑定一个模板，模板再绑定一个渠道实例（1:1:1），无条件匹配。
```

URL 与其余导出不变。

- [ ] **Step 5: 提交**

```bash
git -C "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support" add netsight-ui/src/api/alert/event.js netsight-ui/src/api/alert/channel.js netsight-ui/src/api/alert/template.js netsight-ui/src/api/alert/rule.js
git -C "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support" commit -m "refactor(notify-ui): API 层删除手动发送/渠道测试/场景字典，新增业务变量接口"
```

---

## Task 14: 规则页改造（模板选择器替换场景+条件）

**Files:**

- Modify: `netsight-ui/src/views/alert/rule/index.vue`（376 行，已逐行核实）

**界面口径：** 列表删「触发条件」「场景」两列，新增「绑定模板」列；弹窗事件类型固定为 `device_offline`（只读），原「触发条件 + 场景」两个表单项替换为一个必填「绑定模板」下拉（仅列 `templateCode=device_offline、enabled=1、channelId 非空` 的模板）。

- [ ] **Step 1: 模板区——列表列替换**

删除 53-55 行「触发条件」列与 59-61 行「场景」列；在 52 行事件类型列之后插入：

```html
      <el-table-column label="绑定模板" min-width="200" show-overflow-tooltip align="center">
        <template slot-scope="scope">{{ templateText(scope.row.templateId) }}</template>
      </el-table-column>
```

- [ ] **Step 2: 模板区——弹窗表单替换**

1. 88-91 行事件类型下拉改为只读固定值（保留表单项与校验，禁止选择其他类型）：

```html
            <el-form-item label="事件类型" prop="eventType">
              <el-select v-model="ruleForm.eventType" disabled style="width: 100%">
                <el-option label="设备离线（含网关离线）" value="device_offline" />
              </el-select>
            </el-form-item>
```

2. 删除 95-112 行整个 `<el-row>`（含「触发条件」`conditionSeverity` 与「场景」`sceneCode` 两个 `el-col`），替换为：

```html
        <el-form-item label="绑定模板" prop="templateId">
          <el-select v-model="ruleForm.templateId" placeholder="请选择已绑定渠道实例的启用模板" filterable style="width: 100%">
            <el-option v-for="t in templateList" :key="t.id"
              :label="t.templateName + '（' + channelFamilyText(t.channelType) + ' / ' + channelName(t.channelId) + '）'"
              :value="t.id" />
          </el-select>
          <div class="tip-text">一个规则绑定一个模板，模板决定渠道实例与消息内容；更换渠道请修改模板的绑定渠道。</div>
        </el-form-item>
```

3. 117 行接收人表单项下的提示文案「留空时按场景渠道策略处理（推送类可按租户群发）」改为「选择通知联系人；留空时不发送（仅记录事件）」。

- [ ] **Step 3: 脚本——import 与 data**

1. 136 行 `import { listTemplateScenes } from '@/api/alert/template'` 改为（本页只用模板列表，不引入 `listBizVariables`）：

```js
import { listTemplate } from '@/api/alert/template'
```

2. 新增渠道下拉 import（137 行 contact import 之后）：

```js
import { channelOptions } from '@/api/alert/channel'
```

3. `eventTypeOptions`（159-168 行）替换为：

```js
      eventTypeOptions: [
        { value: 'device_offline', label: '设备离线（含网关离线）' }
      ],
```

4. 删除 `eventSceneMap`（169-178 行）与 `sceneList: []`（179 行）、`conditionSeverity: undefined`（183 行）；新增：

```js
      templateList: [],
      channelList: [],
```

5. `ruleForm`（184-193 行）替换为：

```js
      ruleForm: {
        id: undefined,
        ruleName: '',
        eventType: 'device_offline',
        templateId: undefined,
        receiverStrategyJson: '',
        enabled: 1,
        contactIds: []
      },
```

6. `ruleRules`（194-198 行）替换为：

```js
      ruleRules: {
        ruleName: [{ required: true, message: '规则名称不能为空', trigger: 'blur' }],
        eventType: [{ required: true, message: '请选择事件类型', trigger: 'change' }],
        templateId: [{ required: true, message: '请选择绑定模板', trigger: 'change' }]
      }
```

- [ ] **Step 4: 脚本——created 与方法**

1. `created()`（201-205 行）改为：

```js
  created() {
    this.getList()
    this.loadTemplates()
    this.loadContacts()
    this.loadChannels()
  },
```

2. 删除 `loadScenes()`（215-219 行），替换为：

```js
    loadTemplates() {
      // 后端 GET /alert/template/list 仅接收 pageNum/pageSize/templateName/channelType/tenantId，
      // 不接收 templateCode/enabled（传了会被忽略），故拉取后在前端过滤：
      // 仅 device_offline 业务、启用中、且已绑定渠道实例的模板（D1：模板必须 1:1 绑渠道）
      listTemplate({ pageNum: 1, pageSize: 200 }).then(res => {
        this.templateList = (res.rows || []).filter(t =>
          t.templateCode === 'device_offline' &&
          t.enabled === 1 &&
          t.channelId != null
        )
      })
    },
    loadChannels() {
      channelOptions().then(list => {
        this.channelList = list || []
      })
    },
    channelFamilyText(type) {
      // 模板 channelType 存族类型 sms/wechat/pushplus（spec 3.2）；兼容历史实例类型 aliyun_sms
      return { sms: '短信', aliyun_sms: '短信', wechat: '微信', pushplus: 'PushPlus' }[type] || (type || '未知渠道')
    },
    channelName(channelId) {
      const c = this.channelList.find(x => x.id === channelId)
      return c ? c.channelName : ('渠道#' + channelId)
    },
    templateText(templateId) {
      if (templateId == null) return '-'
      const t = this.templateList.find(x => x.id === templateId)
      return t ? t.templateName : ('模板#' + templateId)
    },
```

3. `handleUpdate`（238-254 行）中删除 `this.ruleForm.sceneCode = row.sceneCode`（243 行）与 246-251 行 condition 解析 try 块，改为 `this.ruleForm.templateId = row.templateId`；其余保留。
4. `reset()`（255-261 行）替换为：

```js
    reset() {
      this.ruleForm = {
        id: undefined, ruleName: '', eventType: 'device_offline', templateId: undefined,
        receiverStrategyJson: '', enabled: 1, contactIds: []
      }
    },
```

5. `submitForm` payload（265-278 行）替换为：

```js
        const payload = {
          id: this.ruleForm.id,
          ruleName: this.ruleForm.ruleName,
          eventType: 'device_offline',
          templateId: this.ruleForm.templateId,
          receiverStrategyJson: JSON.stringify({
            type: 'fixed',
            contactIds: this.ruleForm.contactIds || []
          }),
          enabled: this.ruleForm.enabled
        }
```

6. 删除 `onEventTypeChange`（309-312 行）、`sceneText`（313-321 行）、`conditionText`（331-337 行）。
7. `eventTypeText`（338-352 行）保留全量历史映射（旧数据展示兜底），`eventTypeTag`（353-360 行）保留不动。
8. 117 行提示文案修改后，`.tip-text` 样式（369-374 行）保留。

- [ ] **Step 5: 验证**

1. `cd netsight-ui; $env:Path="D:\DevTools\node16;"+$env:Path; npm run dev`（或直接 `npm run build:prod` 在 Task 18 统一验证），打开「告警中心 → 通知规则」：
   - 列表无「触发条件/场景」列，有「绑定模板」列；
   - 新增弹窗事件类型置灰为「设备离线（含网关离线）」，模板下拉只出现已绑渠道的启用模板；
   - 不选模板提交被必填拦截；选择后提交，请求体含 `templateId`、不含 `sceneCode/conditionJson`；
   - 修改回显模板名；停用开关仍可切换。
2. 浏览器 Network 核对：`GET /alert/template/list?pageNum=1&pageSize=200`（无 templateCode/enabled 查询参数，过滤在前端完成）、`GET /alert/channel/options` 正常；模板下拉仅显示 device_offline+启用+已绑实例的模板。

- [ ] **Step 6: 提交**

```bash
git -C "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support" add netsight-ui/src/views/alert/rule/index.vue
git -C "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support" commit -m "feat(notify-ui): 规则页改为模板选择器，删除触发条件与场景"
```

---

## Task 15: 模板页改造（业务类型选择 + 扁平变量面板）

> **R15 增补（D9，短信契约结构化编辑器，本任务核心增量）**：模板弹窗在「渠道族=sms」时，于正文/变量面板之外新增**短信物理模板契约区**，绑定 `form.renderSpecJson`（对象）：
> 1. **供应商模板号**输入框（`providerTemplateCode`，占位 `SMS_xxx`，可空）；为空且模板启用时，表单顶部黄色警示「未配置供应商模板号，保存后为待配置草稿（needs_config），启用前必须补齐」，并在列表行用 `needsConfig` 标签提示。
> 2. **有序变量映射表**（`vars` 数组，顺序=供应商模板变量顺序）：每行三列——供应商变量名 `provider`（文本，如 deviceName，可按 source 自动带出默认值但允许改）、平台变量 `source`（下拉，选项来自 `biz-variables?bizType=当前业务类型` 的 key+label，可搜索）、必填开关 `required`（默认开）；支持新增行、删除行、上移/下移排序；`provider` 与 `source` 均不可重复（前端校验 + 后端 T6 兜底）。
> 3. 选择业务类型后，若 `vars` 为空，可按该 bizType 的**推荐映射**一键填充（device_offline：deviceName→device_name、deviceIp→device_ip、time→time 必填，location→location、tenantName→tenant_name 可选；order_dispatch：orderNo→order_no、repairerName→repairer_name、deviceName→device_name、deviceIp→device_ip 必填；login_code：code→code 必填）；推荐仅作填充，不写死为不可改常量，最终以供应商审核模板为准。
> 4. 编辑已有模板时正确回显 `renderSpecJson.vars`（含顺序与 required）；旧 `paramMap` 形态数据由 T19 迁移归一化，前端不做双格式兼容（若读到无 `vars` 的旧 spec，按空表展示并提示重新映射）。
> 5. 保存时把契约区对象 `JSON.stringify` 写入 `renderSpecJson` 提交；wechat/pushplus 族仍显示各自既有字段（templateId/fields 等），不显示短信契约区。
> 6. **渠道页（T16）不出现模板号/变量映射字段**；渠道表单仅 signName + AccessKey 凭据，避免契约双份事实。
> 7. 变量面板（扁平 biz-variables 列表）只展示业务变量的 key/label/type/example/description，**不展示 required**（必填由契约区每行开关表达）。

**Files:**

- Modify: `netsight-ui/src/views/alert/template/index.vue`（1049 行，已逐段核实）
- Modify: `netsight-ui/src/utils/messageVars.js`（`isRequired` 兼容 boolean；`groupVariables` 若无其他引用则删除）

**界面口径：** 模板编码输入框改为「业务类型」下拉（device_offline/order_dispatch/login_code，编辑时禁用）；变量面板从场景分组（公共/场景组/场景专属/其他）改为 `biz-variables` 扁平列表；删除微信区「场景变量」选择器；预览请求体 `sceneCode` 改 `bizType`；通道筛选收敛三族。

- [ ] **Step 1: 通道口径统一为「族类型」（搜索/列表/表单/实例联动四处）**

> 关键契约（spec 3.2）：`notification_template.channel_type` 存**族类型** `sms/wechat/pushplus`；`notify_channel.channel_type` 存**实例类型** `aliyun_sms/wechat/pushplus`。模板页搜索、列表、表单只读字段用族；绑定通道下拉的实例名用实例类型。

1. 338-351 行搜索区 `channelTypeOptions` 替换为（查询参数传族类型，与后端 `pageTemplate` 的 `eq(channelType)` 一致）：

```js
      channelTypeOptions: [
        { value: 'sms', label: '短信' },
        { value: 'wechat', label: '微信公众号' },
        { value: 'pushplus', label: 'PushPlus 推送' }
      ],
```

2. 列表「绑定通道」列 55 行 `channelTypeName(scope.row.channelType)` 改为 `familyText(scope.row.channelType)`（54 行 `channelDotClass` 已兼容 sms/aliyun_sms，不动）。

3. 弹窗只读「通道类型」输入框 121 行 `channelTypeName(templateForm.channelType)` 改为 `familyText(templateForm.channelType)`。

4. 绑定通道下拉 114 行保持 `channelTypeName(ch.channelType)`（实例类型），并把 `channelTypeName` 方法（759-762 行）改为实例类型映射，新增 `familyText`：

```js
    // 渠道实例类型 → 中文名（绑定通道下拉、实例名展示）
    channelTypeName(t) {
      return { aliyun_sms: '阿里云短信', wechat: '微信公众号', pushplus: 'PushPlus 推送' }[t] || t
    },
    // 模板族类型 → 中文名（列表列、表单只读字段）；兼容历史实例类型值
    familyText(t) {
      return { sms: '短信', aliyun_sms: '短信', wechat: '微信公众号', pushplus: 'PushPlus 推送' }[t] || (t || '未选择')
    },
```

5. `onChannelChange`（479-495 行）中 `this.templateForm.channelType = ch.channelType` 改为族归一（其余微信配置回填逻辑不动）：

```js
        this.templateForm.channelType = this.familyOfInstance(ch.channelType)
```

并在 methods 中新增：

```js
    familyOfInstance(instanceType) {
      if (instanceType === 'aliyun_sms' || instanceType === 'tencent_sms' || instanceType === 'sms') return 'sms'
      if (instanceType === 'wechat' || instanceType === 'wechat_mp') return 'wechat'
      if (instanceType === 'pushplus') return 'pushplus'
      return instanceType
    },
```

6. data 中 `templateForm.channelType` 默认值（373 行）与 `handleAdd` 重置值（550 行）由 `'wechat'` 改为 `''`，避免未选实例时表单误显微信配置区（128/202 行 `=== 'wechat'` 判断对空值自然走短信/推送内容区，选择实例后自动切换）。

- [ ] **Step 2: 模板编码改业务类型下拉**

101-106 行整个 `el-form-item label="模板编码"` 替换为：

```html
              <el-form-item label="业务类型" prop="templateCode">
                <el-select v-model="templateForm.templateCode" :disabled="!!templateForm.id" placeholder="选择业务类型" style="width: 100%" @change="onBizTypeChange">
                  <el-option label="设备离线通知（device_offline）" value="device_offline" />
                  <el-option label="工单派单通知（order_dispatch）" value="order_dispatch" />
                  <el-option label="登录验证码（login_code，系统内置）" value="login_code" />
                </el-select>
                <div class="field-tip">模板编码即业务类型，创建后不可修改；登录验证码模板由系统内置，一般无需新建</div>
              </el-form-item>
```

（删除原 `copyCode` 按钮；`copyCode` 方法 637-647 行一并删除。）

- [ ] **Step 3: 变量面板改扁平列表**

141-197 行整个 `<div class="var-panel">...</div>` 替换为：

```html
            <div class="var-panel">
              <div class="var-search">
                <el-input v-model="varKeyword" size="mini" prefix-icon="el-icon-search" placeholder="搜索变量或说明" />
              </div>
              <div v-if="templateForm.templateCode" class="var-panel-tip">当前业务类型：{{ bizTypeLabel(templateForm.templateCode) }}</div>
              <div v-if="varsDegraded" class="var-panel-tip warn">变量清单加载失败，当前展示内置常用变量</div>
              <div v-loading="varsLoading" class="var-scroll">
                <div v-if="!hasVariables && !varsLoading" class="var-empty">请先选择业务类型查看可用变量</div>
                <div v-for="v in filteredVariables" :key="v.varName" class="var-item" @click="insertVariable(v.varName)">
                  <div class="var-head">
                    <span class="var-name">{{ v.varName }}</span>
                    <i v-if="isRequired(v)" class="req-dot" title="必填"></i>
                  </div>
                  <div v-if="v.description" class="var-desc">{{ v.description }}</div>
                  <div v-if="v.example" class="var-example">示例：{{ v.example }}</div>
                </div>
              </div>
              <div class="var-foot">点击变量插入到光标位置</div>
            </div>
```

- [ ] **Step 4: 微信区删除场景选择器**

1. 删除 217-225 行整个 `<el-form-item label="场景变量" class="wechat-scene">...</el-form-item>`。
2. 231 行 `场景 {{ templateForm.templateCode || '未填写' }}` 改为 `业务类型 {{ bizTypeLabel(templateForm.templateCode) }}`。
3. 242 行微信字段映射弹层空态文案「请先选择场景加载变量」改为「请先选择业务类型加载变量」。

- [ ] **Step 5: 脚本 import 与 data**

1. 313 行 import 改为：

```js
import { listTemplate, addTemplate, updateTemplate, delTemplate, listBizVariables, previewTemplate } from '@/api/alert/template'
```

2. 317 行 `@/utils/messageVars` import 去掉 `groupVariables`：

```js
import { isRequired, extractPlaceholders, renderTemplateLocally, buildSampleVars, FALLBACK_VARIABLES } from '@/utils/messageVars'
```

3. data 删除 `sceneList: []`（358）、`activeSceneCode: ''`（359）、`activeGroups: [...]`（363）；`variableList/varsLoading/varsDegraded` 保留。
4. `templateRules.templateCode`（379 行）改为：

```js
        templateCode: [{ required: true, message: '请选择业务类型', trigger: 'change' }],
```

- [ ] **Step 6: computed 收敛**

1. 删除 `currentScene`（393-395）与 `variableGroups`（396-398）。
2. `filteredVariables`（399-409）替换为扁平过滤：

```js
    filteredVariables() {
      const kw = (this.varKeyword || '').trim().toLowerCase()
      if (!kw) return this.variableList
      return this.variableList.filter(v =>
        (v.varName || '').toLowerCase().includes(kw) ||
        (v.description || '').toLowerCase().includes(kw))
    },
```

3. `flattenVariables`（413-416）替换为：

```js
    flattenVariables() {
      return this.variableList
    },
```

`hasVariables` 保留。

- [ ] **Step 7: created 与方法**

1. `created()`（424-428）中 `this.loadScenes()` 改为 `this.loadBizVariables()`。
2. 删除 `loadScenes`（437-442）、`correctSceneAfterLoaded`（443-448）、`onSceneChange`（449-451）；把 `loadVariables(sceneCode)`（452-462）替换为：

```js
    loadBizVariables(bizType) {
      if (!bizType) {
        this.variableList = []
        return
      }
      this.varsLoading = true
      this.varsDegraded = false
      listBizVariables(bizType).then(rows => {
        // 后端 VariableDef 序列化为 key/label/type/example/description/required(boolean)，
        // 归一化为页面既有 varName 口径；FALLBACK_VARIABLES 本身已是 varName 口径
        this.variableList = (rows || []).map(v => ({
          ...v,
          varName: v.key || v.varName,
          required: v.required === true || v.required === 1 ? 1 : 0
        }))
      }).catch(() => {
        this.variableList = FALLBACK_VARIABLES.slice()
        this.varsDegraded = true
      }).finally(() => { this.varsLoading = false })
    },
    onBizTypeChange(code) {
      this.varKeyword = ''
      this.loadBizVariables(code)
    },
    bizTypeLabel(code) {
      return { device_offline: '设备离线', order_dispatch: '工单派单', login_code: '登录验证码' }[code] || code
    },
```

3. `handleAdd`（549-559）：删除 `this.resetPanelState()` 中对场景的依赖即可（方法本身保留，见下条）；新增时 `templateForm.templateCode=''`，变量面板显示空态。
4. `handleUpdate`（576-580）替换为：

```js
      if (row.templateCode) {
        // 编辑时按业务类型加载变量清单（仅作用于变量面板与预览，不写回编码）
        this.loadBizVariables(row.templateCode)
      }
```

5. `resetPanelState`（626-636）删除 `this.activeSceneCode = ''` 一行，其余保留。
6. `doPreview` payload（718-723）中 `sceneCode: this.activeSceneCode || undefined` 改为 `bizType: this.templateForm.templateCode || undefined`。
7. `channelDotClass`（763-768）替换为：

```js
    channelDotClass(t) {
      if (t === 'pushplus') return 'dot-push'
      if (t === 'aliyun_sms' || t === 'sms') return 'dot-sms'
      if (t === 'wechat') return 'dot-wx'
      return 'dot-web'
    },
```

- [ ] **Step 8: `messageVars.js` 兼容新契约**

1. `isRequired`（80-82 行）改为兼容 boolean：

```js
export function isRequired(variable) {
  return variable && (variable.required === true || variable.required === 1 || variable.required === '1')
}
```

2. `buildSampleVars`（107-114 行）的 `v.varName` 改为 `(v.varName || v.key)`，`v.varType` 改为 `(v.varType || v.type)`：

```js
export function buildSampleVars(variables) {
  const vars = {}
  ;(variables || []).forEach(v => {
    const name = v.varName || v.key
    if (!name) return
    vars[name] = v.example != null && v.example !== '' ? v.example : fallbackValue(name, v.varType || v.type)
  })
  return vars
}
```

3. grep 全 `netsight-ui/src` 确认 `groupVariables` 仅模板页引用（Step 5 已移除）；若无其他引用，删除该函数（48-77 行）及其注释；`FALLBACK_VARIABLES` 保留（降级用）。

- [ ] **Step 9: 验证**

1. 打开「消息模板」页：搜索区通道下拉仅三族；新增弹窗业务类型下拉三项；选择 device_offline 后变量面板出现 7 个变量（device_name/device_ip/device_type/location/severity_text/tenant_name/time），点击可插入；切换 order_dispatch 变量随之切换。
2. 编辑既有模板：业务类型禁用并回显，变量自动加载；微信模板字段映射弹层变量按钮可用。
3. 预览：Network 中 `POST /alert/template/preview` 请求体为 `{bizType, channelType, channelId, vars}`，返回渲染结果。
4. 保存一个 device_offline 模板，请求体不含 `sceneCode/variablesJson/receiverStrategyJson`。

- [ ] **Step 10: 提交**

```bash
git -C "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support" add netsight-ui/src/views/alert/template/index.vue netsight-ui/src/utils/messageVars.js
git -C "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support" commit -m "feat(notify-ui): 模板页改业务类型选择与扁平变量面板，预览改 bizType"
```

---

## Task 16: 渠道页删除测试功能 + 类型分组收敛

**Files:**

- Modify: `netsight-ui/src/views/alert/channel/index.vue`（795 行，已核实关键区段）

- [ ] **Step 1: 删除操作列测试按钮**

删除 126 行 `<el-button ... class="op-test" @click="handleTest(scope.row)">测试</el-button>`；操作列宽度 124 行 `width="160"` 改为 `width="120"`。

- [ ] **Step 2: 删除测试弹窗**

整段删除 226-268 行 `<!-- 测试渠道连通性弹窗 ... -->` 到对应 `</el-dialog>`。

- [ ] **Step 3: 脚本清理**

1. 273 行 import 去掉 `testChannel`：

```js
import { listChannel, channelOptions, getChannel, addChannel, updateChannel, delChannel, getChannelMeta, changeChannelStatus } from '@/api/alert/channel'
```

2. `typeGroups`（289-295 行）替换为：

```js
      typeGroups: [
        { label: '短信通知', types: ['aliyun_sms'] },
        { label: '微信', types: ['wechat'] },
        { label: '推送', types: ['pushplus'] }
      ],
```

3. 删除 data 中测试弹窗状态（299-306 行）：`testOpen/testLoading/testRow/testTarget/testResult/testTargets/lastTestAt`（含 299 行注释）。
4. 删除 computed 中 `testField`（330-369 行）与 `testNoTargetText`（370-375 行）。
5. `channelDotClass`（417-422 行）替换为：

```js
    channelDotClass(t) {
      if (t === 'aliyun_sms' || t === 'sms') return 'dot-sms'
      if (t === 'pushplus') return 'dot-push'
      if (t === 'wechat') return 'dot-wx'
      return 'dot-web'
    },
```

6. `stripLegacySmsKeys`（492-497 行）简化为：

```js
    stripLegacySmsKeys(channelType, cfg) {
      if (channelType !== 'aliyun_sms') return { ...(cfg || {}) }
      const out = { ...(cfg || {}) }
      ;['templateCode', 'templateId', 'templateVarNames'].forEach(k => delete out[k])
      return out
    },
```

7. 删除方法 `handleTest`（527-534）、`submitTest`（535-564）、`onTestClosed`（565-567）（含 527 行注释）。

- [ ] **Step 4: 样式清理**

在 `<style scoped>` 中删除仅测试弹窗使用的样式类：`.op-test`、`.test-dialog`、`.test-head`、`.test-section`、`.test-form`、`.test-result`、`.tr-title/.tr-cost/.tr-line/.tr-msg`（用 Grep 逐个定位，删除无引用的规则；`.channel-dot/.dot-*` 等列表与表单共用样式保留）。

- [ ] **Step 5: 验证**

1. 渠道列表操作列只剩「修改/删除」；页面无「测试」按钮与弹窗。
2. 新增渠道弹窗类型分组只有短信/微信/推送三组，动态参数表单与后端 `CHANNEL_META` 三族一致。
3. 列表健康检查、启用开关、配置 JSON 预览、密钥掩码功能不受影响。
4. 旧的 tencent_sms/dingtalk 等历史实例由 Task 3 迁移脚本清理；若迁移后仍有残留行，列表类型名按 `channelTypeName` 兜底显示原始 code（不影响新功能）。

- [ ] **Step 6: 提交**

```bash
git -C "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support" add netsight-ui/src/views/alert/channel/index.vue
git -C "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support" commit -m "feat(notify-ui): 渠道页删除连通性测试，类型分组收敛三族"
```

---

## Task 17: 事件页删除手动发送 + 类型下拉收敛

**Files:**

- Modify: `netsight-ui/src/views/alert/event/index.vue`（334 行，已逐行核实）

- [ ] **Step 1: 删除手动发送按钮区**

删除 38-43 行整个 `<!-- 操作按钮区 --> <el-row>...</el-row>`（含「手动发送」按钮）。

- [ ] **Step 2: 删除手动发送弹窗**

整段删除 100-122 行 `<!-- 手动发送弹窗 -->` 到对应 `</el-dialog>`。

- [ ] **Step 3: 脚本清理**

1. 147-149 行 import 改为：

```js
import { listEvent } from '@/api/alert/event'
import Pagination from '@/components/Pagination'
import tenantColumn from '@/mixins/tenantColumn'
```

（删除 `manualSend`、`contactOptions`、`channelOptions` 三个 import。）

2. `eventTypeOptions`（171-182 行）替换为：

```js
      eventTypeOptions: [
        { value: 'device_offline', label: '设备离线' },
        { value: 'gateway_offline', label: '网关离线' },
        { value: 'device_recovered', label: '故障恢复' },
        { value: 'gateway_recovered', label: '网关恢复' }
      ],
```

3. 删除 data 中 `manualOpen/manualLoading/contactOptions/channelOptions/manualForm/manualRules`（183-195 行）；`detailOpen/detailRow` 保留。
4. `created()`（200-204 行）改为仅 `this.getList()`。
5. 删除方法 `loadContacts`（206-210）、`loadChannels`（211-215）、`channelTypeName`（216-219，仅手动弹窗使用）、`handleManual`（236-240）、`submitManual`（241-263）。
6. `eventTypeText`（268-282）与 `eventTypeTag`（283-290）**保留全量映射**（历史事件行展示兜底，旧类型显示中文而非原始码）；`sourceText`（303-305）保留 `manual` 分支（历史数据展示）。
7. 删除仅手动弹窗使用的 `.tip-text` 样式（327-332 行）；`.sev-badge/.detail-content` 保留。

- [ ] **Step 4: 验证**

1. 事件中心页无「手动发送」按钮、无弹窗；搜索区事件类型下拉仅四项。
2. 列表、详情弹窗、状态/级别标签、分页正常；历史旧类型事件仍显示中文标签。
3. 浏览器 Network 不再出现 `/alert/event/manual` 与 `/alert/contact/options`、`/alert/channel/options`（本页）请求。

- [ ] **Step 5: 提交**

```bash
git -C "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support" add netsight-ui/src/views/alert/event/index.vue
git -C "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support" commit -m "feat(notify-ui): 事件页删除手动发送入口，类型筛选收敛离线/恢复"
```

---

## Task 18: 发送日志页通道筛选收敛 + 前端生产构建

**Files:**

- Modify: `netsight-ui/src/views/alert/log/index.vue`（202 行，已逐行核实）

- [ ] **Step 1: 通道筛选三族**

121-134 行 `channelTypeOptions` 替换为：

```js
      channelTypeOptions: [
        { value: 'aliyun_sms', label: '阿里云短信' },
        { value: 'wechat', label: '微信公众号' },
        { value: 'pushplus', label: 'PushPlus 推送' }
      ]
```

- [ ] **Step 2: 通道标签与历史兜底**

1. `channelTypeName`（164-167 行）替换为：

```js
    channelTypeName(t) {
      const o = this.channelTypeOptions.find(x => x.value === t)
      if (o) return o.label
      // 已下线渠道的历史日志：显示中文名而非原始码
      const legacy = {
        tencent_sms: '腾讯云短信(已停用)', dingtalk: '钉钉(已停用)',
        wechat_work: '企业微信群(已停用)', wechat_app: '企业微信应用(已停用)',
        feishu: '飞书(已停用)', serverchan: 'Server酱(已停用)',
        email: '邮件(已停用)', webhook: 'Webhook(已停用)'
      }
      return legacy[t] || t
    },
```

2. `channelTagType`（168-172 行）替换为：

```js
    channelTagType(t) {
      if (t === 'pushplus') return 'warning'
      if (t === 'aliyun_sms' || t === 'sms') return 'danger'
      if (t === 'wechat') return 'success'
      return 'info'
    },
```

- [ ] **Step 3: 生产构建**

Run:

```powershell
cd "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support\netsight-ui"
$env:Path="D:\DevTools\node16;"+$env:Path
npm run build:prod
```

Expected: 构建成功，`dist/` 生成；若报未使用变量/import 错误（如 `listTemplateScenes` 残留引用、`testChannel` 残留），按报错回到 Task 13-17 清理，不得用 `// eslint-disable` 压制。

- [ ] **Step 4: 前端收口检查**

```powershell
cd "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support\netsight-ui\src"
Select-String -Path "**\*.vue","**\*.js" -Pattern "testChannel|manualSend|listTemplateScenes|listTemplateVariables|activeSceneCode|sceneCode|tpl_"
```

Expected: 仅允许出现在历史注释/文档中；`src` 运行代码零命中（`sceneCode` 若有残留必须逐个确认是历史日志字段展示而非新链路）。

- [ ] **Step 5: 提交**

```bash
git -C "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support" add netsight-ui/src/views/alert/log/index.vue
git -C "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support" commit -m "feat(notify-ui): 发送日志通道筛选收敛三族并兼容历史渠道名"
```

---

## 部署阶段总览（Task 19-22，115 测试环境）

顺序与硬闸：

1. **Task 19 数据库**：全库备份 + 六张表表级备份 → 执行 v1.5.0 迁移 → 9.1-9.8 校验闸全部通过 → 幂等复跑一致。**闸未过禁止 Task 20 部署新 jar**（新 jar 依赖 `biz_type`、`template_id` 与新表结构）。
2. **Task 20 后端**：复用 `deploy/_deploy_channel_opt_115.py --tag v6-simplify --skip-frontend`（自动备份旧 jar/RELEASES、停旧启新、120s 健康轮询）→ 登录态只读接口冒烟。
3. **Task 21 前端**：复用同一脚本 `--tag v6-simplify --skip-backend`（自动打 dist tar、备份旧 dist、上传解压）→ nginx 静态验证 + 五页冒烟。
4. **Task 22 收尾**：`RELEASES.md` 台账（自动采集 md5/备份/校验/健康）→ 精确 git add 提交计划文件 → push `feature/wechat-mp-full-support`。

环境与凭据（沿用既有规范，勿改）：`115.159.194.149:22` root；密码只走环境变量 `$env:NAMS_SSH_PASSWORD`（或 `SSH_PASSWORD`），**不写入任何脚本/文件/日志**；远端 `/opt/nams-server`（`nams.env`、`start.sh`、`stop.sh`、`app.pid`、`app.log`、`backups/`、`RELEASES.md`），前端 `/opt/nams-ui/dist`（nginx 80，`/prod-api/` 反代 `127.0.0.1:8080`）；MySQL 凭据从 `nams.env` 的 `MYSQL_USER/MYSQL_PASSWORD/MYSQL_DB` 读取（`deploy/_mig115.py` 已验证该口径）；Redis 7 无密码。旧机 192.168.1.55、生产 1.94.26.126 禁止触碰。

---

## Task 19: 115 数据库备份 + v1.5.0 迁移执行 + 部署闸

> **R15 增补（D9，短信契约迁移节，先改 SQL 新 commit 再执行）**：
> 1. **执行前只读盘点（不写库，结果贴台账）**：`SELECT id,tenant_id,template_code,channel_type,enabled,needs_config,render_spec_json FROM notification_template WHERE channel_type='sms' AND del_flag=0;`，确认 115 上是否存在租户自配 `paramMap`/`providerTemplateCode`（R13 已确认 tenant0 基线 7 行：397 login_code、398/407/416 device_offline 三族、403/412/421 order_dispatch 三族，均 channel NULL；R15 后需补看 spec 实际内容）。
> 2. **追加迁移节到 `netsight-server/sql/netsight-upgrade-v1.5.0-notify-simplify-v6.sql`（新 commit，禁止 amend 已 Approved 的 ba280ba）**，全部幂等、可重跑：①tenant0 三业务 sms 基线行 spec 种子（login_code=`SMS_512231197`+code vars；device_offline/order_dispatch 模板号留空 + 推荐 vars 映射），仅在 spec 为空或旧 paramMap 形态时写入，不覆盖租户非空契约；②旧 `paramMap`→有序 `vars[]` 归一化（已知映射转换，无法确定的不猜、置 needs_config=1 并在报告列出）；③缺 `providerTemplateCode` 的启用中 sms 行置 `needs_config=1`（停用行不动）；④末尾追加 spec 分布校验查询（spec 8.5 第 7 条）。
> 3. 本地开发库先完整演练追加后的脚本（重复执行两次验证幂等），再到 115 执行；**115 执行属工作树外副作用，到达本任务时必须停下请用户确认后再跑**（沿用既有部署闸）。
> 4. 迁移后校验：device_offline/order_dispatch 基线行 `needs_config=1` 属预期（真实模板号待用户申请后页面填写或一条 UPDATE 补齐）；login_code 基线行模板号必须为 `SMS_512231197`。

**Files:**

- 无仓库新增文件（迁移 SQL 已在 Task 3 提交：`netsight-server/sql/netsight-upgrade-v1.5.0-notify-simplify-v6.sql`）。
- 临时执行器（不入库）：`C:\Users\Administrator\AppData\Local\Temp\nams_v6_migrate_115.py`（即 `$env:TEMP\nams_v6_migrate_115.py`）。

- [ ] **Step 1: 只读预检查（执行前留痕，不写库）**

用 paramiko 或 Navicat 连 115 库 `netsight`，执行并保存输出（贴入台账）：

```sql
-- 权限 id 核对（本项目无 sys_menu/sys_role_menu；66=手动发送、145=渠道测试；若 id 不符，先改 Task 3 脚本第 1 节再执行）
SELECT id, perm_name, perm_key FROM sys_permission WHERE id IN (66,145);
-- 渠道现状（迁移后应只剩 aliyun_sms/wechat/pushplus）
SELECT channel_type, COUNT(*) cnt FROM notify_channel GROUP BY channel_type;
-- 模板现状（含多族重复，迁移 3.3.1/3.7 会收敛）
SELECT template_code, channel_type, tenant_id, COUNT(*) cnt
FROM notification_template WHERE del_flag=0
GROUP BY template_code, channel_type, tenant_id ORDER BY 1,2,3;
-- 规则现状（迁移后仅 device_offline）
SELECT event_type, COUNT(*) cnt FROM notification_rule WHERE del_flag=0 GROUP BY event_type;
-- 日志总量（只增不改行，仅去前缀与改名）
SELECT COUNT(*) AS log_total FROM notification_log;
```

同时确认 Task 3 脚本已在本地开发库连续执行两遍且校验一致（Task 3 Step 3）。

- [ ] **Step 2: 创建迁移执行器（完整代码，逐字保存到 `$env:TEMP\nams_v6_migrate_115.py`）**

```python
# -*- coding: utf-8 -*-
"""
v6 消息通知简化：115 迁移执行器
备份（全库 dump + 六表表级备份）→ 上传 SQL → 执行 → 9.x 部署闸 → 幂等复跑。
用法（PowerShell，工作树根目录）：
  $env:NAMS_SSH_PASSWORD='***'
  python "$env:TEMP\nams_v6_migrate_115.py" 2>&1 | Tee-Object -FilePath "$env:TEMP\nams_v6_migrate_<时间戳>.log"
凭据只从环境变量读取，脚本不含口令。
"""
import os
import shlex
import sys
from datetime import datetime
from pathlib import Path

import paramiko

sys.stdout.reconfigure(encoding="utf-8")

HOST = os.environ.get("NAMS_SSH_HOST", "115.159.194.149")
PORT = int(os.environ.get("NAMS_SSH_PORT", "22"))
USER = os.environ.get("NAMS_SSH_USER", "root")
PASSWORD = os.environ.get("NAMS_SSH_PASSWORD") or os.environ.get("SSH_PASSWORD")

ROOT = Path(r"D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support")
LOCAL_SQL = ROOT / "netsight-server" / "sql" / "netsight-upgrade-v1.5.0-notify-simplify-v6.sql"
REMOTE_SQL = "/tmp/netsight-upgrade-v1.5.0-notify-simplify-v6.sql"
APP_DIR = "/opt/nams-server"
ENV_FILE = APP_DIR + "/nams.env"
BACKUP_DIR = APP_DIR + "/backups"
STAMP = datetime.now().strftime("%Y%m%d-%H%M%S")
TAG = "v6-simplify"

TABLES = ["notify_channel", "notification_template", "notification_rule",
          "notification_log", "message_scene", "message_variable"]

# 部署闸：chk -> 期望值（与迁移脚本第 9 节一一对应）
GATE_SQL = r"""
SELECT 'channel_bad' AS chk, COUNT(*) AS cnt FROM notify_channel WHERE channel_type NOT IN ('aliyun_sms','wechat','pushplus')
UNION ALL SELECT 'tpl_tenant_dup', COUNT(*) FROM (
  SELECT tenant_id, template_code FROM notification_template
  WHERE del_flag=0 AND tenant_id<>0 GROUP BY tenant_id, template_code HAVING COUNT(*)>1
) x
UNION ALL SELECT 'rule_unbound', COUNT(*) FROM notification_rule WHERE del_flag=0 AND template_id IS NULL
UNION ALL SELECT 'rule_invalid_binding', COUNT(*) FROM notification_rule r
  LEFT JOIN notification_template t ON t.id=r.template_id
  WHERE r.del_flag=0 AND r.enabled=1 AND r.template_id IS NOT NULL
    AND (t.id IS NULL OR t.tenant_id<>r.tenant_id OR t.channel_id IS NULL
         OR t.enabled<>1 OR t.del_flag<>0 OR t.template_code<>'device_offline')
UNION ALL SELECT 'dict_tables_left', COUNT(*) FROM information_schema.tables
  WHERE table_schema=DATABASE() AND table_name IN ('message_scene','message_variable')
UNION ALL SELECT 'rule_old_scene_col', COUNT(*) FROM information_schema.columns
  WHERE table_schema=DATABASE() AND table_name='notification_rule' AND column_name='scene_code'
UNION ALL SELECT 'rule_template_col', COUNT(*) FROM information_schema.columns
  WHERE table_schema=DATABASE() AND table_name='notification_rule' AND column_name='template_id'
UNION ALL SELECT 'log_old_scene_col', COUNT(*) FROM information_schema.columns
  WHERE table_schema=DATABASE() AND table_name='notification_log' AND column_name='scene_code'
UNION ALL SELECT 'log_biz_col', COUNT(*) FROM information_schema.columns
  WHERE table_schema=DATABASE() AND table_name='notification_log' AND column_name='biz_type'
UNION ALL SELECT 'tpl_bad_family', COUNT(*) FROM notification_template
  WHERE del_flag=0 AND channel_type NOT IN ('sms','wechat','pushplus')
UNION ALL SELECT 'baseline_rows', COUNT(*) FROM notification_template
  WHERE tenant_id=0 AND del_flag=0
"""
EXPECTED = {
    "channel_bad": 0, "tpl_tenant_dup": 0, "rule_unbound": 0,
    "rule_invalid_binding": 0, "dict_tables_left": 0,
    "rule_old_scene_col": 0, "rule_template_col": 1,
    "log_old_scene_col": 0, "log_biz_col": 1,
    "tpl_bad_family": 0, "baseline_rows": 7,
}

# 9.1-9.8 明细（多结果集，-t 表格输出，供台账留存）
DETAIL_SQL = r"""
SELECT channel_type, COUNT(*) AS cnt FROM notify_channel GROUP BY channel_type;
SELECT template_code, channel_type, tenant_id, COUNT(*) AS cnt
  FROM notification_template WHERE del_flag=0
  GROUP BY template_code, channel_type, tenant_id ORDER BY 1,2,3;
SELECT event_type, COUNT(*) total, SUM(template_id IS NOT NULL) bound, SUM(template_id IS NULL) unbound
  FROM notification_rule WHERE del_flag=0 GROUP BY event_type;
SELECT COUNT(*) AS dict_tables_left FROM information_schema.tables
  WHERE table_schema=DATABASE() AND table_name IN ('message_scene','message_variable');
SELECT r.id, r.tenant_id, r.template_id FROM notification_rule r
  LEFT JOIN notification_template t ON t.id=r.template_id
  WHERE r.del_flag=0 AND r.enabled=1 AND r.template_id IS NOT NULL
    AND (t.id IS NULL OR t.tenant_id<>r.tenant_id OR t.channel_id IS NULL
         OR t.enabled<>1 OR t.del_flag<>0 OR t.template_code<>'device_offline');
"""


def main():
    if not PASSWORD:
        raise SystemExit("缺少 NAMS_SSH_PASSWORD / SSH_PASSWORD 环境变量")
    if not LOCAL_SQL.is_file():
        raise SystemExit(f"迁移脚本不存在: {LOCAL_SQL}")

    c = paramiko.SSHClient()
    c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
    c.connect(HOST, PORT, USER, PASSWORD, timeout=20, banner_timeout=30, auth_timeout=30)
    sftp = c.open_sftp()

    def run(cmd, check=True, timeout=600):
        _, o, e = c.exec_command(cmd, timeout=timeout)
        out = o.read().decode("utf-8", "replace")
        err = e.read().decode("utf-8", "replace")
        code = o.channel.recv_exit_status()
        if out.strip():
            print(out.strip()[-8000:])
        if err.strip():
            print("[stderr] " + err.strip()[-3000:])
        if check and code != 0:
            raise RuntimeError(f"远程命令失败({code}): {cmd[:200]}")
        return code, out, err

    env = f"set -a; . {shlex.quote(ENV_FILE)}; set +a; "
    mysql = ('mysql --default-character-set=utf8mb4 '
             '-u"$MYSQL_USER" -p"$MYSQL_PASSWORD" "$MYSQL_DB"')

    try:
        print("======== 1. 全库 mysqldump 备份（gzip） ========")
        dump = f"{BACKUP_DIR}/netsight-full-pre-{TAG}-{STAMP}.sql.gz"
        run(f"mkdir -p {shlex.quote(BACKUP_DIR)}; "
            f"{env}mysqldump -u\"$MYSQL_USER\" -p\"$MYSQL_PASSWORD\" "
            f"--default-character-set=utf8mb4 --single-transaction --routines --triggers "
            f"\"$MYSQL_DB\" | gzip > {shlex.quote(dump)}; "
            f"ls -lh {shlex.quote(dump)}")

        print("======== 2. 六张待改表表级备份（bak_<表>_v6） ========")
        for t in TABLES:
            run(env + f'{mysql} -e "CREATE TABLE IF NOT EXISTS bak_{t}_v6 AS SELECT * FROM {t};" '
                      f'2>/dev/null || echo "skip {t}（源表不存在）"', check=False)
        run(env + f'{mysql} -e "SELECT table_name FROM information_schema.tables '
                  f'WHERE table_schema=DATABASE() AND table_name LIKE \'bak\\_%\\_v6\';"')

        print("======== 3. 上传迁移 SQL ========")
        sftp.put(str(LOCAL_SQL), REMOTE_SQL)
        run(f"ls -l {shlex.quote(REMOTE_SQL)}; md5sum {shlex.quote(REMOTE_SQL)}")

        print("======== 4. 执行迁移（第一次） ========")
        code, _, _ = run(env + f"{mysql} < {shlex.quote(REMOTE_SQL)}", check=False)
        if code != 0:
            raise SystemExit("迁移失败：停止后续部署；按 stderr 修正后可幂等重跑；"
                             "必要时用全库 dump 或 bak_*_v6 恢复。")

        def gate(label):
            print(f"======== 5. 部署闸校验：{label} ========")
            _, out, _ = run(env + f"{mysql} -N -B -e {shlex.quote(GATE_SQL)}", check=False)
            vals = {}
            for line in out.splitlines():
                parts = line.split("\t")
                if len(parts) == 2:
                    try:
                        vals[parts[0].strip()] = int(parts[1])
                    except ValueError:
                        pass
            ok = True
            for k, exp in EXPECTED.items():
                got = vals.get(k)
                mark = "OK  " if got == exp else "FAIL"
                if got != exp:
                    ok = False
                print(f"  [{mark}] {k}: 期望 {exp} / 实际 {got}")
            print("  ---- 9.1-9.8 明细 ----")
            run(env + f"{mysql} -t -e {shlex.quote(DETAIL_SQL)}", check=False)
            return ok

        if not gate("第一次执行后"):
            raise SystemExit("部署闸未通过：禁止部署新 jar。"
                             "rule_unbound>0 时在规则页补绑模板后重跑本脚本（幂等）；"
                             "baseline_rows<7 时停止并上报，不得新造基线文案。")

        print("======== 6. 幂等复跑（第二次执行同一 SQL） ========")
        run(env + f"{mysql} < {shlex.quote(REMOTE_SQL)}")
        if not gate("第二次复跑后"):
            raise SystemExit("幂等复跑后校验不一致，停止部署并排查。")

        print("======== 迁移完成：部署闸全部通过 ========")
        print(f"[STAMP] {STAMP}")
        print(f"[DUMP]  {dump}")
        print(f"[SQL]   {REMOTE_SQL}")
    finally:
        sftp.close()
        c.close()


if __name__ == "__main__":
    main()
```

- [ ] **Step 3: 运行执行器并留存日志**

```powershell
cd "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support"
$env:NAMS_SSH_PASSWORD='***'
$stamp = Get-Date -Format "yyyyMMdd-HHmmss"
python "$env:TEMP\nams_v6_migrate_115.py" 2>&1 | Tee-Object -FilePath "$env:TEMP\nams_v6_migrate_$stamp.log"
```

Expected:

- 全库 dump 生成（`/opt/nams-server/backups/netsight-full-pre-v6-simplify-<stamp>.sql.gz`，大小非 0）；
- 六张 `bak_*_v6` 表（源表不存在的字典表允许 skip）；
- 第一次执行无报错；部署闸 11 项全部 `OK`（`baseline_rows=7`、`rule_unbound=0`、`rule_invalid_binding=0`、`dict_tables_left=0`、旧列计数 0、新列计数 1、`tpl_bad_family=0`、`channel_bad=0`、`tpl_tenant_dup=0`）；
- 第二次幂等复跑结果完全一致。

- [ ] **Step 4: 异常处置（不绕过部署闸）**

- `rule_unbound>0`：在前端规则页（或 SQL 核对后）为未绑定规则选择同租户已绑实例的 `device_offline` 模板，保存后**重跑本脚本**（迁移幂等，4.3 会再次回填，已手工绑定的不覆盖）。
- `baseline_rows<7`：说明 115 缺少可复制的基线文案，**停止部署**，先在模板页补齐三业务三族基线（`tenant_id=0`、`channel_id=NULL` 草稿）或由用户确认文案来源后再跑；不得在脚本里新造文案。
- `rule_invalid_binding>0`：按明细 `r.id` 修复模板（跨租户/未绑实例/停用/非离线业务），重跑。
- 迁移报错：脚本幂等可直接修正后重跑；若需回滚，用 Step 2 的全库 dump 恢复（`gunzip < dump.sql.gz | mysql ...`），并同步回滚 jar（见 Task 22 回滚说明）。

- [ ] **Step 5: 提交（仅当迁移 SQL 本身被修正）**

若执行中发现 SQL 缺陷并修改了 `netsight-upgrade-v1.5.0-notify-simplify-v6.sql`：

```bash
git -C "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support" add netsight-server/sql/netsight-upgrade-v1.5.0-notify-simplify-v6.sql
git -C "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support" commit -m "fix(notify): v1.5.0 迁移脚本 115 执行修正"
```

执行器脚本在 `%TEMP%`，**不入库、不 `git add`**。

---

## Task 20: 后端部署 115 + 健康检查 + 登录态冒烟

**Files:**

- 复用历史部署脚本（已核实，勿改）：`deploy/_deploy_channel_opt_115.py`（paramiko；备份旧 jar 与 RELEASES.md → 上传 `jar.new` → 按 `app.pid` kill 旧进程 → `mv` 替换 → `cd /opt/nams-server && ./start.sh` → 120s 轮询 `/actuator/health` 200，失败自动 `tail app.log`）。
- 临时冒烟脚本（不入库）：`%TEMP%\nams_v6_smoke.py`。

- [ ] **Step 1: 确认部署产物**

Task 12 已执行 `mvn clean package -DskipTests`。若 Task 12 之后又改过后端代码，重新打包：

```powershell
cd "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support\netsight-server"
& "D:\DevTools\apache-maven-3.9.6\bin\mvn.cmd" clean package -DskipTests
Get-FileHash ".\target\netsight-server.jar" -Algorithm MD5
```

Expected: `netsight-server/target/netsight-server.jar` 存在（约 110MB），记录 MD5 供台账。

- [ ] **Step 2: 部署后端（跳过前端）**

```powershell
cd "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support"
$env:NAMS_SSH_PASSWORD='***'
python deploy/_deploy_channel_opt_115.py --tag v6-simplify --jar netsight-server/target/netsight-server.jar --skip-frontend
```

Expected:

- 旧 jar 备份：`/opt/nams-server/backups/netsight-server.jar.bak-v6-simplify-<stamp>`；
- 台账备份：`/opt/nams-server/backups/RELEASES.md.bak-v6-simplify-<stamp>`；
- 上传大小与本地一致；重启后 `curl /actuator/health` 返回 `200` 且 body 含 `UP`；
- 输出新 jar md5/size/pid。若 120s 未健康，脚本会打印 `app.log` 末尾 120 行：按 `systematic-debugging` 定位（重点：迁移闸未过导致缺列、`nams.env` 未加载、Bean 构造器参数不匹配），**不得**在未定位前反复重启。

- [ ] **Step 3: 创建登录态冒烟脚本（完整代码，保存到 `$env:TEMP\nams_v6_smoke.py`）**

```python
# -*- coding: utf-8 -*-
"""
v6 后端冒烟：健康检查 + 启动异常扫描 + 真实短信登录 + 五个只读接口断言。
用法：$env:NAMS_SSH_PASSWORD='***'; python "$env:TEMP\nams_v6_smoke.py"
"""
import os
import sys
import paramiko

sys.stdout.reconfigure(encoding="utf-8")

HOST = os.environ.get("NAMS_SSH_HOST", "115.159.194.149")
PORT = int(os.environ.get("NAMS_SSH_PORT", "22"))
USER = os.environ.get("NAMS_SSH_USER", "root")
PASSWORD = os.environ.get("NAMS_SSH_PASSWORD") or os.environ.get("SSH_PASSWORD")

BASH = r'''
set -u
BASE=http://127.0.0.1:8080
PHONE=18667800006
echo "===== 1. 健康检查 ====="
curl -s -o /tmp/v6_health.out -w 'HTTP %{http_code}\n' "$BASE/actuator/health"
cat /tmp/v6_health.out; echo

echo "===== 2. 启动后异常扫描（app.log 最近 400 行） ====="
tail -n 400 /opt/nams-server/app.log | grep -nE 'ERROR|Exception|Caused by' | tail -30 || true
echo "(以上若有历史堆栈，需结合时间戳确认是否为本次启动后新增)"

echo "===== 3. 登录验证码（真实短信 1 条，测试机 admin） ====="
curl -s -X POST "$BASE/auth/sms-code?phone=$PHONE" -H 'Content-Type: application/json'
echo
sleep 2
CODE=$(redis-cli get "netsight:sms:code:$PHONE")
echo "Redis 取码: $CODE"
if [ -z "$CODE" ]; then echo "!! 未取到验证码，跳过登录态接口"; exit 0; fi
LOGIN=$(curl -s -X POST "$BASE/auth/login" -H 'Content-Type: application/json' \
  -d "{\"phone\":\"$PHONE\",\"code\":\"$CODE\",\"clientType\":\"pc\"}")
echo "登录响应前 300 字: ${LOGIN:0:300}"
TOKEN=$(echo "$LOGIN" | grep -o '"token":"[^"]*"' | head -1 | cut -d'"' -f4)
if [ -z "$TOKEN" ]; then echo "!! 未取到 token，停止"; exit 0; fi
echo "TOKEN 前 20 位: ${TOKEN:0:20}..."

echo "===== 4. 只读接口冒烟 ====="
META=$(curl -s -H "Authorization: Bearer $TOKEN" "$BASE/alert/channel/meta")
echo "--- /alert/channel/meta"
echo "$META" | head -c 1500; echo
echo "$META" | grep -q 'aliyun_sms' && echo "PASS meta 含 aliyun_sms" || echo "FAIL meta 缺 aliyun_sms"
echo "$META" | grep -q 'wechat' && echo "PASS meta 含 wechat" || echo "FAIL meta 缺 wechat"
echo "$META" | grep -q 'pushplus' && echo "PASS meta 含 pushplus" || echo "FAIL meta 缺 pushplus"
echo "$META" | grep -qE 'tencent_sms|dingtalk|wechat_work|email' && echo "FAIL meta 残留已删渠道" || echo "PASS meta 无已删渠道"

VARS=$(curl -s -H "Authorization: Bearer $TOKEN" "$BASE/alert/template/biz-variables?bizType=device_offline")
echo "--- /alert/template/biz-variables?bizType=device_offline"
echo "$VARS" | head -c 1500; echo
[ "${#VARS}" -gt 50 ] && echo "PASS 变量面板非空" || echo "FAIL 变量面板为空"

TPL=$(curl -s -H "Authorization: Bearer $TOKEN" "$BASE/alert/template/list?pageNum=1&pageSize=20")
echo "--- /alert/template/list"
echo "$TPL" | head -c 1200; echo
echo "$TPL" | grep -q '"channelId"' && echo "PASS 模板含 channelId" || echo "FAIL 模板缺 channelId"

RULES=$(curl -s -H "Authorization: Bearer $TOKEN" "$BASE/alert/rule/list?pageNum=1&pageSize=20")
echo "--- /alert/rule/list"
echo "$RULES" | head -c 1200; echo
echo "$RULES" | grep -q '"templateId"' && echo "PASS 规则含 templateId" || echo "FAIL 规则缺 templateId"
echo "$RULES" | grep -q 'sceneCode' && echo "FAIL 规则残留 sceneCode" || echo "PASS 规则无 sceneCode"

LOGS=$(curl -s -H "Authorization: Bearer $TOKEN" "$BASE/alert/log/list?pageNum=1&pageSize=5")
echo "--- /alert/log/list"
echo "$LOGS" | head -c 1200; echo
echo "$LOGS" | grep -q '"bizType"' && echo "PASS 日志含 bizType" || echo "FAIL 日志缺 bizType"
echo "$LOGS" | grep -q 'sceneCode' && echo "FAIL 日志残留 sceneCode" || echo "PASS 日志无 sceneCode"
echo "===== 冒烟结束 ====="
'''


def main():
    if not PASSWORD:
        raise SystemExit("缺少 NAMS_SSH_PASSWORD / SSH_PASSWORD")
    c = paramiko.SSHClient()
    c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
    c.connect(HOST, PORT, USER, PASSWORD, timeout=20, banner_timeout=30, auth_timeout=30)
    sftp = c.open_sftp()
    try:
        with sftp.open("/tmp/nams_v6_smoke.sh", "w") as f:
            f.write(BASH.encode("utf-8"))
        sftp.chmod("/tmp/nams_v6_smoke.sh", 0o755)
        _, o, e = c.exec_command("bash /tmp/nams_v6_smoke.sh", timeout=240)
        print(o.read().decode("utf-8", "replace"))
        err = e.read().decode("utf-8", "replace")
        if err.strip():
            print("[stderr]", err[-3000:])
    finally:
        sftp.close()
        c.close()


if __name__ == "__main__":
    main()
```

- [ ] **Step 4: 运行冒烟并判定**

```powershell
$env:NAMS_SSH_PASSWORD='***'
python "$env:TEMP\nams_v6_smoke.py"
```

Expected（逐项核对输出）：

1. health `HTTP 200` + `UP`；
2. 最近 400 行无**本次启动后新增**的 ERROR/Exception（历史堆栈按时间戳甄别，必要时 `grep` 启动时间之后的行）；
3. 短信码接口返回成功、Redis 取到 6 位码、登录返回 `token`；
4. 五个只读接口均 200，且断言全部 `PASS`：meta 仅三族、biz-variables 非空、模板含 `channelId`、规则含 `templateId` 且无 `sceneCode`、日志含 `bizType` 且无 `sceneCode`。

任一 FAIL：先按报错回到对应 Task 修复（后端代码问题走 Task 12 重新打包部署；数据问题走 Task 19 幂等重跑），不得改冒烟脚本断言去迁就。

- [ ] **Step 5: 真实发送链路冒烟（可选，执行前需用户确认）**

只读冒烟通过后，spec 9.3.5/9.3.6 的真实链路会向测试租户联系人发送真实短信/微信，**执行前必须向用户说明并获得确认**：

1. 设备离线：优先复用仓库既有脚本（先 Read 确认入参，勿凭记忆改）：`deploy/_e2e115.py`、`deploy/_notify115.py` 或 `deploy/gateway-sim/gateway_sim.py` 触发一条 `device_offline`；随后查 `GET /alert/log/list` 与库表 `notification_log`，断言：仅规则绑定模板对应的**一个渠道实例**产生一条发送日志（`channel_type` 为实例类型 `aliyun_sms/wechat/pushplus`、`biz_type=device_offline`），24h 内重复事件被去重，恢复后再离线可再次通知；更换模板绑定渠道后新事件走新渠道。
2. 人工派单：在前端工单页对一张待派单工单执行人工派单（Task 21 页面冒烟同步做），断言派单后 `notification_log` 出现 `biz_type=order_dispatch` 一条且仅一条；自动建单自动指派（D7）不产生通知日志，但工单 `repairer_id/repairer_name/dispatch_time/status` 正确回填。
3. 登录验证码短信已在 Step 3 覆盖（`dispatchDirect` 回归）；微信公众号 OAuth 登录回归放在 Task 21 人工清单。

- [ ] **Step 6: 提交**

本任务无仓库代码变更（部署脚本 `deploy/_deploy_channel_opt_115.py` 为历史文件，**不要 `git add`**；冒烟脚本在 `%TEMP%`）。若冒烟暴露代码缺陷并修复，按对应 Task 的提交规范精确 add 后重新走 Step 1-4。

---

## Task 21: 前端部署 115 + 五页冒烟

**Files:**

- 复用 `deploy/_deploy_channel_opt_115.py --skip-backend`（自动把 `netsight-ui/dist` 打成 `dist-<stamp>.tar.gz` 上传，旧 dist 备份为 `/opt/nams-ui/dist.bak-v6-simplify-<stamp>`，解压到 `/opt/nams-ui/dist`）。

- [ ] **Step 1: 确认 dist 产物**

Task 18 已执行 `npm run build:prod`。若 Task 18 之后又改过前端，重新构建：

```powershell
cd "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support\netsight-ui"
$env:Path="D:\DevTools\node16;"+$env:Path
npm run build:prod
```

Expected: `netsight-ui/dist/index.html` 存在，`dist/static` 资源齐全。

- [ ] **Step 2: 部署前端**

```powershell
cd "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support"
$env:NAMS_SSH_PASSWORD='***'
python deploy/_deploy_channel_opt_115.py --tag v6-simplify --skip-backend
```

Expected: 旧 dist 备份 `/opt/nams-ui/dist.bak-v6-simplify-<stamp>`；远端 `test -f /opt/nams-ui/dist/index.html` 通过；文件数与本地一致量级（历史约 220+ 文件）。

- [ ] **Step 3: Nginx 与静态资源验证（SSH 到 115 执行）**

```bash
curl -s -o /dev/null -w 'index HTTP %{http_code}\n' http://127.0.0.1/
curl -s http://127.0.0.1/ | grep -o '<title>[^<]*' | head -1
curl -s -o /dev/null -w 'prod-api health HTTP %{http_code}\n' http://127.0.0.1/prod-api/actuator/health
find /opt/nams-ui/dist -type f | wc -l
nginx -t
```

Expected: 首页 200 且标题为 NetSight 相关；`/prod-api/actuator/health` 200（nginx 配置未改，无需 reload；若 `nginx -t` 异常再按报错处理，不得顺手改配置）；`nginx -t` 显示 successful。

- [ ] **Step 4: 五页冒烟（浏览器，按 spec 9.3.1-9.3.4 逐项打勾）**

用浏览器访问 `http://115.159.194.149/`（admin / 手机 18667800006，验证码从 Redis 读，同 Task 20 Step 3）。可选：使用 Playwright 技能自动化（**先 Read `playwright-browser-automation/SKILL.md`** 再调用），逐页截图存 `deploy/_shots/v6-*.png`（该目录已存在，截图不入库）。

1. **渠道管理**：类型分组仅「阿里云短信 / 微信公众号 / PushPlus」三族；页面无「发送测试」按钮与测试弹窗；新增/编辑/启停/删除渠道实例正常；密钥字段掩码显示。
2. **模板管理**：业务类型下拉仅 `device_offline/order_dispatch/login_code` 三项；选择业务后变量面板展示对应扁平变量（device_offline 7 项左右）；列表中租户行每业务至多 1 行、基线 `tenant_id=0` 三族 7 行；表单内「绑定渠道实例」下拉只列启用实例，选中后只读类型显示族值；预览只渲染不发送；被规则引用的模板删除被拦截并提示。
3. **规则管理**：事件类型仅设备离线（`gateway_offline` 归一显示）；模板选择器只列已绑定渠道实例的模板；接收人多选、启用开关保存成功；列表显示绑定模板名与渠道；无场景编码/条件 JSON 列与表单项。
4. **事件中心**：无「手动发送」按钮与弹窗；事件列表/详情/WS 实时推送正常；操作日志页正常；恢复事件只清状态不发送。
5. **发送日志**：通道筛选仅三族；历史已下线渠道日志显示中文兜底名（如「腾讯云短信(已停用)」）；列表业务类型列展示 `bizType`；详情快照正常。
6. **回归项**：登录验证码短信正常（Task 20 已验）；微信公众号 OAuth 绑定/登录人工回归一次（spec 9.3.8）；工单人工派单后通知到达（与 Task 20 Step 5 联动）。

- [ ] **Step 5: 前端回滚（仅在冒烟失败且无法快速修复时）**

```bash
# 远端执行：把备份 dist 恢复为线上目录
mv /opt/nams-ui/dist /opt/nams-ui/dist.failed-v6-<stamp>
mv /opt/nams-ui/dist.bak-v6-simplify-<stamp> /opt/nams-ui/dist
nginx -s reload
```

- [ ] **Step 6: 提交**

无仓库代码变更（部署脚本与截图均不 `git add`）。若冒烟暴露前端缺陷，按 Task 13-18 对应任务修复、重新 `build:prod` 并重新执行 Step 2。

---

## Task 22: 台账留痕 + Git 提交推送 + 收尾

**Files:**

- 临时台账脚本（不入库）：`%TEMP%\nams_v6_release.py`；台账文件在远端 `/opt/nams-server/RELEASES.md`。

- [ ] **Step 1: 创建台账脚本（完整代码，保存到 `$env:TEMP\nams_v6_release.py`）**

```python
# -*- coding: utf-8 -*-
"""
v6 部署台账：自动采集 commit / jar md5 / 备份文件 / 健康检查 / 迁移闸结果，
幂等追加到 115 /opt/nams-server/RELEASES.md（同标题不重复追加）。
用法：$env:NAMS_SSH_PASSWORD='***'; python "$env:TEMP\nams_v6_release.py"
"""
import os
import shlex
import subprocess
import sys
from datetime import datetime
from pathlib import Path

import paramiko

sys.stdout.reconfigure(encoding="utf-8")

ROOT = Path(r"D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support")
HOST = os.environ.get("NAMS_SSH_HOST", "115.159.194.149")
PORT = int(os.environ.get("NAMS_SSH_PORT", "22"))
USER = os.environ.get("NAMS_SSH_USER", "root")
PASSWORD = os.environ.get("NAMS_SSH_PASSWORD") or os.environ.get("SSH_PASSWORD")

REMOTE = "/opt/nams-server"
RELEASES = REMOTE + "/RELEASES.md"
STAMP = datetime.now().strftime("%Y%m%d-%H%M%S")
DATE = datetime.now().strftime("%Y-%m-%d %H:%M")
HEADING = f"## {datetime.now():%Y-%m-%d} 消息通知极简改造 v6（1:1:1 单渠道）部署 115"

GATE_SQL = r"""
SELECT 'channel_bad' AS chk, COUNT(*) AS cnt FROM notify_channel WHERE channel_type NOT IN ('aliyun_sms','wechat','pushplus')
UNION ALL SELECT 'tpl_tenant_dup', COUNT(*) FROM (
  SELECT tenant_id, template_code FROM notification_template
  WHERE del_flag=0 AND tenant_id<>0 GROUP BY tenant_id, template_code HAVING COUNT(*)>1
) x
UNION ALL SELECT 'rule_unbound', COUNT(*) FROM notification_rule WHERE del_flag=0 AND template_id IS NULL
UNION ALL SELECT 'rule_invalid_binding', COUNT(*) FROM notification_rule r
  LEFT JOIN notification_template t ON t.id=r.template_id
  WHERE r.del_flag=0 AND r.enabled=1 AND r.template_id IS NOT NULL
    AND (t.id IS NULL OR t.tenant_id<>r.tenant_id OR t.channel_id IS NULL
         OR t.enabled<>1 OR t.del_flag<>0 OR t.template_code<>'device_offline')
UNION ALL SELECT 'dict_tables_left', COUNT(*) FROM information_schema.tables
  WHERE table_schema=DATABASE() AND table_name IN ('message_scene','message_variable')
UNION ALL SELECT 'rule_old_scene_col', COUNT(*) FROM information_schema.columns
  WHERE table_schema=DATABASE() AND table_name='notification_rule' AND column_name='scene_code'
UNION ALL SELECT 'rule_template_col', COUNT(*) FROM information_schema.columns
  WHERE table_schema=DATABASE() AND table_name='notification_rule' AND column_name='template_id'
UNION ALL SELECT 'log_old_scene_col', COUNT(*) FROM information_schema.columns
  WHERE table_schema=DATABASE() AND table_name='notification_log' AND column_name='scene_code'
UNION ALL SELECT 'log_biz_col', COUNT(*) FROM information_schema.columns
  WHERE table_schema=DATABASE() AND table_name='notification_log' AND column_name='biz_type'
UNION ALL SELECT 'tpl_bad_family', COUNT(*) FROM notification_template
  WHERE del_flag=0 AND channel_type NOT IN ('sms','wechat','pushplus')
UNION ALL SELECT 'baseline_rows', COUNT(*) FROM notification_template
  WHERE tenant_id=0 AND del_flag=0
"""

# 若 Task 20 Step 5 / Task 21 执行了真实发送链路验证，可用环境变量追加实际结论（会写入台账）：
#   $env:V6_SMOKE_NOTES='设备离线 webhook 触发，日志 id=xxx，仅 aliyun_sms 一条；人工派单 order_dispatch 一条'
SMOKE_NOTES = os.environ.get(
    "V6_SMOKE_NOTES",
    "只读接口冒烟（channel/meta、template/biz-variables、template/list、rule/list、log/list）与五页人工冒烟通过；"
    "真实短信登录验证码 1 条已验证；真实渠道发送链路（spec 9.3.5/9.3.6）当次执行情况以控制台日志与 notification_log 为准。"
)


def git(*args):
    r = subprocess.run(["git", "-C", str(ROOT), *args],
                       capture_output=True, text=True, encoding="utf-8")
    return r.stdout.strip()


def main():
    if not PASSWORD:
        raise SystemExit("缺少 NAMS_SSH_PASSWORD / SSH_PASSWORD")
    commit = git("rev-parse", "HEAD")
    branch = git("rev-parse", "--abbrev-ref", "HEAD")

    c = paramiko.SSHClient()
    c.set_missing_host_key_policy(paramiko.AutoAddPolicy())
    c.connect(HOST, PORT, USER, PASSWORD, timeout=20, banner_timeout=30, auth_timeout=30)

    def run(cmd, timeout=120):
        _, o, e = c.exec_command(cmd, timeout=timeout)
        return o.read().decode("utf-8", "replace"), e.read().decode("utf-8", "replace")

    env = f"set -a; . {shlex.quote(REMOTE + '/nams.env')}; set +a; "
    mysql = ('mysql --default-character-set=utf8mb4 '
             '-u"$MYSQL_USER" -p"$MYSQL_PASSWORD" "$MYSQL_DB"')

    health, _ = run("curl -s -o /tmp/v6_rel_health -w '%{http_code}' "
                    "http://127.0.0.1:8080/actuator/health; echo; cat /tmp/v6_rel_health")
    md5, _ = run(f"md5sum {REMOTE}/netsight-server.jar")
    size, _ = run(f"stat -c '%s bytes' {REMOTE}/netsight-server.jar")
    pid, _ = run(f"cat {REMOTE}/app.pid")
    jar_bak, _ = run(f"ls -t {REMOTE}/backups/netsight-server.jar.bak-v6-simplify-* 2>/dev/null | head -1")
    rel_bak, _ = run(f"ls -t {REMOTE}/backups/RELEASES.md.bak-v6-simplify-* 2>/dev/null | head -1")
    dist_bak, _ = run("ls -td /opt/nams-ui/dist.bak-v6-simplify-* 2>/dev/null | head -1")
    db_bak, _ = run(f"ls -t {REMOTE}/backups/netsight-full-pre-v6-simplify-* 2>/dev/null | head -1")
    gate_out, _ = run(env + f"{mysql} -N -B -e {shlex.quote(GATE_SQL)}")

    gate_lines = "\n".join(f"  - {ln}" for ln in gate_out.strip().splitlines() if ln.strip())

    entry = f"""
{HEADING}
- 部署时间：{DATE}（远端时间以 `date` 为准）
- 分支 / commit：`{branch}` @ `{commit}`
- 变更说明：消息通知模块 v6.1 极简重构——渠道仅阿里云短信/微信/PushPlus 三族；模板→渠道实例 1:1（channel_id 必填）、规则→模板 1:1（template_id 必填），事件命中后只发一次；事件仅保留设备离线（gateway_offline 归一为 device_offline）与人工派单通知；删除通用手动发送、渠道「发送测试」、scene 字典表与其余事件通知；D7 自动建单自动指派不发通知（仅人工派单 afterCommit 发送，含无事务兜底）；D4 删除腾讯云短信；D5 模板编码去 tpl_ 前缀、notification_log.scene_code 改名 biz_type；迁移脚本 `netsight-upgrade-v1.5.0-notify-simplify-v6.sql`（幂等，115 执行两遍结果一致）。
- 后端产物：`{REMOTE}/netsight-server.jar`
  - md5：`{md5.split()[0] if md5 else '未取到'}`；大小：{size.strip() or '未取到'}；pid：{pid.strip() or '未取到'}
  - 健康检查：`{health.strip().replace(chr(10), ' / ')}`
- 备份文件：
  - 旧 jar：`{jar_bak.strip() or '未找到'}`
  - 旧台账：`{rel_bak.strip() or '未找到'}`
  - 旧前端 dist：`{dist_bak.strip() or '未找到'}`
  - 全库 dump：`{db_bak.strip() or '未找到'}`
  - 表级备份：`bak_notify_channel_v6`、`bak_notification_template_v6`、`bak_notification_rule_v6`、`bak_notification_log_v6`、`bak_message_scene_v6`、`bak_message_variable_v6`（`CREATE TABLE IF NOT EXISTS ... AS SELECT *`）
- 迁移部署闸（9.1-9.8，台账脚本复跑当前库）：
{gate_lines}
  - 期望：channel_bad/tpl_tenant_dup/rule_unbound/rule_invalid_binding/dict_tables_left/rule_old_scene_col/log_old_scene_col/tpl_bad_family 均为 0；rule_template_col=1、log_biz_col=1、baseline_rows=7。
- 冒烟结果：{SMOKE_NOTES}
- 回滚方案：
  1. 后端：`cd {REMOTE}`，`./stop.sh`（或按 app.pid kill），用 `{jar_bak.strip() or 'backups/ 下 v6-simplify 备份'}` 覆盖 `netsight-server.jar`，先 `set -a; . ./nams.env; set +a` 再 `./start.sh`；
  2. 前端：将 `{dist_bak.strip() or '/opt/nams-ui/dist.bak-v6-simplify-*'}` 恢复为 `/opt/nams-ui/dist` 后 `nginx -s reload`；
  3. 数据库：用全库 dump 或 `bak_*_v6` 表恢复；`DROP TABLE/COLUMN` 与 `CHANGE COLUMN` 不可逆，**数据库回滚必须与 jar 回滚同批完成**（旧代码依赖 scene_code 列与 message_scene 表）。
"""

    sftp = c.open_sftp()
    try:
        with sftp.open(RELEASES, "r") as f:
            existing = f.read().decode("utf-8", "replace")
        if HEADING in existing:
            print("台账已存在同款标题，跳过追加（如需更新请手工编辑）")
        else:
            if not existing.endswith("\n"):
                existing += "\n"
            with sftp.open(RELEASES, "w") as f:
                f.write((existing + entry).encode("utf-8"))
            print("台账已追加：", RELEASES)
    finally:
        sftp.close()
        c.close()


if __name__ == "__main__":
    main()
```

- [ ] **Step 2: 运行台账脚本并人工核对**

```powershell
$env:NAMS_SSH_PASSWORD='***'
python "$env:TEMP\nams_v6_release.py"
```

Expected: 脚本自动采集的 md5/备份路径/健康/闸指标与 Task 19/20/21 控制台输出一致；打开 `/opt/nams-server/RELEASES.md` 确认新条目完整。若 Task 20 Step 5 或 Task 21 做了真实发送链路验证，先编辑脚本里的 `SMOKE_NOTES` 再运行（脚本幂等，已追加后不会覆盖，需手工补录时直接编辑远端文件）。

- [ ] **Step 3: 本地 git 精确提交（只 add 本次 v6 文件）**

先看状态，确认没有把并行未跟踪项带进来：

```powershell
cd "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support"
git status --short
```

Task 1-18 已按任务逐次提交；部署阶段唯一应新增的仓库文件是本实施计划（如还有遗漏的 v6 源码改动，按对应 Task 提交信息补提）：

```bash
git -C "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support" add docs/superpowers/plans/2026-12-09-notify-simplify-v6.md
git -C "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support" commit -m "docs(notify): v6 极简改造实施计划 Task1-22"
```

**禁止** `git add -A`；以下并行项保持未跟踪：`deploy/_wechat/inspect_*.py`、`deploy/_*.py` 临时部署脚本、点检改造文档、`zlm-config-sample.ini`、`deploy/_shots/` 截图、`%TEMP%` 下三个执行器。

- [ ] **Step 4: 推送 GitHub（部署完成后默认执行，无需再确认）**

```powershell
cd "D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support"
git push origin HEAD:feature/wechat-mp-full-support
```

若遇 schannel 证书报错，改用：

```powershell
git -c http.sslBackend=openssl -c http.sslCAInfo=C:\Users\Administrator\github-chain.pem push origin HEAD:feature/wechat-mp-full-support
```

Expected: 本地领先提交（`acc131e`、`7a9a789`、`8ee0d47`、`84a92e5` 及 Task 1-22 实施提交）全部推送到 `origin/feature/wechat-mp-full-support`；`git status -sb` 显示与远端一致。

- [ ] **Step 5: 任务收尾与交付汇报**

1. 任务系统：#248 标记 completed；实施阶段按 Task 1-22 新建/更新任务并逐项关闭。
2. 向用户汇报必须包含：迁移闸 11 项结果、jar md5 与健康检查、五页冒烟结论、备份文件清单（jar/dist/dump/表级）、RELEASES.md 台账位置、push 结果、回滚方法。
3. 点检口径提醒（**计划确认时一并向用户说明**）：v6.1 口径是删除既有 `InspectionNotifier` 与 `InspectionService` 调用块（D3）；用户 2026-12-09 指示「点检任务通知先不做了」撤销的是新增 `inspection_dispatch` 模板/通知的 v6.2 半成品。若用户希望**保留现有点检通知不删**，则需在编码前把 `InspectionNotifier`/`InspectionService` 调用块从 Task 10/11 删除清单移除，并同步调整 spec 与本计划（其余 v6 收口不变）。

---

## 计划自检（writing-plans self-review，写完后执行）

> 以下三项为计划作者在 2026-12-09 对照 HEAD `acc131e` 真实源码逐 Task 回修后的结论；执行者开工前仍应按各 Task 的 grep/测试闸复核。

- [x] **Spec 覆盖**：spec v6.1 第 3 章数据模型（Task 2/3）、第 4 章后端链路（Task 4-11）、第 5 章前端（Task 13-18）、第 8 章迁移与部署闸（Task 3/19）、第 9 章测试策略（Task 1/5-12/18/20/21）、第 10 章部署留痕（Task 19-22）逐项有对应任务。
- [x] **无占位符**：每个 Task 含真实文件路径、真实代码或可执行命令；部署脚本为完整可运行代码，无 TBD/TODO/「类似 Task N」。
- [x] **类型一致性**：模板 `channel_type` 全程为族值 `sms/wechat/pushplus`；渠道实例与日志 `channel_type` 为实例值 `aliyun_sms/wechat/pushplus`；前端模板页双映射、日志/渠道页实例映射；`biz_type` 三业务白名单与 `BizTypeRegistry` 一致。
- [x] **编号一致性**：Task 3 迁移节号为 1（权限）/2（渠道归一）/3.1-3.9（模板：3.3.1 租户去重、3.3.2 基线去重、3.4 归一、3.5 删非三族、3.6 删悬空、3.7 安全网、3.8 补齐、3.9 login_code 仅 sms）/4.1.1-4.1.3（规则归一去重与删除）/5.1-5.3（日志列）/8（校验）/9.1-9.8（部署闸），与 Task 19 闸指标一一对应；Task 15 步骤编号连续无重复。
- [x] **提交纪律**：每 Task 给出精确 `git add` 文件清单；部署临时脚本不入库；部署完成后才 push。

### 本轮逐行回修记录（对照 acc131e 真实源码）

1. **T2**：经全仓 grep 证实 `selectBySceneAndChannel`、`selectEnabledByScene`、`countEnabledSameSceneType` 零调用方（含测试），删除指令改为无条件直接删除。
2. **T3**：权限表从不存在的 `sys_menu/sys_role_menu` 改为真实的 `sys_permission`+`sys_role_permission`（菜单种子 id=66 手动发送、id=145 渠道测试）；渠道删除前先 `UPDATE notify_channel SET channel_type='wechat' WHERE channel_type='wechat_mp'`；模板迁移重写为「归一前先去重（3.3.1 租户行 ROW_NUMBER 保留最优、3.3.2 基线按族保留）→3.4 归一→3.5 删非三族→3.6 删悬空→3.7 安全网→3.8 补齐→3.9 login_code 仅 sms」，兼容 v1.1.3 旧唯一键与 v1.4.0 新唯一键两种 115 实况；规则 4.1.1 先 gateway_offline→device_offline、4.1.2 ROW_NUMBER 停用重复、4.1.3 删其余；5.2 历史值归一加 information_schema 守卫；T19 预检查同步改 sys_permission。
3. **T4**：Files 补 `SmsMessageRenderer.java`/`RendererTest.java`，移除不存在的 `SmsTemplateRegistryTest` 与归 T11 的 `MessageContextFactoryTest`；`SmsTemplateRegistry` 只留 3 Entry；`SmsMessageRenderer` 两处 `getScene()` 改 `getBizType()`；`MessageDictionaryService` 瘦身精确为 4 字段（无 NotificationTemplateMapper）；测试改为改造现有 `MessageDictionaryServiceTest`（删 2 字典用例、保留 4 preview 用例改 4 参构造）。
4. **T5**：Step 1 改为整文件替换 `MessageDispatchServiceTest`（15 用例完整可粘贴）：8 个 @Mock 与 8 参构造不变；`logMapper.insert` 桩改 `lenient()`（null-ctx 用例不写日志）；覆盖 dispatchByBizType 4 例（含 sms 模板/aliyun_sms 实例族匹配、无模板、待配置）、dispatchWithTemplate 7 例（单次透传、未绑实例、族不匹配、渲染异常、未注册、pushplus 成功、null ctx）、dispatchDirect 2 例（显式 receivers 不触联系人服务、无模板）、camelCase 别名 1 例；Step 3 保留 dispatchDirect 显式 receivers 覆盖分支；Step 4 期望同步为 15 用例全绿。
5. **T6**：`NotificationRuleServiceTest` 整文件替换为 11 用例（构造器 3 参 `ruleMapper, templateMapper, new ObjectMapper()`），异常文案与 Step 3 实现逐字一致（请选择绑定的消息模板/不存在或不属于当前租户/规则只能绑定设备离线通知模板/已停用/未配置渠道实例/当前仅支持设备离线通知规则）；Step 3 明确只删 `validateScene`，`parseCondition` 保留到 T7 与 `matchCondition` 同批删（避免 T6→T7 间编译断裂）；`NotificationTemplateServiceTest` 逐点改造（构造器加第 4 参 ruleMapper mock，helper 与全部 tpl_ 编码改 device_offline/order_dispatch，现有 8 用例断言全保留，追加 6 个新用例），实现段文案（不支持的模板业务类型/族不允许/内置不可删/被规则绑定不可删/内置族不可改）与测试断言逐字一致。
6. **T7**：Step 2 同步删除 `NotificationRuleService.parseCondition`（146-156）；恢复块补删遗留键 `:gateway_offline`；Step 4 补 `severity_text` 中文映射（critical→严重/warning→警告/info→信息/默认原值）；Step 5 测试改造给完整可粘贴方案（两处构造器追加第 11 参 templateMapper、删 manual 与 4 个 scene 用例、helper 三重载+AsyncResult 结果对象、共享桩 lenient、新增 4 用例）。
7. **T10**：补 `RealSmsCodeSender.java`+`SmsCodeSenderTest.java` 改造；`WorkOrderNotifier` 补 time 变量与 `TIME_FMT`；人工派单用例 repairer(2,22L) 后显式 `setId(26L)`；Step 7 三个点检测试构造器行号（Repair 68/Merge 56/Approval 62）已与 HEAD 逐一核对一致；测试命令含三个 InspectionService*Test。
8. **T11**：补删 `MessageContextFactory.java`+`MessageContextFactoryTest.java`（主代码零引用死类）；Step 5 grep 清单含 InspectionNotifier/checkLowStockAndNotify 等。
9. **T14**：`loadTemplates` 去掉后端不接收的 templateCode/enabled 查询参数，改 `listTemplate({pageNum:1,pageSize:200})` 后前端 filter `templateCode==='device_offline' && enabled===1 && channelId!=null`；Network 核对行同步。
10. **T19**：部署闸 11 项期望值与 T3 第 9 节一一对应，预检查权限表改 sys_permission。

### 已知口径歧义（编码前需用户确认，见 T22 Step 5.3）

- v6.1 D3 口径为**删除既有 `InspectionNotifier` 及 `InspectionService` 256-269 行调用块**（点检任务本体 #168/#169/#171-174 不受影响）。2026-12-09 用户「点检任务通知先不做了」撤销的是新增 `inspection_dispatch` 的 v6.2 半成品（spec 已 `git checkout` 回退至 `acc131e`，从未提交）。若用户本意是**保留现有点检通知（不新增、不改造）**，编码前须把 InspectionNotifier/InspectionService 调用块/InspectionNotifierTest 从 T10 Step 7 与 T11 删除清单移除，并同步改 spec 与本计划；默认仍按 v6.1 删除口径执行。


