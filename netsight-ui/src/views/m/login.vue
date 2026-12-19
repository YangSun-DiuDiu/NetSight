<template>
  <div class="m-login linear-theme">
    <div class="login-header">
      <div class="logo-badge"><van-icon name="shield-o" size="30" /></div>
      <div class="logo">慧眼运维</div>
      <div class="subtitle">维修人员工单反馈 · 移动工作台</div>
      <div class="feature-chips">
        <span class="feature-chip chip-violet"><van-icon name="todo-list-o" size="13" />点检</span>
        <span class="feature-chip chip-sky"><van-icon name="orders-o" size="13" />工单</span>
        <span class="feature-chip chip-mint"><van-icon name="passed" size="13" />审批</span>
      </div>
    </div>
    <div class="login-form">
      <van-cell-group inset class="light-group m-card">
        <van-field
          v-model="phone"
          type="tel"
          label="手机号"
          placeholder="请输入手机号"
          maxlength="11"
        />
        <van-field
          v-model="code"
          type="tel"
          label="验证码"
          placeholder="请输入验证码"
          maxlength="6"
        >
          <template #button>
            <van-button size="small" class="lavender-text" :disabled="counting" @click="sendCode">
              {{ counting ? countdown + 's' : '获取验证码' }}
            </van-button>
          </template>
        </van-field>
      </van-cell-group>
      <div class="login-btn">
        <van-button block class="lavender-btn" :loading="loading" @click="login">登 录</van-button>
      </div>
      <div v-if="wechatTip" class="wechat-tip">{{ wechatTip }}</div>
    </div>
  </div>
</template>

<script>
import { Toast } from 'vant'
import request from '@/utils/request'
import { setToken, getToken } from '@/utils/auth'

export default {
  name: 'MLogin',
  data() {
    return {
      phone: '',
      code: '',
      counting: false,
      countdown: 60,
      loading: false,
      wechatBindTicket: '',
      wechatTip: ''
    }
  },
  created() {
    if (getToken()) {
      this.$router.replace(this.targetRoute())
      return
    }
    const query = this.$route.query
    if (query.wechatBindTicket) {
      this.wechatBindTicket = query.wechatBindTicket
      this.wechatTip = '已获取微信身份，登录后将绑定消息接收'
    }
    if (query.wechatOauthError) {
      Toast('微信授权未完成，可正常登录后联系管理员绑定')
    }
    if (query.wechat === '1' && !this.wechatBindTicket) {
      const channelId = query.channelId ? `&channelId=${encodeURIComponent(query.channelId)}` : ''
      window.location.href = `/prod-api/wechat/oauth/start?redirect=/m/login${channelId}`
    }
  },
  methods: {
    // 登录成功后回跳扫码/目标页（仅允许站内 /m/ 路径，防开放重定向）
    targetRoute() {
      const redirect = this.$route.query.redirect
      if (typeof redirect === 'string' && redirect.startsWith('/m/') && !redirect.startsWith('/m/login')) {
        return redirect
      }
      return '/m/home'
    },
    sendCode() {
      if (!/^1[3-9]\d{9}$/.test(this.phone)) {
        Toast('请输入正确的手机号')
        return
      }
      request.post('/auth/sms-code', null, { params: { phone: this.phone } }).then(() => {
        Toast('验证码已发送')
        this.counting = true
        this.countdown = 60
        this.timer = setInterval(() => {
          this.countdown--
          if (this.countdown <= 0) {
            clearInterval(this.timer)
            this.counting = false
          }
        }, 1000)
      })
    },
    login() {
      if (!/^1[3-9]\d{9}$/.test(this.phone)) {
        Toast('请输入正确的手机号')
        return
      }
      if (!this.code) {
        Toast('请输入验证码')
        return
      }
      this.loading = true
      request.post('/auth/login', {
        phone: this.phone,
        code: this.code,
        clientType: 'm',
        wechatBindTicket: this.wechatBindTicket || undefined
      }).then(res => {
        this.loading = false
        const bind = res.data.wechatBind || {}
        setToken(res.data.token)
        localStorage.setItem('Admin-User', JSON.stringify(res.data.user))
        if (bind.bound) {
          Toast('登录成功，微信消息已绑定')
          this.$router.replace(this.targetRoute())
          return
        }
        Toast('登录成功')
        const message = bind.message || '微信消息未绑定，可稍后在联系人页绑定。'
        this.$dialog.alert({ title: '微信绑定提示', message }).then(() => {
          this.$router.replace(this.targetRoute())
        }).catch(() => {
          this.$router.replace(this.targetRoute())
        })
      }).catch(() => {
        this.loading = false
      })
    }
  }
}
</script>

<style scoped>
.linear-theme {
  min-height: 100vh;
  background: var(--canvas);
  padding: 60px 0 40px;
}
.login-header {
  text-align: center;
  color: var(--ink);
  margin-bottom: 34px;
  padding: 0 20px;
}
.logo-badge {
  width: 64px;
  height: 64px;
  margin: 0 auto 14px;
  border-radius: 20px;
  display: flex;
  align-items: center;
  justify-content: center;
  background: var(--primary-soft);
  color: var(--primary);
  box-shadow: 0 8px 24px rgba(83, 58, 253, 0.12);
  animation: cardRise 0.5s cubic-bezier(0.2, 0.8, 0.2, 1) backwards;
}
.logo {
  font-size: 28px;
  font-weight: 650;
  letter-spacing: -0.6px;
  margin-bottom: 8px;
  color: var(--ink);
}
.subtitle {
  font-size: 13.5px;
  color: var(--ink-subtle);
}
.feature-chips {
  display: flex;
  justify-content: center;
  gap: 8px;
  margin-top: 16px;
}
.feature-chip {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 5px 10px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 500;
}
.chip-violet { background: var(--accent-violet-bg); color: var(--accent-violet-ink); }
.chip-sky { background: var(--accent-sky-bg); color: var(--accent-sky-ink); }
.chip-mint { background: var(--accent-mint-bg); color: var(--accent-mint-ink); }
.login-form {
  max-width: 420px;
  margin: 0 auto;
  padding: 0 20px;
}
.login-btn {
  margin-top: 26px;
  padding: 0 2px;
}
.wechat-tip {
  margin-top: 12px;
  padding: 0 8px;
  text-align: center;
  font-size: 13px;
  color: var(--ink-muted);
}

/* Light cell group */
::v-deep .light-group {
  background: var(--surface);
  border-radius: 16px;
  overflow: hidden;
  border: 1px solid var(--hairline);
}
::v-deep .light-group .van-cell {
  background: var(--surface);
  padding: 13px 14px;
}
::v-deep .light-group .van-field__label {
  color: var(--ink-muted);
}
::v-deep .light-group .van-field__control {
  color: var(--ink);
}

/* Lavender buttons */
::v-deep .lavender-text {
  background: transparent;
  color: var(--primary);
  border: none;
  font-weight: 500;
  padding: 0 4px;
}
::v-deep .lavender-btn {
  background: var(--primary);
  color: #fff;
  border: none;
  border-radius: 12px;
  height: 48px;
  font-size: 16px;
  font-weight: 500;
  box-shadow: 0 4px 12px rgba(83, 58, 253, 0.2);
}
::v-deep .lavender-btn:active {
  background: var(--primary-hover);
}
</style>
