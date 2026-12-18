package com.netsight.mobile

import java.net.URI
import java.net.URLDecoder

/**
 * 设备二维码内容解析：只接受签名令牌本身，或带 t 查询参数的 http/https 链接。
 * 解析结果只返回令牌，调用方必须使用固定 BASE_URL 重新拼装核验地址。
 */
object QrTokenParser {
    private val TOKEN_REGEX = Regex("^v1\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+$")

    fun extract(raw: String): String? {
        val text = raw.trim()
        if (TOKEN_REGEX.matches(text)) return text
        return try {
            val uri = URI(text)
            val scheme = uri.scheme?.lowercase()
            if (scheme == "http" || scheme == "https") {
                val path = uri.path?.trimEnd('/').orEmpty()
                if (!path.endsWith("/m/device-scan")) return null
                val token = queryParam(uri.rawQuery, "t")?.trim()
                if (token != null && TOKEN_REGEX.matches(token)) token else null
            } else {
                null
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun queryParam(rawQuery: String?, name: String): String? {
        if (rawQuery.isNullOrBlank()) return null
        for (pair in rawQuery.split('&')) {
            val index = pair.indexOf('=')
            val rawKey = if (index >= 0) pair.substring(0, index) else pair
            val key = URLDecoder.decode(rawKey, "UTF-8")
            if (key == name) {
                val rawValue = if (index >= 0) pair.substring(index + 1) else ""
                return URLDecoder.decode(rawValue, "UTF-8")
            }
        }
        return null
    }
}