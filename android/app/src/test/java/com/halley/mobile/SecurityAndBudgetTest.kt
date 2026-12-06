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

    @Test
    fun budgetRuleStopsBeforeExceedingMonthlyLimit() {
        assertTrue(AiBudget.canAfford(spentUsd = 1.0, nextWorstCaseUsd = 0.01, budgetUsd = 10.0))
        assertFalse(AiBudget.canAfford(spentUsd = 9.995, nextWorstCaseUsd = 0.01, budgetUsd = 10.0))
        assertFalse(AiBudget.canAfford(spentUsd = 0.0, nextWorstCaseUsd = 0.001, budgetUsd = 0.0))
    }

    @Test
    fun costEstimatesUseConfiguredPrices() {
        assertEquals(0.25 + 2.0, OpenAiNewsAnalyzer.estimateUsd(1_000_000, 1_000_000), 1e-9)
        assertTrue(OpenAiNewsAnalyzer.worstCaseUsd(3000) > OpenAiNewsAnalyzer.estimateUsd(0, OpenAiNewsAnalyzer.MAX_OUTPUT_TOKENS) - 1e-12)
    }
}
