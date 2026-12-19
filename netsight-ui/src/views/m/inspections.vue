<template>
  <div class="m-inspections linear-theme">
    <van-nav-bar title="我的点检" class="light-navbar">
      <template slot="right">
        <van-icon name="share-o" size="20" color="#533afd" class="nav-icon" @click="handleLogout" />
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
            class="order-card m-card is-tappable"
            :style="{ '--i': Math.min(idx, 8) }"
            @click="goDetail(row.item.id)"
          >
            <div class="card-header">
              <span class="order-no">{{ row.item.taskNo }}</span>
              <span class="status-pill" :class="statusClass(row.item.status)">{{ statusText(row.item.status) }}</span>
            </div>
            <div class="card-title-row">
              <span class="icon-bubble bubble-violet sm"><van-icon name="todo-list-o" size="16" /></span>
              <div class="card-title">
                {{ row.item.planName || '未命名计划' }}
                <span v-if="isFuture(row.item)" class="due-tag">未到期</span>
              </div>
            </div>
            <div class="card-meta">
              <div class="meta-grid">
                <div class="meta-item">
                  <div class="meta-label">点检进度</div>
                  <div class="meta-value">已检 {{ row.item.checkedCount == null ? '-' : row.item.checkedCount }} / {{ row.item.deviceCount == null ? '-' : row.item.deviceCount }} 台</div>
                </div>
                <div class="meta-item">
                  <div class="meta-label">执行人</div>
                  <div class="meta-value">{{ row.item.assigneeName || '-' }}</div>
                </div>
              </div>
              <div class="meta-foot">
                <span class="meta-time"><van-icon name="calendar-o" size="13" /> {{ row.item.planDate || '未设置日期' }}</span>
                <span class="meta-go">开始点检 ›</span>
              </div>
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
  min-height: 100vh;
  background: var(--canvas);
}

/* Navbar */
::v-deep .light-navbar {
  background: var(--surface);
  color: var(--ink);
  height: 56px;
  border-bottom: 1px solid var(--hairline);
}
::v-deep .light-navbar .van-nav-bar__title {
  color: var(--ink);
  font-weight: 600;
  font-size: 16px;
}
::v-deep .light-navbar .van-icon {
  color: var(--primary) !important;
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
  display: flex;
  align-items: center;
  gap: 6px;
  margin: 16px 18px 6px;
  font-size: 12.5px;
  font-weight: 600;
  color: var(--ink-subtle);
  letter-spacing: 0.2px;
}
.group-title::before {
  content: '';
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--primary);
}
.group-overdue {
  color: var(--danger);
}
.group-overdue::before {
  background: var(--danger);
}
.due-tag {
  display: inline-block;
  margin-left: 6px;
  padding: 1px 8px;
  border-radius: 9999px;
  background: var(--warn-soft);
  color: var(--warn);
  font-size: 11px;
  font-weight: 500;
  vertical-align: 2px;
  animation: softPulse 2.6s ease-in-out infinite;
  --pulse-rgb: 178, 106, 0;
}
.nav-pill {
  display: inline-block;
  margin-right: 10px;
  padding: 4px 10px;
  border-radius: 9999px;
  background: var(--primary-soft);
  color: var(--primary);
  font-size: 12px;
  font-weight: 500;
}

/* 卡片 */
.order-card {
  margin: 10px 16px;
  padding: 14px 16px 12px;
}
.card-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
  margin-bottom: 10px;
}
.order-no {
  font-size: 12.5px;
  font-weight: 500;
  color: var(--ink-subtle);
  font-family: ui-monospace, 'SF Mono', Menlo, monospace;
  letter-spacing: 0.2px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.status-pill {
  font-size: 12px;
  font-weight: 500;
  padding: 2px 10px;
  border-radius: 9999px;
  line-height: 1.6;
  flex-shrink: 0;
}
.pill-warn { background: var(--warn-soft); color: var(--warn); }
.pill-primary { background: var(--primary-soft); color: var(--primary-ink); }
.pill-success { background: var(--success-soft); color: var(--success); }
.pill-danger { background: var(--danger-soft); color: var(--danger); }
.pill-default { background: var(--neutral-soft); color: var(--ink-subtle); }
.card-title-row {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  margin-bottom: 12px;
}
.card-title {
  font-size: 16px;
  font-weight: 600;
  color: var(--ink);
  letter-spacing: -0.2px;
  line-height: 1.4;
  min-width: 0;
}
.card-meta {
  border-top: 1px solid var(--hairline);
  padding-top: 10px;
}
.meta-grid {
  display: grid;
  grid-template-columns: 1.2fr 1fr;
  gap: 8px 12px;
}
.meta-item {
  min-width: 0;
}
.meta-label {
  font-size: 11px;
  color: var(--ink-faint);
  line-height: 1.4;
}
.meta-value {
  margin-top: 2px;
  font-size: 13px;
  color: var(--ink-muted);
  line-height: 1.45;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.meta-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-top: 10px;
  padding-top: 9px;
  border-top: 1px dashed var(--hairline);
}
.meta-time {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  color: var(--ink-subtle);
  font-size: 12px;
}
.meta-go {
  font-size: 12px;
  color: var(--primary);
  font-weight: 500;
  flex-shrink: 0;
}
.nav-icon {
  padding: 6px;
  background: var(--surface-2);
  border-radius: 10px;
  border: 1px solid var(--hairline);
}
</style>
