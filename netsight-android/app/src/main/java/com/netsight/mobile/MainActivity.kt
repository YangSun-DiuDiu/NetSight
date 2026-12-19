package com.netsight.mobile

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.netsight.mobile.databinding.ActivityMainBinding
import java.net.URLEncoder

/**
 * NetSight 运维 App 唯一页面：
 * 1. 使用 WebView 加载 netsight业务平台现有 H5 移动端页面（登录、工作台、工单、点检、扫码核验等）；
 * 2. 右下角原生扫码按钮调起 ZXing 扫码，只从二维码中提取设备签名令牌 t，
 *    再强制加载配置的 BASE_URL/m/device-scan?t=...，不直接打开二维码里的任意链接。
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    private val baseUrl: String = BuildConfig.BASE_URL.trimEnd('/')
    private val baseHost: String = Uri.parse(baseUrl).host?.lowercase().orEmpty()
    private val homeUrl: String = "$baseUrl/m/home"

    private var lastUrl: String = homeUrl
    private var pendingFileCallback: ValueCallback<Array<Uri>>? = null

    /**
     * 监听 Vue history 路由变化并回传 pathname，用于控制原生扫码按钮只在「我的工单」显示。
     */
    private inner class RouteBridge {
        @JavascriptInterface
        fun onRouteChanged(path: String?) {
            runOnUiThread { applyScanButtonVisibility(path) }
        }
    }

    private val routeObserverJs = """
        (function() {
          function notify() {
            try {
              if (window.NetSightAndroid && window.NetSightAndroid.onRouteChanged) {
                window.NetSightAndroid.onRouteChanged(window.location.pathname || '');
              }
            } catch (e) {}
          }
          if (window.__netsightRouteObserverInstalled) {
            notify();
            return;
          }
          window.__netsightRouteObserverInstalled = true;
          ['pushState', 'replaceState'].forEach(function(name) {
            var original = history[name];
            if (typeof original === 'function') {
              history[name] = function() {
                var result = original.apply(this, arguments);
                notify();
                return result;
              };
            }
          });
          window.addEventListener('popstate', notify);
          window.addEventListener('hashchange', notify);
          notify();
        })();
    """.trimIndent()

    private val scanLauncher = registerForActivityResult(ScanContract()) { result ->
        val contents = result.contents
        if (!contents.isNullOrBlank()) {
            handleScanResult(contents)
        }
    }

    private val cameraPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                launchScanner()
            } else {
                Toast.makeText(this, R.string.camera_permission_denied, Toast.LENGTH_SHORT).show()
            }
        }

    private val fileChooserLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val callback = pendingFileCallback
            pendingFileCallback = null
            if (callback == null) return@registerForActivityResult

            val data = result.data
            val uris: Array<Uri>? = when {
                result.resultCode != RESULT_OK || data == null -> null
                data.clipData != null -> {
                    val clip = data.clipData!!
                    Array(clip.itemCount) { index -> clip.getItemAt(index).uri }
                }
                data.data != null -> arrayOf(data.data!!)
                else -> null
            }
            callback.onReceiveValue(uris)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        if (BuildConfig.DEBUG) {
            WebView.setWebContentsDebuggingEnabled(true)
        }

        initWebView()
        binding.retryButton.setOnClickListener { retryLoad() }
        binding.scanButton.setOnClickListener { requestCameraAndScan() }

        if (savedInstanceState == null) {
            binding.webView.loadUrl(homeUrl)
        } else {
            binding.webView.restoreState(savedInstanceState)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun initWebView() {
        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(binding.webView, true)
        }

        binding.webView.setBackgroundColor(android.graphics.Color.WHITE)
        binding.webView.overScrollMode = View.OVER_SCROLL_NEVER
        binding.webView.addJavascriptInterface(RouteBridge(), "NetSightAndroid")
        binding.scanButton.visibility = View.GONE

        with(binding.webView.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            loadsImagesAutomatically = true
            useWideViewPort = true
            loadWithOverviewMode = true
            allowFileAccess = false
            allowContentAccess = true
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            userAgentString = "$userAgentString NetSightAndroid/${BuildConfig.VERSION_NAME}"
        }

        binding.webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                return handleUrl(request.url.toString())
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                if (!url.isNullOrBlank()) lastUrl = url
                binding.progressBar.visibility = View.VISIBLE
                binding.errorLayout.visibility = View.GONE
                binding.scanButton.visibility = View.GONE
            }

            override fun onPageFinished(view: WebView, url: String?) {
                binding.progressBar.visibility = View.GONE
                applyScanButtonVisibility(pathOf(url))
                view.evaluateJavascript(routeObserverJs, null)
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError
            ) {
                if (request.isForMainFrame) {
                    showLoadError()
                }
            }

            override fun onReceivedHttpError(
                view: WebView,
                request: WebResourceRequest,
                errorResponse: WebResourceResponse
            ) {
                if (request.isForMainFrame && errorResponse.statusCode >= 400) {
                    showLoadError()
                }
            }

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: android.net.http.SslError) {
                // 安全要求：证书错误一律中止，绝不 proceed。
                handler.cancel()
                showLoadError()
            }
        }

        binding.webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                if (newProgress >= 100) {
                    binding.progressBar.visibility = View.GONE
                } else {
                    binding.progressBar.visibility = View.VISIBLE
                }
            }

            override fun onShowFileChooser(
                webView: WebView,
                filePathCallback: ValueCallback<Array<Uri>>,
                fileChooserParams: FileChooserParams
            ): Boolean {
                // 取消上一个未完成的回调，避免回调泄漏/悬挂。
                pendingFileCallback?.onReceiveValue(null)
                pendingFileCallback = filePathCallback

                val intent = try {
                    fileChooserParams.createIntent()
                } catch (e: Exception) {
                    Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "image/*"
                    }
                }
                if (intent.type.isNullOrBlank()) intent.type = "image/*"
                if (fileChooserParams.mode == FileChooserParams.MODE_OPEN_MULTIPLE) {
                    intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                }
                val chooser = Intent.createChooser(intent, getString(R.string.file_chooser_title))
                return try {
                    fileChooserLauncher.launch(chooser)
                    true
                } catch (e: Exception) {
                    pendingFileCallback = null
                    filePathCallback.onReceiveValue(null)
                    false
                }
            }
        }
    }

    /**
     * 原生扫码按钮显示控制：仅 /m/orders 显示，其他页面隐藏。
     */
    private fun applyScanButtonVisibility(path: String?) {
        binding.scanButton.visibility = if (ScanButtonRoutePolicy.shouldShow(path)) View.VISIBLE else View.GONE
    }

    private fun pathOf(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val uri = Uri.parse(url)
        val host = uri.host?.lowercase()
        if (host != null && host != baseHost) return null
        return uri.path
    }

    /**
     * 同源 http/https 留在 WebView；其他链接交给系统浏览器/拨号/短信；未知协议直接拦截。
     */
    private fun handleUrl(url: String): Boolean {
        val uri = Uri.parse(url)
        val scheme = uri.scheme?.lowercase()
        if (scheme == "about") return false
        if ((scheme == "http" || scheme == "https") && uri.host?.lowercase() == baseHost) {
            return false
        }
        when (scheme) {
            "http", "https", "tel", "mailto", "sms" -> {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, uri))
                } catch (e: ActivityNotFoundException) {
                    Toast.makeText(this, R.string.external_link_unavailable, Toast.LENGTH_SHORT).show()
                }
            }
            else -> {
                // 不支持的自定义协议（如 weixin://）留在 App 内不处理。
            }
        }
        return true
    }

    private fun requestCameraAndScan() {
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) {
            launchScanner()
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun launchScanner() {
        val options = ScanOptions().apply {
            setCaptureActivity(PortraitCaptureActivity::class.java)
            setPrompt(getString(R.string.scan_prompt))
            setBeepEnabled(true)
            setOrientationLocked(true)
            setBarcodeImageEnabled(false)
        }
        scanLauncher.launch(options)
    }

    /**
     * 二维码内容可能是：
     * 1) 签名令牌明文：v1.<deviceId>.<signature>
     * 2) 完整 URL：<origin>/m/device-scan?t=v1.<deviceId>.<signature>
     * 只提取令牌，校验格式后固定拼接到当前 App 配置的 BASE_URL。
     */
    private fun handleScanResult(raw: String) {
        val token = QrTokenParser.extract(raw)
        if (token == null) {
            Toast.makeText(this, R.string.scan_invalid, Toast.LENGTH_SHORT).show()
            return
        }
        val target = "$baseUrl/m/device-scan?t=" + URLEncoder.encode(token, "UTF-8")
        binding.errorLayout.visibility = View.GONE
        binding.webView.loadUrl(target)
    }

    private fun retryLoad() {
        binding.errorLayout.visibility = View.GONE
        binding.progressBar.visibility = View.VISIBLE
        binding.webView.loadUrl(lastUrl)
    }

    private fun showLoadError() {
        binding.progressBar.visibility = View.GONE
        binding.errorLayout.visibility = View.VISIBLE
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        binding.webView.saveState(outState)
    }

    override fun onResume() {
        super.onResume()
        binding.webView.onResume()
    }

    override fun onPause() {
        CookieManager.getInstance().flush()
        binding.webView.onPause()
        super.onPause()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (binding.webView.canGoBack()) {
            binding.webView.goBack()
        } else {
            super.onBackPressed()
        }
    }

    override fun onDestroy() {
        pendingFileCallback?.onReceiveValue(null)
        pendingFileCallback = null
        binding.webView.destroy()
        super.onDestroy()
    }
}