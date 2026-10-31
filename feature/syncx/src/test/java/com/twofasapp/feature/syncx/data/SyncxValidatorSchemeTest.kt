package com.twofasapp.feature.syncx.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

// 地址栏 scheme 与 HTTPS 开关双向绑定，这里钉死两个纯函数的行为。
class SyncxValidatorSchemeTest {

    @Test
    fun readsExplicitSchemeFromUrl() {
        assertEquals(true, SyncxValidator.schemeOf("https://dav.example.com/dav"))
        assertEquals(false, SyncxValidator.schemeOf("http://dav.example.com/dav"))
        assertEquals(false, SyncxValidator.schemeOf("HTTP://dav.example.com/dav"))
        assertNull(SyncxValidator.schemeOf("dav.example.com/dav"))
    }

    @Test
    fun rewritesOnlyTheScheme() {
        assertEquals(
            "http://dav.example.com/dav",
            SyncxValidator.withScheme("https://dav.example.com/dav", false),
        )
        assertEquals(
            "https://s3.example.com",
            SyncxValidator.withScheme("http://s3.example.com", true),
        )
    }

    @Test
    fun writesSchemeIntoBareUrlAndKeepsConsistentInput() {
        assertEquals(
            "https://dav.example.com/dav",
            SyncxValidator.withScheme("dav.example.com/dav", true),
        )
        assertEquals(
            "https://dav.example.com/dav",
            SyncxValidator.withScheme("https://dav.example.com/dav", true),
        )
        assertEquals(
            "",
            SyncxValidator.withScheme("", false),
        )
    }
}
