<template>
  <div class="m-orders linear-theme">
    <van-nav-bar title="我的工单" class="light-navbar">
      <template slot="right">
        <van-icon name="share-o" size="20" color="#533afd" class="nav-icon" @click="handleLogout" />
      </template>
    </van-nav-bar>
    <van-tabs v-model="active" @change="onTabChange" class="light-tabs" line-width="24px">
      <van-tab title="待接单" name="1" />
      <van-tab title="维修中" name="2" />
      <van-tab title="已完成" name="3" />
    </van-tabs>
    <van-pull-refresh v-model="refreshing" @refresh="loadData">
      <van-list
        v-model="loading"
        :finished="finished"
        finished-text="没有更多了"
        @load="onLoad"
      >
        <div
          v-for="(item, idx) in list"
          :key="item.id"
          class="order-card m-card is-tappable"
          :style="{ '--i': Math.min(idx, 8) }"
          @click="goDetail(item.id)"
        >
          <div class="card-header">
            <span class="order-no">{{ item.orderNo }}</span>
            <span class="status-pill" :class="statusClass(item.status)">{{ item.statusText }}</span>
          </div>
          <div class="card-title-row">
            <span class="icon-bubble bubble-sky sm"><van-icon name="setting-o" size="16" /></span>
            <div class="card-title">{{ item.deviceName || '未指定设备' }}</div>
          </div>
          <div class="card-meta">
            <div class="meta-grid">
              <div class="meta-item">
                <div class="meta-label">租户</div>
                <div class="meta-value">{{ item.tenantName || '—' }}</div>
              </div>
              <div class="meta-item">
                <div class="meta-label">设备 IP</div>
                <div class="meta-value mono">{{ item.deviceIp || '—' }}</div>
              </div>
              <div class="meta-item">
                <div class="meta-label">设备位置</div>
                <div class="meta-value">{{ item.deviceLocation || '位置未知' }}</div>
              </div>
              <div class="meta-item">
                <div class="meta-label">故障类型</div>
                <div class="meta-value">{{ item.faultTypeText || faultText(item.faultType) }}</div>
              </div>
            </div>
            <div class="meta-foot">
              <span class="meta-time"><van-icon name="clock-o" size="13" /> {{ item.dispatchTime || '暂无派单时间' }}</span>
              <span class="meta-go">查看详情 ›</span>
            </div>
          </div>
        </div>
        <van-empty v-if="!loading && list.length === 0" description="暂无工单" />
      </van-list>
    </van-pull-refresh>
  </div>
</template>

<script>
import request from '@/utils/request'
import { removeToken } from '@/utils/auth'
import { Toast, Dialog } from 'vant'

export default {
  name: 'MOrders',
  data() {
    return {
      active: '1',
      list: [],
      loading: false,
      finished: false,
      refreshing: false,
      pageNum: 1,
      pageSize: 10
    }
  },
  created() {
    // 从完工详情页回跳时，按 query.status 定位到对应页签（2 维修中/待验收，3 已完成）
    const q = this.$route.query.status
    if (q === '1' || q === '2' || q === '3') {
      this.active = q
    }
    this.loadData()
  },
  watch: {
    // 从工作台等入口带 status 再次进入时，切换到对应页签
    '$route.query.status'(val) {
      if ((val === '1' || val === '2' || val === '3') && val !== this.active) {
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
      request.get('/m/order/my-list', {
        params: { status: this.active, pageNum: this.pageNum, pageSize: this.pageSize }
      }).then(res => {
        const rows = res.data.rows || []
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
        this.finished = true  // 阻止 van-list 自动重试导致死循环
        // 未关联维修人员档案：清除 token，跳回登录页提示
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
      this.$router.push('/m/order/' + id)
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
    statusType(status) {
      const map = { 1: 'warning', 2: 'primary', 3: 'success' }
      return map[status] || 'default'
    },
    statusClass(status) {
      const map = { 1: 'pill-warn', 2: 'pill-primary', 3: 'pill-success' }
      return map[status] || 'pill-default'
    },
    faultText(type) {
      const map = { offline: '设备离线', line_abnormal: '链路异常', manual: '手动建单', inspection: '点检异常' }
      return map[type] || type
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

/* Order cards */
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
.pill-default { background: var(--neutral-soft); color: var(--ink-subtle); }
.card-title-row {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 12px;
}
.card-title {
  font-size: 16px;
  font-weight: 600;
  color: var(--ink);
  letter-spacing: -0.2px;
  line-height: 1.35;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
}
.card-meta {
  border-top: 1px solid var(--hairline);
  padding-top: 10px;
}
.meta-grid {
  display: grid;
  grid-template-columns: 1fr 1fr;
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
.meta-value.mono {
  font-family: ui-monospace, 'SF Mono', Menlo, Consolas, monospace;
  color: var(--ink);
  font-weight: 500;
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
.nav-pill {
  font-size: 13px;
  color: var(--primary-ink);
  font-weight: 500;
  margin-right: 12px;
  padding: 5px 10px;
  background: var(--primary-soft);
  border-radius: 9999px;
  line-height: 1.2;
}
.nav-icon {
  padding: 6px;
  background: var(--surface-2);
  border-radius: 10px;
  border: 1px solid var(--hairline);
}
</style>
