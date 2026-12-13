import request from '@/utils/request'

// 微信网页授权配置（仅超管）：只用于 OAuth 换 openid，不参与任何消息推送
export function getWechatOAuthConfig() {
  return request({
    url: '/system/wechat-oauth',
    method: 'get'
  }).then(res => res.data)
}

// 保存配置；appSecret 留空表示不修改
export function saveWechatOAuthConfig(data) {
  return request({
    url: '/system/wechat-oauth',
    method: 'put',
    data: data
  })
}
