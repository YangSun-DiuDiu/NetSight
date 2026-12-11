# Netsight 统一消息中台（基于 austin 改造）设计规格 v1.0

- 日期：2026-12-11
- 分支：`feature/wechat-mp-full-support`（不碰 main/master/branch1.0）
- 状态：**已确认（2026-12-11 用户回复"确认"，按推荐项锁定）**
- 关联：v6 通知极简重构（`docs/superpowers/plans/2026-12-09-notify-simplify-v6.md`，HEAD `7c1f796`）；T23 真实链路验证（设备离线短信、工单派单 PushPlus 已验证；微信 OAuth 登录回归待手机扫码补验）
- 适用范围：Netsight 业务侧与新建独立服务 **netsight-message-center**（austin fork 裁剪）

---

## 0. 决策记录（2026-12-11 锁定）

| 编号 | 决策点 | 锁定结论 |
|---|---|---|
| A | austin 技术路线 | **A1**：fork austin 原版（JDK8/旧 SpringBoot）独立服务先跑通，与 Netsight JDK21/SpringBoot4 主栈解耦；另开 1 个 spike 评估 A2（升级 JDK21/SpringBoot3）；若团队要求统一栈则转 A3（只借鉴 Pipeline/Handler 架构，在 Netsight 同栈重写） |
| B | MQ 选型 | **B1**：v1 用 Redis Stream（复用现有 Redis，轻量、支持消费组），MQ 抽象层保留可换 Kafka/RocketMQ；延迟重试走 Redis ZSet |
| C | 点检派单与 v6 D3 冲突 | **C1**：中台仅预留 `inspection_dispatch` 场景与表结构，**业务侧保持不触发**，遵守 v6「点检通知永久移除、不恢复」；未来若恢复须走正式变更（补模板/渠道/合规） |
| D | PushPlus 接收标识 | **D1**：`receiveType` 扩展 `MOBILE/OPENID/PUSHPLUS_TOPIC/MQTT_TARGET`；PushPlus 接收方由全局渠道 token 决定，`receiveValue` 可空或放 topic |
| E | MQTT 与单场景单渠道关系 | **E1**：MQTT 为独立在线实时通道，不占必达渠道绑定；绑定表可选 `realtime_fanout` 在线附加，MQTT 失败不影响主渠道结果 |
| F | forceSend 语义 | **F1**：`forceSend=true` 仅绕过去重，仍过基础校验/黑名单/限流 |
| G | 库形态 | **G1**：独立 schema `netsight_message`（测试库 `netsight_message_test`），表前缀 `mc_`，与业务库同 MySQL 实例但逻辑隔离、不跨库 join |
| H | 灰度位置 | **H1**：灰度开关在 Netsight 业务侧（sceneCode + mode + tenant_whitelist + percent），中台不存任何租户灰度配置 |
| I | 旧链路下线节奏 | **I1**：双跑 → 全量 → 观察 2–4 周 → 旧代码保留一个版本后删除，旧表备份归档（不 DROP） |
| J | 全局凭证 | **待补**：阿里云短信 AK/签名/模板号、微信 appSecret（appId 已知 `wx38b4e7eb23e5e249`）、有效 PushPlus token（ch6 自 2026-12-06 起 903 失效）、MQTT broker/topic 规范；P1 先 MOCK，凭证到位后切 PROD |
| K | sceneCode 规范 | **K1**：沿用现有 biz_type 蛇形命名；同一业务需多渠道时拆 `_sms/_wechat` 后缀，由业务侧编排 |
| L | 后台鉴权与部署 | **L1**：中台后台复用 Netsight 平台管理员登录（仅平台管理员，不做租户权限）；服务端口建议 8091（部署前 netstat 核对），Nginx `/msg-api/` 反代，测试先上 115 |
| M | 同步/异步 | **M1**：默认异步 `submit` 返回 messageId；登录验证码等强时效场景提供带超时的同步 `send` |

> austin fork 本地建仓位置默认 `D:\gitee\message-center`（与 worktrees 同级），GitHub 远端在 P0 用 gh/网页创建后回填；若希望放在 NetSight 仓库子目录或独立 Gitee 仓库，评审时改这一条即可。

---

## 1. 背景、目标与非目标

### 1.1 背景

Netsight 现有通知能力（v6 极简重构后）以业务库内 `notify_channel`/`notification_template`/`notification_log` 等租户维度表为核心，已支撑设备离线短信、工单派单等真实链路。随着场景增多（库存预警、手动通知、设备离线、工单派单、点检派单等），需要一个独立的统一消息中台，沉淀全局模板、全局渠道、全局治理（去重/限流/黑名单/重试/MOCK）与全量日志。

### 1.2 目标

1. 基于开源 austin 的异步接入、MQ、Handler 分发、渠道扩展、发送记录等成熟能力，裁剪过重组件（Flink/Hive/Apollo/xxl-job 等按需去除）。
2. 业务侧 Netsight 保持完整多租户隔离；中台**不做租户路由**，`tenantId` 仅作日志溯源标签。
3. 中台路由唯一依据是全局唯一 `sceneCode`；同一 sceneCode 下所有租户共用全局模板与全局渠道，租户差异通过 `variables` 传入。
4. 单场景单渠道；工单派单、点检派单（预留）等固定绑定渠道，不再额外指定 channelId。
5. 渠道覆盖：阿里云短信、微信服务号、PushPlus；MQTT 仅做在线实时推送，不承担离线必达。
6. 全局去重/限流/黑名单、失败重试、MOCK 环境隔离、监控指标、完整发送日志。
7. 兼容迁移：先保留 Netsight 现有通知逻辑，新场景先接入，再按序灰度迁移。

### 1.3 非目标（本期不做）

- 中台不做租户权限、租户渠道、租户模板覆盖、租户级限流/黑名单配置。
- 中台不做微信 OAuth 授权与 openid 绑定（保留在 Netsight）。
- 中台不做 Flink 实时数仓、Hive 离线数仓、xxl-job 分布式调度、Apollo 配置中心。
- 中台不做营销人群圈选、定时群发任务编排（austin-cron 仅保留重试/死信补偿）。
- 不恢复点检通知（决策 C1）。

---

## 2. 总体架构与边界

### 2.1 部署形态

- 独立服务 **netsight-message-center**（austin fork 裁剪），独立进程、独立库、独立部署；Netsight 通过 HTTP 或 MQ 调用，不共享表、不跨库 join。
- 中台只做：全局路由（sceneCode）、发送治理（校验/黑名单/去重/限流/重试/MOCK）、渠道适配、全量日志与指标。
- Netsight 保留：租户权限、接收人解析、业务规则与触发时机、业务侧黑名单/去重/人员配置、变量组装、灰度开关。

### 2.2 架构图

```
Netsight 业务侧（多租户，职责不迁移）
  租户权限 / 接收人 / 业务规则 / 业务去重 / 变量组装 / 灰度开关
        │  统一报文 SendRequest
        │  sceneCode · bizId · tenantId(仅溯源) · receiveType/Value · variables · forceSend
        ▼
austin-service-api 接入层（HTTP POST /api/message/send ＋ MQ 生产者）
        │  MessageSendMessage（含 traceId/messageId）
        ▼
MQ（v1 Redis Stream，可换 Kafka/RocketMQ）
        │
        ▼
austin-handler 消费 → Pipeline 责任链
  校验 → 黑名单 → 去重 → 限流 → 加载全局模板/绑定/渠道 → 渲染
  → 供应商变量映射 → 组装 → 发送 → 落 mc_send_log → 失败重试/死信
        │
        ├── AliyunSmsHandler   全局短信实例（模板号+有序变量映射入库）
        ├── WechatMpHandler    全局 appid，openid 直投，不做归属校验
        ├── PushPlusHandler    全局 token，接收方由渠道实例决定
        └── MqttRealtimeHandler 仅在线实时推送，不保证离线必达
        │
        ▼
MySQL netsight_message（mc_ 全局配置 + mc_send_log 带 tenantId）
Redis（去重/限流/配置缓存/延迟重试）   Prometheus + Grafana（指标告警）
```

### 2.3 权责边界

| 职责 | Netsight 业务侧 | 消息中台 |
|---|---|---|
| 租户权限、租户隔离 | ✅ 全部 | ❌ 不判断 |
| 接收人（手机号/openid/topic）解析 | ✅ | 仅做格式校验 |
| 业务规则、触发时机、业务去重 | ✅ | 不感知 |
| 变量值组装（租户名/园区名/设备名） | ✅ | 只做渲染与格式校验 |
| 灰度开关（按租户/比例/场景） | ✅ | ❌ 不存租户配置 |
| sceneCode 全局路由 | 传参 | ✅ 唯一路由依据 |
| 全局模板/全局渠道/场景绑定 | 不维护 | ✅ 全局唯一 |
| 全局黑名单/去重/限流 | 不做（业务层除外） | ✅ |
| 供应商调用、重试、回执、日志 | 不做 | ✅ |
| tenantId 用途 | 业务隔离 | **仅日志溯源/统计/筛选** |
| 微信 OAuth、openid 绑定 | ✅ 保留 | ❌ 不做 |

### 2.4 七条核心裁决（不可推翻）

1. **tenantId 仅溯源**：可进 `mc_send_log.tenant_id`、可做日志筛选与统计；禁止参与模板选择、渠道选择、权限判断。去重 key 含 tenantId 仅为 bizId 命名空间隔离，不是租户路由。
2. **sceneCode 全局唯一**，是中台唯一路由依据；中台不维护任何租户维度配置。
3. **单场景单渠道**：一个 sceneCode 在 `mc_scene_channel_binding` 唯一绑定一个渠道实例；需多渠道时拆 `sceneCode`（如 `device_offline_sms`、`device_offline_wechat`），由 Netsight 编排，中台不做渠道降级/多渠道 fan-out。
4. **全局模板 + 全局渠道 + 变量差异化**：租户/园区差异全部走 `variables`，不做租户模板覆盖。
5. **MQTT 仅在线实时推送**：不进入必达渠道绑定，不承担离线必达，不能替代短信/微信/PushPlus；仅允许可选的在线增强 fan-out（决策 E1）。
6. **灰度在业务侧**：Netsight 持有迁移开关，中台只接收请求。
7. **物理模板号、供应商变量映射、参数顺序全部入库**，禁止写死在 Java 常量。

### 2.5 austin 模块处置总览

austin 原版 9 模块（common/support/cron/web/service-api/service-api-impl/handler/stream/data-house），技术栈 JDK8 + SpringBoot + SpringData JPA + Kafka + Redis + Apollo + Flink + Hive + xxl-job + GrayLog。

| austin 模块 | 处置 | 说明 |
|---|---|---|
| austin-common | 保留改造 | 枚举/常量/Bean/工具；新增统一契约与变量模型，扩展 ReceiveType、SendStatus |
| austin-service-api | 保留改造 | 对外发送/查询 API 与 MQ 消息体 DTO，只放接口 |
| austin-service-api-impl | 保留改造 | 接入、落库、MQ 生产、Pipeline 框架；新增全局配置/治理服务 |
| austin-handler | 保留改造 | Handler 接口/HandlerHolder 分发/MQ 消费；改造 4 个渠道 handler + Mock |
| austin-web | 保留改造 | 全局模板/渠道/绑定/日志/黑名单/限流/审计后台 |
| austin-support | 保留精简 | Redis/MQ/HTTP/加密/缓存封装；去掉 Apollo/Flink/Hive 依赖 |
| austin-cron | 大幅裁剪 | 仅重试扫描/死信补偿/日志归档，Spring Scheduling + ShedLock，不上 xxl-job |
| austin-stream | 删除/不部署 | Flink 统计改为 MySQL 聚合 + Micrometer/Prometheus |
| austin-data-house | 删除/不部署 | Hive 数仓不建，日志留 MySQL，监控走 Prometheus |

---

## 3. 数据库设计

### 3.1 库与命名约定

- 独立 schema `netsight_message`（测试库 `netsight_message_test`），表前缀 `mc_`，与 Netsight 业务库同 MySQL 实例但逻辑隔离、不跨库 join。
- 配置类表（模板/渠道/绑定/黑名单/限流）**只停用、不软删**，`scene_code`/`channel_code` 永久唯一，避免重蹈 `notification_template` 唯一键 `uk_template_scene_channel` 不含 `del_flag`、软删行永久占键的坑。
- 日志类表可软删/归档；**不建幂等唯一约束**（去重由 Redis 时间窗负责，允许恢复重发与 forceSend）。
- 完整可执行 DDL 见附录 A。

### 3.2 表清单

| 表 | 作用 | 租户字段 |
|---|---|---|
| `mc_scene_template` | 全局场景模板（内容 + 变量契约） | 无 |
| `mc_channel_instance` | 全局渠道实例（凭证加密） | 无 |
| `mc_scene_channel_binding` | 场景-渠道绑定（单场景单渠道 + 供应商映射） | 无 |
| `mc_send_log` | 发送日志（带 tenantId 溯源） | **有，仅溯源** |
| `mc_blacklist` | 全局黑名单 | 无 |
| `mc_rate_limit_rule` | 全局限流规则（无租户维度） | 无 |
| `mc_config_audit` | 配置变更审计（可选） | 无 |

### 3.3 核心表字段

#### 3.3.1 `mc_scene_template` 全局场景模板

| 字段 | 类型 | 说明 |
|---|---|---|
| id | BIGINT UNSIGNED PK | |
| scene_code | VARCHAR(64) NOT NULL UNIQUE | 全局唯一场景码，路由唯一依据，沿用 biz_type 蛇形 |
| scene_name | VARCHAR(128) NOT NULL | 场景中文名 |
| biz_category | VARCHAR(32) NOT NULL DEFAULT 'NOTIFY' | NOTIFY/ALERT/DISPATCH/AUTH（预留 MARKET） |
| channel_type | VARCHAR(32) NOT NULL | 冗余自绑定，便于筛选：aliyun_sms/wechat/pushplus/mqtt |
| title_template | VARCHAR(255) NULL | 标题模板（微信/PushPlus 用，短信可空） |
| content_template | TEXT NOT NULL | 正文模板，占位符统一 `{{var}}`（兼容 austin 旧 `{$var}`） |
| variables_json | JSON NOT NULL | 变量契约数组：name/label/type/required/order/defaultValue/pattern/maxLength/description/example |
| status | TINYINT NOT NULL DEFAULT 1 | 0 停用 1 启用（停用不删行） |
| version | INT NOT NULL DEFAULT 1 | 模板版本，每次发布 +1，日志快照版本 |
| remark / create_by / update_by / create_time / update_time | | 审计字段 |

索引：`UNIQUE KEY uk_scene_code(scene_code)`、`KEY idx_category_status(biz_category,status)`。

#### 3.3.2 `mc_channel_instance` 全局渠道实例（无 tenant_id）

| 字段 | 类型 | 说明 |
|---|---|---|
| id | BIGINT UNSIGNED PK | |
| channel_code | VARCHAR(64) NOT NULL UNIQUE | 全局实例编码，如 `sms-aliyun-global`、`wechat-mp-global`、`pushplus-global`、`mqtt-realtime` |
| channel_type | VARCHAR(32) NOT NULL | aliyun_sms/wechat/pushplus/mqtt |
| channel_name | VARCHAR(128) NOT NULL | 显示名 |
| env | VARCHAR(16) NOT NULL DEFAULT 'PROD' | **MOCK/PROD 严格隔离**；MOCK 实例不触达真实供应商 |
| config_json | JSON NOT NULL | 全局凭证：短信 AK/SK/签名；微信 appId/appSecret；PushPlus token；MQTT broker/topic 前缀。**加密存储，列表掩码** |
| rate_limit_json | JSON NULL | 渠道级全局限流（qps/每分钟/每小时），也可走规则表 |
| status / remark / 审计字段 | | |

索引：`UNIQUE KEY uk_channel_code(channel_code)`、`KEY idx_type_status(channel_type,status)`。**全表无 tenant_id 列**。

#### 3.3.3 `mc_scene_channel_binding` 场景-渠道绑定

| 字段 | 类型 | 说明 |
|---|---|---|
| id | BIGINT UNSIGNED PK | |
| scene_code | VARCHAR(64) NOT NULL UNIQUE | **唯一约束保证单场景单渠道** |
| channel_instance_id | BIGINT UNSIGNED NOT NULL | 指向全局渠道实例 |
| supplier_template_id | VARCHAR(128) NOT NULL | 供应商物理模板号：阿里云 `SMS_xxx` / 微信模板 ID / PushPlus 模板编码；MQTT 可空 |
| supplier_var_mapping_json | JSON NOT NULL | **有序**变量映射 `[{order,varName,supplierParam,required,defaultValue}]`，顺序即供应商参数顺序，禁止写死 Java |
| channel_extra_json | JSON NULL | 微信跳转 page/url、短信签名覆盖、PushPlus topic/模板类型、MQTT topic 模板与 qos、`realtime_fanout` 开关 |
| retry_policy_json | JSON NOT NULL | `{maxRetry:3,backoffBaseMs:1000,backoffFactor:2,retryable:[...]}` |
| status / version / remark / 审计字段 | | |

索引：`UNIQUE KEY uk_scene(scene_code)`、`KEY idx_channel(channel_instance_id)`。

#### 3.3.4 `mc_send_log` 发送日志（带 tenantId 溯源）

| 字段 | 类型 | 说明 |
|---|---|---|
| id | BIGINT UNSIGNED PK | |
| trace_id | VARCHAR(64) NOT NULL | 链路 ID（MQ messageId/请求 ID） |
| tenant_id | BIGINT NULL | **仅溯源/筛选/统计，禁止参与路由**；NULL=系统级 |
| scene_code | VARCHAR(64) NOT NULL | |
| biz_id | VARCHAR(128) NOT NULL | 业务唯一标识 |
| idempotency_key | VARCHAR(200) NOT NULL | 规范化 `sceneCode:tenantId:bizId`，仅排查用，不加唯一约束 |
| receive_type | VARCHAR(16) NOT NULL | MOBILE/OPENID/PUSHPLUS_TOPIC/MQTT_TARGET |
| receive_value | VARCHAR(255) NOT NULL | 脱敏存储（手机号/openid 掩码）；明文放 `receive_value_enc` 加密列 |
| receive_value_enc | VARCHAR(512) NULL | 明文加密存储 |
| channel_type | VARCHAR(32) NOT NULL | |
| channel_instance_id | BIGINT UNSIGNED NULL | |
| supplier_template_id | VARCHAR(128) NULL | |
| template_version | INT NULL | |
| variables_snapshot_json | JSON NULL | 渲染前变量快照（脱敏） |
| content_rendered | TEXT NULL | 最终渲染内容（脱敏） |
| title | VARCHAR(255) NULL | |
| status | VARCHAR(24) NOT NULL | RECEIVED/VALIDATE_FAIL/BLACKLIST_HIT/DEDUP_HIT/RATE_LIMITED/CONFIG_ERROR/RENDER_FAIL/SENDING/SUCCESS/FAIL/RETRY/MOCK/SKIPPED |
| fail_reason | VARCHAR(1000) NULL | |
| supplier_msg_id | VARCHAR(128) NULL | 供应商回执 ID |
| supplier_response_json | JSON NULL | 原始响应 |
| cost_ms | INT NULL | |
| retry_count / max_retry | INT NOT NULL DEFAULT 0 | |
| attempts_json | JSON NULL | 每次尝试 `{time,status,error,supplierMsgId}` 数组 |
| mock_flag | TINYINT NOT NULL DEFAULT 0 | |
| force_send | TINYINT NOT NULL DEFAULT 0 | |
| dedup_hit / blacklist_hit / rate_limit_hit | TINYINT DEFAULT 0 | 命中标记，便于统计 |
| send_time | DATETIME NULL | |
| create_time/update_time/del_flag | | |

索引：`idx_tenant_scene_time(tenant_id,scene_code,create_time)`、`idx_scene_biz(scene_code,biz_id)`、`idx_status_time(status,create_time)`、`idx_channel_time(channel_type,create_time)`、`idx_trace(trace_id)`。

#### 3.3.5 `mc_blacklist` 全局黑名单

| 字段 | 类型 | 说明 |
|---|---|---|
| id | BIGINT UNSIGNED PK | |
| target_type | VARCHAR(16) NOT NULL | MOBILE/OPENID/TOPIC |
| target_value | VARCHAR(255) NOT NULL | 脱敏存储 + `target_value_enc` 加密列 |
| scope_type | VARCHAR(16) NOT NULL | ALL/SCENE/CHANNEL |
| scope_code | VARCHAR(64) NOT NULL DEFAULT '' | sceneCode 或 channelType；空串=全局（用空串而非 NULL，规避唯一键 NULL 不相等） |
| reason / source | VARCHAR(500) / VARCHAR(64) | source=MANUAL/API/SUPPLIER_RECEIPT |
| status | TINYINT DEFAULT 1 | |
| expire_time | DATETIME NULL | 空=永久 |
| 审计字段 | | |

索引：`UNIQUE KEY uk_target_scope(target_type,target_value,scope_type,scope_code)`、`KEY idx_expire(status,expire_time)`。

#### 3.3.6 `mc_rate_limit_rule` 全局限流规则

`id, scene_code(''=全局默认), channel_type(''=全部渠道), window_seconds, max_count, status, remark, 审计字段`；唯一键 `(scene_code,channel_type,window_seconds)`。**不设 tenant 维度**。

#### 3.3.7 `mc_config_audit` 配置变更审计（可选）

`id, config_type(TEMPLATE/CHANNEL/BINDING/BLACKLIST/RATE_LIMIT), config_id, action(CREATE/UPDATE/ENABLE/DISABLE/DELETE), before_json, after_json, operator, operator_ip, create_time`。

### 3.4 明确不建 / 退役的表

- **不建**租户渠道表、租户模板覆盖表、租户级黑名单/限流表。
- Netsight 业务库现有 `notify_channel`、`notification_template`、`notification_log`、`notify_contact`、`notification_rule` 在迁移期全部保留；全量观察 2–4 周后备份归档，**不立即 DROP**。
- austin 原表映射（不直接沿用表名，以 fork 内 `austin.sql` 为准）：

| austin 原表 | 新表 |
|---|---|
| message_template | `mc_scene_template`（内容+变量契约）＋ `mc_scene_channel_binding`（供应商映射） |
| channel_account | `mc_channel_instance` |
| channel_template | `mc_scene_channel_binding` |
| task_info | `mc_send_log`（RECEIVED/SENDING 行） |
| send_info | `mc_send_log`（终态 + attempts_json） |

---

## 4. 核心代码结构

### 4.1 模块改造明细

**austin-common（公共包）**
- 保留：`ChannelType`、`SendStatus`、`MessageType`、`AuditStatus` 等枚举与通用 Bean、占位符工具、JSON/加密工具。
- 新增：统一契约 `SendRequest`/`SendResult`/`MessageSendMessage`；`ReceiveType` 扩展为 `MOBILE/OPENID/PUSHPLUS_TOPIC/MQTT_TARGET`；`SendStatus` 增加 `VALIDATE_FAIL/BLACKLIST_HIT/DEDUP_HIT/RATE_LIMITED/CONFIG_ERROR/RENDER_FAIL/MOCK/SKIPPED`；变量契约模型 `VariableContract`、`SupplierVarMapping`、`SceneBinding`、`ChannelInstance`。
- 删除：austin 多发送账号（sendAccount）路由概念，统一为全局 `channel_instance_id`。

**austin-service-api（接入层接口）**
- `MessageSendApi`：`SendResult send(SendRequest)`（同步，带超时）、`String submit(SendRequest)`（异步，返回 messageId）。
- `MessageQueryApi`：按 traceId/bizId 查询发送日志（支持 tenantId 过滤，仅溯源）。
- 管理 API：模板/渠道/绑定/黑名单/限流/审计的 CRUD 与启停。
- 只放接口与 DTO，不放实现。

**austin-service-api-impl（接入层实现 + Pipeline）**
- 保留：`SendServiceImpl` 接入、`TaskInfo` 落库（改造为写 `mc_send_log` RECEIVED 行）、MQ 生产者、`ProcessController/BusinessProcess/Action` 责任链框架。
- 新增服务：`SceneTemplateService`、`ChannelInstanceService`、`SceneBindingService`、`BlacklistService`、`RateLimitService`、`VariableRenderService`、`SendLogService`、`RetryService`、`MockGuard`。
- Action 链：`ValidateAction → BlacklistAction → DedupAction → RateLimitAction → LoadSceneConfigAction → RenderAction → AssembleSendAction → SendAction → PersistLogAction → RetryAction`。
- 持久层：A1 路线保留 SpringData JPA；若走 A2/A3 再评估迁 MyBatis-Plus。
- 配置：去掉 Apollo，渠道/模板/绑定全部入库，应用配置走 `application.yml` + 环境变量。

**austin-handler（消费与渠道发送）**
- 保留：`Handler` 接口、`HandlerHolder`（按 channelType 分发）、`AbstractHandler`、MQ 消费者 `BusinessTaskConsumer`（改造为消费 `MessageSendMessage` 驱动 Pipeline）。
- `AliyunSmsHandler`：模板号、签名、有序参数全部从 binding + channel.config_json 读取，代码中不出现 `SMS_xxx` 与参数顺序常量。
- `WechatMpHandler`：全局 appId/appSecret 来自渠道实例；模板 ID 与 data 字段映射来自 binding；openid 直接投递，不做归属/有效性校验。
- `PushPlusHandler`：全局 token 来自渠道实例；receiveValue 可空或放 topic。
- `MqttRealtimeHandler`：仅发布到 broker，QoS/topic 模板来自 `channel_extra_json`，不做离线必达重试。
- `MockChannelHandler`：`env=MOCK` 时拦截，返回模拟供应商 msgId，不触达真实供应商。
- 异常分类：供应商 5xx/超时/429/网络 = 可重试；参数错误/模板缺失/黑名单/校验失败 = 不可重试，直接终态。

**austin-web（管理后台）**
- 全局模板管理（含 variables_json 可视化编辑与校验）、全局渠道实例管理（凭证掩码、env 标识、连通性测试）、场景绑定管理（sceneCode 唯一、单渠道、供应商模板号与有序变量映射编辑）、发送日志（tenantId/sceneCode/bizId/渠道/状态/时间筛选，详情含变量快照、供应商响应、attempts）、全局黑名单、限流规则、配置审计。
- **不提供**：租户渠道、租户模板覆盖、租户级配置、租户权限管理页面。
- 对外 API：`POST /api/message/send`、`GET /api/message/logs`（内部查询，tenantId 仅作过滤条件）。

### 4.2 建议包结构（示意）

```
com.netsight.message
├── api            # service-api：MessageSendApi/MessageQueryApi/管理 API + dto
├── common         # 枚举、常量、统一模型、工具（占位符/加密/脱敏）
├── service        # 模板/渠道/绑定/黑名单/限流/渲染/日志/重试
├── pipeline      # ProcessController、Action 链、上下文 MessageContext
├── handler        # sms/wechat/pushplus/mqtt/mock + HandlerHolder
├── mq             # 生产者、消费者、Redis Stream/Kafka 适配、延迟重试
├── web            # 管理后台 Controller + 对外发送 Controller
└── config         # redis/mq/security/mock/metrics 配置
```

### 4.3 统一入参契约

```json
{
  "sceneCode": "device_offline",
  "bizId": "t23-20261211121116-fb2d97f6",
  "tenantId": 1,
  "receiveType": "MOBILE",
  "receiveValue": "18667800006",
  "variables": { "deviceName": "1号网关", "offlineTime": "2026-12-11 12:11" },
  "forceSend": false
}
```

- `tenantId` 可空（系统级消息），仅落日志与溯源。
- `receiveType` 核心保留 `MOBILE/OPENID`，扩展 `PUSHPLUS_TOPIC/MQTT_TARGET`（决策 D1）。
- 同步模式返回 messageId 与终态（带超时）；异步模式提交即返回，终态查日志。

---

## 5. 核心调度流程

### 5.1 十步 Pipeline

1. **接收**：HTTP 或 MQ 进入，生成 traceId/messageId，MQ 层按 messageId 幂等。
2. **基础校验**：sceneCode 存在且启用；receiveType/receiveValue 格式（手机号正则、openid 非空长度、topic 非空）；variables 按 `variables_json` 校验必填/类型/长度。失败 → `VALIDATE_FAIL` 落日志，不发送。
3. **黑名单**：全局匹配 target + scope（ALL/SCENE/CHANNEL）且未过期；命中 → `BLACKLIST_HIT`。
4. **去重**：Redis key `mc:dedup:{sceneCode}:{tenantId}:{bizId}`，`SET NX EX` 窗口（窗口由绑定/模板配置，如设备离线 24h）；命中 → `DEDUP_HIT` 跳过。`forceSend=true` 仅绕过本步（F1）。
5. **限流**：Redis 固定/滑动窗口，维度 **sceneCode + channelType**（全局，不含 tenantId）；超限 → `RATE_LIMITED`，默认快速失败并记录（可配延迟排队）。
6. **加载配置**：sceneCode → 启用模板 + 启用绑定 + 启用渠道实例（Caffeine 本地缓存 + Redis 失效广播/版本号）；缺失/停用 → `CONFIG_ERROR`。
7. **渲染**：按变量契约类型转换与必填校验，替换 `{{var}}`；再按 `supplier_var_mapping_json` 顺序生成供应商参数（短信 TemplateParam / 微信 data map / PushPlus 内容）；做长度与字符集校验。失败 → `RENDER_FAIL`。
8. **发送**：`HandlerHolder` 按 channelType 选 handler；MOCK 实例走 MockHandler；记录耗时、供应商 msgId、原始响应。
9. **落日志**：更新 `mc_send_log` 终态与 `attempts_json`，tenantId 原样落库，敏感字段脱敏。
10. **重试/死信**：可重试异常按 `retry_policy_json` 指数退避（1s→2s→4s…，最多 N 次）进延迟队列（Redis ZSet 或延迟 MQ）；耗尽 → `FAIL` + 死信 + 告警；不可重试直接终态。

> 关键纪律：**发送失败不得阻塞 Netsight 业务主事务**（吸取工单派单通知异常被吞、日志落库失败的教训）；中台失败可观测、可重试、可对账，业务侧只负责调用与兜底。

### 5.2 同步/异步入口（M1）

- 默认 `submit`：校验通过后落 RECEIVED 日志、投递 MQ、立即返回 messageId。
- 强时效场景（登录验证码）`send`：内部走同一 Pipeline，HTTP 等待终态或短轮询，超时返回 messageId 供查询，不阻塞业务线程过久。

---

## 6. 变量契约

### 6.1 variables_json（固化变量名/必填/顺序/说明）

```json
[
  {"name":"deviceName","label":"设备名称","type":"STRING","required":true,"order":1,
   "maxLength":64,"pattern":"^[\\u4e00-\\u9fa5A-Za-z0-9_-]{1,64}$","description":"设备别名","example":"1号网关"},
  {"name":"offlineTime","label":"离线时间","type":"DATETIME","required":true,"order":2,
   "description":"yyyy-MM-dd HH:mm:ss","example":"2026-12-11 12:11:16"},
  {"name":"tenantName","label":"租户名称","type":"STRING","required":false,"order":3,
   "defaultValue":"","maxLength":32,"description":"租户差异化内容，仅渲染用"}
]
```

### 6.2 供应商变量映射（顺序即供应商参数顺序）

```json
[
  {"order":1,"varName":"deviceName","supplierParam":"device_name","required":true},
  {"order":2,"varName":"offlineTime","supplierParam":"offline_time","required":true}
]
```

- 阿里云短信：templateCode = `binding.supplier_template_id`（`SMS_xxx`），TemplateParam 按 order 组装 JSON（key 用 supplierParam），签名 signName 取 channel config 或 binding 覆盖。
- 微信服务号：template_id = `supplier_template_id`，data 按 mapping 组装（value/color），appId/appSecret 取全局 channel config；跳转 page/url 取 `channel_extra_json`。
- PushPlus：template=html/json，content 由 content_template 渲染，token 取全局 config，topic 取 extra。

### 6.3 缺失变量处理策略

- 必填缺失/类型不符/超长 → 校验阶段拒绝（`VALIDATE_FAIL/RENDER_FAIL`），**不调用供应商**，日志记录缺失变量名。
- 可选缺失 → 用 `defaultValue`；无默认则渲染为空串并记 `missingOptional` 日志。
- 多余变量 → 忽略 + debug 日志，不报错。
- 超长默认**拒绝**而非静默截断（防止短信模板变量被供应商拒）。
- 占位符：新模板统一 `{{var}}`，渲染器兼容 austin 旧 `{$var}`，迁移期双语法。

---

## 7. 渠道适配与 MOCK 隔离

- **阿里云短信**：模板号、签名、有序参数全部来自 `mc_scene_channel_binding` + `mc_channel_instance.config_json`；AK/SK 加密存储。
- **微信服务号**：全局唯一 appId（现网 `wx38b4e7eb23e5e249`，ch7/ch12 同 appId 收敛为一个全局实例，ch8 已停用）；中台只按 openid 发送，**不校验 openid 归属**，绑定有效性由 Netsight 保证；OAuth 仍在 Netsight。
- **PushPlus**：全局 token 来自渠道实例（现状 ch6 token 自 2026-12-06 起 903 失效、ch14 为 tenant34 测试号临时借用且已回滚，需有效全局 token，决策 J）。
- **MQTT**：仅在线发布，不做供应商级回执与离线重试；topic 中可含 userId/deviceId 作为投递寻址（消息投递地址，不是租户路由），tenantId 仍只落日志。
- **MOCK 三道隔离**：①独立 `mock` profile + 独立库 `netsight_message_test`；②渠道实例 `env=MOCK`，`MockChannelHandler` 不触达真实供应商；③生产启动断言——`message.mock.enabled=false` 且 PROD 环境禁止加载 MOCK 实例。MOCK 日志 `mock_flag=1`、`status=MOCK`，监控独立面板，不计入真实成功率。

---

## 8. 管理后台与监控

### 8.1 后台菜单（不提供租户配置页）

全局模板管理、全局渠道管理、场景绑定、发送日志（tenantId 筛选）、全局黑名单、限流规则、配置审计。中台后台仅做**平台管理员**鉴权（复用 Netsight 管理员登录，决策 L1），不做租户权限。

### 8.2 监控指标（复用 Prometheus/Grafana）

- 计数器：`mc_send_total{scene,channel,status}`、`mc_retry_total`、`mc_dedup_hit_total`、`mc_blacklist_hit_total`、`mc_rate_limited_total`、`mc_mock_total`、MQ 消费 lag。
- 直方图：`mc_send_latency_seconds{scene,channel}`（P50/P95/P99）。
- 告警：单场景成功率 < 99%、渠道连续失败、重试耗尽/死信、MQ lag 堆积、MOCK 开关在生产被打开。
- 指标标签只带 scene/channel/status，**不带 tenantId**（避免高基数）；tenantId 仅用于日志检索与统计报表。

---

## 9. 兼容性与灰度落地

### 9.1 单场景迁移五步法

1. **配置**：中台建全局模板/渠道/绑定，MOCK 环境先验证变量契约与供应商映射。
2. **影子（Shadow）**：Netsight 旧链路真实发送，中台以 MOCK 或"只渲染不发送"并行跑，比对报文、变量、去重 key，不触达用户。
3. **灰度**：Netsight 侧迁移开关（`sceneCode + mode=SHADOW/MOCK/GRAY/ALL/OFF + tenant_whitelist + percent`），命中流量走中台真实发送，其余走旧链路。
4. **全量**：观察成功率/失败率/耗时/重复发送，逐步到 100%。
5. **下线**：稳定观察 2–4 周后，旧链路代码保留一个版本再删除，旧表备份归档（不 DROP）。

灰度开关放在 **Netsight 业务侧**（业务编排，不违反中台边界）；中台不存任何租户灰度配置。

### 9.2 阶段计划

| 阶段 | 周期(建议) | 目标 | 主要动作 | 验收 | 回滚 |
|---|---|---|---|---|---|
| P0 决策与骨架 | 0.5–1 周 | 锁技术路线 | 确认决策；fork/建仓、裁模块、建库 DDL、MOCK 开关、CI/CD、监控骨架 | 空服务可启动、MOCK 闭环 | 删库/弃仓 |
| P1 最小闭环 | 1–1.5 周 | 中台跑通 | 5+2 张表 + 管理页 + Pipeline + 短信/微信/PushPlus/Mock handler + Redis Stream | 新场景 MOCK→测试号真实发送成功，日志/指标齐全 | 停中台，Netsight 不受影响 |
| P2 库存预警+手动通知 | 1 周 | 低频场景试点 | 影子→灰度→全量；运营手动发送走中台 | 双跑比对一致、无重复发送 | Netsight 开关切回旧链路 |
| P3 设备离线 | 1–1.5 周 | 高频+短信 | 按 K1 决定是否拆 `_sms/_wechat`；去重窗口/限流/重试/对账 | 设备离线类真实短信回归通过、去重与恢复重发正确 | 一键切回 v6 旧链路 |
| P4 工单派单 | 1 周 | 派单场景 | `order_dispatch` 固定绑定；失败不阻塞工单主流程；PushPlus/微信 | 派单通知回归、日志可对账 | 开关回退 |
| P5 点检派单+旧链路下线 | 1–2 周 | 收尾 | 点检按 C1 仅预留不触发；旧代码/旧表归档；台账与文档 | 观察期无回退、旧表备份归档 | 备份恢复 |

### 9.3 场景映射（K1）

沿用现有 biz_type 蛇形：`login_code`、`device_offline`、`order_dispatch`、`inventory_warning`、`manual_notify`、`inspection_dispatch`（C1 预留不触发）。多渠道拆 `_sms/_wechat` 后缀。

迁移顺序按用户指定：**新场景先接入 → 库存预警 → 手动通知 → 设备离线 → 工单派单 → 点检派单（预留）**。新场景建议选无历史包袱的低风险场景（系统测试通知或登录验证码，M1 同步模式）。

---

## 10. 部署与环境

- 测试优先部署 **115（115.159.194.149）**，独立库 `netsight_message_test`，MOCK profile；部署前在 115 实测磁盘/内存（勿与 192.168.1.55 混淆，那台磁盘曾仅剩 8G）。生产 1.94.26.126 禁碰，待测试验收后另走流程。
- 服务端口建议 8091（部署前 `netstat` 核对占用），Nginx 加 `/msg-api/` 反代。
- 沿用 115 部署纪律：先 `cp -a` 备份、`/opt/nams-server/RELEASES.md` 追加台账（时间/分支/commit/变更/jar md5/备份/健康检查），部署完成默认 git commit + push GitHub。
- 裁剪后中台仅需 JDK（A1 用 JDK8 与主系统隔离；A2/A3 用 JDK21）+ MySQL8 + Redis（复用现有）+ Redis Stream，不新增 Kafka/Flink/Hive/Apollo/xxl-job，115 资源可承载。

---

## 11. 涉及 Netsight 现有类的假设

1. 现有通知代码在工作树 `D:\gitee\worktrees\NetSight1.0-wechat-mp-full-support`，分支 `feature/wechat-mp-full-support`，HEAD `7c1f796`（已推送）。
2. 核心类：`MessageDispatchService`（dispatchByBizType/baseLog/missingTemplateLog/failLog，已有 `channel_type=none` 兜底）、`NotificationRuleService`、`NotificationStrategyParser`、`NotifyChannelService`（requireOAuthChannel）、`NotificationContactService`（bindWechat/resolveReceiversByChannel）、`PushplusChannelSender`、`WechatOAuthController/Service`、`WorkOrderService`（派单触发）。
3. 现有表：`notification_log`（tenant_id 默认 1、channel_type NOT NULL 无默认、biz_type/biz_id/success/error_msg/third_party_msg_id/retry_count，template_id 语义为第三方模板 ID）、`notification_template`（tenant_id + 唯一键不含 del_flag）、`notify_channel`（tenant_id/channel_type/config_json/status/del_flag）、`notify_contact`（wechat_openid/app_id/bound_at）、`notification_rule`、`event_record`、`work_order`。
4. 现有渠道枚举：`aliyun_sms`、`wechat`（服务号）、`pushplus`；MQTT 目前用于 nams-agent 采集/设备通信，假设通知模块没有独立 MQTT 推送 handler，需新增。
5. 现有短信物理模板号与供应商变量映射存于 `notification_template` 配置（v6 纪律：不固化 Java 常量），迁移时抽取到 `mc_scene_channel_binding.supplier_var_mapping_json`。
6. 微信 OAuth 绑定与 openid 回填留在 Netsight；中台不做 OAuth、不校验 openid 归属。
7. 中台独立部署、独立库，通过 HTTP 或 Redis Stream 对接，不共享表。
8. 115 为测试机、生产 1.94.26.126 禁碰；部署沿用备份 + RELEASES.md 台账规范。
9. 中台后台鉴权复用 Netsight 平台管理员体系或独立管理员，不做租户权限。
10. v6 已上线的两个修复（`93b8c5b` 解析器兼容、`7c1f796` 日志兜底）与 T23 真实链路证据作为迁移基线，不回退。

---

## 12. 风险与未决项

1. **J 凭证缺失**：P1 可全程 MOCK；真实短信/微信/PushPlus 联调前需补齐全局凭证，尤其有效 PushPlus token（ch6 已 903）。
2. **A1 技术路线风险**：austin 原版基于 JDK8/旧依赖，与 Netsight 主栈分裂；P0 必须用 spike 验证在 115 与 JDK8 运行时的部署、Redis Stream 替换 Kafka 的改动量，再决定 A1/A2/A3。
3. **设备离线多渠道拆分**：现状设备离线规则可能同时配短信 + 微信，P3 需按 K1 明确拆 `_sms/_wechat` 还是只保留一个主渠道，避免双发/漏发。
4. **MQTT topic 规范**：在线推送 topic 命名、QoS、与 nams-agent 现有 MQTT  broker 的关系需在 P1 前确定（避免与采集链路混用）。
5. **灰度双跑对账**：影子模式需保证中台"只渲染不发送"与旧链路报文可比对；双跑期注意去重 key 与真实发送隔离，避免影子流量误触达用户。
6. **点检 D3**：C1 已锁定不恢复；若业务方后续要求恢复，须重新走方案评审，不得在迁移中悄悄启用。

---

## 附录 A：MySQL 8 建表 DDL（P1 可直接执行）

```sql
CREATE DATABASE IF NOT EXISTS netsight_message
  DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
USE netsight_message;

-- 1. 全局场景模板
CREATE TABLE mc_scene_template (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
  scene_code VARCHAR(64) NOT NULL COMMENT '全局唯一场景码，路由唯一依据',
  scene_name VARCHAR(128) NOT NULL COMMENT '场景名称',
  biz_category VARCHAR(32) NOT NULL DEFAULT 'NOTIFY' COMMENT 'NOTIFY/ALERT/DISPATCH/AUTH',
  channel_type VARCHAR(32) NOT NULL COMMENT '冗余渠道类型，便于筛选',
  title_template VARCHAR(255) NULL COMMENT '标题模板',
  content_template TEXT NOT NULL COMMENT '正文模板，占位符 {{var}}',
  variables_json JSON NOT NULL COMMENT '变量契约数组',
  status TINYINT NOT NULL DEFAULT 1 COMMENT '0停用 1启用',
  version INT NOT NULL DEFAULT 1 COMMENT '模板版本',
  remark VARCHAR(500) NULL,
  create_by VARCHAR(64) NULL,
  update_by VARCHAR(64) NULL,
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_scene_code (scene_code),
  KEY idx_category_status (biz_category, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='全局场景模板';

-- 2. 全局渠道实例（无租户）
CREATE TABLE mc_channel_instance (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  channel_code VARCHAR(64) NOT NULL COMMENT '全局渠道实例编码',
  channel_type VARCHAR(32) NOT NULL COMMENT 'aliyun_sms/wechat/pushplus/mqtt',
  channel_name VARCHAR(128) NOT NULL,
  env VARCHAR(16) NOT NULL DEFAULT 'PROD' COMMENT 'MOCK/PROD',
  config_json JSON NOT NULL COMMENT '全局凭证，加密存储',
  rate_limit_json JSON NULL,
  status TINYINT NOT NULL DEFAULT 1,
  remark VARCHAR(500) NULL,
  create_by VARCHAR(64) NULL,
  update_by VARCHAR(64) NULL,
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_channel_code (channel_code),
  KEY idx_type_status (channel_type, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='全局渠道实例（无租户）';

-- 3. 场景-渠道绑定（单场景单渠道 + 供应商映射）
CREATE TABLE mc_scene_channel_binding (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  scene_code VARCHAR(64) NOT NULL,
  channel_instance_id BIGINT UNSIGNED NOT NULL,
  supplier_template_id VARCHAR(128) NOT NULL COMMENT '供应商物理模板号',
  supplier_var_mapping_json JSON NOT NULL COMMENT '有序变量映射',
  channel_extra_json JSON NULL,
  retry_policy_json JSON NOT NULL COMMENT '重试策略',
  status TINYINT NOT NULL DEFAULT 1,
  version INT NOT NULL DEFAULT 1,
  remark VARCHAR(500) NULL,
  create_by VARCHAR(64) NULL,
  update_by VARCHAR(64) NULL,
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_scene (scene_code),
  KEY idx_channel (channel_instance_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='场景-渠道绑定（单场景单渠道）';

-- 4. 发送日志（带 tenantId 溯源）
CREATE TABLE mc_send_log (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  trace_id VARCHAR(64) NOT NULL,
  tenant_id BIGINT NULL COMMENT '仅溯源，不参与路由',
  scene_code VARCHAR(64) NOT NULL,
  biz_id VARCHAR(128) NOT NULL,
  idempotency_key VARCHAR(200) NOT NULL,
  receive_type VARCHAR(16) NOT NULL,
  receive_value VARCHAR(255) NOT NULL COMMENT '脱敏',
  receive_value_enc VARCHAR(512) NULL COMMENT '明文加密',
  channel_type VARCHAR(32) NOT NULL,
  channel_instance_id BIGINT UNSIGNED NULL,
  supplier_template_id VARCHAR(128) NULL,
  template_version INT NULL,
  variables_snapshot_json JSON NULL,
  content_rendered TEXT NULL,
  title VARCHAR(255) NULL,
  status VARCHAR(24) NOT NULL,
  fail_reason VARCHAR(1000) NULL,
  supplier_msg_id VARCHAR(128) NULL,
  supplier_response_json JSON NULL,
  cost_ms INT NULL,
  retry_count INT NOT NULL DEFAULT 0,
  max_retry INT NOT NULL DEFAULT 0,
  attempts_json JSON NULL,
  mock_flag TINYINT NOT NULL DEFAULT 0,
  force_send TINYINT NOT NULL DEFAULT 0,
  dedup_hit TINYINT NOT NULL DEFAULT 0,
  blacklist_hit TINYINT NOT NULL DEFAULT 0,
  rate_limit_hit TINYINT NOT NULL DEFAULT 0,
  send_time DATETIME NULL,
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  del_flag TINYINT NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  KEY idx_tenant_scene_time (tenant_id, scene_code, create_time),
  KEY idx_scene_biz (scene_code, biz_id),
  KEY idx_status_time (status, create_time),
  KEY idx_channel_time (channel_type, create_time),
  KEY idx_trace (trace_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='中台发送日志（带 tenantId 溯源）';

-- 5. 全局黑名单
CREATE TABLE mc_blacklist (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  target_type VARCHAR(16) NOT NULL COMMENT 'MOBILE/OPENID/TOPIC',
  target_value VARCHAR(255) NOT NULL COMMENT '脱敏',
  target_value_enc VARCHAR(512) NULL,
  scope_type VARCHAR(16) NOT NULL COMMENT 'ALL/SCENE/CHANNEL',
  scope_code VARCHAR(64) NOT NULL DEFAULT '' COMMENT '空串=全局',
  reason VARCHAR(500) NULL,
  source VARCHAR(64) NOT NULL DEFAULT 'MANUAL',
  status TINYINT NOT NULL DEFAULT 1,
  expire_time DATETIME NULL,
  create_by VARCHAR(64) NULL,
  update_by VARCHAR(64) NULL,
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_target_scope (target_type, target_value, scope_type, scope_code),
  KEY idx_expire (status, expire_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='全局黑名单';

-- 6. 全局限流规则（无租户维度）
CREATE TABLE mc_rate_limit_rule (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  scene_code VARCHAR(64) NOT NULL DEFAULT '' COMMENT '空串=全局默认',
  channel_type VARCHAR(32) NOT NULL DEFAULT '' COMMENT '空串=全部渠道',
  window_seconds INT NOT NULL,
  max_count INT NOT NULL,
  status TINYINT NOT NULL DEFAULT 1,
  remark VARCHAR(500) NULL,
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  update_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_rule (scene_code, channel_type, window_seconds)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='全局限流规则（无租户维度）';

-- 7. 配置变更审计
CREATE TABLE mc_config_audit (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  config_type VARCHAR(32) NOT NULL,
  config_id VARCHAR(64) NOT NULL,
  action VARCHAR(16) NOT NULL,
  before_json JSON NULL,
  after_json JSON NULL,
  operator VARCHAR(64) NULL,
  operator_ip VARCHAR(64) NULL,
  create_time DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_config (config_type, config_id),
  KEY idx_time (create_time)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='配置变更审计';
```

---

## 附录 B：首批 sceneCode 与渠道绑定建议（P1 初始化数据，凭证 J 到位后启用真实渠道）

| sceneCode | 中文名 | 建议主渠道 | 说明 |
|---|---|---|---|
| `login_code` | 登录验证码 | aliyun_sms | 强时效，走同步 send（M1） |
| `device_offline_sms` | 设备离线-短信 | aliyun_sms | 由 device_offline 拆分（K1），24h 去重 |
| `device_offline_wechat` | 设备离线-微信 | wechat | 由 device_offline 拆分（K1） |
| `order_dispatch` | 工单派单 | pushplus 或 wechat | 固定绑定，失败不阻塞工单主流程 |
| `inventory_warning` | 库存预警 | aliyun_sms/wechat | P2 首个迁移的存量场景 |
| `manual_notify` | 手动通知 | 按运营选择（全局模板） | P2 |
| `inspection_dispatch` | 点检派单 | （预留，不启用） | C1：仅建场景，业务侧不触发 |
