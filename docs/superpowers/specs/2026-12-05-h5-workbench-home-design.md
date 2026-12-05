# H5 工作台首页（点检/工单待办聚合）设计

- 日期：2026-12-05
- 分支：`feature/wechat-mp-full-support`
- 状态：待确认（方案 C 已由用户选定，细节待拍板后开工）

## 1. 背景与问题

点检任务的 H5 能力（列表 `/m/inspections`、填报 `/m/inspection/:id`、后端 `/inspection/task/*`）已全部实现并在 115 环境上线，但 H5 登录后固定落地 `/m/orders`（我的工单），导航里只有「领料申请」，**没有任何入口指向点检列表**，用户在手机上感知为“生成了任务但没有卡片”。

已实测确认（115，2026-12-05）：

- 任务 `INSP2026120515114143`（id=222）：tenant 34，assignee_id=89（孙扬），status=0 待执行，plan_date=2026-12-22，11 台设备快照、4 个点检项（id 11/12/13/14）。
- 以 `clientType=m` 登录 15657477316 成功（绑定维修档案 id=28），调 `/inspection/task/list?my=true&status=0` 返回 total=20，首条即该任务；status=1 total=2、status=2 total=5。
- 结论：数据与接口正常，缺的是入口与聚合视图。

同时暴露两个体验问题：

1. 待执行列表按 `plan_date DESC` 排序，未来任务（12-22）排第一，今天该做的沉底。
2. 存量测试批量任务堆在 12-20（同一计划十余条），会占满手机首屏。

## 2. 目标与非目标

### 目标

- 维修/执行人员登录 H5 后第一眼看到“今天要做什么”：待执行点检数、逾期点检数、待接单工单数、维修中工单数。
- 点卡片可直接进入对应列表并定位到对应页签。
- 点检待执行列表按日期升序，未来任务有「未到期」标识，不再误导。
- 保留现有列表/填报页面与接口，不重写业务逻辑。

### 非目标

- 不做微信服务号内的静默登录或消息推送改造。
- 不改 PC 端点检列表的默认排序与 UI。
- 不在本轮改点检任务生成、合并、审批、异常转工单等后端业务规则。
- 不做离线缓存/PWA。

## 3. 方案总览

```
/m/login 登录成功
      │
      ▼
/m/home 工作台（新）
 ├─ 点检卡：待执行 N / 逾期 N  ──► /m/inspections（默认“待执行”）
 ├─ 工单卡：待接单 N / 维修中 N ──► /m/orders?status=1|2
 └─ 快捷入口：领料申请 ──► /m/out-requests；退出登录
```

### 3.1 工作台页面（新增 `views/m/home.vue`）

- 顶部导航：标题「工作台」，右侧退出登录图标。
- 第一屏：两组卡片
  - **点检待办**（主卡）：待执行数量大号显示，副行「逾期 X 项」；点击进 `/m/inspections`。
  - **维修工单**：待接单 / 维修中两个数字；点击分别进 `/m/orders?status=1`、`?status=2`。
- 快捷入口区：领料申请（`/m/out-requests`）、我的点检、我的工单，保证任一页都能横向切换。
- 下拉刷新重新计数。

### 3.2 计数数据来源（零后端改动）

前端并发 4 个现有接口，`pageSize=1` 只取 `total`：

| 卡片 | 接口 | 参数 |
|---|---|---|
| 待接单工单 | `GET /m/order/my-list` | `status=1&pageNum=1&pageSize=1` |
| 维修中工单 | `GET /m/order/my-list` | `status=2&pageNum=1&pageSize=1` |
| 待执行点检 | `GET /inspection/task/list` | `my=true&status=0&pageNum=1&pageSize=1` |
| 逾期点检 | `GET /inspection/task/list` | `my=true&status=3&pageNum=1&pageSize=1` |

单接口失败时该数字显示 `-`，不影响其他卡片；整体失败给出 Toast，不白屏。

> 说明：工单接口按 `repairer_id` 过滤（当前登录绑定的维修档案），点检按 `assignee_id = 当前用户` 过滤，两者口径不同，符合现有业务定义。

### 3.3 点检列表改造（`views/m/inspections.vue`）

- 顶部导航左侧加「我的工单」返回入口（`$router.replace('/m/orders')`），避免只能靠工作台绕回。
- 「待执行」页签按计划日期分组：
  - 已逾期（`planDate < 今天`，状态仍 0）→ 分组「已逾期」
  - 今天 → 「今天」
  - 未来 → 「未来」（卡片右上角加灰色「未到期」标签）
- 排序改为 `plan_date ASC`（同一日期内按 id DESC），保证分组连续、跨页不乱序。
- 分组标题由前端根据行数据判断，遇到分类变化插入标题行；不新增接口。

### 3.4 后端排序参数（唯一后端改动）

`GET /inspection/task/list` 增加可选参数 `sort`：

- 缺省：保持现状 `planDate DESC, status ASC, id DESC`，PC 端零影响。
- `sort=planDateAsc`：`planDate ASC, status ASC, id DESC`，供 H5 使用。

改动点：`InspectionController.taskList` 透传参数，`InspectionService.pageTask` 按 `sort` 分支排序。

### 3.5 提前执行确认（`views/m/inspection-detail.vue`）

现状：`startTask` 不校验日期，未来任务可直接开始。
方案：前端在 `startTask` 前判断 `task.planDate > 今天`，弹 `Dialog.confirm`「该任务计划日期为 X，尚未到期，确认提前执行？」，确认后才调 `/task/{id}/start`。后端语义不变。

### 3.6 登录与路由改动

- `router/mobile.js`：新增 `/m/home`（`meta.title='工作台'`, `requireAuth`）。
- `permission.js`：`/m/login` 已登录时跳转目标由 `/m/orders` 改为 `/m/home`。
- `views/m/login.vue`：登录成功后 3 处 `replace('/m/orders')` 改为 `/m/home`。
- `views/m/orders.vue`：导航右侧由单个「领料申请」改为「我的点检 + 领料申请」两个入口；`created()` 已支持 `query.status` 定位页签，工作台传参即可。

## 4. 存量测试数据处理（需确认后执行）

115 库中 plan 8（监控设备每周巡检）存在 12-20 的批量历史任务（同一计划同一天十余条），会把手机首屏刷满。

处理方式：先只读导出清单（id、task_no、plan_date、status、assignee），确认后仅删除 `status=0` 且属于历史批量测试的重复行（保留一条），连带删除 `inspection_task_device` 对应行。**未经确认不执行删除。**

## 5. 影响面

| 层 | 文件 | 改动性质 |
|---|---|---|
| 前端 | `views/m/home.vue` | 新增 |
| 前端 | `router/mobile.js`、`permission.js`、`views/m/login.vue` | 落地页调整 |
| 前端 | `views/m/orders.vue`、`views/m/inspections.vue`、`views/m/inspection-detail.vue` | 入口/分组/确认 |
| 后端 | `InspectionController`、`InspectionService` | 新增可选排序参数，默认行为不变 |
| 数据库 | 无结构变更 | 仅可选测试数据清理 |

## 6. 验收标准

1. 15657477316 登录 H5 后自动进入 `/m/home`，四个数字与接口 total 一致（当前点检待执行 20、逾期 0）。
2. 点「点检待办」进入 `/m/inspections` 且停留在「待执行」；点「待接单/维修中」进入 `/m/orders` 对应页签。
3. 待执行列表按日期升序：今天/近期在前，12-22 的任务排在后面并带「未到期」。
4. 打开未来任务详情点「开始执行」会先弹提前执行确认，取消不发起请求。
5. PC 端「点检任务」列表排序与改造前一致（不带 `sort` 参数）。
6. 任一计数接口失败时卡片显示 `-`，页面不白屏、可下拉重试。
7. 构建 `npm run build:prod` 通过，部署 115 后手机端真机验证上述 1–4。

## 7. 回滚

- 前端：保留部署前 dist 备份目录，回滚时整目录换回。
- 后端：仅新增可选参数，回滚 jar 即可，不涉及数据库。
- 数据清理（如执行）：删除前导出被删行到 SQL 文件留档，可按 id 回插。
