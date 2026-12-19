<template>
  <div class="m-home linear-theme">
    <van-nav-bar title="工作台" class="light-navbar">
      <template slot="right">
        <van-icon name="share-o" size="20" color="#533afd" class="nav-icon" @click="handleLogout" />
      </template>
    </van-nav-bar>

    <van-pull-refresh v-model="refreshing" @refresh="loadCounts">
      <div class="page-body">
        <div class="greeting">
          <div class="greeting-main">
            <div class="greeting-title">你好，{{ userName }} <van-icon name="star-o" size="16" class="greeting-star" /></div>
            <div class="greeting-sub">{{ todayText }} · 今天要处理的事都在这里</div>
          </div>
          <div class="greeting-chip"><van-icon name="smile-o" size="15" /><span>轻松运维</span></div>
        </div>

        <div class="inspect-card m-card is-tappable" :style="{ '--i': 0 }" @click="goInspections('0')">
          <div class="inspect-head">
            <div class="card-head-left">
              <span class="icon-bubble bubble-violet"><van-icon name="todo-list-o" size="18" /></span>
              <div>
                <div class="card-label">点检待办</div>
                <div class="card-hint">今日计划与待执行任务</div>
              </div>
            </div>
            <span class="card-arrow">›</span>
          </div>
          <div class="inspect-body">
            <div class="inspect-main">
              <div class="inspect-num">{{ fmt(counts.inspectTodo) }}</div>
              <div class="inspect-sub">待执行任务</div>
            </div>
            <div class="inspect-side" @click.stop="goInspections('3')">
              <div class="mini-chip" :class="{ 'chip-danger': counts.inspectOverdue > 0 }">
                <span class="mini-dot"></span>逾期 {{ fmt(counts.inspectOverdue) }} 项
              </div>
              <span class="inspect-link">查看逾期 ›</span>
            </div>
          </div>
        </div>

        <div class="approval-card m-card is-tappable" :style="{ '--i': 1 }" @click="goApprovals">
          <div class="card-head-left">
            <span class="icon-bubble bubble-mint"><van-icon name="passed" size="18" /></span>
            <div class="approval-main">
              <div class="card-label">待我审批</div>
              <div class="approval-sub">点检确认 · 备件出入库 · 工单验收</div>
            </div>
          </div>
          <div class="approval-right">
            <span class="approval-num">{{ fmt(counts.approvalTodo) }}</span>
            <span class="card-arrow">›</span>
          </div>
        </div>

        <div v-if="canDispatch" class="dispatch-card m-card is-tappable" :style="{ '--i': 2 }" @click="goDispatch">
          <div class="card-head-left">
            <span class="icon-bubble bubble-rose"><van-icon name="flag-o" size="18" /></span>
            <div class="approval-main">
              <div class="card-label">工单派单</div>
              <div class="approval-sub">待派单工单 · 一键派给维修人员</div>
            </div>
          </div>
          <div class="approval-right">
            <span class="approval-num">{{ fmt(dispatchPending) }}</span>
            <span class="card-arrow">›</span>
          </div>
        </div>

        <div class="order-row">
          <div class="order-card m-card is-tappable" :style="{ '--i': 3 }" @click="goOrders('1')">
            <div class="order-top">
              <span class="card-label">待接单</span>
              <span class="icon-bubble bubble-amber sm"><van-icon name="orders-o" size="15" /></span>
            </div>
            <div class="order-num">{{ fmt(counts.orderPending) }}</div>
            <div class="order-sub">待接单维修工单</div>
          </div>
          <div class="order-card m-card is-tappable" :style="{ '--i': 4 }" @click="goOrders('2')">
            <div class="order-top">
              <span class="card-label">维修中</span>
              <span class="icon-bubble bubble-sky sm"><van-icon name="setting-o" size="15" /></span>
            </div>
            <div class="order-num">{{ fmt(counts.orderDoing) }}</div>
            <div class="order-sub">进行中维修工单</div>
          </div>
        </div>

        <div class="quick-head">
          <span class="quick-title">快捷入口</span>
          <span class="quick-hint">常用功能一键直达</span>
        </div>
        <div class="quick-grid">
          <div class="quick-item pressable" @click="goInspections('0')">
            <span class="icon-bubble bubble-violet sm"><van-icon name="todo-list-o" size="18" /></span>
            <span>我的点检</span>
          </div>
          <div class="quick-item pressable" @click="goOrders('1')">
            <span class="icon-bubble bubble-amber sm"><van-icon name="orders-o" size="18" /></span>
            <span>我的工单</span>
          </div>
          <div class="quick-item pressable" @click="$router.push('/m/out-requests')">
            <span class="icon-bubble bubble-sky sm"><van-icon name="logistics" size="18" /></span>
            <span>领料申请</span>
          </div>
          <div class="quick-item pressable" @click="goApprovals">
            <span class="icon-bubble bubble-mint sm"><van-icon name="passed" size="18" /></span>
            <span>审批</span>
          </div>
        </div>
      </div>
    </van-pull-refresh>
  </div>
</template>

<script>
import request from '@/utils/request'
import { removeToken } from '@/utils/auth'
import { Dialog } from 'vant'

export default {
  name: 'MHome',
  data() {
    return {
      refreshing: false,
      canDispatch: false,
      dispatchPending: 0,
      counts: {
        inspectTodo: null,
        inspectOverdue: null,
        orderPending: null,
        orderDoing: null,
        approvalTodo: null
      }
    }
  },
  computed: {
    userName() {
      try {
        const u = JSON.parse(localStorage.getItem('Admin-User') || '{}')
        return u.realName || u.username || u.nickName || u.userName || '维修人员'
      } catch (e) {
        return '维修人员'
      }
    },
    todayText() {
      const d = new Date()
      const week = ['周日', '周一', '周二', '周三', '周四', '周五', '周六'][d.getDay()]
      return (d.getMonth() + 1) + '月' + d.getDate() + '日 ' + week
    }
  },
  created() {
    this.loadCounts()
  },
  methods: {
    fmt(v) {
      return v == null ? '-' : v
    },
    loadCounts() {
      const pageCount = (key, url, params) => request.get(url, { params }).then(res => {
        const total = res.data && res.data.total
        this.$set(this.counts, key, total == null ? 0 : total)
      }).catch(() => {
        this.$set(this.counts, key, null)
      })
      const approvalCount = request.get('/workflow/mine/todo').then(res => {
        const rows = Array.isArray(res.data) ? res.data : []
        this.$set(this.counts, 'approvalTodo', rows.length)
      }).catch(() => {
        this.$set(this.counts, 'approvalTodo', null)
      })
      const dispatchSummary = request.get('/m/dispatch/summary').then(res => {
        const data = res.data || {}
        this.canDispatch = !!data.canDispatch
        this.dispatchPending = data.pendingCount == null ? 0 : data.pendingCount
      }).catch(() => {
        this.canDispatch = false
        this.dispatchPending = 0
      })
      Promise.all([
        pageCount('inspectTodo', '/inspection/task/list', { my: true, status: 0, pageNum: 1, pageSize: 1, sort: 'planDateAsc' }),
        pageCount('inspectOverdue', '/inspection/task/list', { my: true, status: 3, pageNum: 1, pageSize: 1, sort: 'planDateAsc' }),
        pageCount('orderPending', '/m/order/my-list', { status: 1, pageNum: 1, pageSize: 1 }),
        pageCount('orderDoing', '/m/order/my-list', { status: 2, pageNum: 1, pageSize: 1 }),
        approvalCount,
        dispatchSummary
      ]).finally(() => {
        this.refreshing = false
      })
    },
    goApprovals() {
      this.$router.push('/m/approvals')
    },
    goDispatch() {
      this.$router.push('/m/dispatch')
    },
    goInspections(tab) {
      this.$router.push({ path: '/m/inspections', query: { tab } })
    },
    goOrders(status) {
      this.$router.push({ path: '/m/orders', query: { status } })
    },
    handleLogout() {
      Dialog.confirm({
        title: '提示',
        message: '确定要退出登录吗？'
      }).then(() => {
        request.post('/auth/logout').finally(() => {
          removeToken()
          localStorage.removeItem('Admin-User')
          this.$router.replace('/m/login')
        })
      }).catch(() => {})
    }
  }
}
</script>

<style scoped>
.linear-theme {
  min-height: 100vh;
  background: var(--canvas);
}

::v-deep .light-navbar {
  background: var(--surface);
  height: 56px;
  border-bottom: 1px solid var(--hairline);
}
::v-deep .light-navbar .van-nav-bar__title {
  color: var(--ink);
  font-weight: 600;
  font-size: 16px;
}
::v-deep .light-navbar::after {
  background-color: transparent;
}
.nav-icon {
  padding: 6px;
  background: var(--surface-2);
  border-radius: 10px;
  border: 1px solid var(--hairline);
}

.page-body {
  padding: 12px 16px 28px;
}
.greeting {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 4px 2px 14px;
}
.greeting-main {
  min-width: 0;
}
.greeting-title {
  font-size: 20px;
  font-weight: 600;
  color: var(--ink);
  letter-spacing: -0.3px;
  display: flex;
  align-items: center;
  gap: 6px;
}
.greeting-star {
  color: var(--accent-amber-ink);
}
.greeting-sub {
  margin-top: 6px;
  font-size: 12.5px;
  color: var(--ink-subtle);
  line-height: 1.4;
}
.greeting-chip {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 5px 10px;
  border-radius: 999px;
  background: var(--accent-amber-bg);
  color: var(--accent-amber-ink);
  font-size: 12px;
  font-weight: 500;
  flex-shrink: 0;
}

.card-head-left {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}
.card-label {
  font-size: 14px;
  color: var(--ink);
  font-weight: 600;
  line-height: 1.3;
}
.card-hint {
  margin-top: 2px;
  font-size: 12px;
  color: var(--ink-subtle);
  line-height: 1.35;
}
.card-arrow {
  color: var(--ink-faint);
  font-size: 18px;
  line-height: 1;
}

.inspect-card {
  padding: 14px 16px;
  margin-bottom: 12px;
}
.inspect-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.inspect-body {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 12px;
  margin-top: 12px;
  padding-top: 12px;
  border-top: 1px solid var(--hairline);
}
.inspect-num {
  font-size: 42px;
  line-height: 1.02;
  font-weight: 650;
  color: var(--primary);
  letter-spacing: -1px;
}
.inspect-sub {
  margin-top: 4px;
  font-size: 12.5px;
  color: var(--ink-muted);
}
.inspect-side {
  display: flex;
  flex-direction: column;
  align-items: flex-end;
  gap: 8px;
}
.mini-chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 5px 10px;
  border-radius: 999px;
  background: var(--neutral-soft);
  color: var(--ink-subtle);
  font-size: 12px;
  font-weight: 500;
}
.mini-chip.chip-danger {
  background: var(--danger-soft);
  color: var(--danger);
}
.mini-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: currentColor;
}
.inspect-link {
  font-size: 12px;
  color: var(--primary);
  font-weight: 500;
}

.approval-card {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  padding: 14px 16px;
  margin-bottom: 12px;
}
.approval-main {
  min-width: 0;
}
.approval-sub {
  margin-top: 3px;
  font-size: 12px;
  color: var(--ink-subtle);
  line-height: 1.35;
}
.approval-right {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}
.approval-num {
  font-size: 28px;
  font-weight: 650;
  color: var(--primary);
  letter-spacing: -0.5px;
}

.dispatch-card {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  padding: 14px 16px;
  margin-bottom: 12px;
}

.order-row {
  display: flex;
  gap: 12px;
  margin-bottom: 16px;
}
.order-card {
  flex: 1;
  min-width: 0;
  padding: 13px 14px;
}
.order-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
}
.order-num {
  margin-top: 8px;
  font-size: 26px;
  font-weight: 650;
  color: var(--ink);
  letter-spacing: -0.5px;
  line-height: 1.1;
}
.order-sub {
  margin-top: 4px;
  font-size: 12px;
  color: var(--ink-subtle);
  line-height: 1.35;
}

.quick-head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  padding: 0 2px 8px;
}
.quick-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--ink);
}
.quick-hint {
  font-size: 11.5px;
  color: var(--ink-faint);
}
.quick-grid {
  display: flex;
  gap: 10px;
}
.quick-item {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 6px;
  padding: 12px 4px;
  background: var(--surface);
  border: 1px solid var(--hairline);
  border-radius: 12px;
  font-size: 12.5px;
  color: var(--ink-muted);
  box-shadow: 0 1px 2px rgba(13, 37, 61, 0.03);
}
</style>
