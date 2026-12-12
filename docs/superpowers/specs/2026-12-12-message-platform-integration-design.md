# NetSight 接入外部消息平台设计 v1.0（消息发送能力解耦）

- 文档日期：2026-12-12
- 分支：`feature/wechat-mp-full-support`
- 文档状态：**边界与决策已确认，待评审；平台 API 字段在 P0 阶段按正式文档一次性对齐**
- 取代关系：取代 `2026-12-11-message-center-austin-design.md`（基于 austin 自建中台方案）。`mc-server` 工程作为历史资产保留，不再演进。

---

## 0. 决策记录

| 编号 | 决策点 | 结论 |
|---|---|---|
| **D1** | 消息发送能力归属 | 由用户自建的**外部消息平台**提供。NetSight 不做中台、不移植 austin、不再推进 mc-server。 |
| **D2** | 租户模型 | NetSight 保留完整多租户；平台无租户概念。`tenantId` 只随报文透传用于平台日志溯源，**不参与模板选择、渠道选择、权限判断**。 |
| **D3** | 路由依据 | 平台唯一路由依据是全局 `sceneCode`；NetSight 只负责选 `sceneCode`、组装变量、给出接收人。 |
| **D4** | 渠道模型 | 单场景单渠道，`sceneCode` 隐含渠道，NetSight **不再传 channelId**。 |
| **D5** | 登录验证码 | 走平台，NetSight 不再直连短信供应商。 |
| **D6** | 可靠性 | **不做 outbox**：不建本地补发表、不写补发定时任务。只保留单次 HTTP 调用内的短退避重试；失败落日志，不自动补发。 |
| **D7** | 推送凭证 | 阿里云 AK、微信 appid/appSecret、PushPlus token、模板、渠道实例全部在平台，NetSight 不保存。 |
| **D8** | 微信 OAuth 例外 | appid/appSecret 加密存 `sys_config`，**仅用于网页授权换 openid**，不用于任何推送；推送凭证仍全部在平台。 |
| **D9** | 旧表处置 | 本次迁移不删、不改名 `notification_template` / `notify_channel`，保留一个版本用于回滚；清理脚本单独发版执行。 |
| **D10** | 送达状态 | NetSight 只记录"平台受理结果"。v1 不轮询平台状态、不接收送达回调；最终送达以平台为准。 |

---

## 1. 边界与权责

```text
业务触发（设备离线 / 工单派单 / 登录验证码）
  → NotificationFacade（沿用类名 MessageDispatchService）
      ├─ 接收人解析（NotificationContactService，按租户）
      ├─ 场景选择（规则上的 sceneCode，或 bizType 默认场景）
      ├─ 变量组装与必填校验（SceneCatalog，snake_case）
  → MessagePlatformClient（全项目唯一发送出口）
      ├─ 鉴权头、超时、短退避重试
      ├─ 单接收人一次调用、幂等键生成
      └─ 调用日志落库（notification_log，含 tenantId/sceneCode/bizId）
  → 外部消息平台 HTTP API
```

| 能力 | NetSight | 消息平台 |
|---|---|---|
| 租户权限、数据隔离 | ✅ | — |
| 接收人维护、openid 绑定 | ✅ | — |
| 业务规则、触发时机 | ✅ | — |
| 业务侧去重（事件 24h） | ✅ | — |
| 全局去重、全局限流、全局黑名单 | — | ✅ |
| 全局模板、全局渠道、供应商凭证 | — | ✅ |
| 变量渲染、实际发送、送达重试 | — | ✅ |
| 发送日志（含 tenantId 溯源） | ✅（本地留痕） | ✅（平台侧） |
| 租户级模板/渠道覆盖 | —（不提供） | —（不提供） |

**明确不做**：租户渠道表、租户模板覆盖表、租户级场景配置页、平台侧租户路由、NetSight 侧的模板渲染、NetSight 侧的渠道健康检查。

---

## 2. 现有代码盘点与假设（评审确认项）

盘点范围：`netsight-server/src/main/java/com/netsight/modules/alert`，共 65 个 Java 文件。真正的发送出口只有 3 个。

| 类 | 现状 | 本次处理 | 假设 |
|---|---|---|---|
| `MessageDispatchService` | 模板解析 → 渲染 → 渠道发送 → 写日志 | 保留类名，重写内部；方法改为 `dispatch(ctx, sceneCode, contacts)` / `dispatchDirect(ctx, sceneCode, receivers)` | 允许改方法签名（模板对象消失，签名无法原样保留）；3 个调用点各改 1–2 行 |
| `EventCenterService` | 规则 → 模板校验 → 去重 → 派发 | 规则校验改为场景校验；去重逻辑原样保留 | 规则上新增 `scene_code`，不再读 `template_id` |
| `WorkOrderNotifier` | `dispatchByBizType` | 改为按 bizType 取默认场景后 `dispatch` | 工单不绑定规则，用租户默认场景（可被 `notification_rule` 覆盖） |
| `RealSmsCodeSender` | 优先模板派发，缺模板回落旧通道直连 | 只走平台；删除回落分支 | `MockSmsCodeSender` 在 dev/test 保持固定验证码，不调平台 |
| `WechatOAuthService` | 依赖 `NotifyChannelService.requireOAuthChannel` 读 appid/secret | 改依赖 `WechatOAuthConfigService`（`sys_config` + `TokenCrypto`） | `channelId` 参数保留但传 null；绑定只依赖 appId |
| `WechatBindingService` | `saveTicket(..., channelId)` | 不变，channelId 传 null | 绑定按 appId + openid 校验，不依赖渠道实例 |
| `NotifyChannelService` | 渠道 CRUD + 解密 + 健康检查 + OAuth 通道解析 | **删除**（OAuth 解析逻辑迁到 `WechatOAuthConfigService`） | 渠道实例概念在 NetSight 消失 |
| `NotificationTemplateService` / Controller / Entity / Mapper | 模板 CRUD | **删除** | 模板只在平台维护 |
| `NotificationRuleService` | 规则 CRUD + `template_id` 校验 | 改造：校验 `scene_code` 存在且与 `event_type` 匹配 | 规则页场景下拉来自 `SceneCatalog` |
| `NotificationLogService` / Controller | 日志查询 | 改造：新增 sceneCode/platformMessageId/errorCode 筛选与列 | 历史行 `channel_type` 保留原值 |
| `AlertPushService` / `AlertEventController` | webhook 接入与事件查询 | 不变 | 只改内部调用链 |
| `NotificationContactService` | 联系人 + openid 绑定 + 按通道解析地址 | 保留；新增 `resolveByReceiveType` | 现有 `resolveReceiversByChannel` 在渠道代码删除后一并用新方法替代 |

---

## 3. 统一契约

### 3.1 请求报文

```json
{
  "sceneCode": "netsight.device_offline.sms",
  "bizId": "event:10231#a3f19c02",
  "tenantId": 34,
  "receiveType": "MOBILE",
  "receiveValue": "13800138000",
  "variables": {
    "tenant_name": "镭诺电子",
    "device_name": "核心交换机",
    "device_ip": "10.0.0.1",
    "severity_text": "严重",
    "time": "2026-12-12 09:31:20"
  },
  "forceSend": false
}
```

约束：

- `receiveType` 只允许 `MOBILE` / `OPENID`，由场景定义决定，调用方不得自行改。
- `variables` 值统一为字符串；数字、时间在 NetSight 侧格式化后传入。
- `forceSend` 默认 `false`；只有运维手动重发场景传 `true`，业务链路一律 `false`。
- 报文里不出现渠道标识、模板号、供应商参数。

### 3.2 bizId 与平台去重键

平台按 `sceneCode + tenantId + bizId` 去重，而一次派发可能有多个接收人，因此 **bizId 必须按接收人唯一**：

```text
dedupBizId = baseBizId + "#" + sha256(receiveValue).substring(0, 8)
```

`baseBizId` 规则：

| 业务 | baseBizId | 示例 |
|---|---|---|
| 登录验证码 | `login:{phone}:{yyyyMMddHHmmss}` | `login:13800138000:20261212093120` |
| 设备离线 | `event:{eventId}` | `event:10231` |
| 工单派单 | `order:{orderNo}:dispatch:{repairerId}` | `order:WO20261212001:dispatch:88` |

同一接收人重复触发同一业务，平台会命中去重并返回"重复"，NetSight 记为成功（幂等），不重复计费。

### 3.3 响应与成败判定

NetSight 只区分三态：

| 内部状态 | 判定条件 | 日志 `success` |
|---|---|---|
| 受理成功 | HTTP 2xx，且响应业务码为成功 | 1 |
| 幂等重复 | HTTP 2xx，响应明确"重复/已受理" | 1（`error_code=MP_DUPLICATE`） |
| 失败 | 非 2xx、业务码拒绝、超时、连接失败 | 0 |

**`success=1` 表示"平台已受理"，不表示"已送达"。** 日志页列名写"受理状态"，避免运维误解。

响应体解析集中在 `HttpMessagePlatformClient#parseResponse`：按平台文档取 `messageId`、业务码、错误信息；字段名差异只改这一个方法，不外溢到业务代码。

### 3.4 重试策略

- 最多 3 次尝试，间隔 200ms / 1000ms / 3000ms，仅对：连接失败、读超时、HTTP 429、HTTP 5xx。
- 不重试：400/401/403/404/422、业务码拒绝（黑名单、模板缺失、变量非法）。
- **前置条件**：平台必须对 `sceneCode + tenantId + bizId` 幂等。若平台文档明确不支持幂等，则把 5xx 也移出重试范围（只重试连接失败），并把 `max-attempts` 降为 1，避免重复短信。
- 重试全部在单次调用内完成，不落队列、不落补发表。

### 3.5 错误码

| 错误码 | 触发 | 可重试 | 处理建议 |
|---|---|---|---|
| `MP_OK` | 2xx 成功 | — | — |
| `MP_DUPLICATE` | 平台判定重复 | — | 按成功处理 |
| `MP_NOT_CONFIGURED` | 未配置 base-url / api-key | 否 | 启动期已拦截；运行期告警 |
| `MP_INVALID_REQUEST` | 400 / 422 | 否 | 契约不一致，查日志 request_json |
| `MP_UNAUTHORIZED` | 401 / 403 | 否 | 密钥失效，运维介入 |
| `MP_RATE_LIMITED` | 429 | 是 | 平台限流，退避后仍失败则记录 |
| `MP_SERVER_ERROR` | 5xx | 是 | 平台故障 |
| `MP_TIMEOUT` | 读超时 | 是 | 网络或平台慢 |
| `MP_CONNECT_FAILED` | 连接失败 | 是 | 网络/DNS/端口 |
| `MP_REJECTED` | 2xx 但业务码拒绝 | 否 | 黑名单、模板缺失、变量非法，看平台返回 |
| `LOCAL_SCENE_UNKNOWN` | 本地场景目录无此码 | 否 | 配置错误，未发出请求 |
| `LOCAL_VAR_MISSING` | 必填变量缺失 | 否 | 未发出请求，`error_msg` 列出缺失名 |
| `LOCAL_RECEIVER_MISSING` | 接收人为空 | 否 | 联系人未配手机号/openid |

---

## 4. 场景目录与变量契约

### 4.1 命名

`netsight.<biz>.<channel>`：`netsight.device_offline.sms`、`netsight.order_dispatch.wechat`、`netsight.login_code.sms`。

渠道段只用于平台侧区分，NetSight 不解析它，只做整串匹配。

### 4.2 场景清单（本次实施）

| sceneCode | bizType | receiveType | 必填变量 | 可选变量 |
|---|---|---|---|---|
| `netsight.device_offline.sms` | device_offline | MOBILE | `tenant_name` `device_name` `device_ip` `severity_text` `time` | `device_type` `location` `content` |
| `netsight.device_offline.wechat` | device_offline | OPENID | 同 sms | 同 sms |
| `netsight.device_offline.pushplus` | device_offline | NONE | 同 sms | 同 sms |
| `netsight.order_dispatch.sms` | order_dispatch | MOBILE | `tenant_name` `order_no` `repairer_name` `fault_desc` `time` | `device_name` `device_ip` `device_type` `location` `content` |
| `netsight.order_dispatch.wechat` | order_dispatch | OPENID | 同 sms | 同 sms |
| `netsight.order_dispatch.pushplus` | order_dispatch | NONE | 同 sms | 同 sms |
| `netsight.login_code.sms` | login_code | MOBILE | `code` `expire_minutes` | `phone_masked` |

PushPlus 无接收人地址（平台按租户群组投递），`receiveType` 记为 `NONE`，`receiveValue` 传空串；这类场景 NetSight 只发一次，不按联系人循环。

**PushPlus 的特殊处理**：PushPlus token 本身是租户凭证（现有 `sys_tenant.pushplus_token`），与"全局渠道"原则冲突。处理方式是平台侧按租户各配一个场景（`netsight.device_offline.pushplus.t34`），NetSight 在规则里选对应场景即可，机制不变、`tenantId` 仍不参与路由。这是本方案对"全局模板"的唯一例外，原因是 PushPlus 无法共享凭证。

### 4.3 场景目录文件

场景定义放在配置文件 `netsight-server/src/main/resources/message-platform-scene-catalog.yml`，**不写成 Java 常量**（延续"模板/变量契约必须数据化"的既有约束）。

```yaml
scenes:
  - code: netsight.device_offline.sms
    biz-type: device_offline
    receive-type: MOBILE
    required-vars: [tenant_name, device_name, device_ip, severity_text, time]
    optional-vars: [device_type, location, content]
    description: 设备离线短信通知
  - code: netsight.login_code.sms
    biz-type: login_code
    receive-type: MOBILE
    required-vars: [code, expire_minutes]
    optional-vars: [phone_masked]
    description: 登录验证码
```

启动校验：`code` 唯一、`biz-type` 在白名单内、`receive-type` 合法、必填变量不为空。任一不满足则启动失败。

### 4.4 变量缺失处理

1. NetSight 发送前校验：缺失任一必填变量 → 不调用平台，落 `success=0`、`error_code=LOCAL_VAR_MISSING`、`error_msg=缺失变量: a,b`。
2. 空字符串视为"已提供但为空"，只有显式 `allow-empty: true` 的场景才允许；默认不允许，按缺失处理。
3. 平台侧再做一次校验作为兜底，返回 `MP_REJECTED`。
4. 变量值超过 200 字符时截断到 200 并在日志 `error_msg` 追加 `TRUNCATED`，避免短信超长和平台拒收。

### 4.5 后续扩展（本次不实现）

以下场景已有明确变量契约，等对应业务功能恢复时直接加场景、不改代码结构：

| sceneCode | 必填变量 |
|---|---|
| `netsight.inventory_alert.sms` | `tenant_name` `device_name` `item_name` `current_qty` `threshold` `time` |
| `netsight.inspection_dispatch.wechat` | `tenant_name` `task_no` `inspector_name` `plan_name` `deadline` `time` |
| `netsight.manual_notice.sms` | `tenant_name` `title` `content` `time` |

---

## 5. 数据库增量设计

新增脚本：`netsight-server/sql/netsight-upgrade-v1.6.0-message-platform.sql`，幂等、可重复执行。

### 5.1 新增 `sys_config`

```sql
CREATE TABLE IF NOT EXISTS sys_config (
    id BIGINT AUTO_INCREMENT PRIMARY KEY,
    config_key   VARCHAR(128) NOT NULL COMMENT '配置键',
    config_value TEXT COMMENT '配置值；加密项为 enc: 前缀密文',
    encrypted    TINYINT NOT NULL DEFAULT 0 COMMENT '是否加密存储',
    remark       VARCHAR(255) DEFAULT NULL,
    create_time  DATETIME DEFAULT CURRENT_TIMESTAMP,
    update_time  DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    del_flag     TINYINT NOT NULL DEFAULT 0,
    UNIQUE KEY uk_config_key (config_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='系统配置（键值）';
```

初始键：

| config_key | encrypted | 说明 |
|---|---|---|
| `wechat.oauth.app_id` | 0 | 公众号 AppID（公开标识，拼授权链接用） |
| `wechat.oauth.app_secret` | 1 | 公众号 AppSecret（`TokenCrypto` 加密，仅 OAuth 换 openid） |
| `wechat.oauth.public_base_url` | 0 | 授权回调外部基址，如 `https://api.netsightplus.cn/prod-api` |

### 5.2 `notification_rule` 增加 `scene_code`

```sql
ALTER TABLE notification_rule
  ADD COLUMN scene_code VARCHAR(64) NULL COMMENT '平台全局场景码（路由唯一依据）' AFTER event_type,
  ADD INDEX idx_scene_code (scene_code);
```

回填（按规则原绑模板的渠道族映射，保住租户原有的渠道选择）：

```sql
UPDATE notification_rule r
JOIN notification_template t ON t.id = r.template_id AND t.del_flag = 0
SET r.scene_code = CASE t.channel_type
    WHEN 'sms' THEN 'netsight.device_offline.sms'
    WHEN 'wechat' THEN 'netsight.device_offline.wechat'
    WHEN 'pushplus' THEN 'netsight.device_offline.pushplus'
  END
WHERE r.del_flag = 0 AND r.scene_code IS NULL;
```

`template_id` **保留不删**，用于回滚到旧 jar；代码不再读取。`channels_json` / `condition_json` 历史遗留列不动。

### 5.3 `notification_log` 扩展

```sql
ALTER TABLE notification_log
  ADD COLUMN scene_code          VARCHAR(64)  NULL COMMENT '平台场景码' AFTER biz_type,
  ADD COLUMN receiver            VARCHAR(128) NULL COMMENT '接收人（脱敏）' AFTER receivers_json,
  ADD COLUMN receive_type        VARCHAR(16)  NULL COMMENT 'MOBILE/OPENID/NONE' AFTER receiver,
  ADD COLUMN platform_message_id VARCHAR(128) NULL COMMENT '平台消息ID' AFTER third_party_msg_id,
  ADD COLUMN error_code          VARCHAR(64)  NULL COMMENT '错误码' AFTER error_msg,
  ADD COLUMN http_status         INT          NULL COMMENT '平台 HTTP 状态' AFTER error_code,
  ADD COLUMN request_json        TEXT         NULL COMMENT '请求快照（接收人脱敏）' AFTER http_status,
  ADD COLUMN response_json       TEXT         NULL COMMENT '响应快照（截断 4KB）' AFTER request_json,
  ADD INDEX idx_scene_time (scene_code, create_time),
  ADD INDEX idx_tenant_scene (tenant_id, scene_code);
```

新行 `channel_type` 写 `platform`（列 NOT NULL，不能置空）；历史行保留 `sms/wechat/pushplus`。

**日志粒度改为"一接收人一行"**：平台契约是单接收人，一行一人最直观，也让 `success` 聚合、失败排查、按人重发都简单。这替代了原来的 `recipients_json` 多结果聚合，删掉对应解析代码。`receivers_json` 继续写单元素数组，保证历史查询兼容。

### 5.4 明确不再需要的表

以下表**不新建**，原方案中的对应设计作废：

- `mc_scene_template`、`mc_channel_instance`、`mc_scene_channel_binding`、`mc_send_log`、`mc_blacklist`、`mc_rate_limit_rule`、`mc_config_audit`
- 租户渠道表、租户模板覆盖表、本地 outbox 表、本地补发任务表

### 5.5 旧表处置与回滚

| 阶段 | `notification_template` | `notify_channel` |
|---|---|---|
| v1.6.0（本次） | 保留，代码不再引用 | 保留，代码不再引用 |
| v1.7.0（稳定 2 周后） | 改名 `notification_template_bak_20261212` | 改名 `notify_channel_bak_20261212` |

保留期内旧 jar 可完整回滚；因为本脚本只加列不删列，旧 jar 读写不受影响。

### 5.6 权限清理

```sql
DELETE rp FROM sys_role_permission rp
  JOIN sys_permission p ON p.id = rp.permission_id
 WHERE p.perm_key LIKE 'alert:template:%' OR p.perm_key LIKE 'alert:channel:%';
DELETE FROM sys_permission
 WHERE perm_key LIKE 'alert:template:%' OR perm_key LIKE 'alert:channel:%';
```

新增权限：`system:wechat-oauth:view`、`system:wechat-oauth:edit`（仅超管角色授予）。

---

## 6. 后端改造清单

### 6.1 新增包 `com.netsight.modules.message`

```text
message/
├── client/
│   ├── MessagePlatformClient.java        # 接口：PlatformSendResult send(PlatformMessageRequest)
│   ├── HttpMessagePlatformClient.java    # RestClient + 鉴权 + 超时 + 重试 + 响应解析
│   └── MockMessagePlatformClient.java    # @Profile("dev | test")，本地返回 mock-xxx
├── config/
│   ├── MessagePlatformProperties.java    # @ConfigurationProperties("netsight.message-platform")
│   └── MessagePlatformGuard.java         # 启动校验：prod 禁 mock、必填配置、场景目录合法性
├── dto/
│   ├── PlatformMessageRequest.java       # 对外报文（§3.1）
│   └── PlatformSendResult.java           # 内部结果：success/errorCode/platformMessageId/httpStatus/attempts/costMs/raw
├── scene/
│   ├── SceneDefinition.java
│   ├── SceneCatalog.java                 # 加载 YAML、按 code/bizType 查询、启动校验
│   └── SceneVariables.java               # 必填校验 + 截断
├── dispatch/
│   ├── PlatformMessageSender.java        # 单接收人：校验 → 调用 → 落日志
│   └── PlatformCallLogWriter.java        # notification_log 组装与截断
└── exception/
    └── MessagePlatformException.java
```

### 6.2 关键类职责

**`MessageDispatchService`（保留原名，`alert.message` 包）**

```java
List<NotificationLog> dispatch(MessageContext ctx, String sceneCode, List<NotificationContact> contacts);
List<NotificationLog> dispatchDirect(MessageContext ctx, String sceneCode, List<String> receivers);
NotificationLog recordFailure(MessageContext ctx, String errorMsg);
```

内部流程：

1. `SceneCatalog.require(sceneCode)`，不存在 → 一条 `LOCAL_SCENE_UNKNOWN` 失败日志。
2. 解析接收人：`MOBILE` 取 `mobile`、`OPENID` 取 `wechatOpenid` 且 `wechatAppId` 与 `sys_config` 的 appid 一致、`NONE` 只发一次。
3. 去重接收人（同批手机号重复只发一次）。
4. 逐个接收人调用 `PlatformMessageSender.send`，每个结果写一行日志。
5. 返回日志列表；调用方按原有方式统计成功/失败。

**`PlatformMessageSender`**：变量校验 → 生成 `dedupBizId` → `MessagePlatformClient.send` → 写日志。异常一律转成失败日志，不向上抛（保持现有"发送异常不影响业务"语义）。

**`SceneCatalog`**：启动时读 YAML 建不可变 Map；提供 `require(code)`、`listByBizType(bizType)`、`defaultScene(bizType)`。`defaultScene` 只用于工单派单这类无规则链路，取值来自 `netsight.message-platform.default-scenes` 配置。

**`HttpMessagePlatformClient`**：`RestClient` + `JdkClientHttpRequestFactory`（连接 1s、读 3s）。鉴权头名称/前缀可配。重试在客户端内部循环，记录 `attempts`。响应体解析与错误码映射集中在两个私有方法里。

### 6.3 改造清单

| 类 | 改动 |
|---|---|
| `EventCenterService` | 删除 `NotificationTemplateMapper`、`isUsableBoundTemplate`；规则校验改为 `sceneCatalog.require(rule.getSceneCode())` 且场景 `bizType` 与事件归一化类型一致；派发改 `dispatch(ctx, sceneCode, contacts)`；24h 去重、状态回写、WebSocket 广播不变 |
| `NotificationRuleService` | 新增/修改规则时校验 `sceneCode` 属于该 `eventType`；删除模板绑定校验 |
| `NotificationRule` | 新增字段 `sceneCode`；`templateId` 标记 `@Deprecated` |
| `NotificationLog` | 新增 `sceneCode`、`receiver`、`receiveType`、`platformMessageId`、`errorCode`、`httpStatus`、`requestJson`、`responseJson` |
| `WorkOrderNotifier` | 取默认场景：先查租户 `order_dispatch` 启用规则的 `sceneCode`，没有则用 `default-scenes.order-dispatch` |
| `RealSmsCodeSender` | 删除 `legacySend`、`NotifyChannelService`、`ChannelRegistry` 依赖；改为 `dispatchDirect(ctx, sceneCatalog.defaultScene(BizTypeRegistry.LOGIN_CODE), List.of(phone))`，场景码来自配置而非代码常量；失败仍清 Redis 验证码并抛业务异常 |
| `WechatOAuthService` | 依赖改为 `WechatOAuthConfigService`；删除 `channelId` 解析；其他流程（state、code 换 openid、ticket）不变 |
| `WechatBindingService` | `channelId` 传 null；其余不变 |
| `NotificationContactService` | 新增 `List<String> resolveByReceiveType(List<NotificationContact>, String receiveType, String appId)`；删除 `resolveReceiversByChannel` |
| `NotificationLogService` / Controller | 查询条件新增 `sceneCode`、`platformMessageId`；返回字段补齐 |
| `NotificationTemplateController`、`NotifyChannelController` | 删除 |
| `AlertPushService` | 不变 |

### 6.4 微信 OAuth（D8 落地）

新增 `com.netsight.modules.system.service.WechatOAuthConfigService`：

- `getAppId()`、`getAppSecret()`（解密）、`getPublicBaseUrl()`。
- 读 `sys_config`；缺失时抛 `ServiceException("未配置微信公众号授权参数")`。
- 保存时 `appSecret` 走 `TokenCrypto.encrypt`；读取时解密；接口返回 `****` 掩码。
- 仅超管可访问 `GET/PUT /system/wechat-oauth-config`。

运维约束（写入页面提示）：此 appid 必须与消息平台推送使用的公众号一致，否则 openid 不属于同一公众号，微信推送会失败。

### 6.5 删除清单

| 目录/类 | 说明 |
|---|---|
| `alert/channel/*` | 除 `WechatHttpClient`、`HutoolWechatHttpClient` 外全部删除：`AliyunSmsChannelSender`、`WechatMpChannelSender`、`PushplusChannelSender`、两个 Mock Sender、`ChannelRegistry`、`NotificationChannelSender`、`SendRequest`、`SendResult`、`RecipientResult`、`WechatTokenProvider`、`WechatTemplatePayload` |
| `alert/message/render/*` | 全部删除（8 个文件） |
| `alert/message/` | 删除 `MessageRendererRegistry`、`MessageTemplateResolver`、`MessageDictionaryService`、`BizVariableRegistry`、`MessagePreviewRequest`；保留 `MessageContext`、`MessageVars`、`BizTypeRegistry`、`MessageDispatchService` |
| `alert/entity` | 删除 `NotificationTemplate`、`NotifyChannel` |
| `alert/mapper` | 删除 `NotificationTemplateMapper`、`NotifyChannelMapper` |
| `alert/service` | 删除 `NotificationTemplateService`、`NotifyChannelService` |
| `alert/controller` | 删除 `NotificationTemplateController`、`NotifyChannelController` |
| `pom.xml` | 移除 `dysmsapi20170525`（阿里云短信 SDK） |
| 测试 | 删除 `channel/*Test`、`render/*Test`、`MessageRendererRegistryTest`、`MessageTemplateResolverTest`、`MessageDictionaryServiceTest`、`BizVariableRegistryTest`、`NotificationTemplateServiceTest`、`NotifyChannelServiceTest` |

保留：`WechatHttpClient` + `HutoolWechatHttpClient`（OAuth 换 openid 要用），建议移到 `alert/wechat/http/` 下，语义更清楚，只改 2 处 import。

估算：净删除约 3200 行，新增约 700 行；`alert` 包从约 6220 行降到约 3700 行。

---

## 7. 前端改造

| 页面 | 处理 |
|---|---|
| `views/alert/template`、`api/alert/template.js` | 删除 |
| `views/alert/channel`、`api/alert/channel.js` | 删除 |
| `views/alert/rule` | 模板选择器替换为"场景选择器"：按 `bizType` 分组，展示场景码、渠道、必填变量；保存前前端校验必选 |
| `views/alert/log` | 列改为：时间、租户、场景、业务ID、接收人（掩码）、受理状态、平台消息ID、错误码、耗时、重试次数；筛选：租户、场景、状态、关键字；删除"通道"筛选 |
| `views/alert/event` | 不变 |
| `views/alert/contact` | 不变（openid 绑定仍在） |
| 新增 `views/system/wechat-oauth` | 微信授权配置：AppID、AppSecret（掩码，留空不修改）、回调基址；仅超管可见 |

规则页场景列表接口：`GET /alert/rule/scenes?bizType=device_offline`，直接读 `SceneCatalog`，不查库。

---

## 8. 配置项

```yaml
netsight:
  message-platform:
    enabled: ${MC_ENABLED:true}
    base-url: ${MC_BASE_URL:}
    api-key: ${MC_API_KEY:}
    send-path: ${MC_SEND_PATH:/open/v1/messages}
    auth-header: ${MC_AUTH_HEADER:Authorization}
    auth-scheme: ${MC_AUTH_SCHEME:Bearer}
    connect-timeout-ms: ${MC_CONNECT_TIMEOUT:1000}
    read-timeout-ms: ${MC_READ_TIMEOUT:3000}
    max-attempts: ${MC_MAX_ATTEMPTS:3}
    retry-intervals-ms: ${MC_RETRY_INTERVALS:200,1000,3000}
    mock: ${MC_MOCK:false}
    scene-catalog: classpath:message-platform-scene-catalog.yml
    default-scenes:
      order-dispatch: netsight.order_dispatch.sms
      login-code: netsight.login_code.sms
```

启动守卫（`MessagePlatformGuard`）：

1. `prod` 且 `mock=true` → 启动失败。
2. `enabled=true` 且 `base-url` 为空 → 启动失败（dev/test 且 `mock=true` 除外）。
3. 场景目录重复码、非法 `receive-type`、空必填变量 → 启动失败。
4. `default-scenes` 指向不存在的场景 → 启动失败。

`application-dev.yml` 显式 `mock: true`；`application-staging.yml` / prod 显式 `mock: false`，不依赖默认值。

---

## 9. 可观测性

- **日志**：每次调用一行 INFO/WARN，字段固定为 `scene= tenantId= bizId= dedupId= receiver= status= httpStatus= errorCode= costMs= attempts=`；接收人脱敏（手机 `138****8000`，openid 只留后 6 位）。
- **指标**（Actuator + Micrometer，已具备）：
  - `netsight_message_send_total{scene,result}`，`result=ok|duplicate|failed`
  - `netsight_message_send_duration{scene}` 计时器
  - `netsight_message_retry_total{scene}`
- **告警建议**：5 分钟失败率 > 10% 或 `MP_UNAUTHORIZED` 出现即告警；平台不可达连续 3 分钟告警。
- **不新增**：自定义健康检查端点（平台无统一 health 接口，避免误报），渠道健康检查定时任务（随渠道代码删除）。

---

## 10. 分阶段落地计划

| 阶段 | 内容 | 验收门槛 | 回滚 |
|---|---|---|---|
| **P0 契约对齐** | 拿到平台 API 文档后，冻结：路径、鉴权、请求/响应字段、错误码、幂等能力、限流、是否有 OAuth 代理 | 产出一页字段对照表；确认平台幂等；确认无 OAuth 代理（走 D8） | — |
| **P1 骨架 + MOCK** | 新包、场景目录、客户端接口/HTTP/MOCK、`MessageDispatchService` 重写、v1.6.0 迁移脚本、单测 | 本地 `mvn test` 全绿；dev `mock=true` 下三条链路端到端走通并落日志 | 代码未上线，无需回滚 |
| **P2 后端切换** | 删除渠道/渲染/模板代码，改 3 个出口与 OAuth，规则/日志接口改造 | 单测全绿；本地启动无 Bean 缺失；jar 可启动 | 保留旧 jar + 旧表 |
| **P3 前端改造** | 规则页场景选择、日志页新列、微信授权配置页、删两个页面与权限 | 本地构建通过，五页无 404 | 前端 dist 回滚 |
| **P4 测试环境联调** | 115 部署：迁移 → 新 jar → dist；真实短信 1 条、真实微信 1 条、MOCK 1 条 | 三条链路日志正确；`notification_log` 有 scene/platformMessageId | 旧 jar + 旧 dist（表结构只增不减，可回滚） |
| **P5 灰度** | ① 登录验证码（影响小、用户可重试）→ ② 工单派单 → ③ 设备离线（量大） | 每步观察 24h：成功率、错误码分布、平台侧对账 | 按场景切回：把规则 `scene_code` 改回旧值前需保留旧通道代码——**本方案不保留**，因此灰度以"整包回滚"为单位，不以单场景切回 |
| **P6 清理** | 稳定 2 周后：`v1.7.0` 重命名旧表；mc-server 打 `p0-p1a-archive` tag | 旧表无引用、无查询 | 备份表可恢复 |

**灰度顺序的理由**：登录验证码失败用户可立即重试，损失最小，最适合暴露契约问题；设备离线量大且重复触发，放最后，避免一上来就打爆平台限流。

---

## 11. 测试策略

- **单元测试**
  - `SceneCatalogTest`：加载、重复码、非法 receiveType、缺必填变量定义。
  - `SceneVariablesTest`：必填缺失、空串、超长截断。
  - `PlatformMessageSenderTest`：2xx/400/401/429/500/超时 六种映射；重试次数；`dedupBizId` 稳定性（同人同业务同值）。
  - `MessageDispatchServiceTest`：多联系人循环、同号去重、空接收人、部分失败聚合。
  - `EventCenterServiceTest`：规则场景非法 → 失败日志且不写去重键；去重命中 → 不发。
- **集成测试**：用本地 MockWebServer 模拟平台，覆盖 200/429/500/超时，断言日志字段与 `retry_count`。
- **联调**：115 环境真实发 1 条短信、1 条微信模板消息；确认平台侧能按 `tenantId` 过滤到这两条。
- **回归**：`mvn test` 全量；前端 `npm run build:prod`。

---

## 12. 风险与对策

| 风险 | 影响 | 对策 |
|---|---|---|
| 平台不支持 `(sceneCode, tenantId, bizId)` 幂等 | 重试导致重复短信 | P0 必须确认；不支持则 5xx 不重试，`max-attempts=1` |
| 平台按 `sceneCode` 限流，NetSight 无法感知配额 | 设备离线高峰被拒 | 429 退避 + 失败率告警；必要时 NetSight 侧加发送速率上限 |
| OAuth appid 与平台推送 appid 不一致 | 微信推送全部失败 | 授权配置页显著提示；联调时用同一 openid 验证 |
| 平台只支持异步受理 | 日志只能显示"已受理" | 已在 D10 明确；不承诺送达 |
| 历史日志 `channel_type` 与新行 `platform` 混存 | 旧筛选口径失效 | 前端删除通道筛选，改场景筛选 |
| PushPlus 租户 token 与全局渠道冲突 | 多租户群发串群 | 按租户独立场景（§4.2），平台侧一租户一实例 |
| 旧表长期残留 | 误用、混淆 | P6 定时清理，纳入发版检查单 |

---

## 13. 待确认（评审时逐条回复）

1. 规则页是否允许租户自行选择渠道场景（sms/wechat/pushplus），还是由平台统一指定、NetSight 只显示不可改？当前设计为**租户可选**。
2. 工单派单没有规则，默认场景用配置 `default-scenes.order-dispatch`，是否接受？
3. PushPlus 按租户独立场景（`...pushplus.t{tenantId}`）是否接受？若不接受，v1 只迁短信与微信，PushPlus 保留旧链路。
4. 日志粒度改为"一接收人一行"，事件详情里的日志数会变大（3 人 = 3 行），是否接受？
5. 微信授权配置页放在"系统设置"下、仅超管可见，是否符合运维习惯？
