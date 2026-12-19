<template>
  <div class="m-inspection-detail linear-theme">
    <van-nav-bar
      title="点检填报"
      left-arrow
      @click-left="$router.back()"
      class="light-navbar"
    />

    <div class="section">
      <div class="section-title">任务信息</div>
      <van-cell-group inset class="light-group">
        <van-cell title="任务编号" :value="task.taskNo" />
        <van-cell title="计划名称" :value="task.planName" />
        <van-cell title="执行人" :value="task.assigneeName" />
        <van-cell title="计划日期" :value="task.planDate" />
        <van-cell title="状态">
          <van-tag :type="statusType(task.status)">{{ statusText(task.status) }}</van-tag>
        </van-cell>
      </van-cell-group>
    </div>

    <!-- 按设备分组填报 -->
    <div v-for="(g, gi) in groups" :key="g.deviceId == null ? 'fallback' : g.deviceId" class="section">
      <div class="section-title">{{ g.deviceName || '未指定设备' }}
        <span v-if="g.deviceType" class="group-type">{{ g.deviceType }}</span>
      </div>
      <div class="device-card m-card" :style="{ '--i': Math.min(gi + 1, 8) }">
        <div class="device-meta">
          <span v-if="g.deviceIp">IP：{{ g.deviceIp }}</span>
          <span v-if="g.location">位置：{{ g.location }}</span>
        </div>

        <div v-for="(item, ii) in g.items" :key="item.id" class="item-line">
          <div class="item-head">
            <span class="item-name">{{ ii + 1 }}. {{ item.itemName }}</span>
            <van-tag plain size="medium">{{ item.resultType === 'text' ? '文本填写' : '勾选' }}</van-tag>
          </div>
          <div v-if="item.checkContent" class="item-desc">检查内容：{{ item.checkContent }}</div>
          <div v-if="item.checkStandard" class="item-desc muted">标准：{{ item.checkStandard }}</div>

          <div v-if="!readonly" class="item-ops">
            <template v-if="item.resultType === 'text'">
              <van-field
                v-model="item.textResult"
                rows="2"
                type="textarea"
                autosize
                placeholder="填写检查结果数值/文本"
                class="item-input"
              />
            </template>
            <van-radio-group v-model="item.result" class="item-radio">
              <van-radio :name="0">{{ item.resultType === 'text' ? '达标' : '正常' }}</van-radio>
              <van-radio :name="1">{{ item.resultType === 'text' ? '不达标' : '异常' }}</van-radio>
            </van-radio-group>
            <van-field
              v-model="item.remark"
              rows="1"
              type="textarea"
              autosize
              placeholder="备注（异常原因）"
              class="item-input"
            />
          </div>
          <div v-else class="item-readonly">
            <van-tag :type="item.result === 1 ? 'danger' : 'success'">{{ item.result === 1 ? '异常' : '正常' }}</van-tag>
            <span v-if="item.textResult">{{ item.textResult }}</span>
            <span v-if="item.remark" class="muted">｜{{ item.remark }}</span>
          </div>
        </div>

        <!-- 现场照片（多图） -->
        <div class="upload-section" v-if="!readonly">
          <div class="upload-label">现场照片</div>
          <van-uploader
            v-model="g.fileList"
            :max-count="6"
            :max-size="10 * 1024 * 1024"
            :after-read="file => afterRead(g, file)"
            @oversize="onOversize"
          />
        </div>
        <div class="upload-section" v-else-if="donePhotos(g).length">
          <div class="upload-label">现场照片</div>
          <div class="photo-grid">
            <img v-for="(p, i) in donePhotos(g)" :key="i" :src="p" @click="previewPhoto(p)" />
          </div>
        </div>
      </div>
    </div>

    <!-- 既有记录（只读回顾） -->
    <div class="section" v-if="records.length > 0">
      <div class="section-title">点检记录</div>
      <van-cell-group inset class="light-group">
        <van-cell v-for="(r, i) in records" :key="i">
          <template slot="title">
            <div class="rec-item">
              <span>{{ r.itemName }}</span>
              <van-tag :type="r.result === 1 ? 'danger' : 'success'">{{ r.result === 1 ? '异常' : '正常' }}</van-tag>
              <van-tag v-if="r.orderNo" type="warning">{{ r.orderNo }}</van-tag>
            </div>
          </template>
          <template slot="label">
            <div v-if="r.textResult">{{ r.textResult }}</div>
            <div v-if="r.remark" class="muted">{{ r.remark }}</div>
          </template>
        </van-cell>
      </van-cell-group>
    </div>

    <!-- 开始执行 -->
    <div class="action-bar" v-if="!readonly && (task.status === 0 || task.status === 3)">
      <van-button block class="lavender-btn" :loading="starting" @click="startTask">开始执行</van-button>
    </div>

    <!-- 填报提交 -->
    <div class="submit-bar" v-if="!readonly && task.status === 1">
      <van-cell-group inset class="light-group repair-switch">
        <van-cell title="异常项生成报修工单" :border="false">
          <template slot="right">
            <van-switch v-model="repairMode" size="20px" />
          </template>
        </van-cell>
      </van-cell-group>
      <van-field
        v-model="execRemark"
        rows="2"
        type="textarea"
        autosize
        label="任务备注"
        placeholder="本次点检总体备注（选填）"
        class="remark-field m-card"
      />
      <van-button block class="lavender-btn" :loading="submitting" @click="submitTask">提交点检</van-button>
    </div>

    <van-image-preview v-model="showPhotoPreview" :images="previewList" />
  </div>
</template>

<script>
import request from '@/utils/request'
import { getToken } from '@/utils/auth'
import { Toast, Dialog } from 'vant'

export default {
  name: 'MInspectionDetail',
  data() {
    return {
      taskId: null,
      task: {},
      records: [],
      groups: [],
      repairMode: false,
      execRemark: '',
      starting: false,
      submitting: false,
      showPhotoPreview: false,
      previewList: []
    }
  },
  computed: {
    readonly() {
      const s = this.task.status
      return s === 2
    }
  },
  created() {
    this.taskId = this.$route.params.id
    this.loadDetail()
  },
  methods: {
    loadDetail() {
      request.get('/inspection/task/' + this.taskId).then(res => {
        const data = res.data || {}
        this.task = data.task || {}
        this.records = data.records || []
        this.groups = this.buildGroups(data)
      }).catch(() => {
        Toast('点检任务加载失败')
      })
    },
    // 按 devices 分组；旧任务无关联行时回退单设备分组
    buildGroups(data) {
      const taskItems = (data.taskItems && data.taskItems.length) ? data.taskItems : []
      const devices = data.devices || []
      if (devices.length) {
        return devices.map(d => ({
          deviceId: d.deviceId,
          deviceName: d.deviceName,
          deviceType: d.deviceType,
          deviceIp: d.deviceIp,
          location: d.location,
          inspectStatus: d.inspectStatus,
          items: taskItems.map(it => ({ ...it, result: 0, textResult: '', remark: '' })),
          fileList: []
        }))
      }
      const task = data.task || {}
      return [{
        deviceId: null,
        deviceName: task.targetName || '',
        deviceType: '',
        deviceIp: '',
        location: task.targetLocation || '',
        inspectStatus: 0,
        items: taskItems.map(it => ({ ...it, result: 0, textResult: '', remark: '' })),
        fileList: []
      }]
    },
    todayStr() {
      const d = new Date()
      const m = String(d.getMonth() + 1).padStart(2, '0')
      const day = String(d.getDate()).padStart(2, '0')
      return d.getFullYear() + '-' + m + '-' + day
    },
    startTask() {
      // 【业务约束】计划日期未到不允许提前执行，先给出明确提示
      const planDate = this.task.planDate ? String(this.task.planDate).slice(0, 10) : ''
      if (planDate && planDate > this.todayStr()) {
        Dialog.alert({
          title: '尚未到执行日期',
          message: '该任务计划日期为 ' + planDate + '，未到执行日期，暂不能开始执行。'
        })
        return
      }
      this.starting = true
      request.post('/inspection/task/' + this.taskId + '/start').then(() => {
        this.starting = false
        Toast('已开始执行')
        this.loadDetail()
      }).catch(() => {
        this.starting = false
      })
    },
    afterRead(group, file) {
      const items = Array.isArray(file) ? file : [file]
      items.forEach(item => this.uploadPhoto(group, item))
    },
    onOversize() {
      Toast('照片超过 10MB，请压缩后重传')
    },
    uploadPhoto(group, item) {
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
    donePhotos(group) {
      return (group.fileList || []).filter(f => f.status === 'done' && f.url).map(f => f.url)
    },
    submitTask() {
      // 校验上传状态：存在上传中 / 失败的照片则阻断
      const allFiles = this.groups.reduce((arr, g) => arr.concat(g.fileList || []), [])
      const uploading = allFiles.find(f => f.status === 'uploading')
      if (uploading) {
        Toast('照片正在上传，请稍候再提交')
        return
      }
      const failed = allFiles.find(f => f.status === 'failed')
      if (failed) {
        Toast('有照片上传失败，请删除后重新上传')
        return
      }
      // 现场照片必传：整任务至少一张
      const totalPhotos = this.groups.reduce((n, g) => n + this.donePhotos(g).length, 0)
      if (totalPhotos === 0) {
        Toast('请至少上传一张现场照片')
        return
      }
      this.submitting = true
      const payload = {
        taskId: Number(this.taskId),
        repairMode: this.repairMode ? 1 : 0,
        remark: this.execRemark,
        items: this.groups.reduce((arr, g) => arr.concat(g.items.map(it => ({
          deviceId: g.deviceId,
          itemId: it.id,
          itemName: it.itemName,
          checkContent: it.checkContent,
          checkStandard: it.checkStandard,
          resultType: it.resultType,
          result: it.result,
          textResult: it.textResult,
          remark: it.remark,
          photos: this.donePhotos(g)
        }))), [])
      }
      request.post('/inspection/task/submit', payload).then(res => {
        this.submitting = false
        const abnormal = (res.data && res.data.abnormalCount) || 0
        let msg = '点检提交成功'
        if (abnormal > 0) msg += '，发现 ' + abnormal + ' 项异常'
        Toast(msg)
        this.$router.replace('/m/inspections')
      }).catch(err => {
        this.submitting = false
        Toast((err && (err.message || err.msg)) || '提交失败，请稍后重试')
      })
    },
    previewPhoto(url) {
      this.previewList = [url]
      this.showPhotoPreview = true
    },
    statusText(s) {
      return ['待执行', '执行中', '已完成', '已逾期'][s] || '-'
    },
    statusType(s) {
      const map = { 0: 'warning', 1: 'primary', 2: 'success', 3: 'danger' }
      return map[s] || 'default'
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
.group-type {
  margin-left: 2px;
  padding: 2px 8px;
  border-radius: 999px;
  background: var(--accent-sky-bg);
  color: var(--accent-sky-ink);
  font-size: 11.5px;
  font-weight: 500;
}

::v-deep .light-group {
  background: var(--surface);
  border-radius: 14px;
  overflow: hidden;
  border: 1px solid var(--hairline);
  box-shadow: var(--shadow-card);
  animation: cardRise 0.42s cubic-bezier(0.2, 0.8, 0.2, 1) backwards;
}

.device-card {
  margin: 0 16px;
  padding: 12px;
}
.device-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  font-size: 12px;
  color: var(--ink-muted);
  margin-bottom: 8px;
}
.device-meta span {
  display: inline-flex;
  align-items: center;
  padding: 3px 9px;
  border-radius: 999px;
  background: var(--surface-2);
  line-height: 1.4;
}

.item-line {
  border-top: 1px solid var(--hairline);
  padding: 10px 0;
}
.device-meta + .item-line {
  border-top: none;
}
.item-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
.item-name {
  font-size: 14px;
  font-weight: 500;
  color: var(--ink);
}
.item-desc {
  font-size: 13px;
  color: var(--ink-muted);
  line-height: 1.7;
  margin-top: 4px;
}
.muted {
  color: var(--ink-subtle);
}
.item-ops {
  margin-top: 8px;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.item-radio {
  display: flex;
  gap: 16px;
}
::v-deep .item-input {
  background: var(--surface-2);
  border-radius: 10px;
  padding: 8px 10px;
  border: 1px solid var(--hairline);
}
.item-readonly {
  margin-top: 6px;
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  color: var(--ink);
}

.upload-section {
  margin-top: 12px;
  border-top: 1px dashed var(--hairline);
  padding-top: 12px;
}
.upload-label {
  font-size: 14px;
  font-weight: 500;
  margin-bottom: 8px;
  color: var(--ink);
}

.rec-item {
  display: flex;
  align-items: center;
  gap: 8px;
}
.rec-item > span {
  flex: 1;
  font-size: 14px;
  color: var(--ink);
}

.repair-switch {
  margin: 0 16px 12px;
}
.remark-field {
  margin: 0 16px 12px;
  background: var(--surface) !important;
  border-radius: 14px;
  overflow: hidden;
}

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

.photo-grid {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}
.photo-grid img {
  width: 88px;
  height: 88px;
  object-fit: cover;
  border-radius: 8px;
  border: 1px solid var(--hairline);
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
</style>
