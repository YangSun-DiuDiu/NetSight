<template>
  <div class="m-dispatch-detail linear-theme">
    <van-nav-bar title="工单派单" left-arrow class="light-navbar" @click-left="goBack" />

    <div v-if="order" class="page-body">
      <!-- 工单摘要 -->
      <div class="summary-card m-card" :style="{ '--i': 0 }">
        <div class="summary-head">
          <span class="order-no">{{ order.orderNo || ('工单 #' + order.id) }}</span>
          <span class="status-pill" :class="order.status === 0 ? 'pill-pending' : 'pill-done'">
            {{ order.statusText || statusText }}
          </span>
        </div>

        <div class="device-row">
          <span class="icon-bubble bubble-sky sm"><van-icon name="desktop-o" size="16" /></span>
          <div class="device-main">
            <div class="device-name">{{ order.deviceName || '未命名设备' }}</div>
            <div class="device-type">{{ order.deviceTypeText || '设备' }}<span v-if="brandModel"> · {{ brandModel }}</span></div>
          </div>
          <span class="fault-chip">{{ order.faultTypeText || '故障' }}</span>
        </div>

        <div class="info-grid">
          <div class="info-item info-full">
            <div class="info-label">所属租户</div>
            <div class="info-value tenant-name">{{ order.tenantName || '-' }}</div>
          </div>
          <div class="info-item">
            <div class="info-label">设备 IP</div>
            <div class="info-value mono">{{ order.deviceIp || '-' }}</div>
          </div>
          <div class="info-item">
            <div class="info-label">故障级别</div>
            <div class="info-value">{{ order.severityText || '-' }}</div>
          </div>
          <div class="info-item info-full">
            <div class="info-label">部署位置</div>
            <div class="info-value">{{ order.deviceLocation || '-' }}</div>
          </div>
          <div class="info-item">
            <div class="info-label">工单来源</div>
            <div class="info-value">{{ order.sourceText || '-' }}</div>
          </div>
          <div class="info-item">
            <div class="info-label">创建时间</div>
            <div class="info-value time-text">{{ formatTime(order.createTime) || '-' }}</div>
          </div>
        </div>
      </div>

      <!-- 派单表单 -->
      <div class="form-card m-card" :style="{ '--i': 1 }">
        <div class="section-head">
          <span class="section-title">故障描述</span>
          <span class="section-required">必填</span>
        </div>
        <van-field
          v-model="form.description"
          type="textarea"
          rows="4"
          autosize
          maxlength="500"
          show-word-limit
          placeholder="请描述故障现象、影响范围或现场注意事项"
          class="soft-field"
        />
        <div class="desc-hint" :class="descHintClass">
          <span class="hint-dot"></span>
          <span>{{ descHintText }}</span>
        </div>

        <div class="section-head repairer-head">
          <span class="section-title">维修人员</span>
          <span class="section-required">必选</span>
        </div>
        <div class="repairer-trigger pressable" :class="{ 'is-empty': !selectedRepairer }" @click="openRepairer">
          <template v-if="selectedRepairer">
            <span class="avatar">{{ avatarText(selectedRepairer.name) }}</span>
            <div class="repairer-info">
              <div class="repairer-name">{{ selectedRepairer.name }}</div>
              <div class="repairer-sub">{{ repairerSub(selectedRepairer) }}</div>
            </div>
            <van-icon name="arrow" class="trigger-arrow" />
          </template>
          <template v-else>
            <span class="avatar avatar-empty"><van-icon name="user-o" size="16" /></span>
            <div class="repairer-info">
              <div class="repairer-placeholder">点击选择在岗维修人员</div>
              <div class="repairer-sub">仅显示本租户在岗人员</div>
            </div>
            <van-icon name="arrow" class="trigger-arrow" />
          </template>
        </div>

        <div class="section-head remark-head">
          <span class="section-title">补充说明</span>
          <span class="section-optional">选填</span>
        </div>
        <van-field
          v-model="form.remark"
          type="textarea"
          rows="3"
          autosize
          maxlength="500"
          show-word-limit
          placeholder="如上门时间、携带工具、联系提示等"
          class="soft-field"
        />
      </div>

      <div class="tip-card">
        <van-icon name="info-o" class="tip-icon" />
        <span>派单后将通过消息平台通知维修人员，请确认故障描述与维修人员无误。</span>
      </div>
      <div class="bottom-space"></div>
    </div>

    <div v-else-if="!loading" class="load-tip">
      <van-empty :description="loadError || '工单不存在或无权查看'">
        <van-button size="small" round type="info" @click="loadDetail">重新加载</van-button>
      </van-empty>
    </div>

    <!-- 底部操作栏 -->
    <div v-if="order" class="action-bar">
      <van-button
        v-if="order.status === 0"
        block
        class="lavender-btn"
        :loading="submitting"
        :disabled="submitting"
        @click="confirmSubmit"
      >确认派单并通知</van-button>
      <van-button v-else block class="lavender-btn" disabled>该工单已派单或已处理</van-button>
    </div>

    <!-- 维修人员选择弹层 -->
    <van-popup v-model="repairerOpen" round position="bottom" class="repairer-popup">
      <div class="popup-head">
        <div>
          <div class="popup-title">选择维修人员</div>
          <div class="popup-sub">本租户在岗人员 · 共 {{ repairers.length }} 人</div>
        </div>
        <van-icon name="cross" class="popup-close" @click="repairerOpen = false" />
      </div>
      <div class="repairer-list">
        <div
          v-for="r in repairers"
          :key="r.id"
          class="repairer-option pressable"
          :class="{ picked: selectedRepairer && selectedRepairer.id === r.id }"
          @click="pickRepairer(r)"
        >
          <span class="avatar">{{ avatarText(r.name) }}</span>
          <div class="repairer-info">
            <div class="repairer-name-row">
              <span class="repairer-name">{{ r.name }}</span>
              <span v-if="r.region" class="region-tag">{{ r.region }}</span>
            </div>
            <div v-if="skillList(r).length" class="skill-row">
              <span v-for="(s, i) in skillList(r)" :key="i" class="skill-chip">{{ s }}</span>
            </div>
            <div v-else class="repairer-sub">暂无技能标签</div>
          </div>
          <van-icon v-if="selectedRepairer && selectedRepairer.id === r.id" name="success" class="picked-icon" />
        </div>
        <div v-if="!repairers.length" class="popup-empty">当前租户暂无在岗维修人员，请先到 PC 端维护</div>
      </div>
      <div class="popup-footer">
        <van-button block plain class="popup-cancel" @click="repairerOpen = false">取消</van-button>
      </div>
    </van-popup>
  </div>
</template>

<script>
import request from '@/utils/request'
import { Toast, Dialog } from 'vant'

export default {
  name: 'MDispatchDetail',
  data() {
    return {
      orderId: null,
      order: null,
      records: [],
      repairers: [],
      selectedRepairer: null,
      repairerOpen: false,
      loading: true,
      loadError: '',
      submitting: false,
      form: {
        description: '',
        remark: ''
      }
    }
  },
  computed: {
    brandModel() {
      if (!this.order) return ''
      return [this.order.brand, this.order.model].filter(Boolean).join(' ')
    },
    statusText() {
      const map = { 0: '待处理', 1: '已派单', 2: '维修中', 3: '已完成', 4: '已关闭', 5: '已自动恢复' }
      return this.order && this.order.status != null ? (map[this.order.status] || '') : ''
    },
    descLength() {
      return (this.form.description || '').trim().length
    },
    descHintText() {
      if (this.descLength < 20) return '建议补充到 20 字以上，便于维修人员判断故障'
      if (this.descLength < 35) return '再补充一些细节会更清楚（建议 35 字以上）'
      return '描述清晰，维修人员可以快速了解故障'
    },
    descHintClass() {
      if (this.descLength < 20) return 'hint-short'
      if (this.descLength < 35) return 'hint-mid'
      return 'hint-good'
    }
  },
  created() {
    this.orderId = this.$route.params.id
    this.loadDetail()
  },
  methods: {
    goBack() {
      if (window.history.length > 1) {
        this.$router.back()
      } else {
        this.$router.replace('/m/dispatch')
      }
    },
    loadDetail() {
      this.loading = true
      this.loadError = ''
      request.get('/m/dispatch/' + this.orderId).then(res => {
        const data = res.data || {}
        this.order = data.order || null
        this.records = data.records || []
        this.repairers = Array.isArray(data.repairers) ? data.repairers : []
        if (this.order) {
          if (!this.form.description) {
            this.form.description = this.order.description || ''
          }
          if (this.order.repairerId && !this.selectedRepairer) {
            const matched = this.repairers.find(r => r.id === this.order.repairerId)
            if (matched) this.selectedRepairer = matched
          }
        }
        this.loading = false
      }).catch(err => {
        this.loading = false
        this.loadError = (err && err.msg) || '加载失败，请稍后重试'
        Toast(this.loadError)
      })
    },
    openRepairer() {
      if (!this.order || this.order.status !== 0) return
      if (!this.repairers.length) {
        Toast('当前租户暂无在岗维修人员')
        return
      }
      this.repairerOpen = true
    },
    pickRepairer(r) {
      this.selectedRepairer = r
      this.repairerOpen = false
    },
    avatarText(name) {
      return (name || '维').slice(0, 1)
    },
    repairerSub(r) {
      const parts = []
      if (r.region) parts.push(r.region)
      const skills = this.skillList(r)
      if (skills.length) parts.push(skills.slice(0, 3).join(' · '))
      return parts.join(' ｜ ') || '在岗维修人员'
    },
    skillList(r) {
      if (!r || !r.skills) return []
      return String(r.skills).split(/[,，、]/).map(s => s.trim()).filter(Boolean)
    },
    confirmSubmit() {
      if (this.submitting) return
      const description = (this.form.description || '').trim()
      if (!description) {
        Toast('请填写故障描述')
        return
      }
      if (description.length > 500) {
        Toast('故障描述不能超过500字')
        return
      }
      if (!this.selectedRepairer) {
        Toast('请选择维修人员')
        return
      }
      Dialog.confirm({
        title: '确认派单',
        message: '将工单 ' + (this.order.orderNo || '') + ' 派给「' + this.selectedRepairer.name + '」？\n派单后维修人员将收到通知。',
        confirmButtonText: '确认派单',
        cancelButtonText: '再检查一下'
      }).then(() => {
        this.submit()
      }).catch(() => {})
    },
    submit() {
      if (this.submitting) return
      this.submitting = true
      request.post('/m/dispatch/' + this.orderId, {
        repairerId: this.selectedRepairer.id,
        description: (this.form.description || '').trim(),
        remark: (this.form.remark || '').trim()
      }).then(res => {
        this.submitting = false
        Toast.success((res && res.msg) || '已派单并通知维修人员')
        this.$router.replace('/m/dispatch')
      }).catch(err => {
        this.submitting = false
        Toast((err && err.msg) || '派单失败，请稍后重试')
      })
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
  padding-bottom: 84px;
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
  padding: 12px 16px 0;
}

/* 摘要 */
.summary-card {
  padding: 14px 16px 16px;
  margin-bottom: 12px;
}
.summary-head {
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
.status-pill {
  flex-shrink: 0;
  padding: 2px 10px;
  border-radius: 999px;
  font-size: 11.5px;
  font-weight: 500;
  line-height: 1.6;
}
.pill-pending {
  background: var(--warn-soft);
  color: var(--warn);
}
.pill-done {
  background: var(--success-soft);
  color: var(--success);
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

.info-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px 14px;
}
.info-item {
  min-width: 0;
}
.info-full {
  grid-column: 1 / -1;
}
.info-label {
  margin-bottom: 3px;
  font-size: 11.5px;
  color: var(--ink-subtle);
}
.info-value {
  font-size: 13.5px;
  font-weight: 500;
  line-height: 1.45;
  color: var(--ink);
  word-break: break-word;
}
.tenant-name {
  font-weight: 600;
}
.mono {
  font-family: ui-monospace, 'SF Mono', Menlo, Consolas, monospace;
  letter-spacing: 0.1px;
}
.time-text {
  font-variant-numeric: tabular-nums;
}

/* 表单 */
.form-card {
  padding: 4px 16px 16px;
  margin-bottom: 12px;
}
.section-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 14px 0 8px;
}
.section-title {
  font-size: 14px;
  font-weight: 600;
  color: var(--ink);
}
.section-required {
  font-size: 11.5px;
  color: var(--danger);
  background: var(--danger-soft);
  padding: 1px 8px;
  border-radius: 999px;
}
.section-optional {
  font-size: 11.5px;
  color: var(--ink-subtle);
}
::v-deep .soft-field {
  padding: 10px 12px;
  background: var(--surface-2);
  border: 1px solid var(--hairline);
  border-radius: 12px;
}
::v-deep .soft-field::after {
  display: none;
}
::v-deep .soft-field .van-field__control {
  font-size: 14px;
  line-height: 1.65;
  min-height: 72px;
}
::v-deep .soft-field .van-field__word-limit {
  margin-top: 4px;
  font-size: 11.5px;
}
.desc-hint {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-top: 7px;
  font-size: 12px;
  line-height: 1.4;
}
.hint-dot {
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background: currentColor;
  flex-shrink: 0;
}
.hint-short {
  color: var(--danger);
}
.hint-mid {
  color: var(--warn);
}
.hint-good {
  color: var(--success);
}

.repairer-trigger {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 12px;
  border-radius: 12px;
  background: var(--surface-2);
  border: 1px solid var(--hairline);
}
.repairer-trigger.is-empty {
  border-style: dashed;
}
.avatar {
  width: 36px;
  height: 36px;
  border-radius: 50%;
  flex-shrink: 0;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  background: var(--primary-soft);
  color: var(--primary-ink);
  font-size: 15px;
  font-weight: 600;
}
.avatar-empty {
  background: var(--neutral-soft);
  color: var(--ink-subtle);
}
.repairer-info {
  flex: 1;
  min-width: 0;
}
.repairer-name {
  font-size: 14.5px;
  font-weight: 600;
  color: var(--ink);
}
.repairer-placeholder {
  font-size: 14px;
  font-weight: 500;
  color: var(--ink-muted);
}
.repairer-sub {
  margin-top: 2px;
  font-size: 12px;
  color: var(--ink-subtle);
  line-height: 1.4;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.trigger-arrow {
  color: var(--ink-faint);
  font-size: 16px;
  flex-shrink: 0;
}

.tip-card {
  display: flex;
  align-items: flex-start;
  gap: 7px;
  padding: 10px 12px;
  border-radius: 12px;
  background: var(--primary-soft);
  border: 1px solid var(--primary-soft-2);
  color: var(--primary-ink);
  font-size: 12px;
  line-height: 1.55;
}
.tip-icon {
  font-size: 15px;
  margin-top: 1px;
  flex-shrink: 0;
}
.bottom-space {
  height: 12px;
}
.load-tip {
  padding-top: 80px;
}

/* 底部操作栏 */
.action-bar {
  position: fixed;
  bottom: 0;
  left: 0;
  right: 0;
  z-index: 20;
  padding: 12px 16px calc(12px + env(safe-area-inset-bottom));
  background: var(--surface);
  border-top: 1px solid var(--hairline);
  box-shadow: 0 -4px 16px rgba(13, 37, 61, 0.08);
}
::v-deep .lavender-btn {
  background: var(--primary);
  color: #fff;
  border: none;
  border-radius: 12px;
  height: 44px;
  font-size: 16px;
  font-weight: 500;
  box-shadow: 0 4px 12px rgba(83, 58, 253, 0.2);
}
::v-deep .lavender-btn:active {
  background: var(--primary-hover);
}

/* 维修人员弹层 */
::v-deep .repairer-popup {
  border-radius: 18px 18px 0 0;
  overflow: hidden;
}
.popup-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 16px 16px 12px;
  border-bottom: 1px solid var(--hairline);
}
.popup-title {
  font-size: 16px;
  font-weight: 600;
  color: var(--ink);
}
.popup-sub {
  margin-top: 3px;
  font-size: 12px;
  color: var(--ink-subtle);
}
.popup-close {
  font-size: 18px;
  color: var(--ink-subtle);
  padding: 6px;
}
.repairer-list {
  max-height: 52vh;
  overflow-y: auto;
  padding: 8px 12px;
}
.repairer-option {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 11px 10px;
  border-radius: 12px;
  border: 1px solid transparent;
  margin-bottom: 6px;
  transition: background 0.18s ease, border-color 0.18s ease;
}
.repairer-option:active {
  background: var(--surface-2);
}
.repairer-option.picked {
  background: var(--primary-soft);
  border-color: var(--primary-soft-2);
}
.repairer-name-row {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}
.region-tag {
  flex-shrink: 0;
  padding: 1px 7px;
  border-radius: 999px;
  background: var(--neutral-soft);
  color: var(--ink-subtle);
  font-size: 11px;
  font-weight: 500;
}
.skill-row {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  margin-top: 4px;
}
.skill-chip {
  padding: 1px 7px;
  border-radius: 999px;
  background: var(--surface-2);
  border: 1px solid var(--hairline);
  color: var(--ink-muted);
  font-size: 11px;
  line-height: 1.5;
}
.picked-icon {
  color: var(--primary);
  font-size: 18px;
  flex-shrink: 0;
}
.popup-empty {
  padding: 28px 12px;
  text-align: center;
  font-size: 13px;
  color: var(--ink-subtle);
}
.popup-footer {
  padding: 10px 16px calc(12px + env(safe-area-inset-bottom));
  border-top: 1px solid var(--hairline);
}
::v-deep .popup-cancel {
  height: 42px;
  border-radius: 12px;
  color: var(--ink-muted);
  border-color: var(--hairline-strong);
  background: var(--surface);
}
</style>