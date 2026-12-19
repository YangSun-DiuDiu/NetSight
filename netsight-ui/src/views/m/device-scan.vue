<template>
  <div class="m-device-scan linear-theme">
    <van-nav-bar title="设备扫码核验" class="light-navbar" left-arrow @click-left="goHome">
      <template slot="right">
        <span class="nav-pill" @click="goOrders">我的工单</span>
      </template>
    </van-nav-bar>

    <div class="page-body">
      <div v-if="loading" class="state-box">
        <van-loading size="24px" vertical>正在核验设备...</van-loading>
      </div>

      <div v-else-if="errorMsg" class="state-box">
        <van-icon name="warning-o" size="40" color="#d6336c" />
        <div class="state-title">{{ errorMsg }}</div>
        <div class="state-sub">请确认扫描的是 netsight业务平台生成的设备二维码</div>
        <van-button block class="lavender-btn" @click="goHome">返回工作台</van-button>
      </div>

      <template v-else>
        <!-- 核验结论 -->
        <div class="result-banner" :class="bannerClass">
          <span class="banner-icon"><van-icon :name="bannerIcon" size="20" /></span>
          <div class="result-text">
            <div class="result-title">{{ bannerTitle }}</div>
            <div class="result-sub">{{ bannerSub }}</div>
          </div>
        </div>

        <!-- 现场设备信息 -->
        <div class="section">
          <div class="section-title">现场设备信息</div>
          <div class="card m-card" :style="{ '--i': 0 }">
            <div class="device-head">
              <div class="device-head-left">
                <span class="icon-bubble bubble-violet sm"><van-icon name="desktop-o" size="16" /></span>
                <span class="device-name">{{ device.deviceName || '-' }}</span>
              </div>
              <span class="status-pill" :class="deviceStatusClass">{{ device.statusText || '-' }}</span>
            </div>
            <div class="kv-row"><span class="kv-label">设备编码</span><span class="kv-value">{{ device.deviceCode || '-' }}</span></div>
            <div class="kv-row"><span class="kv-label">设备类型</span><span class="kv-value">{{ device.deviceTypeText || '-' }}</span></div>
            <div class="kv-row"><span class="kv-label">品牌/型号</span><span class="kv-value">{{ brandModel }}</span></div>
            <div class="kv-row"><span class="kv-label">管理IP</span><span class="kv-value mono">{{ device.ipAddress || '-' }}</span></div>
            <div class="kv-row"><span class="kv-label">部署位置</span><span class="kv-value">{{ device.location || '-' }}</span></div>
            <div class="kv-row" v-if="device.gatewayName"><span class="kv-label">归属网关</span><span class="kv-value">{{ device.gatewayName }}</span></div>
            <div class="kv-row"><span class="kv-label">保修状态</span><span class="kv-value">{{ warrantyText }}</span></div>
          </div>
        </div>

        <!-- 工单设备核验 -->
        <div class="section">
          <div class="section-title">工单设备核验</div>
          <div v-if="orders.length === 0" class="card empty-card m-card" :style="{ '--i': 1 }">
            <div class="empty-title">未找到派给您的该设备工单</div>
            <div class="empty-sub">当前没有派给您的该设备待接单/维修中工单，无法在此确认开工。请核对设备或进入「我的工单」查看。</div>
          </div>

          <div
            v-for="(o, idx) in orders"
            :key="o.id"
            class="card order-card m-card"
            :style="{ '--i': Math.min(idx + 1, 8) }"
            :class="'match-' + (o.matchResult || '').toLowerCase()"
          >
            <div class="order-head">
              <span class="order-no">{{ o.orderNo }}</span>
              <span class="match-tag" :class="'tag-' + (o.matchResult || '').toLowerCase()">{{ o.matchLabel }}</span>
            </div>
            <div class="order-status-row">
              <span class="status-pill" :class="o.status === 2 ? 'pill-primary' : 'pill-warn'">{{ o.statusText }}</span>
              <span class="dispatch-time">{{ o.dispatchTime || '' }}</span>
            </div>
            <div class="order-desc">{{ o.description || '无故障描述' }}</div>

            <div class="compare-title">工单上报设备 vs 现场扫码设备</div>
            <table class="compare-table">
              <thead>
                <tr><th>字段</th><th>工单上报</th><th>现场扫码</th></tr>
              </thead>
              <tbody>
                <tr :class="{ 'row-diff': isDiff(o, 'deviceName') }">
                  <td>设备名称</td>
                  <td>{{ o.deviceName || '-' }}</td>
                  <td>{{ device.deviceName || '-' }}</td>
                </tr>
                <tr :class="{ 'row-diff': isDiff(o, 'deviceIp') }">
                  <td>管理IP</td>
                  <td>{{ o.deviceIp || '-' }}</td>
                  <td>{{ device.ipAddress || '-' }}</td>
                </tr>
                <tr :class="{ 'row-diff': isDiff(o, 'deviceLocation') }">
                  <td>部署位置</td>
                  <td>{{ o.deviceLocation || '-' }}</td>
                  <td>{{ device.location || '-' }}</td>
                </tr>
              </tbody>
            </table>

            <div v-if="o.matchBasis" class="basis">核验依据：{{ o.matchBasis }}</div>
            <div v-if="o.matchResult === 'MISMATCH'" class="warn-text">
              现场设备与工单上报设备不一致，禁止开工。请核对设备或联系管理员。
            </div>
            <div v-if="o.matchResult === 'UNVERIFIABLE'" class="warn-text">
              工单上报设备信息不足，无法自动核验，请联系管理员处理。
            </div>

            <van-button
              v-if="o.canStart"
              block
              class="lavender-btn start-btn"
              :loading="startingId === o.id"
              @click="confirmStart(o)"
            >确认开工</van-button>
            <div v-else-if="o.status === 2 && o.matchResult === 'MATCH'" class="done-text">
              该工单已开工，当前维修中
            </div>
          </div>
        </div>
      </template>
    </div>
  </div>
</template>

<script>
import request from '@/utils/request'
import { Toast } from 'vant'

export default {
  name: 'MDeviceScan',
  data() {
    return {
      loading: true,
      errorMsg: '',
      token: '',
      device: {},
      orders: [],
      matchSummary: '',
      startingId: null
    }
  },
  computed: {
    brandModel() {
      const b = this.device.brand || ''
      const m = this.device.model || ''
      return (b + ' ' + m).trim() || '-'
    },
    warrantyText() {
      return { in_warranty: '在保', expired: '已过保', none: '未设置' }[this.device.warrantyStatus] || '未设置'
    },
    deviceStatusClass() {
      if (this.device.status === 0) return 'pill-danger'
      if (this.device.lineStatus === 1) return 'pill-warn'
      return 'pill-success'
    },
    bannerClass() {
      const map = {
        MATCH: 'banner-success',
        MISMATCH: 'banner-danger',
        UNVERIFIABLE: 'banner-warn',
        NO_ORDER: 'banner-default'
      }
      return map[this.matchSummary] || 'banner-default'
    },
    bannerTitle() {
      if (this.matchSummary === 'MATCH') return '设备与工单一致'
      if (this.matchSummary === 'MISMATCH') return '设备与工单不匹配'
      if (this.matchSummary === 'UNVERIFIABLE') return '无法自动核验'
      return '未找到匹配工单'
    },
    bannerSub() {
      if (this.matchSummary === 'MATCH') {
        const canStart = this.orders.some(o => o.canStart)
        return canStart ? '请核对下方上报设备与现场设备信息一致后，点击确认开工' : '对应工单已在维修中'
      }
      if (this.matchSummary === 'MISMATCH') return '现场设备与工单上报设备不一致，禁止开工'
      if (this.matchSummary === 'UNVERIFIABLE') return '工单上报设备信息不足，请联系管理员'
      return '当前没有派给您的该设备待接单/维修中工单'
    },
    bannerIcon() {
      const map = {
        MATCH: 'passed',
        MISMATCH: 'warning-o',
        UNVERIFIABLE: 'question-o',
        NO_ORDER: 'info-o'
      }
      return map[this.matchSummary] || 'info-o'
    }
  },
  created() {
    const t = this.$route.query.t
    this.token = typeof t === 'string' ? t : ''
    if (!this.token) {
      this.loading = false
      this.errorMsg = '缺少设备二维码参数'
      return
    }
    this.loadData()
  },
  methods: {
    loadData() {
      this.loading = true
      this.errorMsg = ''
      request.get('/m/device-scan/' + encodeURIComponent(this.token)).then(res => {
        const data = res.data || {}
        this.device = data.device || {}
        this.orders = data.orders || []
        this.matchSummary = data.matchSummary || 'NO_ORDER'
        this.loading = false
      }).catch(err => {
        this.loading = false
        this.errorMsg = (err && err.message) || '设备核验失败，请稍后重试'
      })
    },
    isDiff(order, field) {
      const diffs = order.diffs || []
      return diffs.some(d => d.field === field)
    },
    confirmStart(order) {
      this.$dialog.confirm({
        title: '确认开工',
        message: '确认现场设备与工单 ' + order.orderNo + ' 上报设备一致，并开始维修？',
        confirmButtonText: '确认开工',
        cancelButtonText: '再核对一下'
      }).then(() => {
        this.startingId = order.id
        request.post('/m/device-scan/' + encodeURIComponent(this.token) + '/confirm-start', {
          orderId: order.id
        }).then(() => {
          this.startingId = null
          Toast('核验一致，已开始维修')
          this.loadData()
        }).catch(() => {
          this.startingId = null
        })
      }).catch(() => {})
    },
    goHome() {
      this.$router.replace('/m/home')
    },
    goOrders() {
      this.$router.push('/m/orders')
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
.nav-pill {
  display: inline-block;
  padding: 4px 10px;
  border-radius: 9999px;
  background: var(--primary-soft);
  color: var(--primary-ink);
  font-size: 12px;
  font-weight: 500;
}

.page-body {
  padding: 12px 0 32px;
}

/* 加载 / 错误 */
.state-box {
  padding: 80px 24px 0;
  text-align: center;
}
.state-title {
  margin-top: 16px;
  font-size: 16px;
  font-weight: 600;
  color: var(--ink);
}
.state-sub {
  margin: 8px 0 24px;
  font-size: 13px;
  color: var(--ink-muted);
  line-height: 1.6;
}

/* 结论横幅 */
.result-banner {
  display: flex;
  align-items: center;
  gap: 12px;
  margin: 0 16px 12px;
  padding: 14px 16px;
  border-radius: 14px;
  border: 1px solid transparent;
}
.banner-icon {
  width: 36px;
  height: 36px;
  border-radius: 12px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
  background: rgba(255, 255, 255, 0.72);
  color: inherit;
}
.result-text {
  min-width: 0;
}
.banner-success { background: var(--success-soft); border-color: var(--success-line); color: var(--success); }
.banner-danger { background: var(--danger-soft); border-color: var(--danger-line); color: var(--danger); }
.banner-warn { background: var(--warn-soft); border-color: var(--warn-line); color: var(--warn); }
.banner-default { background: var(--neutral-soft); border-color: var(--neutral-line); color: var(--ink-muted); }
.result-title {
  font-size: 16px;
  font-weight: 600;
}
.result-sub {
  margin-top: 4px;
  font-size: 12.5px;
  line-height: 1.5;
  opacity: 0.9;
}

.section {
  margin-top: 8px;
}
.section-title {
  display: flex;
  align-items: center;
  gap: 6px;
  margin: 12px 18px 6px;
  font-size: 12.5px;
  font-weight: 600;
  color: var(--ink-subtle);
  letter-spacing: 0.2px;
}
.section-title::before {
  content: '';
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--primary);
}

.card {
  margin: 8px 16px;
  padding: 14px 16px;
}

/* 设备信息 */
.device-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 8px;
  margin-bottom: 10px;
}
.device-head-left {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}
.device-name {
  font-size: 16px;
  font-weight: 600;
  color: var(--ink);
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.kv-row {
  display: flex;
  padding: 6px 0;
  font-size: 13.5px;
  line-height: 1.5;
}
.kv-row + .kv-row {
  border-top: 1px dashed var(--hairline);
}
.kv-label {
  flex: 0 0 82px;
  color: var(--ink-subtle);
}
.kv-value {
  flex: 1;
  color: var(--ink);
  word-break: break-all;
}
.mono {
  font-family: ui-monospace, 'SF Mono', Menlo, monospace;
}

.status-pill {
  font-size: 12px;
  font-weight: 500;
  padding: 2px 10px;
  border-radius: 9999px;
  line-height: 1.6;
}
.pill-warn { background: var(--warn-soft); color: var(--warn); }
.pill-primary { background: var(--primary-soft); color: var(--primary-ink); }
.pill-success { background: var(--success-soft); color: var(--success); }
.pill-danger { background: var(--danger-soft); color: var(--danger); }
.pill-default { background: var(--neutral-soft); color: var(--ink-subtle); }

/* 工单核验卡片 */
.order-card {
  border-left: 3px solid var(--hairline-strong);
}
.order-card.match-match { border-left-color: var(--success); }
.order-card.match-mismatch { border-left-color: var(--danger); }
.order-card.match-unverifiable { border-left-color: var(--warn); }
.order-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 8px;
}
.order-no {
  font-size: 13px;
  font-weight: 600;
  color: var(--ink);
  font-family: ui-monospace, 'SF Mono', Menlo, monospace;
}
.match-tag {
  font-size: 12px;
  font-weight: 600;
  padding: 2px 10px;
  border-radius: 9999px;
  line-height: 1.6;
}
.tag-match { background: var(--success-soft); color: var(--success); }
.tag-mismatch { background: var(--danger-soft); color: var(--danger); }
.tag-unverifiable { background: var(--warn-soft); color: var(--warn); }
.order-status-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 8px;
}
.dispatch-time {
  font-size: 12px;
  color: var(--ink-subtle);
}
.order-desc {
  font-size: 13.5px;
  color: var(--ink);
  line-height: 1.55;
  margin-bottom: 10px;
  word-break: break-all;
}
.compare-title {
  font-size: 12.5px;
  font-weight: 600;
  color: var(--ink-muted);
  margin: 6px 0 6px;
}
.compare-table {
  width: 100%;
  border-collapse: collapse;
  table-layout: fixed;
  font-size: 12.5px;
}
.compare-table th {
  background: var(--surface-2);
  color: var(--ink-muted);
  font-weight: 500;
  padding: 6px 4px;
  text-align: left;
  border-bottom: 1px solid var(--hairline);
}
.compare-table td {
  padding: 6px 4px;
  color: var(--ink);
  border-bottom: 1px solid var(--hairline);
  word-break: break-all;
  vertical-align: top;
}
.compare-table th:nth-child(1), .compare-table td:nth-child(1) { width: 64px; }
.row-diff td {
  background: var(--danger-soft);
  color: var(--danger);
  font-weight: 500;
}
.basis {
  margin-top: 8px;
  font-size: 12px;
  color: var(--ink-subtle);
}
.warn-text {
  margin-top: 8px;
  padding: 8px 10px;
  border-radius: 8px;
  background: var(--danger-soft);
  color: var(--danger);
  font-size: 12.5px;
  line-height: 1.5;
}
.done-text {
  margin-top: 10px;
  text-align: center;
  font-size: 13px;
  color: var(--success);
  font-weight: 500;
}

.empty-card {
  text-align: center;
  padding: 24px 16px;
}
.empty-title {
  font-size: 15px;
  font-weight: 600;
  color: var(--ink);
}
.empty-sub {
  margin-top: 8px;
  font-size: 13px;
  color: var(--ink-muted);
  line-height: 1.6;
}

/* 主按钮 */
.start-btn {
  margin-top: 14px;
}
::v-deep .lavender-btn {
  background: var(--primary);
  color: #fff;
  border: none;
  border-radius: 12px;
  height: 44px;
  font-size: 15px;
  font-weight: 500;
  box-shadow: 0 4px 12px rgba(83, 58, 253, 0.2);
}
::v-deep .lavender-btn:active {
  background: var(--primary-hover);
}
</style>