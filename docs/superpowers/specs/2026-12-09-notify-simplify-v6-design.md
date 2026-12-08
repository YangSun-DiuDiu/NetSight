# 消息通知模块极简改造方案 v6（渠道 / 模板 / 规则三骨架 + 两类通知）

- 文档日期：2026-12-09
- 分支：`feature/wechat-mp-full-support`
- 基线提交：`8ee0d47`（v5 Task1 两个本地未 push 提交 `84a92e5`、`8ee0d47` 之上）
- 文档状态：**待用户审阅**（brainstorming 架构设计阶段；审阅通过后转 `writing-plans` 出实施计划，定稿前不写实现代码）
- 取代关系：本方案取代 v5《消息通知三模块职责重划方案-v5-20261208.md》及其 17 Task 计划（v5 文档、计划、`.superpowers/sdd/2026-12-08-notify-responsibility-v5/` 全部保留为历史，不删除、不回滚 git 历史）。

---

## 0. 决策状态（重要：4 个澄清问题未收到选择，本方案按推荐默认设计）

本轮澄清卡片 120 秒未获应答，按交互规则以**推荐默认值**继续。以下 8 项决策在审阅时可逐条推翻；推翻后仅需调整对应章节与迁移脚本，不影响整体骨架。

| 编号 | 决策点 | 本方案默认 | 备选 |
|---|---|---|---|
| D1 | 命中规则后多渠道发送语义 | **fan-out 并行**：该业务类型下所有「已绑定实例且启用」的模板行各发一次，配了哪几个渠道就发哪几个；规则不选渠道 | B：规则指定唯一渠道实例（沿用当前 `selectSceneTemplate ... LIMIT 1` 的 1:1:1 行为，规则增加渠道字段） |
| D2 | 「设备离线通知」事件范围 | **网络设备离线 `device_offline` + 边缘网关离线 `gateway_offline` 合并**为同一业务类型，共用模板与规则；外线异常/CPU/内存/库存等通知全删 | B：仅 `device_offline`，`gateway_offline` 只入库不通知；C：再保留 `device_line_abnormal` |
| D3 | 点检任务通知 `InspectionNotifier`（在途任务 #170） | **删除**：删 Notifier 及 `InspectionService` 两处调用；点检任务本体（#168/#169/#171-174）不受影响，#170 取消 | 保留为第三类业务通知 |
| D4 | 短信供应商范围 | **仅保留阿里云短信 `aliyun_sms`**（115 生产与登录验证码均走它，渠道实例 id=3）；删除腾讯云 Sender/meta/种子 | 阿里云 + 腾讯云并存为短信族两个供应商 |
| D5 | 模板编码与日志列命名 | **去掉 `tpl_` 前缀**：`template_code` 取值改为 `device_offline/order_dispatch/login_code`；`notification_log.scene_code` 列改名 `biz_type` 并同步历史值 | 保守：保留 `tpl_xxx` 编码值与列名，仅删除 scene 字典表和前端场景选择器 |
| D6 | 渠道后台定时健康检查 `healthCheck`（每 5 分钟，写 `health_status/last_check_time`） | **保留**：它不发消息、不是手动测试，属于渠道实例运维状态 | 一并删除 |
| D7 | 派单通知触发点 | **保留两个 afterCommit 入口**：人工派单（`WorkOrderService:513`）与离线自动建单后的自动指派（`WorkOrderService:308`），二者都是「派单动作」 | 仅人工派单发，自动指派不发 |
| D8 | v5 未 push 提交 `84a92e5/8ee0d47` | **不回滚历史**，v6 直接在其上裁剪/改写；v5 引入的 `NotificationBusinessType` 等被新注册表取代 | 回滚两个提交后重做（不推荐，会丢失 review 记录） |

另有 5 个不单独提问、按默认处理的口径：

1. 设备恢复事件（`device_recovered/gateway_recovered`）保留 webhook/事件接入与「清 24h 去重键」副作用，但**不发通知**（恢复后再次离线可立即通知）。
2. `user_operation` 审计事件（`OperLogAspect`）与操作日志页保留，**只记录、不参与通知**。
3. 模板预览接口 `POST /alert/template/preview` 保留（只渲染、不发送）。
4. 微信公众号 OAuth 登录/绑定链路（`WechatOAuthService` 等）完整保留，依赖 `wechat` 类型渠道实例，与通知发送解耦。
5. 登录验证码 `RealSmsCodeSender` 走 `dispatchDirect` 保留，属系统内部链路，不进规则、不进事件中心。

---

## 1. 背景：用户锁定的四条原则

用户原话要点（2026-12-09）：

1. **渠道、模板、规则以及它们的职能，是整个消息模型的骨架**，不能再膨胀。
2. 全过程精简，不需要的或多余的环节全部删除：**scene 相关内容是多余的**；规则匹配只关心事件；事件类型只做**设备离线通知**与**派单通知**（派单通知由业务派单动作手动触发）；其他通知暂时都不做，**从代码里删除**。
3. **删除「手动发送通知」功能**：除测试渠道连通性外没有作用。
4. **删除渠道管理里的「消息发送测试」功能**：测试在开发阶段完成，由测试人员自行测试；代码生成后的测试效果由**发送日志**承担。

渠道仍分三种类型：**短信、微信、PushPlus**。

> 说明：原则 2 中「派单通知是手动触发的」按业务语义理解为——派单通知由**派单动作**（人工派单/系统自动指派）触发，而不是由事件中心的规则自动匹配触发；它与「手动发送通知」（管理员在事件中心自由填写内容、选渠道、选联系人的通用群发）是两个完全不同的功能，后者删除、前者保留。

---

## 2. 现状盘点（基于 HEAD `8ee0d47` 实读，非记忆）

### 2.1 渠道层（11 类 → 3 族）

- `NotifyChannelService.CHANNEL_META`（58-131 行）现有 11 类：`aliyun_sms`、`tencent_sms`、`dingtalk`、`wechat_work`、`wechat_app`、`wechat`（微信公众号模板消息，含 appId/appSecret/templateId/mockMode/限流/去重/OAuth 基址等字段）、`feishu`、`serverchan`、`pushplus`、`email`、`webhook`。
- 13 个 Sender 类（含 `MockPushplusChannelSender`、`MockWechatMpChannelSender` 两个 dev/test mock）。
- 手动测试：`NotifyChannelController` `POST /{id}/test`（91-99 行，权限复用 `alert:channel:edit`）→ `NotifyChannelService.testChannel`（246-299 行）+ `validateTestTarget/resolveTestReceivers/maskTarget` 等约 170 行私有方法；前端 `channel/index.vue` 测试按钮（126 行）、测试弹窗（226-265 行）、`handleTest/submitTest`（527-562 行）、`api/alert/channel.js:38-41 testChannel`。
- 定时健康检查：`healthCheck`（595-613 行，`@Scheduled` 5 分钟，写 `health_status/last_check_time`）——**保留（D6）**。
- 渠道实例 CRUD、AES 密钥加解密（678-697 行）、掩码、`resolveChannels`、`assertChannelUsable`、`requireOAuthChannel/requireTenantWechatChannelId`（微信 OAuth 依赖）均保留。

### 2.2 模板层（scene 概念重灾区）

- 表 `message_scene`（10 个种子场景：`tpl_login_code/tpl_device_offline/tpl_device_line/tpl_device_recovered/tpl_device_cpu_high/tpl_device_mem_high/tpl_order_dispatch/tpl_inspection_dispatch/tpl_stock_low/tpl_manual`）、`message_variable`（`*`/变量组/场景三级变量字典），建表于 `netsight-upgrade-v1.4.0-unified-message-model.sql`（40-152 行），并在 `MybatisPlusConfig`（35-36 行）配置租户白名单。
- `notification_template`：`template_code=tpl_xxx` 场景码；v1.4.1 基线种子 10 场景 × 3 渠道族（aliyun_sms/wechat/pushplus）共 30 行 `tenant_id=0`；v5 Task1 实体新增 `variablesJson/receiverStrategyJson`（**DDL 未执行，库中无此二列**）。
- `NotificationTemplateMapper`：`selectSceneTemplate`（24-29 行，`channel_id IS NOT NULL ... LIMIT 1`，当前一个事件实际只走一个渠道实例）、`selectBySceneAndChannel`（81-87 行）、`selectEnabledByScene`（90-95 行，列同场景全部绑定行）、`selectOverrideByChannelId/selectOverrideDefault/selectBaseline`、`copyTemplatesFromDefault`（70-75 行，新租户复制租户 1 模板）、`countEnabledSameSceneType`（102-110 行）。
- `NotificationTemplateService.addTemplate/updateTemplate`（63-112 行）唯一性校验为 **(tenantId, templateCode)**，即同租户同编码只能有一行——**与 D1 fan-out 需要的「同业务 × 三渠道族三行」冲突，必须改为 (tenantId, templateCode, channelType)**。
- `MessageTemplateResolver`：租户覆盖行优先、`tenant_id=0` 基线兜底合并，逻辑保留，参数 `sceneCode` 改名 `bizType`。
- `MessageDictionaryService`：`listScenes/listVariables/preview`；`SmsTemplateRegistry`（86-95 行）硬编码 10 个 `tpl_*` 场景的短信变量骨架。
- 接口：`NotificationTemplateController` `GET /scenes`（82-85）、`GET /variables`（91-94）、`POST /preview`（99-103）。

### 2.3 规则层

- 表 `notification_rule` 建于 `netsight-upgrade-v1.1.3.sql:41`，原始列含 `condition_json`（46 行）、`channels_json`、`template_id`（历史遗留，实体已不映射）；`scene_code` 由 `netsight-upgrade-v1.4.3-notify-1to1.sql:23-29` 加入；v5 实体新增 `channelType`（**DDL 未执行**）。
- 实体 `NotificationRule` 现字段：`tenantId/ruleName/eventType/conditionJson/receiverStrategyJson/sceneCode/channelType(v5未建列)/enabled`。
- `NotificationRuleService`：`addRule/updateRule`（59-86 行，含 `validateScene` 查字典、`validateDuplicateEnabled` 同租户同事件仅一条启用）、`parseContactIds`（114-141）、`parseCondition`（146-156）、`validateScene`（161-169）。
- 前端 `rule/index.vue`：事件类型下拉（8-10、88-90 行，`eventTypeOptions` 159 行）、级别条件（97-98 行）、场景选择器（106-108 行）、`onEventTypeChange` 自动带场景（310-311 行）、`sceneText`（313-319 行）。

### 2.4 派发层与事件中心

- `MessageDispatchService` 三入口：
  - `dispatch(ctx, contacts, channelIds)`（65-81 行）：**手动发送专用**，取首个渠道实例；
  - `dispatchByScene`（118-146 行）：`selectSceneTemplate` 取唯一模板行 → `dispatchOneChannelWithTemplate`（211-311 行，含缺模板/待配置/渲染/通道未注册四类失败落日志、重试 314-334、日志快照 293-309）；
  - `dispatchDirect`（156-183 行）：验证码显式 receivers 直发，不查联系人。
- `EventCenterService`：
  - `EVENT_SCENE_MAP`（66-74 行）8 条事件→场景映射；`DEDUP_TTL=24h`（60 行）；
  - `receiveEvent`（102-132 行）同步入库 + afterCommit 异步 `asyncProcess`（161-249 行）：发 Spring `AlertEvent`（工单自动生成联动，**保留**）→ `device_recovered` 清去重键（176-184）→ 查租户启用规则按 `eventType` 相等 + `condition` 匹配（192-204）→ 解析联系人 → Redis SETNX 24h 去重（211-221，key `netsight:event:dedup:<bizId>:<eventType>`）→ `resolveScene`（299 行起）→ `dispatchByScene`（226）→ 回写 sent/failed/part_failed（229-231）→ WS 广播（235-244）；
  - `manualEvent`（140-156）、`dispatchManual`（257-274）、`buildManualContext`（280-294）为手动发送专用，**删除**。
- `MessageContext`（14-119 行）：字段 `scene` + Builder `builder(scene, tenantId, bizId)`；`MessageContextFactory` 补 `tenant_name/severity_text/event_state/time` 公共变量（保留，参数改名）。
- `NotificationLog` 实体（15-76 行）：`sceneCode`（33 行）、`eventType/ruleId/ruleName/channelType/channelId/templateId/receiversJson/recipientResultsJson/content/payloadJson/contextJson/bizId/success/errorMsg/thirdPartyMsgId/costTime/retryCount`；`NotificationLogService` 不按 scene 过滤；日志页 `log/index.vue` 不显示 scene 列（显示事件类型/规则/通道/结果等），**列改名对前端零影响**。

### 2.5 事件生产者（7 类）

| 生产者 | 事件 | 处置 |
|---|---|---|
| `AlertPushService`（`/alert/push` webhook，`ALERTNAME_MAP` 40-52 行） | device_offline / device_line_abnormal / device_recovered / device_cpu_high / device_mem_high，未知 alertname 原样透传 | 仅保留离线映射 + 恢复映射（清键用）；删外线/CPU/内存映射；未知 alertname 仍入库不通知 |
| `GatewayOnlineMonitor`（66-85 行） | `gateway_offline` | D2 默认并入离线业务类型 |
| `EdgeGatewayService.sendGatewayEvent`（295-312 行，调用点 261 行） | `gateway_recovered` | 保留事件接入，仅清去重键 |
| `OperLogAspect`（常量 40 行、receiveEvent 114 行） | `user_operation` | 保留入库（操作日志页数据源），不匹配规则、不发送 |
| `SparePartService.checkLowStockAndNotify`（232-278 行，调用 272 行） | `stock_low` | **删除通知方法与调用**；库存出入库业务保留 |
| `WorkOrderNotifier.notifyRepairer`（40-86 行，`tpl_order_dispatch`，`dispatchByScene` 81 行） | 派单 | 保留，改走 `dispatchByBizType`；调用点 `WorkOrderService:308`（离线自动建单自动派单 afterCommit）、`:513`（人工派单） |
| `InspectionNotifier.notifyTaskGenerated`（41-83 行，`tpl_inspection_dispatch`） | 点检任务 | D3 默认**整体删除**，调用点 `InspectionService:261,268` 同步删除 |
| `RealSmsCodeSender:66` | 登录验证码 `dispatchDirect` | 保留（鉴权链路，不可动） |

### 2.6 前端 7 个页面与权限点

- 页面：`views/alert/` 下 channel、contact、event、log、operation-log、rule、template；`api/alert/` 下对应 7 个 js。
- 手动发送：`event/index.vue` 按钮 + 弹窗（100-122 行）、`submitManual`（241-263 行）、`api/alert/event.js:14-21 manualSend`；后端权限点 `alert:event:manual` 菜单 id=66（`netsight-upgrade-v1.1.3.sql:144`）。
- 渠道测试：权限点 `alert:channel:test` 菜单 id=145（`netsight-upgrade-v1.2.8.sql:43`，后端实际复用 `alert:channel:edit`，该菜单为历史遗留）。
- 规则页、模板页、渠道页、事件页、日志页的具体裁剪点见第 7 节。

### 2.7 测试现状（受影响 12 个测试文件）

`InspectionNotifierTest`、`InspectionServiceRepairTest/MergeTest/ApprovalTest`、`EventCenterServiceReceiveEventTest`、`NotifyChannelServiceTest`、`NotificationRuleServiceTest`、`MessageDictionaryServiceTest`、`MessageContextTest`、`MessageContextFactoryTest`、`RendererTest`、`NotificationBusinessTypeTest`（v5 Task1 新增枚举测试）。

---

## 3. v6 目标模型：三模块职能（骨架）

```
┌──────────────┐   绑定实例    ┌──────────────┐   按业务类型×渠道族   ┌──────────────┐
│  渠道 Channel │ ───────────▶ │  模板 Template │ ───────────────────▶ │  派发 Dispatch │
│ 实例/凭据/开关 │              │ 内容/变量/渲染 │                      │ 渲染→发送→日志 │
└──────────────┘              └──────────────┘                      └──────┬───────┘
                                                                          │
┌──────────────┐  事件类型+接收人+开关（仅设备离线）                         │
│  规则 Rule    │ ────────────────────────────────────────────────────────┘
└──────────────┘
```

### 3.1 渠道 Channel（`notify_channel`）

- **职能**：管理发送实例（凭据 AES 加密存储）、启用/停用、健康状态、租户隔离、发送器路由、微信 OAuth 通道解析。
- **类型白名单（仅 3 族）**：
  - `aliyun_sms`：短信族唯一供应商（D4）；模板 `channel_type` 写族类型 `sms`，由 `MessageRendererRegistry.familyOf` 归一化。
  - `wechat`：微信公众号模板消息（同时承担 OAuth 登录/绑定）。
  - `pushplus`：PushPlus 推送。
- **删除类型**：`tencent_sms`、`dingtalk`、`wechat_work`、`wechat_app`、`feishu`、`serverchan`、`email`、`webhook` 及其 8 个 Sender、`CHANNEL_META` 条目、相关前端动态表单。
- **不做**：运行期手动测试发送（删除）；定时健康检查保留（D6）。

### 3.2 模板 Template（`notification_template`）

- **职能**：按「业务类型 × 渠道族」存内容（正文/标题/通道私有渲染规格），租户行绑定一个渠道实例；`tenant_id=0` 基线行不绑实例，仅作文案/布局兜底。
- **业务类型白名单 `BizType`（Java 注册表 `BizTypeRegistry`，替代 scene 字典表）**：

| bizType | 中文名 | 触发方式 | 允许渠道族 | 是否进模板管理 UI |
|---|---|---|---|---|
| `device_offline` | 设备离线通知 | 事件中心自动（webhook/网关扫描） | sms / wechat / pushplus | 是 |
| `order_dispatch` | 工单派单通知 | 派单动作 afterCommit | sms / wechat / pushplus | 是 |
| `login_code` | 登录验证码 | 鉴权链路 `dispatchDirect` | 仅 sms | 可见，标记「系统内置」，允许改文案、不允许删/改编码/改族 |

- **渠道族**：模板 `channel_type` 只允许 `sms/wechat/pushplus`（族类型）；实例类型 `aliyun_sms/wechat/pushplus` 经 `familyOf` 归一化后必须与模板族一致，不一致拒绝发送并落失败日志（沿用现有校验）。
- **唯一性（应用层）**：同租户同业务类型同渠道族至多一条「启用且绑定实例」的模板行；`countEnabledSameBizType` 统计口径与现有 `countEnabledSameSceneType` 一致（`channel_id IS NOT NULL AND enabled=1 AND del_flag=0`，排除自身）。`addTemplate/updateTemplate` 的重复校验由 `(tenantId, templateCode)` 改为 `(tenantId, templateCode, channelType)`。
- **变量注册表 `BizVariableRegistry`（替代 `message_variable` 表与 `SmsTemplateRegistry` 中的场景条目）**：

| bizType | 变量（snake_case） |
|---|---|
| `device_offline` | `device_name`、`device_ip`、`device_type`、`location`、`time`、`tenant_name`、`severity_text` |
| `order_dispatch` | `order_no`、`repairer_name`、`fault_desc`、`device_name`、`device_ip`、`device_type`、`location`、`content`、`tenant_name`、`time` |
| `login_code` | `code`、`expire_minutes`、`phone_masked` |

  公共变量 `tenant_name/severity_text/event_state/time` 继续由 `MessageContextFactory.enrich` 补齐；短信供应商模板号仍存 `render_spec_json.providerTemplateCode`（阿里云）。
- **渲染**：沿用 `MessageRendererRegistry` + `SmsMessageRenderer/WechatMessageRenderer/PushplusMessageRenderer` + `SpecText` + `MessageTemplateResolver` 基线合并；`LegacyRenderer` 实施时 grep 确认无 `specVersion=1` 模板使用后删除（若仍有存量则保留并在计划中注明）。
- **模板预览**：`POST /alert/template/preview` 保留，请求体 `sceneCode` 改 `bizType`，只渲染不发送。

### 3.3 规则 Rule（`notification_rule`）

- **职能**：仅服务设备离线自动通知，字段收敛为：`rule_name`、`event_type`（应用层白名单固定 `device_offline`，DB 列保留）、`receiver_strategy_json`（`{"type":"fixed","contactIds":[...]}`；PushPlus 群发可空，沿用现有解析）、`enabled`。
- **删除字段**：`scene_code`（v1.4.3 加列）、`condition_json`（v1.1.3 加列）；历史遗留 `channels_json/template_id`（实体已不映射）实施时 grep 确认无引用后一并 DROP；v5 实体新增但未建表的 `channelType` 字段直接从实体删除（无 DDL）。
- **匹配语义**：租户内 `enabled=1` 且 `event_type = bizType` 的规则；沿用 `validateDuplicateEnabled`（同租户同事件类型仅一条启用）。**规则不选渠道**——发哪些渠道由该业务类型下已配置的模板行决定（D1）。
- **规则页**：事件类型下拉固定为「设备离线」（或只读展示），删除级别条件、场景选择器、渠道字段。

### 3.4 发送日志 NotificationLog（唯一运行期验证手段）

- 每次模板行发送落一条日志：事件/规则/业务类型/通道/实例/接收人逐人结果/内容快照/`payload_json`/`context_json`/第三方 ID/耗时/重试/错误。
- `scene_code` 列改名 `biz_type`（D5），实体字段同步改名；日志页本就不显示该列，前端无改动；日志查询/导出路径 `/alert/log/list` 不变，通道筛选下拉收敛为三族。

---

## 4. 两条通知链路（目标流程）

### 4.1 链路一：设备离线通知（自动，事件中心）

```
AlertManager webhook(/alert/push) ─┐
GatewayOnlineMonitor 定时扫描 ─────┼─▶ EventRecord 入库(REQUIRES_NEW)
EdgeGatewayService 网关事件 ───────┘            │ afterCommit
                                                ▼
                              EventCenterService.asyncProcess（异步线程显式租户）
   1. 发布 Spring AlertEvent（工单自动建单联动，保留）
   2. 恢复类事件(device_recovered/gateway_recovered)：清 Redis 去重键后结束，不发送
   3. bizType = BizTypeRegistry.bizTypeOf(eventType)
      device_offline / gateway_offline → device_offline（D2）；其余 → null（不通知）
   4. 查租户启用规则（event_type=device_offline）→ 解析接收人
   5. Redis SETNX 24h 去重（key 改用 bizType：netsight:event:dedup:<bizId>:<bizType>）
   6. dispatchByBizType(ctx, contacts)：
        selectEnabledByBizType(tenantId, "device_offline") 取全部绑定实例模板行
        逐行：mergeWithBaseline → 族/实例一致性校验 → 渲染 → 发送(重试) → 写 notification_log
        无任何模板行：写一条失败日志「未配置该业务的渠道模板」
   7. 按日志结果回写 EventRecord.sent/failed/part_failed → WS 广播
```

要点：

- `EventRecord.event_type` **保留原始值**（`gateway_offline` 仍可在事件列表区分来源），仅规则匹配与模板选择使用归一化后的 `bizType`。
- 去重键改用 `bizType` 后，旧 key 自然过期（24h），无需清理。
- 无规则/无接收人时事件仍入库、状态正常回写，不报错（沿用现状）。

### 4.2 链路二：工单派单通知（业务动作触发，不走事件中心/规则/去重）

1. 触发点：`WorkOrderService` 人工派单（约 513 行）与离线自动建单后的自动指派（约 308 行）在事务 afterCommit 调用 `WorkOrderNotifier.notifyRepairer`（D7 保留两个入口）。
2. Notifier：维修人手机号匹配联系人（匹配不到则建临时手机号联系人，沿用现状）→ 组装 `MessageContext(bizType="order_dispatch")` → `dispatchByBizType` fan-out → 逐渠道写日志。
3. 通知失败只记日志，不影响工单派单主流程（沿用现状）。
4. 不经过 `EventCenterService`、不查规则、不做 Redis 去重。

### 4.3 系统内部链路：登录验证码（保留，不属通知模型）

- `RealSmsCodeSender` → `MessageDispatchService.dispatchDirect(ctx, [phone])`，`bizType=login_code`，仅短信模板行（租户 1 绑定阿里云实例 id=3）；模板缺失/发送失败落 `notification_log`。
- 模板管理页可见 `login_code` 行但标记系统内置，禁止删除/改编码/改渠道族。

### 4.4 明确删除的链路

- **通用手动发送**：`AlertEventController.manual`（60-89 行）、`EventCenterService.manualEvent/dispatchManual/buildManualContext`、`EVENT_SCENE_MAP/resolveScene`、前端事件页手动弹窗与 `manualSend`、权限菜单 id=66。
- **渠道手动测试**：`NotifyChannelController.test`（91-99 行）、`NotifyChannelService.testChannel` 及目标校验/拆分/掩码私有方法、前端渠道页测试按钮/弹窗/方法、`testChannel` API、权限菜单 id=145。
- **其余事件通知**：`device_line_abnormal/device_cpu_high/device_mem_high/stock_low/inspection_dispatch/manual_notify` 的映射、模板、种子、生产者调用（`SparePartService` 低库存通知、`InspectionNotifier`）。
- **审计保留**：`user_operation` 入库与操作日志页保留，仅不发送。

---

## 5. 后端改造清单（文件级）

> 行号基于 `8ee0d47`，实施时以真实文件为准；所有改动遵循「先 Read 再 Edit」。

### 5.1 新增

| 文件 | 职责 |
|---|---|
| `modules/alert/message/BizTypeRegistry.java` | 业务类型白名单枚举/常量：`device_offline/order_dispatch/login_code`；`bizTypeOf(eventType)` 归一化（`gateway_offline→device_offline`）；`allowedFamilies(bizType)`；变量清单 `variables(bizType)`；`isSystemBuiltin(bizType)` |
| `modules/alert/message/BizVariableRegistry.java` | 三业务变量元数据（名称/类型/示例/说明/是否必填），替代 `message_variable` 表与 `SmsTemplateRegistry` 场景条目；供模板页变量面板与短信渲染校验 |
| `sql/netsight-upgrade-v1.5.0-notify-simplify-v6.sql` | 幂等迁移脚本（见第 8 节） |

### 5.2 修改（保留并瘦身/改名）

| 文件 | 改动 |
|---|---|
| `entity/NotificationRule.java` | 删 `conditionJson/sceneCode/channelType`；类注释更新 |
| `entity/NotificationLog.java` | `sceneCode` → `bizType`（`@TableField("biz_type")` 或依赖驼峰映射），注释更新 |
| `entity/NotificationTemplate.java` | 删 v5 未建列的 `variablesJson/receiverStrategyJson`；`templateCode` 注释改为业务类型编码 |
| `message/MessageContext.java` | `scene` → `bizType`，`Builder.builder(bizType,...)`，`getVar` 逻辑不变 |
| `message/MessageContextFactory.java` | 入参 `scene` → `bizType`，公共变量补齐逻辑不变 |
| `message/MessagePreviewRequest.java` | `sceneCode` → `bizType` |
| `mapper/NotificationTemplateMapper.java` | `selectSceneTemplate`→`selectBoundTemplate`（单条，验证码用）；`selectEnabledByScene`→`selectEnabledByBizType`（fan-out）；`countEnabledSameSceneType`→`countEnabledSameBizType`；`selectBySceneAndChannel` 无调用方则删（grep 确认）；其余方法参数名 `sceneCode`→`bizType`，SQL 不变 |
| `service/NotificationTemplateService.java` | 唯一性改 `(tenant,templateCode,channelType)`；新增 bizType 白名单与渠道族白名单校验；`preview` 入参改名；删除对 scene 字典的依赖（若有） |
| `service/NotificationRuleService.java` | 删 `validateScene/parseCondition`；`addRule/updateRule` 校验 eventType 白名单（仅 device_offline）、接收人策略格式、同租户同事件唯一启用；`parseContactIds` 保留 |
| `service/EventCenterService.java` | 删手动发送三方法、`EVENT_SCENE_MAP`、`resolveScene`；`asyncProcess` 按 4.1 重写（bizType 归一化、规则匹配仅 eventType、fan-out 派发、恢复清键保留）；`pageEvent/pageOperationLog` 保留；去重 key 改 bizType |
| `message/MessageDispatchService.java` | 删 `dispatch(ctx,contacts,channelIds)` 手动入口与仅其使用的 `dispatchOne`（grep 确认）；`dispatchByScene`→`dispatchByBizType` 改遍历 `selectEnabledByBizType`；`dispatchDirect` 保留；私有发送/重试/日志快照链路保留 |
| `message/MessageTemplateResolver.java` | 参数 `sceneCode`→`bizType`，合并逻辑不变 |
| `message/SmsTemplateRegistry.java` | 裁剪为 `login_code/device_offline/order_dispatch` 三组变量（删 recovered/cpu/line/mem/inspection/stock/manual 条目与常量）；变量元数据与 `BizVariableRegistry` 对齐，避免双份事实（实施时二选一：注册表为唯一来源，本类仅保留供应商模板号映射） |
| `message/MessageDictionaryService.java` | 删 `listScenes/listVariables/overlayRegistry/loadDbVariables/collect`；`preview` 迁入 `NotificationTemplateService` 或本类瘦身为仅预览；删除对 `MessageSceneMapper/MessageVariableMapper` 的依赖 |
| `controller/NotificationTemplateController.java` | 删 `GET /scenes`、`GET /variables`；新增 `GET /biz-variables?bizType=`；`POST /preview` 入参改名 |
| `controller/AlertEventController.java` | 删 `manual` 方法、`castLongList`（若仅 manual 使用）、`NotifyChannelMapper` 注入（若仅 manual 使用）；保留 list/operation-log |
| `controller/NotifyChannelController.java` | 删 `POST /{id}/test`；保留 meta/options/CRUD/status |
| `service/NotifyChannelService.java` | `CHANNEL_META` 收敛为 3 类；删 `testChannel/validateTestTarget/resolveTestReceivers/needsTestTarget/splitTestTargets/maskTarget/testFail` 及相关正则常量；保留 CRUD/加密/掩码/`resolveChannels/assertChannelUsable/requireOAuthChannel/requireTenantWechatChannelId/resolveSystemChannel/healthCheck` |
| `service/AlertPushService.java` | `ALERTNAME_MAP` 仅保留离线与恢复映射；`mapEventType` 未知 alertname 原样透传（不通知） |
| `workorder/service/WorkOrderNotifier.java` | `tpl_order_dispatch` 字面量改 `BizTypeRegistry.ORDER_DISPATCH`，调用 `dispatchByBizType` |
| `system/service/GatewayOnlineMonitor.java` | 不改事件生产；确认 `gateway_offline` 经归一化进入离线链路 |
| `system/service/EdgeGatewayService.java` | 恢复事件保留（清键），不改 |
| `framework/aspectj/OperLogAspect.java` | 不改（审计保留） |
| `spare/service/SparePartService.java` | 删 `checkLowStockAndNotify` 方法及 272 行调用；库存业务方法保留 |
| `inspection/service/InspectionService.java` | 删 261/268 行 `InspectionNotifier` 调用（D3）；点检任务主流程不动 |
| `system/service/RealSmsCodeSender.java` | 不改（`dispatchDirect` 保留） |
| `config/MybatisPlusConfig.java` | 删 `message_scene/message_variable` 租户白名单条目（35-36 行） |

### 5.3 删除

- 实体/Mapper：`entity/MessageScene.java`、`entity/MessageVariable.java`、`mapper/MessageSceneMapper.java`、`mapper/MessageVariableMapper.java`。
- Sender（8 个）：`TencentSmsChannelSender`、`DingtalkChannelSender`、`WechatWorkChannelSender`、`WechatAppChannelSender`、`FeishuChannelSender`、`ServerChanChannelSender`、`EmailChannelSender`、`WebhookChannelSender`（删除前 grep 确认无 `@Component` 之外的引用、无配置类手工注册）。
- 业务通知：`inspection/service/InspectionNotifier.java`（D3）。
- v5 新增且被取代：`message/NotificationBusinessType.java`（10 枚举）、`message/ReceiverStrategy.java`（若仅 v5 Task1 引入且无其他引用）；v5 测试 `NotificationBusinessTypeTest` 同步删除。
- 数据库表：`message_scene`、`message_variable`（迁移脚本 DROP，先备份）。

### 5.4 保留不动（防止误删）

- 联系人全套：`NotificationContact` 实体/Mapper/Service/Controller（规则接收人、派单匹配、OAuth 绑定依赖）。
- 微信 OAuth 全套：`WechatOAuthController/Service`、`WechatBindingService`、`WechatBindResult`、`WechatTokenProvider`、`WechatHttpClient/HutoolWechatHttpClient`、`WechatTemplatePayload`。
- 事件记录：`EventRecord`、`EventRecordMapper`、`AlertEvent`（Spring 事件）、`EventCenterService.pageEvent/pageOperationLog`。
- 发送日志全套：`NotificationLog` 实体/Mapper/Service/Controller（仅字段改名）。
- 渠道健康检查：`healthCheck` 定时任务与 `health_status/last_check_time` 列。
- 登录验证码链路：`RealSmsCodeSender`、`dispatchDirect`、`resolveSystemChannel`。
- 前端 `contact/index.vue`、`operation-log/index.vue` 不动。

---

## 6. 接口与权限变更清单

### 6.1 删除接口

| 方法 | 路径 | 权限点 |
|---|---|---|
| POST | `/alert/event/manual` | `alert:event:manual`（菜单 id=66 同步删） |
| POST | `/alert/channel/{id}/test` | 后端实际用 `alert:channel:edit`；菜单 `alert:channel:test`（id=145）同步删 |
| GET | `/alert/template/scenes` | `alert:template:list`（随方法删除） |
| GET | `/alert/template/variables` | 同上 |

### 6.2 新增接口

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/alert/template/biz-variables?bizType=device_offline` | 返回该业务类型变量元数据（替代 `/variables`），权限复用 `alert:template:list` |

### 6.3 保留但契约变化

- `POST /alert/template/preview`：请求体 `sceneCode` → `bizType`。
- `GET /alert/channel/meta`：仅返回 3 类渠道元数据（生产环境仍隐藏 mockMode）。
- `POST/PUT /alert/rule`：请求体不再接受 `sceneCode/conditionJson/channelType`（实体删字段后 Jackson 默认忽略未知属性；若项目配置为 fail-on-unknown-properties 则需显式兼容，实施时确认 `ObjectMapper` 配置）。
- 模板/规则/日志 JSON 中 `sceneCode` 字段统一为 `bizType`（日志查询若有该字段过滤则同步改）。
- 其余路径不变：`/alert/channel/**`、`/alert/template/**`（list/CRUD/preview）、`/alert/rule/**`、`/alert/event/list`、`/alert/event/operation-log`、`/alert/log/list`、`/alert/contact/**`、`/alert/push`。

### 6.4 权限菜单清理（迁移脚本）

- 删除 `sys_role_menu` 中 `menu_id IN (66,145)` 关联；删除 `sys_menu` id=66、145 两行。
- 不新增权限点（渠道测试复用 edit、手动发送本就删除）。
- 实施时 grep 全量 SQL 确认 66/145 无其他菜单树挂载（如按钮挂在别的父菜单下）。

---

## 7. 前端改造清单（Vue2 + Element UI，`netsight-ui`）

### 7.1 `views/alert/channel/index.vue` + `api/alert/channel.js`

- 删测试按钮（126 行）、测试弹窗（226-265 行）、test 相关 data（299、330-364 行）、`handleTest/submitTest/onTestClosed`（527-562 行）、测试相关样式。
- 删 `api/alert/channel.js` 的 `testChannel`（38-41 行）。
- 渠道类型下拉/动态表单由 `/alert/channel/meta` 驱动，后端裁剪后自动只剩 3 类；确认新增表单对 `aliyun_sms/wechat/pushplus` 三类字段（短信签名/模板号、公众号 appId/appSecret/templateId、PushPlus token）渲染正确。
- 保留列表、新增、编辑、启停、删除、健康状态列。

### 7.2 `views/alert/template/index.vue` + `api/alert/template.js`

- 「场景选择器」（217-224 行等）替换为**业务类型下拉**（固定三项：设备离线/工单派单/登录验证码，系统内置项置灰标记）。
- 模板编码输入框（101-105 行）改为选择业务类型后自动带出只读编码（`device_offline/order_dispatch/login_code`），不再手填。
- 变量面板（145-173 行）数据源由 `/alert/template/variables` 改为 `/alert/template/biz-variables`，按业务类型展示。
- 保留：渠道实例选择、渠道族表单、`renderSpec` 编辑、预览（只渲染不发送）、列表/CRUD。
- `api/alert/template.js` 删 `listTemplateScenes/listTemplateVariables`，新增 `listBizVariables`。

### 7.3 `views/alert/rule/index.vue` + `api/alert/rule.js`

- 删场景列（59-60 行）、场景表单项（106-108 行）、触发条件列（53-54 行）与条件表单项（97-99 行）、`sceneList/conditionSeverity/eventSceneMap/sceneText/onEventTypeChange` 中场景联动。
- 事件类型下拉收敛为仅「设备离线」（建议直接固定值并只读展示，避免再出现多事件配置）。
- 保留规则名、接收人多选（`contactOptions`）、启用开关、列表/增删改；`api/alert/rule.js` URL 不变。

### 7.4 `views/alert/event/index.vue` + `api/alert/event.js`

- 删「手动发送」按钮、手动发送弹窗（100-122 行）、`manualForm`、`submitManual`（241-263 行）、`manualSend` import、仅手动使用的 `loadChannels`（grep 确认）。
- 删 `api/alert/event.js` 的 `manualSend`（14-21 行）。
- 保留事件列表、详情、状态标签、WS 实时刷新、操作日志入口。

### 7.5 `views/alert/log/index.vue`

- 页面无 scene 列，无需结构改动；仅把通道筛选下拉 `channelTypeOptions` 收敛为 `sms/wechat/pushplus`（若为前端常量），并确认 `channelTypeName/channelTagType` 对三族的映射。
- 保留展开行逐人明细、第三方 ID、耗时、重试、租户列。

### 7.6 其他

- `contact/index.vue`、`operation-log/index.vue` 不动。
- 全局 grep 前端 `scene`、`manualSend`、`testChannel`、`tpl_` 残留，确保无死引用；`npm run lint`（若项目配置）与 `build:prod` 必须通过。

---

## 8. 数据库迁移方案：`netsight-upgrade-v1.5.0-notify-simplify-v6.sql`

### 8.1 执行前（运维动作，不在 SQL 内）

1. 115 测试机先 `mysqldump` 全库备份 `netsight`（`MYSQL_PWD` 方式，`--default-character-set=utf8mb4`），备份文件放 `/opt/nams-server/backups/`（或独立 db 备份目录），文件名带 `20261209-v6-pre` 标签；同时对四张待改表做 `CREATE TABLE bak_<table>_v6 AS SELECT * FROM <table>` 表级备份。
2. 本地开发库先完整演练一遍脚本（可重复执行、幂等）。
3. **部署闸（同 v5 R10）**：迁移脚本未在 115 执行并通过第 8.5 节校验前，禁止部署新 jar——新 jar 依赖 `biz_type` 列与新表结构。

### 8.2 脚本步骤（全部幂等，`information_schema` 判断列/表存在）

1. **菜单权限清理**：`DELETE FROM sys_role_menu WHERE menu_id IN (66,145); DELETE FROM sys_menu WHERE id IN (66,145);`
2. **渠道实例清理（先 SELECT 留痕）**：
   - 先 `SELECT id,tenant_id,channel_type,channel_name,enabled FROM notify_channel WHERE channel_type NOT IN ('aliyun_sms','wechat','pushplus');`（脚本中以注释保留查询，执行时人工核对输出）。
   - `DELETE FROM notify_channel WHERE channel_type NOT IN ('aliyun_sms','wechat','pushplus');`（含 `tencent_sms`，D4）。
3. **模板数据收敛**：
   - 编码去前缀（D5）：`UPDATE notification_template SET template_code = SUBSTRING(template_code,5) WHERE template_code LIKE 'tpl\_%' AND template_code IN ('tpl_device_offline','tpl_order_dispatch','tpl_login_code');`（`SUBSTRING(...,5)` 去掉 `tpl_` 4 字符；转义下划线）。
   - 删除非保留业务模板：`DELETE FROM notification_template WHERE template_code IN ('tpl_device_line','tpl_device_recovered','tpl_device_cpu_high','tpl_device_mem_high','tpl_stock_low','tpl_manual','tpl_inspection_dispatch','device_line','device_recovered','device_cpu_high','device_mem_high','stock_low','manual','inspection_dispatch');`（同时兼容已去前缀与未去前缀两种状态，保证重跑幂等）。
   - 幂等补齐基线：对 `device_offline/order_dispatch` × `sms/wechat/pushplus` 共 6 行、`login_code` × `sms` 1 行，用 `INSERT ... SELECT ... WHERE NOT EXISTS` 从现有同业务行复制文案，或在脚本中内置最小可用文案（实施时以 v1.4.1 基线文案为准，不新造文案）；`tenant_id=0, channel_id=NULL, enabled=1, del_flag=0`。
4. **规则收敛**：
   - `DELETE FROM notification_rule WHERE event_type <> 'device_offline' OR event_type IS NULL;`（仅保留设备离线规则；`gateway_offline` 不单独建规则，归一化后命中 device_offline 规则）。
   - 删列（存在才删）：`scene_code`、`condition_json`；`channels_json/template_id` 经 grep 确认无代码引用后一并删。
5. **日志列改名与历史值归一**：
   - 先 `UPDATE notification_log SET scene_code = SUBSTRING(scene_code,5) WHERE scene_code LIKE 'tpl\_%';`（历史已删业务的日志保留原值如 `stock_low`，仅去前缀，不删历史）。
   - `ALTER TABLE notification_log CHANGE COLUMN scene_code biz_type VARCHAR(64) DEFAULT NULL COMMENT '业务类型编码（device_offline/order_dispatch/login_code 等）';`（列存在且 `biz_type` 不存在时执行）。
6. **字典表下线**：`DROP TABLE IF EXISTS message_scene; DROP TABLE IF EXISTS message_variable;`（备份已在 8.1 完成）。
7. **租户白名单**：代码侧 `MybatisPlusConfig` 同步删除（见 5.2），无 SQL。

### 8.3 回滚方案

- 代码：旧 jar 备份在 `/opt/nams-server/backups/`，可直接停新启旧；前端 dist 同理回滚。
- 数据库：用 8.1 的 mysqldump 全量备份恢复，或用 `bak_*_v6` 表回灌；`DROP TABLE` 与 `CHANGE COLUMN` 不可逆，必须依赖备份。
- 回滚后旧代码依赖 `scene_code` 列与 `message_scene` 表，故**数据库回滚必须与 jar 回滚同批完成**。

### 8.4 多租户与异步注意

- 新表/列均带 `tenant_id`，租户拦截器继续生效；异步线程无登录态，Mapper 保留 `@InterceptorIgnore(tenantLine="true")` + 显式 `tenantId` 参数（沿用现状）。
- 新租户模板复制 `copyTemplatesFromDefault` 复制租户 1 全部模板行；实施时确认租户 1 已具备三业务三族行（迁移脚本第 3 步只补 `tenant_id=0` 基线，租户 1 若缺行需在脚本中同步补齐，避免新租户复制到空集）。

### 8.5 迁移后校验查询（脚本末尾输出，供部署核验）

```sql
SELECT channel_type, COUNT(*) FROM notify_channel GROUP BY channel_type;                 -- 仅 3 类
SELECT template_code, channel_type, COUNT(*) FROM notification_template
  WHERE del_flag=0 GROUP BY template_code, channel_type ORDER BY 1,2;                    -- 三业务×族
SELECT event_type, COUNT(*) FROM notification_rule WHERE del_flag=0 GROUP BY event_type; -- 仅 device_offline
SELECT COUNT(*) AS scene_tables_left FROM information_schema.tables
  WHERE table_schema=DATABASE() AND table_name IN ('message_scene','message_variable');  -- 0
SELECT COUNT(*) AS old_scene_col FROM information_schema.columns
  WHERE table_schema=DATABASE() AND table_name='notification_rule' AND column_name='scene_code'; -- 0
SELECT COUNT(*) AS log_biz_col FROM information_schema.columns
  WHERE table_schema=DATABASE() AND table_name='notification_log' AND column_name='biz_type';    -- 1
```

---

## 9. 测试策略（TDD，JUnit5 + Mockito 纯单测，手动 new；构造参数顺序 = final 字段声明顺序；Jackson 3.x 包名 `tools.jackson.*`；消息 JSON 统一 Hutool `cn.hutool.json.*`）

### 9.1 后端单测

- **新增**
  - `BizTypeRegistryTest`：白名单三业务；`bizTypeOf("gateway_offline")=device_offline`、`device_offline` 原样、`user_operation/stock_low/unknown` 返回 null；`allowedFamilies` 与 `login_code` 仅 sms；变量清单非空。
  - `BizVariableRegistryTest`：三业务变量键与渲染占位符一致（与模板内容 `{{var}}` 交叉校验）。
- **重写/改造**
  - `EventCenterServiceReceiveEventTest`：仅 device_offline 命中规则；gateway_offline 归一化命中；无规则只入库不发送；恢复事件清键不发送；`user_operation` 不发送；fan-out 多模板逐行发送；去重命中跳过；状态回写 sent/failed/part_failed。
  - `MessageDispatchServiceTest`：fan-out 遍历多族模板；无模板行落失败日志；族/实例不一致拒绝；`dispatchDirect` 验证码只走短信；重试与日志快照。
  - `NotificationRuleServiceTest`：eventType 白名单拒绝非 device_offline；同租户同事件唯一启用；接收人策略解析；scene/condition 字段已不存在。
  - `NotificationTemplateServiceTest`：同业务同族唯一、跨族可共存；必须绑实例；渠道可用性校验；bizType/族白名单；预览不发送。
  - `NotifyChannelServiceTest`：meta 仅 3 类；`testChannel` 用例删除；CRUD/加密/`resolveChannels`/OAuth 解析/健康检查保留用例。
  - `SmsTemplateRegistryTest`：仅 3 业务条目，变量与 `BizVariableRegistry` 一致。
- **删除**：`InspectionNotifierTest`、`MessageDictionaryServiceTest`（或改造为 `BizVariableRegistryTest`）、`NotificationBusinessTypeTest`；`MessageContextTest/MessageContextFactoryTest/RendererTest` 随改名与裁剪调整；`InspectionService*Test` 中 Notifier mock 与验证删除。
- **全量门禁**：`mvn test` 全绿（`D:\DevTools\apache-maven-3.9.6\bin\mvn.cmd`，先 `cd netsight-server`，根目录无聚合 pom）。

### 9.2 前端

- `npm run lint`（若项目配置）通过；Node16（`D:\DevTools\node16`）`build:prod` 构建成功。
- 手工验收清单见第 11 节。

### 9.3 115 冒烟（迁移+部署后）

1. 渠道页仅 3 类、无测试按钮；新增/启停/删除正常。
2. 模板页三业务 × 三族；变量面板正确；预览只渲染不发送。
3. 规则页仅设备离线；接收人多选+启用生效。
4. 事件页无手动发送；事件列表/详情/WS 正常；操作日志页正常。
5. 触发一条设备离线（webhook 或网关扫描）：短信/微信/PushPlus 按已配置模板 fan-out，日志页逐渠道可查；24h 内重复事件去重；恢复后再离线可再次通知。
6. 工单人工派单与自动指派各验证一次派单通知；通知失败不影响工单。
7. 登录验证码短信正常（`dispatchDirect` 回归）。
8. 微信公众号 OAuth 绑定/登录回归。

---

## 10. 部署、留痕与提交（沿用 115 规范）

- **后端**：`cd netsight-server` → `mvn clean package -DskipTests`（测试单独 `mvn test`）；上传 jar 到 `/opt/nams-server/`，旧 jar 备份到 `/opt/nams-server/backups/`（时间戳 + `v6-simplify` 标签）；`stop.sh` → `set -a; . ./nams.env; set +a` 后 `start.sh`（禁止裸 nohup；`-Xms256m -Xmx512m -XX:+UseG1GC`；profile=staging，端口 8080）；健康检查通过。
- **前端**：`netsight-ui` Node16 `build:prod`，dist 上传 `/opt/nams-ui/dist`（nginx 80，`/prod-api/` 反代 `127.0.0.1:8080`）。
- **数据库**：先备份（8.1）→ 执行 v1.5.0 脚本 → 跑 8.5 校验查询并留存输出。
- **台账**：`/opt/nams-server/RELEASES.md` 追加：部署时间、分支、commit、变更说明、jar md5、备份文件名、迁移脚本名与校验结果、健康检查结果。
- **Git**：部署完成后默认提交并推送 `origin feature/wechat-mp-full-support`（无需提醒）；**只精确 `git add` 本次文件，禁止 `git add -A`**（工作树存在未跟踪并行项：`deploy/_wechat/inspect_*.py`、点检改造文档、`zlm-config-sample.ini` 等）。
- **v5 SDD 处置**：#246 标记被 v6 取代（任务系统删除/备注，SDD 目录与 ledger 保留）；v6 若走 SDD 实施，新建 `.superpowers/sdd/2026-12-09-notify-simplify-v6/`；若直接走 writing-plans，则计划落 `docs/superpowers/plans/2026-12-09-notify-simplify-v6.md`。

---

## 11. 用户视角验收清单（Definition of Done）

1. 渠道管理：类型只有短信/微信/PushPlus；无「测试」按钮与弹窗；新增表单字段正确；启停/删除/健康状态正常。
2. 模板管理：业务类型只有设备离线/工单派单/登录验证码；每业务可按三族配模板并绑实例；变量面板正确；预览只渲染不发送；同业务同族唯一、跨族可共存。
3. 规则管理：只有设备离线规则；无场景/条件/渠道字段；接收人多选 + 启用开关生效。
4. 事件中心：无「手动发送」按钮与接口；事件列表/详情/WS 正常；操作日志页正常。
5. 发送日志：离线/派单/验证码均有日志，成功失败、逐人明细与快照完整；通道筛选仅三族；`biz_type` 列正常。
6. 设备离线：webhook 与网关离线均能触发；24h 去重；恢复后再离线可再通知；多渠道按配置 fan-out，未配置的渠道不发。
7. 派单：人工派单与自动指派后通知维修人；通知失败不影响工单主流程。
8. 验证码：登录短信正常。
9. 微信 OAuth：公众号绑定/登录不受影响。
10. 代码库 grep 验收：无 `message_scene/message_variable` 表与实体、无 `sceneCode/scene_code`（除历史日志数据）、无 `manualEvent/testChannel`、无 `InspectionNotifier`、无 8 类多余 Sender、无 `tpl_` 业务编码残留（代码与种子）。

---

## 12. 风险与对策

| # | 风险 | 对策 |
|---|---|---|
| R1 | DROP 表/列不可逆 | 部署前 mysqldump 全库 + `bak_*_v6` 表级备份；脚本幂等可重跑；先本地/测试库演练；回滚必须库与 jar 同批 |
| R2 | fan-out 可能造成重复打扰（D1 若改选 B） | 默认仅对「已绑定实例且启用」的模板行发送，未配置不发；可通过停用模板行控制；若审阅改 B，规则增加渠道字段、`dispatchByBizType` 改单条选取，其余骨架不变 |
| R3 | 旧前端缓存仍调已删接口（/manual、/test、/scenes） | 前后端同批发布；发布后清理 nginx 缓存与浏览器缓存提示；不保留兼容接口（避免死代码复活） |
| R4 | 点检在途任务 #168-174 与删 `InspectionNotifier` 冲突 | 点检任务主体保留，仅删通知；#170 取消并在任务系统注明；若改 D3 保留，则恢复 Notifier 与 `tpl_inspection_dispatch` 模板/基线，其余不变 |
| R5 | 自动派单通知与「派单是手动触发」字面理解冲突 | D7 默认保留两个 afterCommit 入口；若只要人工派单，删除 `WorkOrderService:304-324` 自动指派通知块即可，链路其余不变 |
| R6 | 删腾讯云短信前可能有租户在用 | 迁移脚本先 SELECT 输出 `tencent_sms` 实例与近 30 天日志；115 实测仅阿里云（id=3）；确认无存量后再 DELETE |
| R7 | 微信模板消息 templateId/渲染规格迁移 | `wechat` 类型、`WechatMessageRenderer`、`WechatTemplatePayload` 与 OAuth 全套保留，仅删其他渠道 |
| R8 | v5 未 push 提交与 v6 冲突 | 不回滚；v6 实施时删除/改写 v5 引入的 `NotificationBusinessType/ReceiverStrategy`、模板两字段、Mapper 新方法；`countEnabledSameSceneType` 的口径由 `countEnabledSameBizType` 继承 |
| R9 | 异步线程租户上下文丢失 | 沿用显式 `tenantId` + `@InterceptorIgnore(tenantLine="true")` + afterCommit 异步机制，不依赖 ThreadLocal |
| R10 | 新 jar 依赖新表结构 | 迁移脚本未在 115 执行并校验前禁止部署（部署闸） |
| R11 | 模板编码去前缀（D5）影响历史日志与外部回调 | 历史日志仅做字符串替换不删行；webhook 入参 alertname 与模板编码无关；若审阅选保守方案，保留 `tpl_` 编码值与 `scene_code` 列名，仅删字典表/UI，迁移脚本第 5 步改为不改名 |

---

## 13. 实施任务分解（供 writing-plans 细化，本 spec 不展开步骤）

- **P1 后端模型与迁移**：`BizTypeRegistry/BizVariableRegistry`；实体/Mapper 改名与裁剪；`v1.5.0` SQL；对应单测。
- **P2 后端链路**：事件中心简化与归一化；fan-out 派发；规则/模板服务校验；删除手动发送、渠道测试、8 类 Sender、点检/库存通知；验证码与 OAuth 回归；全量 `mvn test`。
- **P3 前端**：渠道/模板/规则/事件/日志五页裁剪与 api 清理；`build:prod`。
- **P4 测试部署留痕**：115 备份→迁移→部署→冒烟→RELEASES.md→git 提交推送；任务系统清理（#225-228 删除、#246 标记取代、#170 取消）。

---

## 14. 与在途工作的关系

- **v5 SDD（#246）**：Task1 已提交 `84a92e5`、`8ee0d47`（未 push，scoped review CLEAN）。v6 不回滚，在其上裁剪；v5 计划 17 Task 中与本方案冲突的任务（scene 字典、10 业务枚举、规则绑场景等）不再执行，SDD 目录保留备查。
- **点检改造 #168-174**：#168 数据模型、#169 合并粒度、#171 异常工单聚合、#172 PC、#173 H5、#174 测试部署均不受影响；仅 #170「任务通知与模板」按 D3 取消（若审阅改判则保留通知部分）。
- **历史文档**：`docs/消息通知三模块职责重划方案-v5-20261208.md`、`docs/superpowers/plans/2026-12-08-notify-responsibility-v5.md`、`docs/NetSight-告警中心-消息通知全链路说明-20261116.md`、`docs/NetSight-EventCenterService深度解析与告警通知全链路-20261120.md`、`docs/测试报告-消息通知全链路-20261206.md` 均保留为历史背景，不再作为实施依据。

---

## 15. 待用户确认的决策汇总（审阅本方案时逐条拍板）

1. **D1** 多渠道 fan-out（默认）还是规则指定单渠道？
2. **D2** 离线范围：设备+网关合并（默认）/ 仅设备 / 含外线异常？
3. **D3** 点检通知删除（默认）还是保留？
4. **D4** 短信仅阿里云（默认）还是阿里云+腾讯云？
5. **D5** 编码去 `tpl_` 前缀 + 日志列改 `biz_type`（默认）还是保守保留旧命名？
6. **D6** 渠道定时健康检查保留（默认）还是删除？
7. **D7** 自动指派是否也发派单通知（默认发）？
8. **D8** v5 两个未 push 提交不回滚、v6 直接裁剪（默认）是否认可？

> 确认后：本 spec 按答复修订定稿并提交；随后进入 `writing-plans` 产出可执行实施计划（或按用户习惯直接走 SDD 任务派发），**在此之前不写实现代码**。
