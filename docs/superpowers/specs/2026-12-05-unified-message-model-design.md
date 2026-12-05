# 统一消息组装模型设计（v1.4.0）

- 版本：v1.0（2026-12-05）
- 适用：NetSight / NAMS 通知域（短信、微信公众号、PushPlus，后续通道同理）
- 状态：设计待评审，本文不含业务代码改动
- 关联：`notification_template` / `notify_channel` / `notification_log` / `EventCenterService` / `NotificationChannelService`

---

## 0. 一句话结论

把“消息文案”从业务代码里彻底拿出来，收敛为一条固定链路：

```
业务动作 → MessageContext（场景 + 规范变量）
        → 模板行（场景 × 通道，声明文案与通道私有参数）
        → Renderer（按通道渲染并校验变量）
        → Sender（只负责鉴权与投递）
        → 发送日志（保存实际下发 payload）
```

业务代码不再拼文案、不再手写 camelCase 别名；发送器不再认识 `device_name`、`plan_name` 这类业务字段。

---

## 1. 现状问题与证据

| # | 问题 | 代码/数据证据 |
|---|---|---|
| 1 | 短信有“两个事实来源”：模板表正文只写日志，实际下发由通道实例的阿里云 `templateCode` 决定 | `AliyunSmsChannelSender` 第 68 行 `setTemplateParam(buildTemplateParam(request))`，从不使用 `request.content`；通道 4 配置 `SMS_512061244`，参数 `deviceName,deviceIp,time` |
| 2 | 一个短信通道被多个业务场景共用 | 通道 4 同时被 `tpl_device_offline`、`tpl_manual`、`tpl_order_dispatch`、`tpl_stock_low` 绑定（模板 id 1/5/7/9） |
| 3 | 线上日志与实际短信不一致 | `notification_log` 3509：`inspection_dispatch` 发往通道 13，日志正文为点检文案，通道 13 实际模板是设备离线 `SMS_512061244`，点检变量全部取不到 |
| 4 | 脏模板与占位符 | 模板 42/52/67/…/380（PushPlus `tpl_order_dispatch`）正文为 `9001`；39 为 `100`；41 为“测试内容”；374/395 微信 `templateId` 为 `<服务号模板ID，申请后回填>`，日志 3521 报 `40037` |
| 5 | 模板与通道解绑状态不一致 | 租户 1 的 `tpl_inspection_dispatch`（390/391/392）`channel_id` 全为 NULL，当前代码直接跳过，租户 1 点检通知不会发送 |
| 6 | 变量两套命名靠“手工双写” | 告警链路只注入 snake_case（`EventCenterService.buildVars`）；工单/点检通知手工补 camelCase（`WorkOrderNotifier` 第 74–93 行、`InspectionNotifier` 第 96–110 行）；`AliyunSmsChannelSender.toSystemKey` 只硬编码 8 个映射 |
| 7 | 登录验证码完全在体系外 | `RealSmsCodeSender.send` 直接取通道实例发送，无模板行、无 `notification_log`、无重试记录 |
| 8 | 告警自动派单不通知维修人 | `WorkOrderService` 仅在手工 `dispatch()` 的 afterCommit 里调用 `notifyRepairer`（第 486 行） |

结论：**“消息组装”被拆成了 5 个互不知情的位置**——业务 Notifier、EventCenter、模板表、通道实例配置、发送器内部。统一的关键不是“把代码搬到一起”，而是**确定唯一事实来源**。

---

## 2. 目标与非目标

### 2.1 目标

1. 所有对外消息（含登录验证码）共用一套场景、变量、模板、渲染、日志模型。
2. 模板行是文案与通道私有参数的唯一事实来源；通道实例只保留凭据与限流参数。
3. 变量统一 snake_case，camelCase 由渲染层自动生成，不再手工双写。
4. 变量缺失时**拒绝发送**并给出缺失变量名，禁止“发出去但内容空白”。
5. 日志能回答“用户实际收到了什么”：保存通道模板号与实际参数。
6. 模板页可按场景编辑、预览、测试发送；未知变量在保存时被拦截。
7. 平台基线模板（`tenant_id=0`）+ 租户覆盖：新租户开箱继承基线，需要差异化时再写覆盖行，不再按租户复制整套模板。

### 2.2 非目标（本轮不做）

- 不做可视化拖拽编排、多语言模板；
- 不替换阿里云/微信/PushPlus 的供应商侧模板审核流程；
- 不改变现有事件、规则、联系人、去重与频控机制。

---

## 3. 概念模型

### 3.1 场景（Scene）

场景 = 一类业务消息，沿用现有 `template_code` 作为场景编码，避免迁移规则引用。

| 场景编码 | 名称 | 来源模块 | 触发点 |
|---|---|---|---|
| `tpl_login_code` | 登录验证码 | system | `AuthService.sendSmsCode` |
| `tpl_device_offline` | 设备离线 | alert | 网关/AlertManager 事件 |
| `tpl_device_line` | 外线异常 | alert | 事件 |
| `tpl_device_recovered` | 设备恢复 | alert | 事件 |
| `tpl_device_cpu_high` | CPU 过高 | alert | 事件 |
| `tpl_device_mem_high` | 内存过高 | alert | 事件 |
| `tpl_order_dispatch` | 工单派单 | workorder | 手工派单 / 自动派单（补齐） |
| `tpl_inspection_dispatch` | 点检任务 | inspection | 任务生成 |
| `tpl_stock_low` | 备件库存预警 | spare | 库存阈值 |
| `tpl_manual` | 手动通知 | alert | 管理端手动发送 |

`tpl_device_offline_aliyun` 作为历史别名保留只读，迁移后归并到 `tpl_device_offline`。

### 3.2 消息上下文（MessageContext）

唯一组装产物的载体，业务侧只填“事实”，不填“文案”。

```java
public final class MessageContext {
    private final String scene;          // 场景编码，如 tpl_order_dispatch
    private final Long tenantId;
    private final String bizId;          // 工单号/任务号/设备编码
    private final String title;          // 场景标题，如“工单派发”
    private final String severity;       // critical/warning/info
    private final LocalDateTime occurredAt;
    private final String jumpUrl;        // H5 跳转
    private final Map<String, String> vars; // 规范变量（snake_case）

    public static Builder builder(String scene, Long tenantId, String bizId) { ... }
}
```

`MessageContextFactory` 统一补齐公共变量，业务侧不再自己算：

```java
ctx.putDevice(device)        // device_name/device_ip/device_type/location/device_no
   .putOrder(order, repairer)
   .putInspection(task, plan, deviceCount)
   .putTenantName(...)       // tenant_name
   .putTime(...)             // time = yyyy-MM-dd HH:mm:ss
   .putSeverityText(...)     // severity_text
   .putStatusText(...)
   .putJumpUrl(...);         // jump_url
```

**改造后**：`WorkOrderNotifier`、`InspectionNotifier`、`EventCenterService.buildVars` 都只构造 `MessageContext`，删除 camelCase 双写。

### 3.3 模板行（Template）

一条模板行 = 一个场景 × 一个通道实例。新增字段（详见第 5 节）：

| 字段 | 说明 |
|---|---|
| `template_code` | 场景编码 |
| `channel_type` / `channel_id` | 通道类型与实例，必须同租户、启用、类型一致 |
| `content` | 通用正文模板（短信兜底校验、PushPlus 正文、微信历史兼容） |
| `title_template` | 标题模板（PushPlus 标题、日志摘要） |
| `render_spec_json` | 通道私有参数（见下） |
| `spec_version` | 1=旧逻辑，2=统一模型 |
| `needs_config` | 1=参数缺失待运营配置，禁止发送 |

#### 短信 `render_spec_json`

```json
{
  "providerTemplateCode": "SMS_512061244",
  "signName": "慈溪思刊信息技术有限公司",
  "paramMap": {
    "deviceName": "device_name",
    "deviceIp": "device_ip",
    "time": "time"
  }
}
```

> 从此 `providerTemplateCode` 与 `paramMap` 跟着模板行走，不再从通道实例读取，彻底消除“一个实例被四类消息共用”的串文案问题。通道实例只保留 AK/SK、endpoint、region。

#### 微信 `render_spec_json`

```json
{
  "templateId": "-AItaLZ-5aAGMOxWJ4HHZ5y2AE0rt1DElL8nU0eS8-U",
  "urlTemplate": "{{jump_url}}",
  "fields": [
    {"key": "thing2", "value": "{{device_name}}", "default": "未知设备"},
    {"key": "phrase9", "value": "{{event_state}}", "default": "告警"}
  ]
}
```

`content` 在 `spec_version=2` 时仅作可读备份；渲染以 `render_spec_json` 为准。

#### PushPlus `render_spec_json`

```json
{
  "titleTemplate": "{{scene_title}}",
  "format": "html"
}
```

正文仍用 `content`（支持 Markdown/HTML），标题模板化，解决“所有推送都叫设备告警”的问题。

#### 3.3.1 平台基线与租户覆盖（本轮落地）

模板行分两层：

| 层 | `tenant_id` | 绑定实例 | 携带内容 |
|---|---|---|---|
| 基线行 | `0` | `channel_id=NULL`，不绑定实例 | 场景默认正文、字段布局、标题模板、兜底值 |
| 覆盖行 | 本租户 ID | 绑定本租户启用实例 | 覆盖文案/字段/私有参数；供应商模板号只能写在这里 |

**模板解析顺序**（`MessageTemplateResolver`，由 DispatchService 调用）：

1. 按 `scene_code + tenant_id` 找启用、绑定实例的覆盖行；
2. 覆盖行缺失的字段（正文、字段布局、标题模板）回落到同场景基线行；
3. 覆盖行与基线都缺必需项 → 判定缺模板，失败并落日志；
4. 基线行本身不直接发送，只作为兜底文案/布局来源。

**合并规则**：覆盖行非空字段优先；未配置字段从基线补；基线不含任何凭据，凭据始终来自 `notify_channel` 实例。

**内容边界**：

- 可进基线：通用文案措辞、微信字段顺序与兜底值、PushPlus 标题模板；
- 必须写在覆盖行：短信 `providerTemplateCode`/签名、微信 `templateId`（模板号绑定具体服务号/供应商，跨账号不通用）、通道凭据；
- 新租户开通：不复制模板行，直接继承基线；需要差异化时再写覆盖行。

### 3.4 渲染器（Renderer）

```java
public interface MessageRenderer {
    String channelType();
    RenderedMessage render(MessageContext ctx, NotificationTemplate tpl);
}

public record RenderedMessage(
        String title,
        String content,          // 可读正文/日志正文
        Map<String, Object> payload, // 通道实际参数（短信 param、微信 data、PushPlus 表单）
        String providerTemplateCode) {}
```

- `SmsMessageRenderer`：按 `paramMap` 取值；缺变量 → `MessageRenderException("缺失变量: device_ip")`；生成阿里云 `TemplateParam` JSON。
- `WechatMessageRenderer`：渲染 fields，按字段前缀截断（thing≤20、phrase≤5、character_string≤32 等），套用 `urlTemplate`，缺模板号直接失败。
- `PushplusMessageRenderer`：渲染 title/content，输出 `{title, content, template}`。
- `LegacyRenderer`：`spec_version=1` 时保持现行为，供灰度。

渲染器统一做变量校验：模板占位符必须属于场景变量字典，否则**保存时告警、发送时失败**。

### 3.5 传输器（Sender）

`NotificationChannelSender` 保留，但职责收窄为：

```java
SendResult send(RenderedMessage message, List<String> receivers,
                Map<String, Object> channelConfig, SendMeta meta);
```

删除 `buildTemplateParam`、`buildTitle`、`toSystemKey` 等业务拼装逻辑；`SendRequest` 仅保留投递所需字段。

### 3.6 发送日志

`notification_log` 增列：

- `scene_code`：场景；
- `payload_json`：实际下发参数（短信 `{templateCode, param}`、微信 `{templateId, data}`、PushPlus `{title, content}`）；
- `context_json`：变量快照。

日志正文与用户实际收到内容必须一致，可直接对账。

### 3.7 落地文件清单

| 类型 | 文件 | 说明 |
|---|---|---|
| 新增 | `modules/alert/message/MessageContext.java` | 上下文与 Builder |
| 新增 | `modules/alert/message/MessageContextFactory.java` | 设备/工单/点检/库存/登录变量装配 |
| 新增 | `modules/alert/message/MessageDispatchService.java` | 选模板→渲染→发送→日志 |
| 新增 | `modules/alert/message/MessageTemplateResolver.java` | 覆盖优先、基线回落的模板解析与字段合并 |
| 新增 | `modules/alert/message/render/MessageRenderer.java` | 渲染接口 |
| 新增 | `modules/alert/message/render/RenderedMessage.java` | 渲染产物 |
| 新增 | `modules/alert/message/render/SmsMessageRenderer.java` | 短信参数映射 |
| 新增 | `modules/alert/message/render/WechatMessageRenderer.java` | 微信字段与截断 |
| 新增 | `modules/alert/message/render/PushplusMessageRenderer.java` | 标题与正文 |
| 新增 | `modules/alert/message/render/LegacyRenderer.java` | `spec_version=1` 兼容 |
| 新增 | `modules/alert/entity/MessageScene.java`、`MessageVariable.java` + Mapper | 字典读取 |
| 修改 | `NotificationChannelService` | 保留手动发送入口，模板组逻辑迁入 DispatchService |
| 修改 | `AliyunSmsChannelSender` | 删除 `buildTemplateParam`/`toSystemKey`，直接读 `RenderedMessage.payload` |
| 修改 | `WechatMpChannelSender` | 删除描述符解析与变量渲染，只做 token/HTTP/截断兜底 |
| 修改 | `PushplusChannelSender` | 删除 `buildTitle`，标题取 `RenderedMessage.title` |
| 修改 | `EventCenterService` / `WorkOrderNotifier` / `InspectionNotifier` | 改为构造 `MessageContext`，删除 camelCase 双写 |
| 修改 | `RealSmsCodeSender` | 改调 `dispatchDirect("tpl_login_code", ...)` |
| 修改 | `WorkOrderService` | 自动派单补 `notifyRepairer` |
| 修改 | `netsight-ui/src/views/alert/template/index.vue` | 场景选择、变量选择器、预览、保存校验 |

---

## 4. 变量字典

### 4.1 命名规则

- 唯一规范名：`snake_case`；
- 自动别名：渲染时生成 `camelCase` 只读别名（`device_name → deviceName`），业务代码不再双写；
- 历史别名：`device_location → location`、`content` 保留；
- 变量值统一字符串化，空值写空串，禁止 `null` 字面量。

### 4.2 公共变量（所有场景可用）

| 变量 | 说明 | 示例 |
|---|---|---|
| `tenant_name` | 租户名称 | 青少年宫 |
| `scene_title` | 场景标题 | 点检任务提醒 |
| `time` | 消息时间 | 2026-12-05 15:11:42 |
| `biz_id` | 业务编号 | INSP2026120515114143 |
| `severity` / `severity_text` | 级别/中文 | critical / 严重 |
| `status_text` | 状态文案 | 待执行 |
| `jump_url` | 跳转地址 | http://www.netsightplus.cn/m/inspections |
| `content` | 自由正文（手动通知） | 今晚 22:00 割接 |

### 4.3 场景变量

| 场景 | 专属变量 |
|---|---|
| `tpl_device_*` | `device_name`、`device_ip`、`device_type`、`location`、`event_title`、`event_state`、`device_no` |
| `tpl_order_dispatch` | `order_no`、`repairer_name`、`fault_desc` + 设备变量 |
| `tpl_inspection_dispatch` | `plan_name`、`task_no`、`assignee_name`、`device_count`、`plan_date` |
| `tpl_stock_low` | `part_name`、`part_no`、`quantity`、`unit`、`safe_stock` |
| `tpl_login_code` | `code`、`expire_minutes`、`phone_masked` |

变量字典落库为 `message_variable`（见第 5 节），模板页的占位符提示、变量选择器、保存校验全部读这张表。

---

## 5. 数据模型变更

完整 DDL 见 `netsight-server/sql/netsight-upgrade-v1.4.0-unified-message-model.sql`。

### 5.1 `notification_template`

新增：

```sql
ALTER TABLE notification_template
  ADD COLUMN title_template   VARCHAR(255) DEFAULT NULL COMMENT '标题模板',
  ADD COLUMN render_spec_json JSON         DEFAULT NULL COMMENT '通道私有渲染参数',
  ADD COLUMN spec_version     TINYINT      NOT NULL DEFAULT 1 COMMENT '1旧逻辑 2统一模型',
  ADD COLUMN needs_config     TINYINT      NOT NULL DEFAULT 0 COMMENT '1待运营配置，禁止发送';
```

唯一键调整（原 `(tenant_id, template_code, channel_type)` 无法支持同一场景挂两个短信实例）：

```sql
ALTER TABLE notification_template DROP INDEX uk_template_code_channel;
ALTER TABLE notification_template
  ADD UNIQUE KEY uk_template_scene_channel (tenant_id, template_code, channel_id);
```

### 5.2 `notification_log`

```sql
ALTER TABLE notification_log
  ADD COLUMN scene_code    VARCHAR(64) DEFAULT NULL COMMENT '场景编码',
  ADD COLUMN payload_json  TEXT        DEFAULT NULL COMMENT '实际下发参数',
  ADD COLUMN context_json  TEXT        DEFAULT NULL COMMENT '变量快照';
```

### 5.3 新表

`message_scene`：场景注册（编码、名称、说明、所属模块）。

`message_variable`：变量字典（`scene_code` 取 `*`、变量组名或场景编码，解析顺序为公共 → 变量组 → 场景；字段含类型、是否必填、示例、说明、排序）。

### 5.4 登录验证码模板种子

新增 `tpl_login_code`（租户 1，绑定通道 3「平台登录认证」）：

```json
{
  "providerTemplateCode": "SMS_512231197",
  "paramMap": {"code": "code"}
}
```

### 5.5 平台基线模板种子

基线行统一 `tenant_id=0`、`channel_id=NULL`、`spec_version=2`、`enabled=1`、`needs_config=0`：

- **短信基线**：只存默认正文（日志/预览兜底），`render_spec_json` 不含 `providerTemplateCode`；供应商模板号由租户覆盖行提供；
- **微信基线**：`render_spec_json.fields` 默认字段布局 + `urlTemplate`，`templateId` 留空，由覆盖行回填；
- **PushPlus 基线**：默认正文 + `titleTemplate`。

基线种子的具体文案在 P1 实现时按第 4 节变量字典补齐；基线行不参与迁移脚本的存量清洗。

---

## 6. 关键流程

### 6.1 告警事件（设备离线等）

```
EventCenterService.asyncProcess
  → MessageContextFactory.fromEvent(event)          // 只注入事实
  → dispatchService.dispatch(ctx, contacts)
      → 查 tpl_device_offline 在租户下全部启用模板
      → 每条模板：校验 channelId / needs_config
      → renderer.render(ctx, tpl)  // 缺变量直接失败
      → sender.send(rendered, ...)
      → 写 notification_log（payload_json/context_json）
```

### 6.2 工单派单

`WorkOrderService.dispatch` 与自动派单（新增调用）→ `MessageContextFactory.fromOrder(order, repairer)` → 同一 dispatch。删除 `WorkOrderNotifier` 中的变量双写与模板查询。

### 6.3 点检任务

`InspectionService` 生成任务后 → `MessageContextFactory.fromInspection(task, plan, deviceCount)` → 同一 dispatch。`event.deviceName` 不再借用为“计划名”。

### 6.4 登录验证码

```
AuthService.sendSmsCode
  → code = generate()
  → MessageContext.of("tpl_login_code", 1, phone).put("code", code)
  → dispatchService.dispatchDirect(ctx, List.of(phone))
```

`dispatchDirect` 不要求 EventRecord，但同样走渲染、发送、日志与失败回滚（发送失败 → 删除 Redis 验证码并报错）。

### 6.5 手动发送

场景 `tpl_manual`：优先用该租户配置的模板行；若管理员临时选了未配置的通道，则以 `ctx.vars.content` 作为正文，并标记 `spec_version=0`（临时发送），日志注明“临时内容”。

---

## 7. 兼容与迁移

### 7.1 灰度兼容

- `spec_version=1`：完全走现有逻辑（`LegacyRenderer`），保证未迁移租户不受影响；
- `spec_version=2`：走统一渲染；
- `needs_config=1`：直接跳过并写失败日志“模板待配置”，**不再静默发出错误文案**。

### 7.2 四阶段

| 阶段 | 内容 | 可回滚 |
|---|---|---|
| P0 止血 | 清洗 `9001/100/测试内容`、微信占位模板号；点检短信统一到通道 16；PushPlus 标题按场景 | 是（仅数据） |
| P1 模型 | DDL、MessageContext、三个 Renderer、Sender 收窄、日志快照；登录验证码接入；基线 + 覆盖继承解析（`MessageTemplateResolver`） | 是（spec_version=1 兜底） |
| P2 迁移 | 存量模板行升级到 `spec_version=2`；运营申请后回填阿里云模板号 / 微信模板 ID 并启用对应行 | 是（恢复备份） |
| P3 治理 | 模板页预览/测试发送；自动派单补通知 | 是 |

### 7.3 清洗规则（脚本实现）

脚本：`deploy/migrate_unified_message.py`，默认 **dry-run**，`--apply` 才写库。

1. 备份 `notification_template` 全表（mysqldump，带时间戳）；
2. 模板与通道实例必须同租户、类型一致、启用；不满足 → `needs_config=1, enabled=0`；
3. 同一通道实例被多个场景绑定 → 只保留语义匹配的场景，其余置 `needs_config=1`（通道 4 保留设备离线）；
4. 短信：通道实例的 `templateVarNames` 必须覆盖模板占位符，否则置 `needs_config=1`（不猜测）；
5. 微信：`templateId` 为空或含 `<`/`回填` → 停用；
6. PushPlus：正文为纯数字、`测试内容`、长度 < 5 → 停用；
7. 模板名/编码含“测试”“test” → 停用（不删除）；
8. 输出《待运营配置清单》：租户、场景、通道、缺失项（阿里云模板号 / 微信模板 ID / 通道实例）。

### 7.4 34 个租户模板的处理策略

- 本轮不批量复制、不批量重建存量；只做“校验 + 停用不可用项 + 能自动推导的升级”；
- 工单派单、库存预警、手动通知三类短信在阿里云无独立模板，迁移后置 `needs_config=1, enabled=0` 停发；运营申请模板后，在覆盖行回填 `providerTemplateCode`/`paramMap` 并启用；
- 微信“点检任务提醒”占位 `templateId` 的行停用待回填；正式模板 ID 申请后回填并启用；
- 基线 + 覆盖本轮落地后，新租户不再复制模板行，直接继承平台基线，需要差异化时再写覆盖行。

---

## 8. 验收标准

| 项 | 标准 |
|---|---|
| 场景覆盖 | `tpl_login_code`、`tpl_device_offline`、`tpl_order_dispatch`、`tpl_inspection_dispatch`、`tpl_stock_low`、`tpl_manual` 各至少一条通道真实发送成功 |
| 变量一致性 | 同一场景在短信/微信/PushPlus 三通道使用同一份变量，无需业务代码双写 |
| 缺变量 | 删除某必填变量后发送，日志为失败且错误信息含变量名，用户侧无空文案消息 |
| 日志对账 | `payload_json` 中的 `providerTemplateCode`/`templateId` 与供应商后台记录一致 |
| 登录验证码 | 短信验证码在模板页可见、可切换通道、可在 `notification_log` 查到 |
| 脏数据 | `9001/100/测试内容/占位模板号` 全部 `enabled=0` 且有清单 |
| 基线继承 | 租户无覆盖行时回落到 `tenant_id=0` 基线；覆盖行缺失字段由基线补齐，不报错 |
| 回归 | 设备离线、恢复、工单派单、点检任务端到端各一次；PC 端模板页保存校验通过 |

---

## 9. 已定口径与风险

1. **【已定】阿里云短信三类场景待回填**：工单派单、库存预警、手动通知目前无独立模板号，迁移后置 `needs_config=1, enabled=0` 停发（不发错文案优于错发）；运营在控制台申请模板后，于覆盖行回填 `providerTemplateCode`/`paramMap` 并启用，不影响其他场景。
2. **【已定】微信点检模板 ID 待回填**：占位 `templateId` 的行停用；公众号后台申请正式模板后回填 `templateId` 启用，线上 40037 即消除。
3. **微信字段长度限制**：`thing` 20 字、`phrase` 5 字，点检计划名/工单描述可能被截断，需在模板页提示。
4. **唯一键调整**：`uk_template_scene_channel` 对 `channel_id=NULL` 不生效（MySQL 允许多个 NULL），NULL 行由脚本统一停用；基线行（`tenant_id=0`）除外，按基线规则保留。
5. **登录验证码改造涉及登录主链路**：需保留 `MockSmsCodeSender`（dev/test）与真实发送的 profile 隔离。
6. **自动派单补通知**：属于覆盖缺口修复，建议随 P1 一并做，避免“工单生成了但维修人不知道”。

---

## 附录 A：`render_spec_json` 字段约定

| 通道 | 字段 | 必填 | 说明 |
|---|---|---|---|
| aliyun_sms | `providerTemplateCode` | 是 | 阿里云模板 CODE |
| aliyun_sms | `signName` | 否 | 缺省用通道实例签名 |
| aliyun_sms | `paramMap` | 是 | `{供应商变量名: 规范变量名}` |
| wechat | `templateId` | 是 | 公众号模板 ID |
| wechat | `urlTemplate` | 否 | 支持 `{{jump_url}}` |
| wechat | `fields` | 是 | `[{key,value,default}]` |
| pushplus | `titleTemplate` | 否 | 缺省 `{{scene_title}}` |
| pushplus | `format` | 否 | 默认 `html` |

## 附录 B：变量完整清单

见 `message_variable` 种子数据（SQL 文件第 4 节），共 33 条记录、去重 32 个变量（公共 9、设备 7、工单 3、点检 5、库存 5、登录 3、手动 1，其中 `content` 在公共与手动各一条）。
