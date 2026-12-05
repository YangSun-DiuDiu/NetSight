<template>
  <div class="app-container">
    <!-- 统计卡 -->
    <el-row :gutter="16" class="stat-row">
      <el-col :xs="12" :sm="4">
        <div class="stat-card">
          <div class="stat-icon" style="background:#F3F4F6;color:#6B7280">
            <i class="el-icon-files" />
          </div>
          <div class="stat-info">
            <div class="stat-num">{{ stats.total }}</div>
            <div class="stat-label">任务总数</div>
          </div>
        </div>
      </el-col>
      <el-col :xs="12" :sm="4">
        <div class="stat-card">
          <div class="stat-icon" style="background:#FDF3E7;color:#F59E0B">
            <i class="el-icon-time" />
          </div>
          <div class="stat-info">
            <div class="stat-num">{{ stats.pending }}</div>
            <div class="stat-label">待执行</div>
          </div>
        </div>
      </el-col>
      <el-col :xs="12" :sm="4">
        <div class="stat-card">
          <div class="stat-icon" style="background:#EAF0FB;color:#205CF5">
            <i class="el-icon-loading" />
          </div>
          <div class="stat-info">
            <div class="stat-num">{{ stats.running }}</div>
            <div class="stat-label">执行中</div>
          </div>
        </div>
      </el-col>
      <el-col :xs="12" :sm="4">
        <div class="stat-card">
          <div class="stat-icon" style="background:#E8F8F2;color:#10B981">
            <i class="el-icon-circle-check" />
          </div>
          <div class="stat-info">
            <div class="stat-num">{{ stats.done }}</div>
            <div class="stat-label">已完成</div>
          </div>
        </div>
      </el-col>
      <el-col :xs="12" :sm="4">
        <div class="stat-card">
          <div class="stat-icon" style="background:#FEE2E2;color:#EF4444">
            <i class="el-icon-warning-outline" />
          </div>
          <div class="stat-info">
            <div class="stat-num">{{ stats.overdue }}</div>
            <div class="stat-label">已逾期</div>
          </div>
        </div>
      </el-col>
      <el-col :xs="12" :sm="4">
        <div class="stat-card">
          <div class="stat-icon" style="background:#FDF3E7;color:#F97316">
            <i class="el-icon-error" />
          </div>
          <div class="stat-info">
            <div class="stat-num">{{ stats.abnormal }}</div>
            <div class="stat-label">含异常</div>
          </div>
        </div>
      </el-col>
    </el-row>

    <!-- 搜索 -->
    <el-card shadow="never" class="search-card">
      <el-form :inline="true" :model="query">
        <el-form-item label="目标名称">
          <el-input v-model="query.targetName" placeholder="设备名称" clearable style="width: 180px" @keyup.enter.native="handleQuery" />
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="query.status" placeholder="全部" clearable style="width: 130px">
            <el-option label="待执行" :value="0" />
            <el-option label="执行中" :value="1" />
            <el-option label="已完成" :value="2" />
            <el-option label="已逾期" :value="3" />
          </el-select>
        </el-form-item>
        <el-form-item label="我的任务">
          <el-switch v-model="query.my" />
        </el-form-item>
        <el-form-item>
          <el-button type="primary" icon="el-icon-search" @click="handleQuery">搜索</el-button>
          <el-button icon="el-icon-refresh" @click="resetQuery">重置</el-button>
        </el-form-item>
      </el-form>
    </el-card>

    <!-- 任务表格 -->
    <el-card shadow="never">
      <el-table v-loading="loading" :data="list" border stripe>
        <el-table-column label="任务编号" prop="taskNo" width="250" show-overflow-tooltip  align="center"/>
        <el-table-column label="计划" prop="planName" width="250" show-overflow-tooltip  align="center"/>
        <el-table-column label="目标设备" prop="targetName" min-width="100" show-overflow-tooltip  align="center"/>
        <el-table-column label="设备数" width="90" align="center">
          <template slot-scope="scope">{{ scope.row.deviceCount == null ? '-' : scope.row.deviceCount }}</template>
        </el-table-column>
        <el-table-column label="已检" width="90" align="center">
          <template slot-scope="scope">{{ scope.row.checkedCount == null ? '-' : scope.row.checkedCount }}</template>
        </el-table-column>
        <el-table-column label="位置" prop="targetLocation" width="150" show-overflow-tooltip  align="center"/>
        <el-table-column label="执行人" prop="assigneeName" width="150" align="center" />
        <el-table-column label="计划日期" prop="planDate" width="150" align="center" />
        <el-table-column label="状态" width="120" align="center">
          <template slot-scope="scope">
            <el-tag size="mini" :type="statusType(scope.row.status)">{{ statusText(scope.row.status) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column label="审批状态" width="120" align="center">
          <template slot-scope="scope">
            <el-tag v-if="scope.row.approvalStatus" size="mini" :type="approvalType(scope.row.approvalStatus)">
              {{ approvalText(scope.row.approvalStatus) }}
            </el-tag>
            <span v-else>-</span>
          </template>
        </el-table-column>
        <el-table-column label="轮次" width="80" align="center">
          <template slot-scope="scope">{{ scope.row.attemptNo || 1 }}</template>
        </el-table-column>
        <el-table-column label="异常项" width="150" align="center">
          <template slot-scope="scope">
            <el-tag v-if="scope.row.abnormalCount > 0" type="danger" size="mini">{{ scope.row.abnormalCount }}</el-tag>
            <span v-else>-</span>
          </template>
        </el-table-column>
        <el-table-column label="操作" align="center" width="180" class-name="small-padding fixed-width" fixed="right">
          <template slot-scope="scope">
            <el-button v-if="(scope.row.status === 0 || scope.row.status === 3) && hasPerm('inspection:task:execute')" type="text" size="mini" icon="el-icon-video-play" @click="handleStart(scope.row)">开始</el-button>
            <el-button v-if="scope.row.status === 1 && hasPerm('inspection:task:execute')" type="text" size="mini" icon="el-icon-s-check" @click="handleExecute(scope.row)">执行</el-button>
            <el-button type="text" size="mini" icon="el-icon-view" @click="handleDetail(scope.row)">详情</el-button>
          </template>
        </el-table-column>
      </el-table>
      <pagination v-show="total > 0" :total="total" :page.sync="query.pageNum" :limit.sync="query.pageSize" @pagination="getList" />
    </el-card>

    <!-- 执行弹窗（按设备分组填报） -->
    <el-dialog :title="'执行点检 - ' + (currentTask ? currentTask.targetName : '')" :visible.sync="execVisible" width="780px" append-to-body :close-on-click-modal="false">
      <template v-if="currentTask">
      <el-descriptions :column="2" size="small" border class="exec-info">
        <el-descriptions-item label="任务编号">{{ currentTask.taskNo }}</el-descriptions-item>
        <el-descriptions-item label="计划">{{ currentTask.planName }}</el-descriptions-item>
        <el-descriptions-item label="执行人">{{ currentTask.assigneeName }}</el-descriptions-item>
        <el-descriptions-item label="计划日期">{{ currentTask.planDate }}</el-descriptions-item>
      </el-descriptions>

      <el-alert v-if="groups.length === 0" type="warning" :closable="false" show-icon title="暂无启用的点检项，请先在「点检项库」中维护" style="margin-top: 12px" />

      <div v-for="(g, gi) in groups" :key="g.deviceId == null ? 'fallback' : g.deviceId" class="device-card">
        <div class="device-card-head">
          <div class="device-card-title">
            <span class="device-name">{{ g.deviceName || '未指定设备' }}</span>
            <el-tag size="mini" type="info">{{ g.deviceType || '设备' }}</el-tag>
            <el-tag size="mini" :type="inspectStatusType(g.inspectStatus)">{{ inspectStatusText(g.inspectStatus) }}</el-tag>
          </div>
          <div class="device-card-meta">
            <span v-if="g.deviceIp">IP：{{ g.deviceIp }}</span>
            <span v-if="g.location">位置：{{ g.location }}</span>
          </div>
        </div>

        <div v-for="(item, ii) in g.items" :key="item.id" class="exec-item">
          <div class="exec-item-head">
            <span class="exec-item-name">{{ ii + 1 }}. {{ item.itemName }}</span>
            <el-tag size="mini" type="info">{{ item.resultType === 'text' ? '文本填写' : '勾选' }}</el-tag>
          </div>
          <div class="exec-item-desc">
            <span v-if="item.checkContent">检查内容：{{ item.checkContent }}</span>
            <span v-if="item.checkStandard" class="muted">｜标准：{{ item.checkStandard }}</span>
          </div>
          <div class="exec-item-ops">
            <template v-if="item.resultType === 'text'">
              <el-input v-model="item.textResult" placeholder="填写检查结果数值/文本" style="width: 320px" />
            </template>
            <el-radio-group v-model="item.result">
              <el-radio :label="0">{{ item.resultType === 'text' ? '达标' : '正常' }}</el-radio>
              <el-radio :label="1">{{ item.resultType === 'text' ? '不达标' : '异常' }}</el-radio>
            </el-radio-group>
            <el-input v-model="item.remark" placeholder="备注（异常原因）" style="width: 220px" />
          </div>
        </div>

        <!-- 设备现场照片（多图，整任务至少一张） -->
        <div class="device-photos">
          <div class="device-photos-label">现场照片</div>
          <el-upload
            action="#"
            list-type="picture-card"
            :file-list="g.uploadList"
            :http-request="opt => customUpload(g, opt)"
            :before-upload="beforeUploadPhoto"
            :on-remove="file => onRemovePhoto(g, file)"
            :on-preview="previewPhoto"
            :limit="6"
            accept="image/*"
          >
            <i class="el-icon-plus" />
          </el-upload>
        </div>
      </div>

      <el-form label-width="90px" style="margin-top: 12px">
        <el-form-item label="异常报修">
          <el-switch v-model="repairMode" active-text="异常项自动生成报修工单" />
        </el-form-item>
        <el-form-item label="任务备注">
          <el-input v-model="execRemark" type="textarea" :rows="2" placeholder="本次点检总体备注" />
        </el-form-item>
      </el-form>
      </template>
      <div slot="footer">
        <el-button @click="execVisible = false">取消</el-button>
        <el-button type="primary" :loading="submitting" @click="handleSubmit">提交点检</el-button>
      </div>
    </el-dialog>

    <!-- 现场照片预览 -->
    <el-dialog :visible.sync="previewVisible" title="照片预览" width="640px" append-to-body :close-on-click-modal="false">
      <img v-if="previewImage" :src="previewImage" style="display:block;max-width:100%;margin:0 auto" />
    </el-dialog>

    <!-- 详情弹窗（记录按设备分组展示） -->
    <el-dialog :title="'点检详情 - ' + (currentTask ? currentTask.targetName : '')" :visible.sync="detailVisible" width="820px" append-to-body :close-on-click-modal="false">
      <template v-if="currentTask">
      <el-descriptions :column="2" size="small" border>
        <el-descriptions-item label="任务编号">{{ currentTask.taskNo }}</el-descriptions-item>
        <el-descriptions-item label="计划">{{ currentTask.planName }}</el-descriptions-item>
        <el-descriptions-item label="目标设备">{{ currentTask.targetName }}</el-descriptions-item>
        <el-descriptions-item label="位置">{{ currentTask.targetLocation }}</el-descriptions-item>
        <el-descriptions-item label="执行人">{{ currentTask.assigneeName }}</el-descriptions-item>
        <el-descriptions-item label="计划日期">{{ currentTask.planDate }}</el-descriptions-item>
        <el-descriptions-item label="状态">
          <el-tag size="mini" :type="statusType(currentTask.status)">{{ statusText(currentTask.status) }}</el-tag>
        </el-descriptions-item>
        <el-descriptions-item label="审批状态">
          <el-tag v-if="currentTask.approvalStatus" size="mini" :type="approvalType(currentTask.approvalStatus)">
            {{ approvalText(currentTask.approvalStatus) }}
          </el-tag>
          <span v-else>-</span>
        </el-descriptions-item>
        <el-descriptions-item label="执行轮次">{{ currentTask.attemptNo || 1 }}</el-descriptions-item>
        <el-descriptions-item label="审批单ID">{{ currentTask.approvalBillId || '-' }}</el-descriptions-item>
        <el-descriptions-item label="完成时间">{{ currentTask.finishTime || '-' }}</el-descriptions-item>
      </el-descriptions>

      <div v-for="grp in recordGroups" :key="grp.deviceKey" class="detail-group">
        <div class="detail-group-head">
          <span class="device-name">{{ grp.deviceName }}</span>
          <el-tag size="mini" type="info">{{ grp.items.length }} 条记录</el-tag>
        </div>
        <el-table :data="grp.items" border size="mini" style="margin-top: 8px">
          <el-table-column label="点检项" prop="itemName" min-width="120" />
          <el-table-column label="结果" width="80" align="center">
            <template slot-scope="scope">
              <el-tag :type="scope.row.result === 1 ? 'danger' : 'success'" size="mini">{{ scope.row.result === 1 ? '异常' : '正常' }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="文本结果" prop="textResult" min-width="100" />
          <el-table-column label="备注" prop="remark" min-width="140" show-overflow-tooltip />
          <el-table-column label="操作人" prop="operatorName" width="90" align="center" />
          <el-table-column label="关联工单" width="160" align="center">
            <template slot-scope="scope">
              <el-tag v-if="scope.row.orderNo" type="warning" size="mini">{{ scope.row.orderNo }}</el-tag>
              <span v-else>-</span>
            </template>
          </el-table-column>
          <el-table-column label="照片" width="120" align="center">
            <template slot-scope="scope">
              <div v-if="parsePhotos(scope.row.photos).length" class="detail-photo-row">
                <el-image
                  v-for="(p, i) in parsePhotos(scope.row.photos)"
                  :key="i"
                  :src="p"
                  :preview-src-list="parsePhotos(scope.row.photos)"
                  :initial-index="i"
                  fit="cover"
                  class="detail-photo-thumb"
                  preview-teleported
                />
              </div>
              <span v-else>-</span>
            </template>
          </el-table-column>
        </el-table>
      </div>
      <el-empty v-if="detailRecords.length === 0" description="暂无点检记录" style="margin-top: 12px" />
      </template>
    </el-dialog>
  </div>
</template>

<script>
import { listInspectionTask, getInspectionTask, startInspectionTask, submitInspectionTask, getInspectionTaskStats, listEnabledItem } from '@/api/inspection/inspection'
import request from '@/utils/request'
import Pagination from '@/components/Pagination'

export default {
  name: 'InspectionTask',
  components: { Pagination },
  data() {
    return {
      loading: false,
      list: [],
      total: 0,
      query: { pageNum: 1, pageSize: 10, targetName: '', status: null, my: false },
      stats: { total: 0, pending: 0, running: 0, done: 0, overdue: 0, abnormal: 0 },
      execVisible: false,
      detailVisible: false,
      submitting: false,
      currentTask: null,
      // 分组填报：每组挂设备快照 + 点检项 + 现场照片
      groups: [],
      repairMode: false,
      execRemark: '',
      detailRecords: [],
      detailDevices: [],
      previewVisible: false,
      previewImage: ''
    }
  },
  computed: {
    // 详情记录按 deviceId 分组；旧记录无 deviceId 归到“未分组”
    recordGroups() {
      const nameMap = {}
      ;(this.detailDevices || []).forEach(d => {
        nameMap[d.deviceId] = d.deviceName
      })
      const groups = new Map()
      ;(this.detailRecords || []).forEach(r => {
        const key = r.deviceId == null ? 'none' : String(r.deviceId)
        if (!groups.has(key)) {
          groups.set(key, {
            deviceKey: key,
            deviceId: r.deviceId,
            deviceName: r.deviceId == null ? '未分组（旧任务）' : (nameMap[r.deviceId] || '设备 #' + r.deviceId),
            items: []
          })
        }
        groups.get(key).items.push(r)
      })
      return Array.from(groups.values())
    }
  },
  created() {
    this.getList()
    this.getStats()
  },
  methods: {
    getList() {
      this.loading = true
      listInspectionTask(this.query).then(res => {
        this.list = res.rows || []
        this.total = res.total || 0
        this.loading = false
      }).catch(() => { this.loading = false })
    },
    getStats() {
      getInspectionTaskStats().then(res => { this.stats = res || {} })
    },
    handleQuery() { this.query.pageNum = 1; this.getList(); this.getStats() },
    resetQuery() {
      this.query = { pageNum: 1, pageSize: 10, targetName: '', status: null, my: false }
      this.handleQuery()
    },
    handleStart(row) {
      this.$confirm('确定开始执行该点检任务？', '提示', { type: 'warning' }).then(() => {
        startInspectionTask(row.id).then(() => {
          this.$message.success('已开始执行')
          this.getList()
        })
      }).catch(() => {})
    },
    // 组装设备分组：新任务按 devices 逐台分组；旧任务无关联行时回退单设备分组
    buildGroups(res) {
      const taskItems = (res.taskItems && res.taskItems.length) ? res.taskItems : []
      const devices = res.devices || []
      if (devices.length) {
        return devices.map(d => ({
          deviceId: d.deviceId,
          deviceName: d.deviceName,
          deviceType: d.deviceType,
          deviceIp: d.deviceIp,
          location: d.location,
          inspectStatus: d.inspectStatus,
          abnormalItems: d.abnormalItems,
          items: taskItems.map(it => ({ ...it, result: 0, textResult: '', remark: '' })),
          photos: [],
          uploadList: []
        }))
      }
      // 旧任务兼容：单设备分组，组名取任务快照 targetName
      const task = res.task || {}
      return [{
        deviceId: null,
        deviceName: task.targetName || this.currentTask.targetName,
        deviceType: '',
        deviceIp: '',
        location: task.targetLocation || this.currentTask.targetLocation,
        inspectStatus: 0,
        abnormalItems: '',
        items: taskItems.map(it => ({ ...it, result: 0, textResult: '', remark: '' })),
        photos: [],
        uploadList: []
      }]
    },
    handleExecute(row) {
      this.currentTask = row
      this.repairMode = false
      this.execRemark = ''
      this.groups = []
      getInspectionTask(row.id).then(res => {
        // 优先任务快照点检项；空则回退全部启用项（兼容旧任务）
        if (!(res.taskItems && res.taskItems.length)) {
          listEnabledItem().then(list => {
            res.taskItems = list || []
            this.groups = this.buildGroups(res)
            this.execVisible = true
          })
        } else {
          this.groups = this.buildGroups(res)
          this.execVisible = true
        }
      }).catch(() => {
        listEnabledItem().then(list => {
          const res = { task: row, taskItems: list || [], devices: [] }
          this.groups = this.buildGroups(res)
          this.execVisible = true
        })
      })
    },
    beforeUploadPhoto(file) {
      const isImg = file.type.indexOf('image') > -1
      if (!isImg) {
        this.$message.warning('请上传图片格式文件')
        return false
      }
      if (file.size / 1024 / 1024 > 10) {
        this.$message.warning('照片大小不能超过 10MB')
        return false
      }
      return true
    },
    // 自定义上传：后端 R 结构 code===200 时 URL 取 res.data.url
    customUpload(g, option) {
      const formData = new FormData()
      formData.append('file', option.file)
      request.post('/file/upload', formData).then(res => {
        const url = res && res.data && res.data.url
        if (url) {
          g.photos.push(url)
          g.uploadList.push({ name: option.file.name, url: url })
          option.onSuccess && option.onSuccess(res)
        } else {
          option.onError && option.onError(new Error((res && res.msg) || '上传失败'))
          this.$message.warning((res && res.msg) || '照片上传失败')
        }
      }).catch(() => {
        option.onError && option.onError(new Error('网络错误'))
        this.$message.warning('照片上传失败，请检查网络后重试')
      })
    },
    onRemovePhoto(g, file) {
      const idx = g.uploadList.findIndex(f => f.url === file.url)
      if (idx >= 0) g.uploadList.splice(idx, 1)
      const pidx = g.photos.indexOf(file.url)
      if (pidx >= 0) g.photos.splice(pidx, 1)
    },
    previewPhoto(file) {
      this.previewImage = file.url
      this.previewVisible = true
    },
    handleSubmit() {
      // 现场照片必传：整任务至少一张（PC/H5 同口径）
      const totalPhotos = this.groups.reduce((n, g) => n + (g.photos || []).length, 0)
      if (totalPhotos === 0) {
        this.$message.warning('请上传现场照片')
        return
      }
      const payload = {
        taskId: this.currentTask.id,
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
          photos: g.photos
        }))), [])
      }
      this.submitting = true
      submitInspectionTask(payload).then(res => {
        this.submitting = false
        this.execVisible = false
        const abnormal = res.abnormalCount || 0
        let msg = '点检提交成功'
        if (abnormal > 0) {
          msg += '，发现 ' + abnormal + ' 项异常' + (res.orderNo ? '，已生成报修工单 ' + res.orderNo : '')
        }
        if (res.approvalStarted) {
          msg += '，已发起“点检任务确认”审批，等待租户管理员确认'
        }
        this.$message.success(msg)
        this.getList(); this.getStats()
      }).catch(() => { this.submitting = false })
    },
    handleDetail(row) {
      this.currentTask = row
      this.detailRecords = []
      this.detailDevices = []
      getInspectionTask(row.id).then(res => {
        this.currentTask = res.task || row
        this.detailRecords = res.records || []
        this.detailDevices = res.devices || []
        this.detailVisible = true
      })
    },
    parsePhotos(raw) {
      if (!raw) return []
      try {
        const arr = JSON.parse(raw)
        return Array.isArray(arr) ? arr.filter(u => u && typeof u === 'string') : []
      } catch (e) {
        return []
      }
    },
    inspectStatusText(s) {
      return ['未检', '正常', '异常'][s] || '-'
    },
    inspectStatusType(s) {
      return ['info', 'success', 'danger'][s] || 'info'
    },
    statusText(s) {
      return ['待执行', '执行中', '已完成', '已逾期'][s] || '-'
    },
    statusType(s) {
      return ['warning', 'primary', 'success', 'danger'][s] || 'info'
    },
    approvalText(s) {
      return { processing: '审批中', approved: '已通过', rejected: '已驳回' }[s] || '-'
    },
    approvalType(s) {
      return { processing: 'warning', approved: 'success', rejected: 'danger' }[s] || 'info'
    },
    hasPerm(key) {
      const perms = this.$store.getters.permissions || []
      return perms.includes(key) || (this.$store.getters.roles || []).includes('super_admin')
    }
  }
}
</script>

<style scoped>
.search-card { margin-bottom: 16px; }
.exec-info { margin-bottom: 4px; }
.device-card { border: 1px solid #E5E7EB; border-radius: 10px; padding: 12px; margin-top: 12px; background: #FAFBFC; }
.device-card-head { display: flex; flex-direction: column; gap: 6px; margin-bottom: 8px; }
.device-card-title { display: flex; align-items: center; gap: 8px; }
.device-name { font-weight: 600; color: #1F2937; }
.device-card-meta { display: flex; gap: 16px; font-size: 12px; color: #6B7280; }
.exec-item { border: 1px solid #E5E7EB; border-radius: 8px; padding: 10px 12px; margin-top: 10px; background: #fff; }
.exec-item-head { display: flex; align-items: center; gap: 8px; }
.exec-item-name { font-weight: 600; color: #1F2937; }
.exec-item-desc { font-size: 12px; color: #6B7280; margin: 6px 0; }
.muted { color: #9CA3AF; }
.exec-item-ops { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; }
.device-photos { margin-top: 12px; }
.device-photos-label { font-size: 13px; color: #1F2937; font-weight: 500; margin-bottom: 8px; }
.detail-group { margin-top: 16px; }
.detail-group-head { display: flex; align-items: center; gap: 8px; }
.detail-photo-row { display: flex; gap: 6px; flex-wrap: wrap; justify-content: center; }
.detail-photo-thumb { width: 44px; height: 44px; border-radius: 4px; border: 1px solid #EEF2F7; }
</style>
