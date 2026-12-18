package com.netsight.mobile

import android.content.pm.ActivityInfo
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import com.journeyapps.barcodescanner.CaptureActivity

/**
 * 竖屏扫码页：覆盖 ZXing 默认 CaptureActivity 的 sensorLandscape 方向，
 * 并在左上角增加显式关闭按钮，避免用户找不到退出入口。
 */
class PortraitCaptureActivity : CaptureActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        addCloseButton()
    }

    private fun addCloseButton() {
        val density = resources.displayMetrics.density
        val size = (48 * density).toInt()
        val margin = (16 * density).toInt()
        val padding = (13 * density).toInt()

        val button = ImageButton(this).apply {
            contentDescription = getString(R.string.scan_close)
            setImageResource(R.drawable.ic_close)
            setBackgroundResource(R.drawable.bg_scan_close)
            scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
            setPadding(padding, padding, padding, padding)
            setOnClickListener { finish() }
        }

        val params = FrameLayout.LayoutParams(size, size, Gravity.TOP or Gravity.START).apply {
            setMargins(margin, margin, margin, margin)
        }
        val content = findViewById<ViewGroup>(android.R.id.content)
        content?.addView(button, params)
    }
}