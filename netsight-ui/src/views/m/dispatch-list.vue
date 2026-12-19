<template>
  <div class="m-dispatch linear-theme">
    <van-nav-bar title="工单派单" left-arrow class="light-navbar" @click-left="goBack" />

    <van-pull-refresh v-model="refreshing" @refresh="onRefresh">
      <div class="page-body">
        <div class="hero-card m-card" :style="{ '--i': 0 }">
          <div class="hero-main">
            <span class="icon-bubble bubble-rose"><van-icon name="flag-o" size="19" /></span>
            <div>
              <div class="hero-title">待派单工单</div>
              <div class="hero-sub">及时派单，让维修人员第一时间响应</div>
            </div>
          </div>
          <div class="hero-count">
            <span class="hero-num">{{ total }}</span>
            <span class="hero-unit">单</span>
          </div>
        </div>

        <div class="search-wrap">
          <van-search
            v-model="keyword"
            placeholder="搜索工单号 / 设备名称 / IP"
            shape="round"
            background="transparent"
            @search="onSearch"
            @clear="onSearch"
          />
        </div>

        <van-list
          v-model="loading"
          :error.sync="error"
          :finished="finished"
          :finished-text="rows.length ? '没有更多了' : ''"
          error-text="加载失败，点击重试"
          @load="onLoad"
        >
          <div
            v-for="(item, index) in rows"
            :key="item.id"
            class="dispatch-item m-card is-tappable"
            :style="{ '--i': index + 1 }"
            @click="goDetail(item.id)"
          >
            <div class="item-head">
              <span class="order-no">{{ item.orderNo || ('工单 #' + item.id) }}</span>
              <span class="severity-tag" :class="severityClass(item.severity)">
                {{ item.severityText || '一般' }}
              </span>
            </div>

            <div class="device-row">
              <span class="icon-bubble bubble-sky sm"><van-icon name="desktop-o" size="16" /></span>
              <div class="device-main">
                <div class="device-name">{{ item.deviceName || '未命名设备' }}</div>
                <div class="device-type">{{ item.deviceTypeText || '设备' }}</div>
              </div>
              <span class="fault-chip">{{ item.faultTypeText || '故障' }}</span>
            </div>

            <div class="meta-grid">
              <div class="meta-item meta-full">
                <span class="meta-label">租户</span>
                <span class="meta-value tenant-name">{{ item.tenantName || '-' }}</span>
              </div>
              <div class="meta-item">
                <span class="meta-label">设备 IP</span>
                <span class="meta-value mono">{{ item.deviceIp || '-' }}</span>
              </div>
              <div class="meta-item">
                <span class="meta-label">部署位置</span>
                <span class="meta-value">{{ item.deviceLocation || '-' }}</span>
              </div>
            </div>

            <div v-if="item.description" class="desc-box">
              <span class="desc-label">故障描述</span>
              <span class="desc-text">{{ item.description }}</span>
            </div>

            <div class="item-foot">
              <span class="time-text">{{ formatTime(item.createTime) }}</span>
              <span class="dispatch-link">去派单 <van-icon name="arrow" /></span>
            </div>
          </div>
        </van-list>

        <div v-if="finished && !rows.length" class="empty-wrap">
          <van-empty image="search" description="暂无待派单工单" />
        </div>
      </div>
    </van-pull-refresh>
  </div>
</template>

<script>
import request from '@/utils/request'
import { Toast } from 'vant'

export default {
  name: 'MDispatchList',
  data() {
    return {
      rows: [],
      total: 0,
      pageNum: 1,
      pageSize: 10,
      keyword: '',
      loading: false,
      finished: false,
      error: false,
      refreshing: false
    }
  },
  created() {
    this.pageNum = 1
  },
  methods: {
    goBack() {
      if (window.history.length > 1) {
        this.$router.back()
      } else {
        this.$router.replace('/m/home')
      }
    },
    fetchPage(page) {
      const keyword = (this.keyword || '').trim()
      return request.get('/m/dispatch/list', {
        params: { pageNum: page, pageSize: this.pageSize, keyword: keyword || undefined }
      }).then(res => {
        const data = res.data || {}
        const list = Array.isArray(data.rows) ? data.rows : []
        this.total = data.total == null ? list.length : data.total
        this.rows = page === 1 ? list : this.rows.concat(list)
        this.pageNum = page + 1
        this.finished = this.rows.length >= this.total || list.length < this.pageSize
      })
    },
    onLoad() {
      this.fetchPage(this.pageNum).then(() => {
        this.loading = false
      }).catch(err => {
        this.loading = false
        this.error = true
        Toast((err && err.msg) || '加载失败，请稍后重试')
      })
    },
    reload() {
      this.pageNum = 1
      this.loading = true
      this.finished = false
      this.error = false
      return this.fetchPage(1).then(() => {
        this.loading = false
        this.finished = this.rows.length >= this.total || this.rows.length < this.pageSize
      }).catch(err => {
        this.loading = false
        this.error = true
        Toast((err && err.msg) || '加载失败，请稍后重试')
      })
    },
    onRefresh() {
      this.reload().finally(() => {
        this.refreshing = false
      })
    },
    onSearch() {
      this.reload()
    },
    goDetail(id) {
      this.$router.push('/m/dispatch/' + id)
    },
    severityClass(severity) {
      if (severity === 'critical') return 'sev-critical'
      if (severity === 'info') return 'sev-info'
      return 'sev-warning'
    },
    formatTime(value) {
      if (!value) return ''
      return String(value).replace('T', ' ').slice(0, 16)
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
  color: var(--ink);
  border-bottom: 1px solid var(--hairline);
}
::v-deep .light-navbar .van-nav-bar__title {
  color: var(--ink);
  font-weight: 600;
  font-size: 16px;
}
::v-deep .light-navbar .van-icon {
  color: var(--primary) !important;
  font-size: 20px !important;
  padding: 6px;
}
::v-deep .light-navbar::after {
  background-color: transparent;
}

.page-body {
  padding: 12px 16px 28px;
}

.hero-card {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 16px;
  margin-bottom: 10px;
  background: linear-gradient(135deg, #ffffff 0%, #f7f5ff 100%);
}
.hero-main {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
}
.hero-title {
  font-size: 16px;
  font-weight: 650;
  color: var(--ink);
  letter-spacing: -0.2px;
}
.hero-sub {
  margin-top: 3px;
  font-size: 12px;
  color: var(--ink-subtle);
  line-height: 1.4;
}
.hero-count {
  display: flex;
  align-items: baseline;
  gap: 2px;
  flex-shrink: 0;
}
.hero-num {
  font-size: 32px;
  font-weight: 650;
  color: var(--primary);
  letter-spacing: -1px;
  line-height: 1;
  font-variant-numeric: tabular-nums;
}
.hero-unit {
  font-size: 12px;
  color: var(--ink-subtle);
}

.search-wrap {
  margin: 0 -6px 8px;
}
::v-deep .search-wrap .van-search__content {
  background: var(--surface);
  border: 1px solid var(--hairline);
  box-shadow: 0 1px 2px rgba(13, 37, 61, 0.03);
}

.dispatch-item {
  padding: 14px 16px;
  margin-bottom: 12px;
}

.item-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 12px;
}
.order-no {
  font-family: ui-monospace, 'SF Mono', Menlo, Consolas, monospace;
  font-size: 13px;
  font-weight: 600;
  color: var(--ink);
  letter-spacing: 0.1px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.severity-tag {
  flex-shrink: 0;
  padding: 2px 9px;
  border-radius: 999px;
  font-size: 11.5px;
  font-weight: 500;
  line-height: 1.5;
}
.sev-critical {
  background: var(--danger-soft);
  color: var(--danger);
}
.sev-warning {
  background: var(--warn-soft);
  color: var(--warn);
}
.sev-info {
  background: var(--neutral-soft);
  color: var(--ink-subtle);
}

.device-row {
  display: flex;
  align-items: center;
  gap: 10px;
  padding-bottom: 12px;
  margin-bottom: 12px;
  border-bottom: 1px dashed var(--hairline);
}
.device-main {
  flex: 1;
  min-width: 0;
}
.device-name {
  font-size: 15px;
  font-weight: 600;
  color: var(--ink);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.device-type {
  margin-top: 2px;
  font-size: 12px;
  color: var(--ink-subtle);
}
.fault-chip {
  flex-shrink: 0;
  padding: 3px 9px;
  border-radius: 999px;
  background: var(--primary-soft);
  color: var(--primary-ink);
  font-size: 11.5px;
  font-weight: 500;
}

.meta-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px 14px;
}
.meta-item {
  min-width: 0;
}
.meta-full {
  grid-column: 1 / -1;
}
.meta-label {
  display: block;
  margin-bottom: 3px;
  font-size: 11.5px;
  color: var(--ink-subtle);
}
.meta-value {
  display: block;
  font-size: 13.5px;
  font-weight: 500;
  color: var(--ink);
  line-height: 1.45;
  word-break: break-word;
}
.tenant-name {
  font-weight: 600;
}
.mono {
  font-family: ui-monospace, 'SF Mono', Menlo, Consolas, monospace;
  letter-spacing: 0.1px;
}

.desc-box {
  display: flex;
  gap: 8px;
  margin-top: 12px;
  padding: 10px 12px;
  border-radius: 10px;
  background: var(--surface-2);
  border: 1px solid var(--hairline);
  font-size: 12.5px;
  line-height: 1.55;
}
.desc-label {
  flex-shrink: 0;
  color: var(--ink-subtle);
}
.desc-text {
  color: var(--ink-muted);
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
  word-break: break-word;
}

.item-foot {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-top: 12px;
  padding-top: 10px;
  border-top: 1px solid var(--hairline);
}
.time-text {
  font-size: 12px;
  color: var(--ink-faint);
  font-variant-numeric: tabular-nums;
}
.dispatch-link {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  font-size: 13px;
  font-weight: 600;
  color: var(--primary);
}

.empty-wrap {
  padding-top: 20px;
}
</style>