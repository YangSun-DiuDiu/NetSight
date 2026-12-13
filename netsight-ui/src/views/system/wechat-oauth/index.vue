<template>
  <div class="app-container">
    <el-alert
      type="info"
      :closable="false"
      show-icon
      title="这里的 AppID/AppSecret 只用于微信网页授权换取 openid，不用于任何消息推送；短信与公众号推送的模板、签名、凭证全部在外部消息平台维护。"
      style="margin-bottom: 16px"
    />

    <el-card v-loading="loading" shadow="never">
      <div slot="header" class="card-header">
        <span>网页授权配置</span>
        <el-tag size="mini" :type="form.configured ? 'success' : 'info'">
          {{ form.configured ? '已配置' : '未配置' }}
        </el-tag>
      </div>

      <el-form ref="form" :model="form" :rules="rules" label-width="130px" style="max-width: 720px">
        <el-form-item label="AppID" prop="appId">
          <el-input v-model="form.appId" placeholder="公众号 AppID，如 wx1234567890abcdef" maxlength="64" />
        </el-form-item>

        <el-form-item label="AppSecret" prop="appSecret">
          <el-input
            v-model="form.appSecret"
            :placeholder="form.appSecretConfigured ? '已配置（' + form.appSecretMasked + '），留空表示不修改' : '公众号 AppSecret，加密存储'"
            show-password
            autocomplete="new-password"
            maxlength="128"
          />
          <div class="tip-text">
            保存后仅展示掩码；留空提交不会覆盖原值。该密钥只走 OAuth 换 openid，不参与推送。
          </div>
        </el-form-item>

        <el-form-item label="回调基址" prop="publicBaseUrl">
          <el-input v-model="form.publicBaseUrl" placeholder="如 https://api.netsightplus.cn/prod-api" maxlength="255" />
          <div class="tip-text">
            用于拼接微信授权回调地址 {{ callbackPreview }}；需与公众号后台“网页授权域名”一致。
          </div>
        </el-form-item>

        <el-form-item>
          <el-button v-hasPermi="['system:wechat-oauth:edit']" type="primary" :loading="saving" @click="submit">保 存</el-button>
          <el-button @click="load">重 置</el-button>
        </el-form-item>
      </el-form>
    </el-card>
  </div>
</template>

<script>
import { getWechatOAuthConfig, saveWechatOAuthConfig } from '@/api/system/wechatOAuth'

export default {
  name: 'WechatOAuthConfig',
  data() {
    return {
      loading: false,
      saving: false,
      form: {
        appId: '',
        appSecret: '',
        appSecretMasked: '',
        appSecretConfigured: false,
        publicBaseUrl: '',
        configured: false
      },
      rules: {
        appId: [{ required: true, message: 'AppID 不能为空', trigger: 'blur' }],
        publicBaseUrl: [{ required: true, message: '回调基址不能为空', trigger: 'blur' }]
      }
    }
  },
  computed: {
    callbackPreview() {
      const base = (this.form.publicBaseUrl || '').replace(/\/+$/, '')
      return base ? base + '/wechat/oauth/callback' : '（待填写回调基址）'
    }
  },
  created() {
    this.load()
  },
  methods: {
    load() {
      this.loading = true
      getWechatOAuthConfig().then(data => {
        this.form = {
          appId: (data && data.appId) || '',
          appSecret: '',
          appSecretMasked: (data && data.appSecretMasked) || '',
          appSecretConfigured: !!(data && data.appSecretConfigured),
          publicBaseUrl: (data && data.publicBaseUrl) || '',
          configured: !!(data && data.configured)
        }
        this.$nextTick(() => this.$refs.form && this.$refs.form.clearValidate())
      }).finally(() => { this.loading = false })
    },
    submit() {
      this.$refs.form.validate(valid => {
        if (!valid) return
        this.saving = true
        saveWechatOAuthConfig({
          appId: this.form.appId,
          appSecret: this.form.appSecret,
          publicBaseUrl: this.form.publicBaseUrl
        }).then(() => {
          this.$modal.msgSuccess('保存成功')
          this.load()
        }).finally(() => { this.saving = false })
      })
    }
  }
}
</script>

<style scoped>
.card-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
}
.tip-text {
  font-size: 12px;
  color: #909399;
  line-height: 1.5;
  margin-top: 4px;
}
</style>
