package com.sidvean.codevean.feature.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreWebViewSecurityTest {

    @Test
    fun shouldBlockCoreWebViewRequest_blocksExternalHttpAndHttps_andAllowsLocalOrigin() {
        assertFalse(shouldBlockCoreWebViewRequest("https://codevean.local/"))
        assertFalse(shouldBlockCoreWebViewRequest("https://codevean.local/diagram"))
        assertFalse(shouldBlockCoreWebViewRequest("data:text/html,<h1>ok</h1>"))
        assertFalse(shouldBlockCoreWebViewRequest("about:blank"))
        assertFalse(shouldBlockCoreWebViewRequest(null))

        assertTrue(shouldBlockCoreWebViewRequest("https://tracker.example.com/beacon.gif"))
        assertTrue(shouldBlockCoreWebViewRequest("http://tracker.example.com/pixel"))
        assertTrue(shouldBlockCoreWebViewRequest("http://codevean.local/"))
        assertTrue(shouldBlockCoreWebViewRequest("https://codevean.local.evil.example/leak"))
        assertTrue(shouldBlockCoreWebViewRequest("HTTPS://EVIL.EXAMPLE/fetch"))
    }
}
