# NetSight 接入外部消息平台（v2.0 定稿）

- 日期：2026-12-13
- 分支：`feature/wechat-mp-full-support`
- 状态：定稿，代码已落地
- 取代：`2026-12-12-message-platform-integration-design.md`（v1.0，含 austin/mc-server 方案）

## 1. 背景与结论

NetSight 不再自建消息中台。原先基于 austin 改造 `mc-server` 的方案整体推翻，PushPlus 通道同步下线。

最终形态：

```text
业务系统（NetSight）──HTTP──> 外部消息平台 ──> 阿里云短信 / 未来其它渠道
        └── 只负责：业务事件、收件人、场景变量
```

- 消息平台由用户独立建设与运维，NetSight 只是接入方。
- NetSight **不持有**任何短信/公众号推送凭证，**不维护**模板、渠道、签名、渲染与重试策略。
- 平台只暴露一个发送入口：`POST /api/v1/messages`。
- 微信 OAuth 的 appid/secret 保留在 NetSight，仅用于网页授权换 openid，**明确不用于任何推送**。

## 2. 职责边界

| 能力 | NetSight | 消息平台 |
| --- | --- | --- |
| 业务事件产生（离线、派单、巡检、登录） | ✅ | — |
| 决定通知谁（规则、联系人、负责人手机号） | ✅ | — |
| 场景码与变量契约 | ✅ 只做投影与校验 | ✅ 场景配置的权威来源 |
| 模板文案、渠道实例、签名、限流 | ❌ | ✅ |
| 凭证保管（AccessKey、模板 ID） | ❌ | ✅ |
| 幂等、重试、渠道回执 | 只复用 bizId | ✅ |
| 发送审计日志 | ✅ 一行一接收人 | ✅ 平台侧另有日志 |

## 3. 平台契约（实现依据）

### 3.1 发送接口

`POST {base-url}/api/v1/messages`

- 无鉴权：单租户 + IP 白名单；NetSight 只带 `X-Request-Id` 便于对账。
- 可选头：`X-MC-Send-Mode: SYNC|ASYNC`，默认 `SYNC`。
- 请求体：

```json
{
  "sceneCode": "OPS_ALERT_TRIGGERED",
  "bizId": "evt-123:9f2c1a7b",
  "tenantId": "34",
  "receiveType": "MOBILE",
  "receiveValue": "13800138000",
  "variables": { "deviceName": "核心交换机", "deviceIp": "10.0.0.1", "time": "2026-12-13 10:00:00", "location": "一号厂房", "tenantName": "镭诺电子" },
  "callbackUrl": null,
  "forceSend": false
}
```

- `sceneCode` 必须匹配 `^[A-Z][A-Z0-9_]{2,63}$` 且平台已配置为 ACTIVE。
- `bizId` 为幂等键，1~128 位，字符集 `[A-Za-z0-9_.:@-]`。
- `receiveType` 仅 `MOBILE / OPENID / EMAIL / USER_ID`，没有 `NONE`。
- `tenantId` 仅用于平台侧溯源，不参与路由。

### 3.2 响应与状态

- 业务码 `code` 是字符串，成功为 `"0"`。
- `data.status`：
  - `SUCCESS`：网关受理且渠道返回成功；
  - `ACCEPTED`：异步受理；
  - `FAILED_RETRYABLE`：已受理，平台后台重试。
- 后两者 `code` 仍为 `"0"`，**调用方不得重发**。
- 幂等命中返回 `duplicated=true`，同样视为已受理。

### 3.3 错误码

| 错误码 | 含义 | NetSight 处理 |
| --- | --- | --- |
| 400001–400006 | 参数/场景/模板/变量错误 | 不重试，落失败日志 |
| 401005 | IP 不在白名单 | 不重试，告警 |
| 403002 / 403003 | 无权限/场景禁用 | 不重试 |
| 404001 / 404003 | 场景或模板不存在 | 不重试 |
| 429001–429003 | 限流，带 `Retry-After` | 重试，复用 bizId |
| 500001 / 500003 | 平台内部/依赖异常 | 重试 |
| 500002 | 渠道异常 | 不重试 |

`strictVariables=true`：多传变量返回 `400006`，少必填返回 `400004`，类型不符同样报错。因此 NetSight 侧必须**只投影场景声明的变量**。

## 4. 场景清单与变量映射

场景目录唯一来源：`netsight-server/src/main/resources/message-platform-scene-catalog.yml`。

| 业务类型 `bizType` | 平台场景 `sceneCode` | 接收类型 | 变量（平台名 ← 本地来源） | 平台现状 |
| --- | --- | --- | --- | --- |
| `login_code` | `AUTH_SMS_CODE` | MOBILE | `code` ← `code` | ACTIVE，模板 `SMS_512231197` |
| `device_offline` | `OPS_ALERT_TRIGGERED` | MOBILE | `deviceName`←`device_name`、`deviceIp`←`device_ip`、`time`←`time`、`location`←`location`、`tenantName`←`tenant_name` | ACTIVE，模板 `SMS_512755790` |
| `inspection_notice` | `TICKET_CREATED` | MOBILE | `planName`←`plan_name`、`deviceCount`←`device_count`(INT)、`planDate`←`plan_date` | ACTIVE，模板 `SMS_512780741` |
| `order_dispatch` | `WORK_ORDER_DISPATCH` | MOBILE | `orderNo`←`order_no`(32)、`deviceName`←`device_name`(32，空→`未知设备`)、`tenantName`←`tenant_name`(32，空→`-`)、`faultDesc`←`fault_desc`(50，单行化) | ACTIVE，模板 `SMS_512846259` |
| `device_offline_wechat` | `OPS_ALERT_TRIGGERED_WECHAT` | OPENID | 同设备离线 | 占位，未启用 |

兜底值（避免 `400004`）：

- `location` 为空 → `未登记位置`
- `tenantName` 为空 → `-`

`deviceCount` 走 INT 转换；`planDate` 取点检计划日期（`yyyy-MM-dd`）。

## 5. NetSight 侧架构

```text
EventCenterService ─┐
WorkOrderNotifier ──┤
InspectionNotifier ─┼─> MessageDispatchService ─> MessagePlatformClient ─> 平台
RealSmsCodeSender ──┘         │
                              ├─ SceneResolver（bizType → 场景）
                              ├─ SceneVariables（严格投影 + 类型转换 + 兜底）
                              └─ NotificationLog（一人一行）
```

### 5.1 调用链

**设备离线**

1. AlertManager webhook → `EventCenterService`。
2. 匹配通知规则 → 解析联系人。
3. `sceneResolver.require("device_offline")`，未配置则落失败日志并把事件标记 failed，不写去重键。
4. `dispatch(ctx, scene, contacts)`：按手机号逐人发送。
5. 变量缺失在本地直接失败，不发起 HTTP。

**工单派单**

`WorkOrderNotifier` → `dispatch(ctx, contacts)`。平台场景 `WORK_ORDER_DISPATCH` 已于 2026-12-13 建立并绑定 ACTIVE 模板 `SMS_512846259`（渠道 `aliyun_sms_prod`），变量契约 4 个全部 STRING 必填、`order` 依次 1..4、`maxLength` 为 32/32/32/50；本地目录与平台严格对齐，超长在本地截断，避免发到平台才被拒（400004/类型或长度错误）。`faultDesc` 取工单描述并压成单行（换行/制表符替换为空格），描述为空时按故障类型兜底为「设备离线 / 设备链路异常」；租户名按工单 `tenantId` 查 `sys_tenant`，为空兜底 `-`。模板渲染 80 字即 2 个计费段，`faultDesc` 建议业务侧控制在 20 字内。

**巡检任务**

`InspectionService.doGenerateTasks` 生成任务后，事务提交回调 `InspectionNotifier`：

- 取 `task.assigneeId` 对应 `sys_user.phone`；为空不发（落 `LOCAL_NO_RECEIVER`）。
- 变量：`plan_name / device_count / plan_date / assignee_name`，其中 `deviceCount` 为任务设备数。

**登录验证码**

`RealSmsCodeSender` → `dispatchDirect`，`fast=true`（1 次尝试、5s 读超时）。未受理则删除 Redis 验证码并抛业务异常，避免“验证码已写入但用户没收到”。

### 5.2 幂等键

`bizId = 业务 bizId + ":" + sha256(receiver) 前 8 位`，超长截断到 128。

- 同一接收人重试复用同一键，平台去重；
- 不同接收人键不同，不会被误判为重复。

### 5.3 受理语义

`code="0"` 即视为已受理：

- `SUCCESS` → `success=1, platform_status=SUCCESS`
- `ACCEPTED` → `success=1, platform_status=ACCEPTED`
- `FAILED_RETRYABLE` → `success=1, platform_status=FAILED_RETRYABLE`（平台后台重试，本地不重发）
- `duplicated=true` 且无 messageId → 仍视为受理

只有 HTTP 失败或 `code != "0"` 才记 `success=0`。

### 5.4 重试策略

- 可重试：429、5xx、读超时、连接失败；
- 不可重试：400/401/403/404；
- 默认 3 次，间隔 `200,1000,3000ms`；登录验证码只 1 次；
- 每次重试复用同一 `bizId`。

## 6. 数据模型

### 6.1 `sys_config`

| key | 加密 | 用途 |
| --- | --- | --- |
| `wechat.oauth.app_id` | 否 | 公众号 AppID |
| `wechat.oauth.app_secret` | 是（TokenCrypto） | 仅网页授权，不参与推送 |
| `wechat.oauth.public_base_url` | 否 | 拼接 OAuth 回调基址 |

### 6.2 `notification_log` 扩展列

`scene_code`、`receiver`（掩码）、`receive_type`、`platform_message_id`、`platform_status`、`error_code`、`http_status`、`request_json`（脱敏快照）、`response_json`，并加场景/接收人索引。

一行对应一个接收人；`channel_type` 统一写 `message_platform`。

### 6.3 保留但停用

`notification_template`、`notify_channel` 及 `template_id/channels_json` 历史列本版保留，v1.7.0 再清理，避免一次性破坏历史数据。

## 7. 关键决策

1. **租户不可选场景**：场景由平台按租户统一配置，规则侧不出现场景选择器，避免越权与错配。
2. **规则表不加 `scene_code`**：`bizType → sceneCode` 由全局 `default-scenes` 决定，规则只决定“通知谁”。
3. **日志一接收人一行**：便于逐人排查与统计，废弃 `recipient_results_json` 聚合展示。
4. **不做 outbox**：发送失败已落日志、平台侧可重试；引入 outbox 会增加双写与补偿复杂度，与“业务解耦”目标相反。
5. **不做 PushPlus**：统一收口到平台，租户级/网关级 Token 全部删除。
6. **微信推送暂不启用**：OPENID 代码保留，等平台配置微信渠道后再开。
7. **OAuth secret 留在 NetSight**：微信生态标准做法，仅换 openid；页面仅超管可见。
8. **工单场景未建好前按未配置处理**：只落失败日志，不阻塞工单主流程。
9. **失败不抛给业务**：除登录验证码外，通知失败只记日志与 warn，不影响业务事务。

## 8. 代码简化清单

### 8.1 删除的生产代码

- `modules/alert/channel/` 整目录（渠道实例、发送器、连通性测试）
- `modules/alert/message/render/` 整目录（模板渲染、字典、变量注册表）
- `NotificationTemplate` / `NotifyChannel` 实体、Mapper、Service、Controller
- `MessageTemplateResolver`、`MessageRendererRegistry`、`MessageDictionaryService`、`BizVariableRegistry`
- `PushplusTokenService`，租户/网关 PushPlus 字段与端点
- `ProductionMockGuard`（由 `MessagePlatformGuard` 取代）
- `pom.xml` 中的阿里云短信 SDK（`dysmsapi20170525`）

### 8.2 新增/重写

- `modules/message/`：`MessagePlatformProperties`、`MessagePlatformGuard`、`SceneCatalog`、`SceneResolver`、`SceneVariables`、`PlatformMessageRequest/Result`、`HttpMessagePlatformClient`、`MockMessagePlatformClient`
- `MessageDispatchService`：唯一出口
- `BizTypeRegistry`：只保留 `LOGIN_CODE / DEVICE_OFFLINE / ORDER_DISPATCH / INSPECTION_NOTICE`
- `InspectionNotifier`：巡检通知
- `SysConfig` 实体/Mapper/Service
- `WechatOAuthConfigService/Controller` + 配置页
- `RealSmsCodeSender`：改为平台直发

### 8.3 前端

- 删除 `views/alert/template`、`views/alert/channel` 与对应 API。
- 规则页去掉模板/渠道选择器，改为只读“发送场景”。
- 日志页改为一人一行，新增场景码、平台状态、错误码、平台消息 ID、HTTP、重试列，详情弹窗展示脱敏请求/响应。
- 租户页、网关页删除 PushPlus 入口。
- 新增 `views/system/wechat-oauth/index.vue`（系统设置 → 微信授权配置，仅超管）。

## 9. 配置与部署

`application.yml`：

```yaml
netsight:
  message-platform:
    enabled: ${MESSAGE_PLATFORM_ENABLED:true}
    base-url: ${MESSAGE_PLATFORM_BASE_URL:http://10.200.0.4:8091}
    send-path: /api/v1/messages
    connect-timeout-ms: 1000
    read-timeout-ms: 8000
    login-read-timeout-ms: 5000
    max-attempts: 3
    retry-intervals: 200,1000,3000
    mock: ${MESSAGE_PLATFORM_MOCK:false}
    default-scenes:
      login_code: AUTH_SMS_CODE
      device_offline: OPS_ALERT_TRIGGERED
      inspection_notice: TICKET_CREATED
      order_dispatch: WORK_ORDER_DISPATCH
```

启动守卫 `MessagePlatformGuard`：

- prod 禁止 `mock=true`；
- `enabled=true` 时 `base-url` 必填；
- `default-scenes` 中每个场景码必须存在于场景目录，否则启动失败。

网络：

- 平台内网 `192.168.1.55:8091`；
- 115 测试机经 VPN 使用 `10.200.0.4:8091`；
- 平台需把 115 出口 IP 加入白名单。

## 10. 验收

1. `mvn test` 全绿（148 用例）。
2. 前端 `npm run build:prod` 成功。
3. 登录验证码：真实手机收到短信，`notification_log` 有 `AUTH_SMS_CODE` 成功行。
4. 设备离线：webhook 触发后 5 变量齐全，收到短信；缺失 `location` 时使用兜底值。
5. 巡检：任务负责人有手机号才发，`deviceCount` 与任务设备数一致。
6. 工单：平台场景未建时落 `LOCAL_SCENE_UNKNOWN` 失败日志，工单主流程不受影响。
7. 规则页不再出现模板/渠道；日志页可按场景码、接收人、平台状态筛选。

## 11. 风险与未决

- **平台场景未建**：`WORK_ORDER_DISPATCH` 需用户在平台创建并绑定已审核模板，变量名必须与本文一致。
- **IP 白名单**：115 出口 IP 变更会导致 `401005`。
- **SUCCESS 不等于送达**：平台网关受理即返回 SUCCESS，最终送达以运营商回执为准；本版不做回执回调消费。
- **回调未启用**：`callbackUrl` 配置位保留，平台回调签名校验后续版本实现。
- **历史表清理**：`notification_template` / `notify_channel` 计划 v1.7.0 删除。
