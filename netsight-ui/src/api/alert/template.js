import request from '@/utils/request'

// 通知消息模板（NetSight 第 4 周）

// 模板分页查询
export function listTemplate(query) {
  return request({
    url: '/alert/template/list',
    method: 'get',
    params: query
  }).then(res => res.data)
}

// 模板下拉（规则配置选择模板用）
export function listTemplateOptions(channelType) {
  return request({
    url: '/alert/template/options',
    method: 'get',
    params: channelType ? { channelType: channelType } : {}
  }).then(res => res.data)
}

// 新增模板
export function addTemplate(data) {
  return request({
    url: '/alert/template',
    method: 'post',
    data: data
  })
}

// 修改模板
export function updateTemplate(data) {
  return request({
    url: '/alert/template',
    method: 'put',
    data: data
  })
}

// 删除模板
export function delTemplate(id) {
  return request({
    url: '/alert/template/' + id,
    method: 'delete'
  })
}

// 场景清单（消息模板场景变量面板，message_scene 实体）
export function listTemplateScenes() {
  return request({
    url: '/alert/template/scenes',
    method: 'get'
  }).then(res => res.data)
}

// 场景变量清单（message_variable 实体，按场景编码查询）
export function listTemplateVariables(sceneCode) {
  return request({
    url: '/alert/template/variables',
    method: 'get',
    params: sceneCode ? { sceneCode: sceneCode } : {}
  }).then(res => res.data)
}

// 模板渲染预览（后端按场景/通道/示例变量渲染）
export function previewTemplate(data) {
  return request({
    url: '/alert/template/preview',
    method: 'post',
    data: data
  }).then(res => res.data)
}
