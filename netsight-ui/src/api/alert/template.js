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

// 业务类型变量元数据（模板变量面板数据源）
export function listBizVariables(bizType) {
  return request({
    url: '/alert/template/biz-variables',
    method: 'get',
    params: { bizType }
  }).then(res => res.data)
}

// 模板渲染预览（后端按业务类型/通道/示例变量渲染）
export function previewTemplate(data) {
  return request({
    url: '/alert/template/preview',
    method: 'post',
    data: data
  }).then(res => res.data)
}
