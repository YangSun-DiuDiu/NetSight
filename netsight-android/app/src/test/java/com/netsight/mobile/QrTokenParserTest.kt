package com.netsight.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QrTokenParserTest {

    private val token = "v1.135.9f4UG-dBQFBan5m5AUzGqQ"

    @Test
    fun acceptsRawSignedToken() {
        assertEquals(token, QrTokenParser.extract(token))
        assertEquals(token, QrTokenParser.extract("  $token  "))
    }

    @Test
    fun acceptsScanUrlWithQueryToken() {
        assertEquals(token, QrTokenParser.extract("http://115.159.194.149/m/device-scan?t=$token"))
        assertEquals(token, QrTokenParser.extract("https://netsight.example.com/m/device-scan?from=admin&t=$token&x=1"))
    }

    @Test
    fun decodesUrlEncodedToken() {
        assertEquals(token, QrTokenParser.extract("https://netsight.example.com/m/device-scan?t=v1.135.9f4UG%2DdBQFBan5m5AUzGqQ"))
    }

    @Test
    fun rejectsInvalidOrArbitraryContent() {
        assertNull(QrTokenParser.extract("https://netsight.example.com/m/device-scan"))
        assertNull(QrTokenParser.extract("https://netsight.example.com/m/device-scan?t=abc"))
        assertNull(QrTokenParser.extract("https://evil.example.com/other?t=$token"))
        assertNull(QrTokenParser.extract("v2.135.9f4UG-dBQFBan5m5AUzGqQ"))
        assertNull(QrTokenParser.extract("https://example.com/device-scan?x=$token"))
        assertNull(QrTokenParser.extract(""))
    }
}