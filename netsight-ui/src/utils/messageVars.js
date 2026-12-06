/**
 * 消息模板场景变量工具函数
 * 供消息模板页「场景变量清单 / 插入占位符 / 渲染预览」使用
 * 变量实体：message_variable（id/sceneCode/varName/varType/required/example/description/sortNo）
 * 场景实体：message_scene（sceneCode/sceneName/varGroup/module/titleTemplate/jumpUrlTemplate/enabled/remark）
 */

// 占位符正则：{{var_name}}，允许花括号内出现空白
export const PLACEHOLDER_RE = /\{\{\s*([A-Za-z_][A-Za-z0-9_]*)\s*\}\}/g

/**
 * 提取文本中出现的占位符变量名（去重，保持出现顺序）
 * @param {string} text 模板正文
 * @returns {string[]}
 */
export function extractPlaceholders(text) {
  if (!text) return []
  const names = []
  const reg = new RegExp(PLACEHOLDER_RE.source, 'g')
  let match
  while ((match = reg.exec(text)) !== null) {
    if (!names.includes(match[1])) names.push(match[1])
  }
  return names
}

/**
 * 本地兜底渲染：用示例变量替换正文占位符；缺失变量保留原占位符并计入 missing
 * 与后端替换规则保持同一套 {{var}} 口径，缺失变量不静默置空
 * @param {string} text 模板正文
 * @param {Object} vars 示例变量键值对
 * @returns {{ rendered: string, missing: string[] }}
 */
export function renderTemplateLocally(text, vars) {
  vars = vars || {}
  const missing = []
  const rendered = (text || '').replace(PLACEHOLDER_RE, (whole, name) => {
    const val = vars[name]
    if (val === undefined || val === null || val === '') {
      if (!missing.includes(name)) missing.push(name)
      return whole
    }
    return String(val)
  })
  return { rendered, missing }
}

/**
 * 变量按来源分组：
 *  - public：sceneCode === '*' 公共变量
 *  - group：sceneCode === 场景 varGroup 场景变量组
 *  - scene：sceneCode === 场景 sceneCode 场景专属变量
 *  - other：其余未归类变量
 * @param {Array} variables message_variable 列表
 * @param {Object} scene message_scene 实体
 * @returns {{ public: Array, group: Array, scene: Array, other: Array }}
 */
export function groupVariables(variables, scene) {
  const groups = { public: [], group: [], scene: [], other: [] }
  const varGroup = scene ? scene.varGroup : ''
  const sceneCode = scene ? scene.sceneCode : ''
  ;(variables || []).forEach(v => {
    if (v.sceneCode === '*') {
      groups.public.push(v)
    } else if (varGroup && v.sceneCode === varGroup) {
      groups.group.push(v)
    } else if (sceneCode && v.sceneCode === sceneCode) {
      groups.scene.push(v)
    } else {
      groups.other.push(v)
    }
  })
  Object.keys(groups).forEach(key => {
    groups[key].sort(bySortNo)
  })
  return groups
}

// required 为 Integer（0/1），兼容字符串 '1'
export function isRequired(variable) {
  return variable && (variable.required === 1 || variable.required === '1')
}

// 接口不可用时的内置常用变量（降级展示，不阻断编辑）
export const FALLBACK_VARIABLES = [
  { sceneCode: '*', varName: 'device_name', varType: 'string', required: 1, example: '核心交换机', description: '设备名称' },
  { sceneCode: '*', varName: 'device_ip', varType: 'ip', required: 1, example: '10.0.0.1', description: '设备 IP 地址' },
  { sceneCode: '*', varName: 'device_type', varType: 'string', required: 0, example: '交换机', description: '设备类型' },
  { sceneCode: '*', varName: 'location', varType: 'string', required: 0, example: '一楼机房', description: '设备所在位置' },
  { sceneCode: '*', varName: 'severity_text', varType: 'string', required: 0, example: '一般', description: '告警级别（中文）' },
  { sceneCode: '*', varName: 'event_state', varType: 'string', required: 0, example: '离线', description: '事件状态' },
  { sceneCode: '*', varName: 'event_title', varType: 'string', required: 0, example: '设备离线告警', description: '事件标题' },
  { sceneCode: '*', varName: 'content', varType: 'string', required: 0, example: '示例告警内容', description: '事件正文' },
  { sceneCode: '*', varName: 'time', varType: 'datetime', required: 0, example: '2026-12-05 10:00:00', description: '事件发生时间' },
  { sceneCode: '*', varName: 'order_no', varType: 'string', required: 0, example: 'WO20261205001', description: '工单编号' },
  { sceneCode: '*', varName: 'repairer_name', varType: 'string', required: 0, example: '张工', description: '维修人员姓名' },
  { sceneCode: '*', varName: 'device_location', varType: 'string', required: 0, example: '一楼机房', description: '设备/工单所在位置' },
  { sceneCode: '*', varName: 'tenant_name', varType: 'string', required: 0, example: '测试租户', description: '所属租户名称' },
  { sceneCode: '*', varName: 'part_type', varType: 'string', required: 0, example: '光模块', description: '备件类型' }
]

/**
 * 依据变量字典生成示例变量键值对：优先使用 example，其次按变量名/类型给兜底示例值
 * @param {Array} variables message_variable 列表
 * @returns {Object}
 */
export function buildSampleVars(variables) {
  const vars = {}
  ;(variables || []).forEach(v => {
    if (!v || !v.varName) return
    vars[v.varName] = v.example != null && v.example !== '' ? v.example : fallbackValue(v.varName, v.varType)
  })
  return vars
}

function bySortNo(a, b) {
  const sa = a.sortNo == null ? 0 : a.sortNo
  const sb = b.sortNo == null ? 0 : b.sortNo
  return sa - sb
}

function fallbackValue(varName, varType) {
  const name = (varName || '').toLowerCase()
  if (name.includes('ip')) return '10.0.0.1'
  if (name.includes('time') || name.includes('date')) return formatNow()
  if (name.includes('location') || name.includes('addr')) return '一楼机房'
  if (name.includes('repairer')) return '张工'
  if (name.includes('order') || name.includes('_no')) return 'WO20261205001'
  if (name.includes('severity') || name.includes('level')) return '一般'
  if (varType === 'number' || varType === 'int' || varType === 'integer') return 1
  if (varType === 'boolean') return 'true'
  if (name.includes('device')) return '核心交换机'
  if (name.includes('title')) return '示例标题'
  if (name.includes('state') || name.includes('status')) return '示例状态'
  return '示例文本'
}

function formatNow() {
  const d = new Date()
  const p = n => (n < 10 ? '0' + n : '' + n)
  return d.getFullYear() + '-' + p(d.getMonth() + 1) + '-' + p(d.getDate()) + ' ' +
    p(d.getHours()) + ':' + p(d.getMinutes()) + ':' + p(d.getSeconds())
}
