# NetSight 运维 App（Android）

基于 Android WebView 的最简运维 App：复用 netsight业务平台现有 H5 移动端页面（登录、工作台、我的工单、设备扫码核验、我的点检、点检填报、领料申请），并增加原生 ZXing 二维码扫描入口。

## 功能说明

- 启动后加载 `${netsightBaseUrl}/m/home`；未登录自动跳转 `/m/login`，登录成功后回到原页面。
- 右下角悬浮扫码按钮：仅在「我的工单」页面（`/m/orders`）显示，其他 H5 页面（工作台、工单详情、派单、点检等）自动隐藏；Vue history 路由切换与 WebView 页面跳转都会实时同步。按钮调起原生扫码（离线 ZXing，不依赖 Google Play 服务），只识别二维码；扫码页固定竖屏，左上角提供关闭/退出按钮。
- 扫码结果仅提取设备签名令牌 `t`（`v1.<deviceId>.<signature>`），校验格式后固定加载 `${netsightBaseUrl}/m/device-scan?t=...`，不直接打开二维码中的任意 URL。
- WebView 已处理：JavaScript/DOM Storage、Cookie 登录态、同源链接内嵌打开、外链交系统浏览器、TLS 证书错误中止、返回键回退、加载失败重试、文件选择（支持相册/拍照、多选，用于点检照片上传）。
- 仅申请 `INTERNET` 与 `CAMERA` 权限；相机权限在点击扫码时动态申请。

## 构建

环境要求：JDK 17+（本项目在 JDK 21 验证）、Android SDK Platform 35、Build-Tools 35.0.0。

```powershell
# 1. 配置 Android SDK 路径（local.properties，不提交）
# sdk.dir=C:/path/to/android-sdk

# 2. 构建测试包（默认指向 115 测试环境 http://115.159.194.149）
.\gradlew.bat assembleDebug

# 3. 构建正式包（传入已备案 HTTPS 域名）
.\gradlew.bat assembleRelease -PnetsightBaseUrl=https://netsight.example.com
```

产物位置：

- 测试包：`app/build/outputs/apk/debug/app-debug.apk`
- 正式包：`app/build/outputs/apk/release/app-release.apk`

### 服务地址配置

在 `gradle.properties` 中修改 `netsightBaseUrl`，或在构建时通过 `-PnetsightBaseUrl=...` 覆盖。地址不要带结尾斜杠。

- 地址为 `https://` 时，正式包自动禁止明文 HTTP（`usesCleartextTraffic=false`）。
- 地址为 `http://` 时（仅测试环境）自动允许明文 HTTP；也可用 `-PnetsightAllowCleartext=true/false` 显式覆盖。

### 正式签名

未传入签名参数时，内部测试包使用 debug 签名。正式包建议使用独立 keystore：

```powershell
.\gradlew.bat assembleRelease `
  -PnetsightBaseUrl=https://netsight.example.com `
  -PnetsightKeystoreFile=D:/keys/netsight-release.jks `
  -PnetsightKeystorePassword=****** `
  -PnetsightKeyAlias=netsight `
  -PnetsightKeyPassword=******
```

keystore 与密码不要提交到仓库（已在 `.gitignore` 排除 `*.jks`）。

## 应用信息

- 应用名：NetSight运维
- 包名：`com.netsight.mobile`
- 版本：1.0.2（versionCode 3）
- minSdk 26（Android 8.0），targetSdk 34，compileSdk 35

## 分发

不上架应用商店，APK 直接内部安装或放到内网下载页分发。首次安装需允许「安装未知来源应用」。