<template>
  <div class="m-inspections linear-theme">
    <van-nav-bar title="我的点检" class="light-navbar">
      <template slot="right">
        <span class="nav-pill" @click="goOrders">我的工单</span>
        <van-icon name="share-o" size="20" color="#5e6ad2" class="nav-icon" @click="handleLogout" />
      </template>
    </van-nav-bar>
    <van-tabs v-model="active" @change="onTabChange" class="light-tabs" line-width="24px">
      <van-tab title="待执行" name="0" />
      <van-tab title="执行中" name="1" />
      <van-tab title="已完成" name="2" />
      <van-tab title="逾期" name="3" />
    </van-tabs>
    <van-pull-refresh v-model="refreshing" @refresh="loadData">
      <van-list
        v-model="loading"
        :finished="finished"
        finished-text="没有更多了"
        @load="onLoad"
      >
        <template v-for="(row, idx) in viewList">
          <div v-if="row.group" :key="'g' + idx" class="group-title" :class="{ 'group-overdue': row.group === '已逾期' }">
            {{ row.group }}
          </div>
          <div
            v-else
            :key="row.item.id"
            class="order-card"
            @click="goDetail(row.item.id)"
          >
            <div class="card-header">
              <span class="order-no">{{ row.item.taskNo }}</span>
              <span class="status-pill" :class="statusClass(row.item.status)">{{ statusText(row.item.status) }}</span>
            </div>
            <div class="card-title">
              {{ row.item.planName || '未命名计划' }}
              <span v-if="isFuture(row.item)" class="due-tag">未到期</span>
            </div>
            <div class="card-meta">
              <div class="meta-row"><span class="meta-dot"></span>设备数：{{ row.item.deviceCount == null ? '-' : row.item.deviceCount }}（已检 {{ row.item.checkedCount == null ? '-' : row.item.checkedCount }}）</div>
              <div class="meta-row"><span class="meta-dot"></span>执行人：{{ row.item.assigneeName || '-' }}</div>
              <div class="meta-row meta-time">{{ row.item.planDate || '' }}</div>
            </div>
          </div>
        </template>
        <van-empty v-if="!loading && list.length === 0" description="暂无点检任务" />
      </van-list>
    </van-pull-refresh>
  </div>
</template>

<script>
import request from '@/utils/request'
import { removeToken } from '@/utils/auth'
import { Toast, Dialog } from 'vant'

export default {
  name: 'MInspections',
  data() {
    return {
      active: '0',
      list: [],
      loading: false,
      finished: false,
      refreshing: false,
      pageNum: 1,
      pageSize: 10
    }
  },
  created() {
    // 从工作台带 tab 进入时定位页签（0 待执行 / 3 逾期）
    const q = this.$route.query.tab
    if (q === '0' || q === '1' || q === '2' || q === '3') {
      this.active = q
    }
    this.loadData()
  },
  computed: {
    // 待执行页签按“已逾期/今天/未来”分组渲染；其他页签原样展示
    viewList() {
      if (this.active !== '0') {
        return this.list.map(item => ({ item }))
      }
      const today = this.todayStr()
      let lastGroup = ''
      const rows = []
      this.list.forEach(item => {
        const d = this.dateStr(item.planDate)
        let group = '未来'
        if (!d) {
          group = '未设置日期'
        } else if (d < today) {
          group = '已逾期'
        } else if (d === today) {
          group = '今天'
        }
        if (group !== lastGroup) {
          rows.push({ group })
          lastGroup = group
        }
        rows.push({ item })
      })
      return rows
    }
  },
  watch: {
    '$route.query.tab'(val) {
      if ((val === '0' || val === '1' || val === '2' || val === '3') && val !== this.active) {
        this.active = val
        this.loadData()
      }
    }
  },
  methods: {
    loadData() {
      this.pageNum = 1
      this.list = []
      this.finished = false
      this.loading = false
      this.fetchList()
    },
    onTabChange() {
      this.loadData()
    },
    fetchList() {
      this.loading = true
      request.get('/inspection/task/list', {
        params: {
          my: true,
          status: this.active,
          pageNum: this.pageNum,
          pageSize: this.pageSize,
          sort: (this.active === '0' || this.active === '3') ? 'planDateAsc' : undefined
        }
      }).then(res => {
        const rows = (res.data && res.data.rows) || []
        this.list = this.list.concat(rows)
        if (rows.length < this.pageSize) {
          this.finished = true
        } else {
          this.pageNum++
        }
        this.loading = false
        this.refreshing = false
      }).catch((err) => {
        this.loading = false
        this.refreshing = false
        this.finished = true
        if (err && err.message && err.message.includes('维修人员')) {
          removeToken()
          localStorage.removeItem('Admin-User')
          Toast('当前账号未关联维修人员档案，请联系管理员')
          this.$router.replace('/m/login')
        }
      })
    },
    onLoad() {
      this.fetchList()
    },
    goDetail(id) {
      this.$router.push('/m/inspection/' + id)
    },
    goOrders() {
      this.$router.push('/m/orders')
    },
    dateStr(v) {
      return v ? String(v).slice(0, 10) : ''
    },
    todayStr() {
      const d = new Date()
      const m = String(d.getMonth() + 1).padStart(2, '0')
      const day = String(d.getDate()).padStart(2, '0')
      return d.getFullYear() + '-' + m + '-' + day
    },
    isFuture(item) {
      const d = this.dateStr(item.planDate)
      return !!d && d > this.todayStr()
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
    },
    statusText(s) {
      return ['待执行', '执行中', '已完成', '已逾期'][s] || '-'
    },
    statusClass(status) {
      const map = { 0: 'pill-warn', 1: 'pill-primary', 2: 'pill-success', 3: 'pill-danger' }
      return map[status] || 'pill-default'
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

/* Navbar */
::v-deep .light-navbar {
  background: var(--surface);
  color: var(--ink);
  height: 56px;
}
::v-deep .light-navbar .van-nav-bar__title {
  color: var(--ink);
  font-weight: 600;
  font-size: 16px;
}
::v-deep .light-navbar .van-icon {
  color: var(--ink) !important;
}
::v-deep .light-navbar::after {
  background-color: transparent;
}

/* Tabs */
::v-deep .light-tabs {
  background: var(--surface);
}
::v-deep .light-tabs .van-tabs__wrap {
  background: var(--surface);
}
::v-deep .light-tabs .van-tab {
  color: var(--ink-subtle);
  font-size: 14px;
  font-weight: 500;
}
::v-deep .light-tabs .van-tab--active {
  color: var(--ink);
  font-weight: 600;
}
::v-deep .light-tabs .van-tabs__line {
  background-color: var(--primary);
}
::v-deep .light-tabs::after {
  background-color: var(--hairline);
}

/* 分组标题 */
.group-title {
  margin: 16px 16px 4px;
  font-size: 12.5px;
  font-weight: 600;
  color: var(--ink-subtle);
  letter-spacing: 0.2px;
}
.group-overdue {
  color: #dc2626;
}
.due-tag {
  display: inline-block;
  margin-left: 6px;
  padding: 1px 8px;
  border-radius: 9999px;
  background: #f3f4f6;
  color: var(--ink-subtle);
  font-size: 11px;
  font-weight: 500;
  vertical-align: 2px;
}
.nav-pill {
  display: inline-block;
  margin-right: 10px;
  padding: 4px 10px;
  border-radius: 9999px;
  background: #eef0ff;
  color: var(--primary);
  font-size: 12px;
  font-weight: 500;
}

/* 卡片 - Linear 风格 */
.order-card {
  margin: 8px 16px 8px;
  padding: 16px;
  background: var(--surface);
  border: 1px solid var(--hairline);
  border-radius: 12px;
  transition: background 0.15s ease;
}
.order-card:active {
  background: #f5f6f7;
}
.card-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 10px;
}
.order-no {
  font-size: 12.5px;
  font-weight: 500;
  color: var(--ink-subtle);
  font-family: ui-monospace, 'SF Mono', Menlo, monospace;
  letter-spacing: 0.2px;
}
.status-pill {
  font-size: 12px;
  font-weight: 500;
  padding: 2px 10px;
  border-radius: 9999px;
  line-height: 1.6;
}
.pill-warn { background: #fff7e6; color: #b45309; }
.pill-primary { background: #eef0ff; color: #5e6ad2; }
.pill-success { background: #e8f7ee; color: #15803d; }
.pill-danger { background: #fee2e2; color: #dc2626; }
.pill-default { background: #f3f4f6; color: #6b7280; }
.card-title {
  font-size: 16px;
  font-weight: 600;
  color: var(--ink);
  letter-spacing: -0.2px;
  margin-bottom: 10px;
}
.card-meta {
  border-top: 1px solid var(--hairline);
  padding-top: 10px;
}
.meta-row {
  display: flex;
  align-items: center;
  font-size: 13px;
  color: var(--ink-muted);
  line-height: 1.9;
}
.meta-dot {
  width: 4px;
  height: 4px;
  border-radius: 50%;
  background: #c7cbe8;
  margin-right: 8px;
  flex-shrink: 0;
}
.meta-time {
  color: var(--ink-subtle);
  font-size: 12px;
}
.nav-icon {
  padding: 6px;
  background: #f3f4f6;
  border-radius: 8px;
}
</style>
