<template>
  <div class="m-order-detail linear-theme">
    <van-nav-bar
      title="工单详情"
      left-arrow
      @click-left="$router.back()"
      class="light-navbar"
    />

    <div class="section">
      <div class="section-title">基本信息</div>
      <div class="info-card m-card" :style="{ '--i': 0 }">
        <div class="info-grid">
          <div class="info-item info-item-full">
            <div class="info-label">工单号</div>
            <div class="info-value mono">{{ order.orderNo || '—' }}</div>
          </div>
          <div class="info-item info-item-full">
            <div class="info-label">租户</div>
            <div class="info-value tenant-name">{{ order.tenantName || '—' }}</div>
          </div>
          <div class="info-item">
            <div class="info-label">工单状态</div>
            <div class="info-value">
              <van-tag :type="statusType(order.status)">{{ order.statusText || '—' }}</van-tag>
            </div>
          </div>
          <div class="info-item">
            <div class="info-label">工单来源</div>
            <div class="info-value">{{ order.sourceText || sourceText(order.sourceType) || '—' }}</div>
          </div>
          <div class="info-item info-item-full">
            <div class="info-label">创建时间</div>
            <div class="info-value">{{ order.createTime || '—' }}</div>
          </div>
        </div>
      </div>
    </div>

    <div class="section">
      <div class="section-title">设备信息</div>
      <div class="info-card m-card" :style="{ '--i': 1 }">
        <div class="device-head">
          <span class="icon-bubble bubble-sky sm"><van-icon name="desktop-o" size="16" /></span>
          <div class="device-head-name">{{ order.deviceName || '未指定设备' }}</div>
          <van-tag v-if="deviceOnlineText" :type="deviceOnlineType">{{ deviceOnlineText }}</van-tag>
        </div>
        <div class="info-grid">
          <div class="info-item">
            <div class="info-label">设备类型</div>
            <div class="info-value">{{ order.deviceTypeText || deviceTypeText(order.deviceType) || '—' }}</div>
          </div>
          <div class="info-item">
            <div class="info-label">设备编码</div>
            <div class="info-value mono">{{ order.deviceCode || '—' }}</div>
          </div>
          <div class="info-item info-item-full">
            <div class="info-label">IP 地址</div>
            <div class="info-value ip-row">
              <span class="mono ip-text">{{ order.deviceIp || '—' }}</span>
              <span v-if="order.deviceIp" class="copy-btn" @click="copyIp">复制</span>
            </div>
          </div>
          <div class="info-item info-item-full">
            <div class="info-label">部署位置</div>
            <div class="info-value">{{ order.deviceLocation || '—' }}</div>
          </div>
          <div class="info-item info-item-full" v-if="brandModelText">
            <div class="info-label">品牌型号</div>
            <div class="info-value">{{ brandModelText }}</div>
          </div>
        </div>
      </div>
    </div>

    <div class="section">
      <div class="section-title">故障信息</div>
      <div class="info-card m-card" :style="{ '--i': 2 }">
        <div class="info-grid">
          <div class="info-item">
            <div class="info-label">故障类型</div>
            <div class="info-value">{{ order.faultTypeText || faultText(order.faultType) || '—' }}</div>
          </div>
          <div class="info-item">
            <div class="info-label">故障级别</div>
            <div class="info-value">
              <van-tag v-if="order.severity" :type="severityType(order.severity)">
                {{ order.severityText || severityText(order.severity) }}
              </van-tag>
              <span v-else>—</span>
            </div>
          </div>
          <div class="info-item info-item-full">
            <div class="info-label">故障描述</div>
            <div class="info-value desc-text">{{ order.description || '—' }}</div>
          </div>
          <div class="info-item info-item-full">
            <div class="info-label">备注</div>
            <div class="info-value desc-text">{{ order.remark || '—' }}</div>
          </div>
        </div>
      </div>
    </div>

    <div class="section">
      <div class="section-title">处理信息</div>
      <div class="info-card m-card" :style="{ '--i': 3 }">
        <div class="info-grid">
          <div class="info-item info-item-full">
            <div class="info-label">维修人员</div>
            <div class="info-value">{{ order.repairerName || '—' }}</div>
          </div>
          <div class="info-item">
            <div class="info-label">派单时间</div>
            <div class="info-value time-text">{{ order.dispatchTime || '—' }}</div>
          </div>
          <div class="info-item">
            <div class="info-label">开始维修</div>
            <div class="info-value time-text">{{ order.repairStartTime || '—' }}</div>
          </div>
          <div class="info-item info-item-full">
            <div class="info-label">完成时间</div>
            <div class="info-value time-text">{{ order.repairEndTime || '—' }}</div>
          </div>
        </div>
      </div>
    </div>

    <div class="section">
      <div class="section-title">AI 诊断</div>
      <div class="ai-card m-card">
        <van-field
          v-model="aiForm.question"
          rows="3"
          type="textarea"
          maxlength="500"
          show-word-limit
          label="故障现象"
          placeholder="可补充或修改故障现象，例如：指示灯不亮、网络不通、无法开门…"
          class="ai-input"
        />
        <div class="ai-ctx" v-if="aiCtxText">自动带入：{{ aiCtxText }}</div>
        <div class="ai-actions">
          <van-button
            size="small"
            block
            class="ai-btn"
            :loading="aiLoading"
            :disabled="aiLoading || !aiForm.question.trim()"
            @click="aiAsk"
          >AI 分析</van-button>
        </div>
        <div class="ai-disclaimer">AI 建议仅供参考，请以现场确认结果为准；涉及带电操作请按安全规程执行。</div>

        <div class="ai-result" v-if="aiResult">
          <div class="ai-badge" :class="aiBadgeClass">{{ aiBadgeText }}</div>
          <div class="ai-answer">{{ aiResult.answer }}</div>
          <div class="ai-sources" v-if="aiResult.sources && aiResult.sources.length">
            <div class="ai-sources-title">参考文章</div>
            <van-tag
              v-for="(s, i) in aiResult.sources"
              :key="i"
              plain
              round
              class="ai-source-tag"
            >{{ s.title }}</van-tag>
          </div>
        </div>
      </div>
    </div>

    <div class="section">
      <div class="section-title">处理记录</div>
      <van-steps :active="records.length" direction="vertical">
        <van-step v-for="(r, i) in records" :key="i">
          <h3>{{ r.content }}</h3>
          <p>{{ r.operator }} · {{ r.createTime }}</p>
        </van-step>
      </van-steps>
    </div>

    <div class="section" v-if="parts.length > 0">
      <div class="section-title">已领备件</div>
      <van-cell-group inset class="light-group">
        <van-cell v-for="(p, i) in parts" :key="i" :title="p.partName" :value="'x' + p.quantity + ' ' + p.unit" />
      </van-cell-group>
    </div>

    <div class="section" v-if="order.repairPhotos && photoList.length > 0">
      <div class="section-title">维修照片</div>
      <div class="photo-grid">
        <img v-for="(p, i) in photoList" :key="i" :src="p" @click="previewPhoto(p)" />
      </div>
    </div>

    <div class="action-bar" v-if="order.status === 1">
      <van-button block class="lavender-btn" :loading="starting" @click="startRepair">开始维修</van-button>
    </div>

    <div class="section" v-if="order.status === 2">
      <div class="section-title">维修反馈</div>
      <van-cell-group inset class="light-group">
        <van-field
          v-model="form.repairResult"
          rows="3"
          type="textarea"
          label="维修结果"
          placeholder="请描述维修过程和结果"
          :readonly="readonly"
          required
        />
      </van-cell-group>

      <div class="upload-section m-card" v-if="!readonly">
        <div class="upload-label">维修照片（必传）</div>
        <van-uploader
          v-model="fileList"
          :max-count="6"
          :max-size="10 * 1024 * 1024"
          :after-read="afterRead"
          @oversize="onOversize"
        />
      </div>

      <div class="upload-section m-card" v-if="!readonly">
        <div class="upload-label">领料申请（提交后进入审批）</div>
        <van-cell title="选择备件" is-link @click="showPartPicker = true">
          <span v-if="selectedParts.length" class="part-selected">已选 {{ selectedParts.length }} 种备件</span>
          <span v-else class="part-placeholder">未选择</span>
        </van-cell>
        <div v-for="(sp, i) in selectedParts" :key="i" class="part-line">
          <div class="part-line-info">
            <div class="part-line-name">{{ sp.partName }}</div>
            <div class="part-line-stock">库存 {{ sp.quantity }}{{ sp.unit }}</div>
          </div>
          <van-stepper v-model="sp.qty" :min="1" :max="sp.quantity" integer />
          <van-icon name="clear" class="part-line-del" @click="removePart(i)" />
        </div>
        <van-button
          block
          class="out-btn"
          :loading="outSubmitting"
          :disabled="selectedParts.length === 0"
          @click="submitOutRequest"
        >提交领料申请</van-button>
      </div>

      <div class="section" v-if="outRequests.length > 0">
        <div class="section-title">领料记录</div>
        <van-cell-group inset class="light-group">
          <van-cell v-for="(o, i) in outRequests" :key="i">
            <template slot="title">
              <div class="out-item">
                <span class="out-biz">{{ o.bizId }}</span>
                <van-tag :type="outStatusType(o.approvalStatus)">{{ outStatusText(o.approvalStatus) }}</van-tag>
              </div>
            </template>
            <template slot="label">
              <div class="out-items">{{ outItemsText(o.items) }}</div>
              <div class="out-time">{{ o.createTime }}<span v-if="o.remark" class="out-remark"> · {{ o.remark }}</span></div>
            </template>
            <van-button
              v-if="o.approvalStatus === 'rejected'"
              size="mini"
              plain
              type="primary"
              class="out-resubmit"
              :loading="resubmittingBiz === o.bizId"
              @click="resubmitOut(o.bizId)"
            >重新提交</van-button>
          </van-cell>
        </van-cell-group>
      </div>

      <div class="submit-bar" v-if="!readonly">
        <van-button block class="lavender-btn" :loading="submitting" @click="submitComplete">提交完工</van-button>
      </div>
      <div class="readonly-tip m-card" v-if="readonly">
        <van-icon name="checked" class="readonly-tip-icon" />
        <span>{{ readonlyTip }}</span>
      </div>
    </div>

    <van-popup v-model="showPartPicker" position="bottom" :style="{ maxHeight: '60%' }">
      <div class="part-picker-title">选择备件（可多选）</div>
      <van-cell
        v-for="(p, i) in partOptions"
        :key="i"
        :title="p.text"
        clickable
        :class="{ 'part-picked': isPicked(p) }"
        @click="togglePart(p)"
      >
        <van-icon v-if="isPicked(p)" name="success" color="#533afd" slot="right-icon" />
      </van-cell>
      <div class="part-picker-footer">
        <div class="part-picker-cancel" @click="showPartPicker = false">取消</div>
        <div class="part-picker-ok" @click="confirmParts">确定{{ selectedParts.length ? '（' + selectedParts.length + '）' : '' }}</div>
      </div>
    </van-popup>

    <van-image-preview v-model="showPhotoPreview" :images="photoList" />
  </div>
</template>

<script>
import request from '@/utils/request'
import { getToken } from '@/utils/auth'
import { Toast } from 'vant'

export default {
  name: 'MOrderDetail',
  data() {
    return {
      order: {},
      records: [],
      parts: [],
      photoList: [],
      starting: false,
      submitting: false,
      showPartPicker: false,
      showPhotoPreview: false,
      fileList: [],
      partOptions: [],
      selectedParts: [],
      outRequests: [],
      outSubmitting: false,
      resubmittingBiz: '',
      // 本次会话内已提交完工并进入待验收（后端工单仍为维修中，前端据此转只读）
      pendingAccept: false,
      aiLoading: false,
      aiResult: null,
      aiForm: {
        question: ''
      },
      form: {
        repairResult: '',
        partId: null,
        partQty: 1
      }
    }
  },
  computed: {
    aiCtxText() {
      const parts = []
      if (this.order.deviceName) parts.push(this.order.deviceName)
      if (this.order.deviceLocation) parts.push(this.order.deviceLocation)
      if (this.order.faultType) parts.push(this.faultText(this.order.faultType))
      return parts.join(' / ')
    },
    aiBadgeText() {
      if (!this.aiResult) return ''
      if (this.aiResult.noHit) return '知识库暂无匹配'
      if (!this.aiResult.aiUsed) return 'AI 服务暂不可用 · 知识库原文'
      if (this.aiResult.fromCache) return 'AI 生成 · 缓存'
      return 'AI 生成'
    },
    aiBadgeClass() {
      if (!this.aiResult) return ''
      if (this.aiResult.noHit) return 'badge-muted'
      if (!this.aiResult.aiUsed) return 'badge-fallback'
      return 'badge-ai'
    },
    brandModelText() {
      return [this.order.brand, this.order.model].filter(Boolean).join(' ')
    },
    deviceOnlineText() {
      if (this.order.deviceStatus === 1) {
        return this.order.deviceLineStatus === 1 ? '外线异常' : '在线'
      }
      if (this.order.deviceStatus === 0) return '离线'
      return ''
    },
    deviceOnlineType() {
      if (this.order.deviceStatus === 1) {
        return this.order.deviceLineStatus === 1 ? 'warning' : 'success'
      }
      if (this.order.deviceStatus === 0) return 'danger'
      return 'default'
    },
    // 只读态：本次会话已提交待验收、工单已完成、或后端标注“待验收”。验收驳回仍允许重新提交。
    readonly() {
      if (this.pendingAccept) return true
      const s = this.order.status
      if (s === 3) return true
      if (s === 2) {
        const text = this.order.statusText || ''
        const remark = this.order.remark || ''
        if (text.indexOf('待验收') >= 0) return true
        if (remark.indexOf('验收驳回') === 0) return false
      }
      return false
    },
    readonlyTip() {
      if (this.order.status === 3) return '工单已完成'
      return '已提交完工，等待验收审批'
    }
  },
  created() {
    this.orderId = this.$route.params.id
    this.loadDetail()
    this.loadParts()
    this.loadOutRequests()
  },
  methods: {
    loadDetail() {
      request.get('/m/order/' + this.orderId).then(res => {
        this.order = res.data.order
        this.records = res.data.records || []
        this.parts = res.data.parts || []
        // 以后端工单状态为准，重置本次会话的待验收只读标记
        this.pendingAccept = false
        // 回填已提交的维修结果，只读态下原样展示
        this.form.repairResult = this.order.repairResult || ''
        // 故障现象默认带入工单描述，维修人员可补充修改
        this.aiForm.question = this.order.description || ''
        if (this.order.repairPhotos) {
          try {
            this.photoList = JSON.parse(this.order.repairPhotos)
          } catch (e) {
            this.photoList = []
          }
        }
      })
    },
    aiAsk() {
      const question = (this.aiForm.question || '').trim()
      if (!question) {
        Toast('请描述故障现象')
        return
      }
      if (question.length > 500) {
        Toast('故障描述请精简到 500 字以内')
        return
      }
      this.aiLoading = true
      const body = {
        question: question,
        orderId: this.orderId,
        deviceName: this.order.deviceName || '',
        deviceType: this.order.deviceType || '',
        deviceLocation: this.order.deviceLocation || '',
        faultType: this.order.faultType || '',
        description: this.order.description || ''
      }
      request.post('/ai/knowledge/ask', body, { timeout: 30000 }).then(res => {
        this.aiLoading = false
        this.aiResult = res.data
      }).catch(err => {
        this.aiLoading = false
        const status = err && err.response && err.response.status
        const isTimeout = err && (err.code === 'ECONNABORTED' || (err.message || '').indexOf('timeout') >= 0)
        let msg = err && err.msg
        if (status === 403) {
          msg = '无 AI 诊断权限，请联系管理员开通'
        } else if (isTimeout) {
          msg = 'AI 响应超时，请重试或查看知识库原文'
        }
        Toast(msg || 'AI 问诊失败，请稍后重试')
      })
    },
    loadParts() {
      request.get('/m/order/parts').then(res => {
        this.partOptions = (res.data || []).map(p => ({
          text: p.partType + ' ' + p.brand + ' ' + p.model + '（库存' + p.quantity + p.unit + '）',
          partName: p.partType + ' ' + p.brand + ' ' + p.model,
          value: p.id,
          ...p
        }))
      })
    },
    loadOutRequests() {
      request.get('/spare/out/order/' + this.orderId).then(res => {
        this.outRequests = res.data || []
      }).catch(() => {
        this.outRequests = []
      })
    },
    submitOutRequest() {
      if (!this.selectedParts.length) {
        Toast('请选择备件')
        return
      }
      const bad = this.selectedParts.find(sp => !sp.qty || sp.qty < 1)
      if (bad) {
        Toast('数量必须大于0')
        return
      }
      this.outSubmitting = true
      request.post('/spare/out/request', {
        orderId: this.orderId,
        items: this.selectedParts.map(sp => ({ partId: sp.value, quantity: sp.qty })),
        remark: 'H5 领料申请'
      }).then(res => {
        this.outSubmitting = false
        Toast('领料申请已提交，等待审批')
        this.loadOutRequests()
        this.loadDetail()
        this.loadParts()
        this.selectedParts = []
      }).catch(err => {
        this.outSubmitting = false
        Toast((err && err.msg) || '提交失败，请稍后重试')
      })
    },
    resubmitOut(bizId) {
      this.resubmittingBiz = bizId
      request.post('/spare/out/resubmit', { bizId: bizId }).then(() => {
        this.resubmittingBiz = ''
        Toast('已重新提交，等待审批')
        this.loadOutRequests()
      }).catch(err => {
        this.resubmittingBiz = ''
        Toast((err && err.msg) || '重新提交失败')
      })
    },
    outItemsText(items) {
      if (!items) return ''
      try {
        const arr = JSON.parse(items)
        return arr.map(i => (i.partName || i.partId) + ' x' + i.quantity).join('，')
      } catch (e) {
        return items
      }
    },
    outStatusText(status) {
      const map = { processing: '审批中', approved: '已通过', rejected: '已驳回', canceled: '已撤销' }
      return map[status] || status
    },
    outStatusType(status) {
      const map = { processing: 'warning', approved: 'success', rejected: 'danger', canceled: 'default' }
      return map[status] || 'default'
    },
    startRepair() {
      this.starting = true
      request.post('/m/order/' + this.orderId + '/start').then(() => {
        this.starting = false
        Toast('已开始维修')
        this.loadDetail()
      }).catch(() => {
        this.starting = false
      })
    },
    afterRead(file) {
      const items = Array.isArray(file) ? file : [file]
      items.forEach(item => this.uploadPhoto(item))
    },
    onOversize(file) {
      Toast('照片超过 10MB，请压缩后重传')
    },
    uploadPhoto(item) {
      const f = item.file
      if (!f) {
        item.status = 'failed'
        item.message = '文件读取失败'
        return
      }
      const formData = new FormData()
      formData.append('file', f)
      const token = getToken()
      item.status = 'uploading'
      fetch('/prod-api/file/upload', {
        method: 'POST',
        headers: { 'Authorization': 'Bearer ' + token },
        body: formData
      }).then(r => r.json()).then(res => {
        if (res.code === 200) {
          this.$set(item, 'url', res.data.url)
          item.status = 'done'
          item.message = ''
        } else {
          item.status = 'failed'
          item.message = res.msg || '上传失败'
          Toast(res.msg || '上传失败')
        }
      }).catch(() => {
        item.status = 'failed'
        item.message = '网络错误'
        Toast('照片上传失败，请检查网络后重试')
      })
    },
    togglePart(p) {
      const idx = this.selectedParts.findIndex(sp => sp.value === p.value)
      if (idx >= 0) {
        this.selectedParts.splice(idx, 1)
      } else {
        this.selectedParts.push({ ...p, qty: 1 })
      }
    },
    isPicked(p) {
      return this.selectedParts.some(sp => sp.value === p.value)
    },
    confirmParts() {
      this.showPartPicker = false
    },
    removePart(i) {
      this.selectedParts.splice(i, 1)
    },
    submitComplete() {
      if (!this.form.repairResult) {
        Toast('请填写维修结果')
        return
      }
      const uploading = this.fileList.find(f => f.status === 'uploading')
      if (uploading) {
        Toast('照片正在上传，请稍候再提交')
        return
      }
      const failed = this.fileList.find(f => f.status === 'failed')
      if (failed) {
        Toast('有照片上传失败，请删除后重新上传')
        return
      }
      const photos = this.fileList
        .filter(f => f.status === 'done' && f.url)
        .map(f => f.url)
      if (photos.length === 0) {
        Toast('请至少上传一张维修照片')
        return
      }
      this.submitting = true
      const body = {
        repairResult: this.form.repairResult,
        photos: photos
        // 备件领用已迁移至出库申请审批链路（/spare/out/request），完工不再内联扣库存
      }
      request.post('/m/order/' + this.orderId + '/complete', body).then(res => {
        this.submitting = false
        // 采用后端口径文案：验收分支“已提交完工验收，等待审批”，直接完工“工单已完成”
        Toast((res && res.msg) || '完工提交成功')
        const accepted = !!(res && res.data && res.data.accepted)
        if (accepted) {
          // 验收分支：工单仍为维修中，停留详情页并将表单转为只读待验收
          this.pendingAccept = true
        } else {
          // 直接完工：刷新详情进入已完成只读态
          this.loadDetail()
        }
      }).catch(err => {
        this.submitting = false
        Toast((err && (err.message || err.msg)) || '提交失败，请稍后重试')
      })
    },
    previewPhoto(url) {
      this.showPhotoPreview = true
    },
    statusType(status) {
      const map = { 0: 'warning', 1: 'warning', 2: 'primary', 3: 'success', 4: 'default', 5: 'default' }
      return map[status] || 'default'
    },
    severityType(level) {
      const map = { critical: 'danger', warning: 'warning', info: 'default' }
      return map[level] || 'default'
    },
    severityText(level) {
      const map = { critical: '高危', warning: '一般', info: '信息' }
      return map[level] || level || ''
    },
    sourceText(type) {
      const map = { event: '告警事件', manual: '手动建单', inspection: '点检异常' }
      return map[type] || type || ''
    },
    deviceTypeText(type) {
      const map = { network: '网络设备', camera: '摄像头', nvr: 'NVR 录像机', door_controller: '门禁控制器' }
      return map[type] || type || ''
    },
    faultText(type) {
      const map = { offline: '设备离线', line_abnormal: '链路异常', manual: '手动建单', inspection: '点检异常' }
      return map[type] || type || ''
    },
    copyIp() {
      const ip = this.order.deviceIp
      if (!ip) return
      const done = () => Toast('已复制 IP 地址')
      if (navigator.clipboard && window.isSecureContext) {
        navigator.clipboard.writeText(ip).then(done).catch(() => this.fallbackCopy(ip, done))
      } else {
        this.fallbackCopy(ip, done)
      }
    },
    fallbackCopy(text, done) {
      const el = document.createElement('textarea')
      el.value = text
      el.setAttribute('readonly', '')
      el.style.position = 'fixed'
      el.style.opacity = '0'
      document.body.appendChild(el)
      el.select()
      try {
        document.execCommand('copy')
        done()
      } catch (e) {
        Toast('复制失败，请手动选择 IP')
      }
      document.body.removeChild(el)
    }
  }
}
</script>

<style scoped>
.linear-theme {
  min-height: 100vh;
  background: var(--canvas);
  padding-bottom: 80px;
}

/* Navbar */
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

/* Sections */
.section {
  margin-top: 8px;
}
.section-title {
  display: flex;
  align-items: center;
  gap: 7px;
  padding: 16px 18px 8px;
  font-size: 14px;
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

/* 信息卡片（基本信息 / 设备 / 故障 / 处理） */
.info-card {
  margin: 0 16px;
  padding: 14px 16px;
}
.info-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px 14px;
}
.info-item {
  min-width: 0;
}
.info-item-full {
  grid-column: 1 / -1;
}
.info-label {
  margin-bottom: 4px;
  font-size: 12px;
  line-height: 1.4;
  color: var(--ink-subtle);
}
.info-value {
  font-size: 14px;
  font-weight: 500;
  line-height: 1.5;
  color: var(--ink);
  word-break: break-word;
}
.mono {
  font-family: ui-monospace, 'SF Mono', Menlo, Consolas, monospace;
  letter-spacing: 0.1px;
}
.tenant-name {
  font-weight: 600;
}
.device-head {
  display: flex;
  align-items: center;
  gap: 8px;
  padding-bottom: 12px;
  margin-bottom: 12px;
  border-bottom: 1px dashed var(--hairline);
}
.device-head-name {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 15px;
  font-weight: 600;
  color: var(--ink);
}
.ip-row {
  display: flex;
  align-items: center;
  gap: 8px;
}
.ip-text {
  font-size: 15px;
  color: var(--ink);
}
.copy-btn {
  flex-shrink: 0;
  padding: 2px 9px;
  border-radius: 999px;
  border: 1px solid var(--primary-soft-2);
  background: var(--primary-soft);
  color: var(--primary-ink);
  font-size: 12px;
  font-weight: 500;
}
.copy-btn:active {
  opacity: 0.7;
}
.desc-text {
  font-size: 14px;
  font-weight: 400;
  line-height: 1.65;
  white-space: pre-wrap;
}
.time-text {
  font-size: 13px;
  font-variant-numeric: tabular-nums;
}

/* Light cells */
::v-deep .light-group {
  background: var(--surface);
  border-radius: 14px;
  overflow: hidden;
  border: 1px solid var(--hairline);
  box-shadow: var(--shadow-card);
  animation: cardRise 0.42s cubic-bezier(0.2, 0.8, 0.2, 1) backwards;
}

/* AI 诊断卡片 */
.ai-card {
  margin: 0 16px;
  padding: 12px;
}
::v-deep .ai-input {
  background: var(--surface);
  border-radius: 8px;
}
::v-deep .ai-input .van-field__label {
  color: var(--ink);
  font-weight: 500;
}
.ai-ctx {
  margin: 4px 16px 0;
  font-size: 13px;
  color: var(--ink-subtle);
}
.ai-actions {
  margin: 12px 8px 4px;
}
::v-deep .ai-btn {
  background: var(--primary);
  color: #fff;
  border: none;
  border-radius: 12px;
  height: 42px;
  font-size: 15px;
  font-weight: 500;
  box-shadow: 0 3px 10px rgba(83, 58, 253, 0.18);
}
.ai-result {
  margin-top: 12px;
  border-top: 1px dashed var(--hairline);
  padding-top: 12px;
}
.ai-badge {
  display: inline-block;
  padding: 3px 10px;
  border-radius: 20px;
  font-size: 13px;
  margin-bottom: 8px;
}
.badge-ai {
  background: var(--primary-soft);
  color: var(--primary-ink);
}
.badge-fallback {
  background: var(--warn-soft);
  color: var(--warn);
}
.badge-muted {
  background: var(--neutral-soft);
  color: var(--ink-muted);
}
.ai-answer {
  font-size: 15px;
  line-height: 1.7;
  color: var(--ink);
  white-space: pre-wrap;
  word-break: break-word;
}
.ai-sources {
  margin-top: 10px;
}
.ai-sources-title {
  font-size: 13px;
  color: var(--ink-subtle);
  margin-bottom: 6px;
}
.ai-source-tag {
  margin: 0 6px 6px 0;
  color: var(--primary-ink);
  border-color: var(--hairline-strong);
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.ai-disclaimer {
  margin-top: 8px;
  font-size: 12px;
  line-height: 1.5;
  color: var(--ink-subtle);
}

/* Upload section */
.upload-section {
  margin: 10px 16px;
  padding: 14px 16px;
}
.upload-label {
  font-size: 15px;
  font-weight: 500;
  margin-bottom: 12px;
  color: var(--ink);
}
.part-selected {
  color: var(--primary-ink);
  font-size: 15px;
}
.part-placeholder {
  color: var(--ink-subtle);
  font-size: 15px;
}
.qty-row {
  display: flex;
  align-items: center;
  gap: 12px;
  margin: 12px 4px 0;
}
.qty-label {
  font-size: 14px;
  color: var(--ink);
  font-weight: 500;
}
.qty-stock {
  font-size: 13px;
  color: var(--ink-subtle);
  margin-left: auto;
}
::v-deep .out-btn {
  margin-top: 16px;
  background: var(--primary);
  color: #fff;
  border: none;
  border-radius: 12px;
  height: 42px;
  font-size: 15px;
  font-weight: 500;
  box-shadow: 0 3px 10px rgba(83, 58, 253, 0.18);
}
.out-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.out-biz {
  font-family: ui-monospace, 'SF Mono', Menlo, monospace;
  font-size: 13px;
  font-weight: 600;
  color: var(--ink);
}
.out-items {
  font-size: 13px;
  color: var(--ink-muted);
}
.out-time {
  font-size: 12px;
  color: var(--ink-subtle);
  margin-top: 2px;
}
.out-remark {
  color: var(--warn);
}
.out-resubmit {
  float: right;
  margin-top: 6px;
  border-color: var(--primary);
  color: var(--primary-ink);
}
.part-picker-title {
  padding: 16px 16px 8px;
  font-size: 15px;
  font-weight: 600;
  color: var(--ink);
}
.part-picker-cancel {
  text-align: center;
  padding: 14px 0;
  font-size: 15px;
  color: var(--ink-muted);
  border-top: 1px solid var(--hairline);
}
.part-picked {
  background: var(--primary-soft);
}
.part-picker-footer {
  display: flex;
  align-items: center;
  border-top: 1px solid var(--hairline);
}
.part-picker-cancel {
  flex: 1;
  border-top: none;
}
.part-picker-ok {
  flex: 1;
  text-align: center;
  padding: 14px 0;
  font-size: 15px;
  font-weight: 600;
  color: #fff;
  background: var(--primary);
}
.part-line {
  display: flex;
  align-items: center;
  gap: 10px;
  margin: 12px 4px 0;
  padding: 10px 12px;
  background: var(--primary-soft);
  border-radius: 10px;
}
.part-line-info {
  flex: 1;
  min-width: 0;
}
.part-line-name {
  font-size: 14px;
  color: var(--ink);
  font-weight: 500;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.part-line-stock {
  font-size: 12px;
  color: var(--ink-subtle);
  margin-top: 2px;
}
.part-line-del {
  color: var(--ink-subtle);
  font-size: 18px;
  padding: 4px;
}

/* Action bar */
.action-bar {
  position: fixed;
  bottom: 0;
  left: 0;
  right: 0;
  padding: 12px 16px calc(12px + env(safe-area-inset-bottom));
  background: var(--surface);
  border-top: 1px solid var(--hairline);
  box-shadow: 0 -4px 16px rgba(13, 37, 61, 0.08);
}
.submit-bar {
  margin: 16px;
}
.readonly-tip {
  margin: 16px;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  padding: 12px;
  border-radius: 12px;
  border: 1px solid var(--primary-soft-2);
  background: var(--primary-soft);
  color: var(--primary-ink);
  font-size: 14px;
  font-weight: 500;
}
.readonly-tip-icon {
  font-size: 18px;
}

/* Photos */
.photo-grid {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  padding: 0 16px;
}
.photo-grid img {
  width: 100px;
  height: 100px;
  object-fit: cover;
  border-radius: 8px;
  border: 1px solid var(--hairline);
}

/* Lavender button */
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
</style>
