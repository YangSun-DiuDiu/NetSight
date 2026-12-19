<template>
  <div class="m-home linear-theme">
    <van-nav-bar title="工作台" class="light-navbar">
      <template slot="right">
        <van-icon name="share-o" size="20" color="#5e6ad2" class="nav-icon" @click="handleLogout" />
      </template>
    </van-nav-bar>

    <van-pull-refresh v-model="refreshing" @refresh="loadCounts">
      <div class="page-body">
        <div class="greeting">
          <div class="greeting-title">你好，{{ userName }}</div>
          <div class="greeting-sub">{{ todayText }} · 今天要处理的事都在这里</div>
        </div>

        <div class="inspect-card" @click="goInspections('0')">
          <div class="inspect-head">
            <span class="card-label">点检待办</span>
            <span class="card-arrow">›</span>
          </div>
          <div class="inspect-num">{{ fmt(counts.inspectTodo) }}</div>
          <div class="inspect-sub">待执行任务</div>
          <div class="overdue-link" @click.stop="goInspections('3')">
            逾期 {{ fmt(counts.inspectOverdue) }} 项
            <span class="overdue-arrow">›</span>
          </div>
        </div>

        <div class="approval-card" @click="goApprovals">
          <div class="approval-main">
            <div class="card-label">待我审批</div>
            <div class="approval-sub">点检确认 · 备件出入库 · 工单验收</div>
          </div>
          <div class="approval-right">
            <span class="approval-num">{{ fmt(counts.approvalTodo) }}</span>
            <span class="card-arrow">›</span>
          </div>
        </div>

        <div class="order-row">
          <div class="order-card" @click="goOrders('1')">
            <div class="card-label">待接单</div>
            <div class="order-num">{{ fmt(counts.orderPending) }}</div>
            <div class="order-sub">维修工单</div>
          </div>
          <div class="order-card" @click="goOrders('2')">
            <div class="card-label">维修中</div>
            <div class="order-num">{{ fmt(counts.orderDoing) }}</div>
            <div class="order-sub">维修工单</div>
          </div>
        </div>

        <div class="quick-title">快捷入口</div>
        <div class="quick-grid">
          <div class="quick-item" @click="goInspections('0')">
            <van-icon name="todo-list-o" size="22" />
            <span>我的点检</span>
          </div>
          <div class="quick-item" @click="goOrders('1')">
            <van-icon name="orders-o" size="22" />
            <span>我的工单</span>
          </div>
          <div class="quick-item" @click="$router.push('/m/out-requests')">
            <van-icon name="logistics" size="22" />
            <span>领料申请</span>
          </div>
          <div class="quick-item" @click="goApprovals">
            <van-icon name="passed" size="22" />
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
      Promise.all([
        pageCount('inspectTodo', '/inspection/task/list', { my: true, status: 0, pageNum: 1, pageSize: 1, sort: 'planDateAsc' }),
        pageCount('inspectOverdue', '/inspection/task/list', { my: true, status: 3, pageNum: 1, pageSize: 1, sort: 'planDateAsc' }),
        pageCount('orderPending', '/m/order/my-list', { status: 1, pageNum: 1, pageSize: 1 }),
        pageCount('orderDoing', '/m/order/my-list', { status: 2, pageNum: 1, pageSize: 1 }),
        approvalCount
      ]).finally(() => {
        this.refreshing = false
      })
    },
    goApprovals() {
      this.$router.push('/m/approvals')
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
  --canvas: #f7f8f8;
  --surface: #ffffff;
  --hairline: #e6e7ea;
  --ink: #1f2937;
  --ink-muted: #6b7280;
  --ink-subtle: #9ca3af;
  --primary: #5e6ad2;

  min-height: 100vh;
  background: var(--canvas);
  font-family: -apple-system, BlinkMacSystemFont, 'SF Pro Display', 'Inter', system-ui, sans-serif;
}

::v-deep .light-navbar {
  background: var(--surface);
  height: 56px;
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
  background: #f3f4f6;
  border-radius: 8px;
}

.page-body {
  padding: 12px 16px 24px;
}
.greeting {
  padding: 4px 2px 14px;
}
.greeting-title {
  font-size: 20px;
  font-weight: 600;
  color: var(--ink);
  letter-spacing: -0.3px;
}
.greeting-sub {
  margin-top: 6px;
  font-size: 12.5px;
  color: var(--ink-subtle);
}

.card-label {
  font-size: 13px;
  color: var(--ink-muted);
  font-weight: 500;
}

.inspect-card {
  background: var(--surface);
  border: 1px solid var(--hairline);
  border-radius: 16px;
  padding: 18px;
  margin-bottom: 12px;
  transition: background 0.15s ease;
}
.inspect-card:active {
  background: #f5f6f7;
}
.inspect-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.card-arrow {
  color: var(--ink-subtle);
  font-size: 18px;
}
.inspect-num {
  margin-top: 10px;
  font-size: 44px;
  line-height: 1.05;
  font-weight: 600;
  color: var(--primary);
  letter-spacing: -1px;
}
.inspect-sub {
  margin-top: 4px;
  font-size: 13px;
  color: var(--ink-muted);
}
.overdue-link {
  margin-top: 14px;
  padding-top: 12px;
  border-top: 1px solid var(--hairline);
  font-size: 13px;
  color: #dc2626;
}
.overdue-arrow {
  color: #f0a3a3;
}

.approval-card {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
  background: var(--surface);
  border: 1px solid var(--hairline);
  border-radius: 14px;
  padding: 15px 16px;
  margin-bottom: 12px;
  transition: background 0.15s ease;
}
.approval-card:active {
  background: #f5f6f7;
}
.approval-sub {
  margin-top: 5px;
  font-size: 12px;
  color: var(--ink-subtle);
}
.approval-right {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-shrink: 0;
}
.approval-num {
  font-size: 28px;
  font-weight: 600;
  color: var(--primary);
  letter-spacing: -0.5px;
}

.order-row {
  display: flex;
  gap: 12px;
  margin-bottom: 20px;
}
.order-card {
  flex: 1;
  background: var(--surface);
  border: 1px solid var(--hairline);
  border-radius: 14px;
  padding: 14px 16px;
  transition: background 0.15s ease;
}
.order-card:active {
  background: #f5f6f7;
}
.order-num {
  margin-top: 8px;
  font-size: 26px;
  font-weight: 600;
  color: var(--ink);
  letter-spacing: -0.5px;
}
.order-sub {
  margin-top: 2px;
  font-size: 12px;
  color: var(--ink-subtle);
}

.quick-title {
  font-size: 13px;
  color: var(--ink-subtle);
  padding: 0 2px 8px;
}
.quick-grid {
  display: flex;
  gap: 12px;
}
.quick-item {
  flex: 1;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 6px;
  padding: 14px 0;
  background: var(--surface);
  border: 1px solid var(--hairline);
  border-radius: 12px;
  font-size: 12.5px;
  color: var(--ink-muted);
}
.quick-item .van-icon {
  color: var(--primary);
}
</style>
