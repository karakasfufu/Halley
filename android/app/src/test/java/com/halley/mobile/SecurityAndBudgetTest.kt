package com.halley.mobile

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecurityAndBudgetTest {
    @Test
    fun redactsApiKeysAndBearerTokens() {
        val text = "Incorrect API key provided: sk-proj-abc123DEF456ghi. Authorization: Bearer sk-live-XYZ987654"
        val safe = UserMessages.redact(text)
        assertFalse(safe.contains("sk-proj-abc123DEF456ghi"))
        assertFalse(safe.contains("XYZ987654"))
        assertTrue(safe.contains("[gizli]"))
    }

    @Test
    fun friendlyMessagesForNetworkFailures() {
        assertTrue(UserMessages.forException(java.net.UnknownHostException("x")).contains("İnternet"))
        assertTrue(UserMessages.forException(RateLimitedException("429")).contains("istek sınırı"))
    }

}
