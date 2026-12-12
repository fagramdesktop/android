package desu.inugram.core.download

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DownloadBoostPolicyTest {
    private fun baseEligibleInput(
        fasterDownloadsEnabled: Boolean = true,
        genuinelyPremium: Boolean = false,
        totalBytes: Long = 50L * 1024L * 1024L,
        chunkSize: Int = 512 * 1024,
        useDownloadByteBudget: Boolean = true,
        forceSmallChunk: Boolean = false,
        isStory: Boolean = false,
        isStream: Boolean = false,
        isStreaming: Boolean = false,
        isCdn: Boolean = false,
        isPreload: Boolean = false,
        preloadPrefixSize: Int = 0,
        isEncrypted: Boolean = false,
    ) = DownloadBoostPolicy.EligibilityInput(
        fasterDownloadsEnabled = fasterDownloadsEnabled,
        genuinelyPremium = genuinelyPremium,
        totalBytes = totalBytes,
        chunkSize = chunkSize,
        useDownloadByteBudget = useDownloadByteBudget,
        forceSmallChunk = forceSmallChunk,
        isStory = isStory,
        isStream = isStream,
        isStreaming = isStreaming,
        isCdn = isCdn,
        isPreload = isPreload,
        preloadPrefixSize = preloadPrefixSize,
        isEncrypted = isEncrypted,
    )

    @Test
    fun non_premium_large_file_gets_8_connections_and_8_mib_budget_at_level_0() {
        val params = DownloadBoostPolicy.resolve(baseEligibleInput(), backoffLevel = 0)
        assertEquals(8, params.connectionsCount)
        assertEquals(8 * 1024 * 1024, params.byteBudget)
        assertEquals(16, params.maxRequests)
        assertFalse(params.useNativeByteBudget)
        assertTrue(params.boosted)
        assertEquals(0, params.backoffLevel)
    }

    @Test
    fun genuinely_premium_account_uses_stock_premium_params_without_boost() {
        val params = DownloadBoostPolicy.resolve(baseEligibleInput(genuinelyPremium = true), backoffLevel = 0)
        assertEquals(8, params.connectionsCount)
        assertEquals(16 * 1024 * 1024, params.byteBudget)
        assertEquals(32, params.maxRequests)
        assertTrue(params.useNativeByteBudget)
        assertFalse(params.boosted)
    }

    @Test
    fun local_premium_fake_on_free_account_still_uses_non_premium_boost_or_stock() {
        // When local-premium is enabled on a free account, genuinelyPremium remains false.
        val boosted = DownloadBoostPolicy.resolve(baseEligibleInput(genuinelyPremium = false), backoffLevel = 0)
        assertTrue(boosted.boosted)
        assertEquals(8 * 1024 * 1024, boosted.byteBudget)

        val stock = DownloadBoostPolicy.resolve(
            baseEligibleInput(fasterDownloadsEnabled = false, genuinelyPremium = false),
            backoffLevel = 0,
        )
        assertFalse(stock.boosted)
        assertEquals(2, stock.connectionsCount)
        assertEquals(2 * 1024 * 1024, stock.byteBudget)
        assertTrue(stock.useNativeByteBudget)
    }

    @Test
    fun disabled_toggle_returns_stock_non_premium_params() {
        val params = DownloadBoostPolicy.resolve(
            baseEligibleInput(fasterDownloadsEnabled = false, chunkSize = 128 * 1024),
            backoffLevel = 0,
        )
        assertEquals(2, params.connectionsCount)
        assertEquals(2 * 1024 * 1024, params.byteBudget)
        assertEquals(16, params.maxRequests)
        assertTrue(params.useNativeByteBudget)
        assertFalse(params.boosted)
    }

    @Test
    fun small_file_under_10_mib_is_not_boosted() {
        val params = DownloadBoostPolicy.resolve(
            baseEligibleInput(totalBytes = 9L * 1024L * 1024L, chunkSize = 32 * 1024),
            backoffLevel = 0,
        )
        assertEquals(2, params.connectionsCount)
        assertEquals(2 * 1024 * 1024, params.byteBudget)
        assertEquals(64, params.maxRequests)
        assertTrue(params.useNativeByteBudget)
        assertFalse(params.boosted)
    }

    @Test
    fun story_animation_stream_streaming_cdn_preload_and_encrypted_files_are_excluded() {
        assertFalse(DownloadBoostPolicy.isEligible(baseEligibleInput(isStory = true)))
        assertFalse(DownloadBoostPolicy.isEligible(baseEligibleInput(isStream = true)))
        assertFalse(DownloadBoostPolicy.isEligible(baseEligibleInput(isStreaming = true)))
        assertFalse(DownloadBoostPolicy.isEligible(baseEligibleInput(isCdn = true)))
        assertFalse(DownloadBoostPolicy.isEligible(baseEligibleInput(isPreload = true)))
        assertFalse(DownloadBoostPolicy.isEligible(baseEligibleInput(preloadPrefixSize = 512 * 1024)))
        assertFalse(DownloadBoostPolicy.isEligible(baseEligibleInput(isEncrypted = true)))
        assertFalse(DownloadBoostPolicy.isEligible(baseEligibleInput(forceSmallChunk = true)))
        assertFalse(DownloadBoostPolicy.isEligible(baseEligibleInput(useDownloadByteBudget = false)))
    }

    @Test
    fun flood_wait_transitions_from_level_0_to_level_1_then_stock_level_2() {
        val backoff = DownloadBoostBackoff(cooldownMs = 600_000L)
        assertEquals(0, backoff.currentLevel(account = 0, dcId = 2, nowMs = 1_000L))

        val level1 = backoff.recordFloodWait(account = 0, dcId = 2, nowMs = 1_000L)
        assertEquals(1, level1)
        val p1 = DownloadBoostPolicy.resolve(baseEligibleInput(), backoffLevel = level1)
        assertEquals(4, p1.connectionsCount)
        assertEquals(4 * 1024 * 1024, p1.byteBudget)
        assertEquals(8, p1.maxRequests)
        assertFalse(p1.useNativeByteBudget)
        assertTrue(p1.boosted)

        val level2 = backoff.recordFloodWait(account = 0, dcId = 2, nowMs = 2_000L)
        assertEquals(2, level2)
        val p2 = DownloadBoostPolicy.resolve(baseEligibleInput(), backoffLevel = level2)
        assertEquals(2, p2.connectionsCount)
        assertEquals(2 * 1024 * 1024, p2.byteBudget)
        assertEquals(4, p2.maxRequests)
        assertTrue(p2.useNativeByteBudget)
        assertFalse(p2.boosted)

        // Stays capped at level 2.
        assertEquals(2, backoff.recordFloodWait(account = 0, dcId = 2, nowMs = 3_000L))
    }

    @Test
    fun backoff_resets_to_level_0_after_10_minute_cooldown_expires() {
        val backoff = DownloadBoostBackoff(cooldownMs = 600_000L)
        backoff.recordFloodWait(account = 0, dcId = 4, nowMs = 10_000L)
        backoff.recordFloodWait(account = 0, dcId = 4, nowMs = 20_000L)
        assertEquals(2, backoff.currentLevel(account = 0, dcId = 4, nowMs = 619_999L))
        assertEquals(0, backoff.currentLevel(account = 0, dcId = 4, nowMs = 620_000L))
    }

    @Test
    fun backoff_is_isolated_per_account_and_datacenter() {
        val backoff = DownloadBoostBackoff(cooldownMs = 600_000L)
        backoff.recordFloodWait(account = 0, dcId = 2, nowMs = 1_000L)
        assertEquals(1, backoff.currentLevel(account = 0, dcId = 2, nowMs = 1_000L))
        assertEquals(0, backoff.currentLevel(account = 0, dcId = 5, nowMs = 1_000L))
        assertEquals(0, backoff.currentLevel(account = 1, dcId = 2, nowMs = 1_000L))
    }

    @Test
    fun debug_override_adjusts_connections_and_budget_and_still_backs_off_on_flood() {
        val custom = DownloadBoostPolicy.BoostOverride(
            connections = 4,
            budgetBytes = 8 * 1024 * 1024,
        )
        val p0 = DownloadBoostPolicy.resolve(baseEligibleInput(), backoffLevel = 0, override = custom)
        assertEquals(4, p0.connectionsCount)
        assertEquals(8 * 1024 * 1024, p0.byteBudget)
        assertEquals(16, p0.maxRequests)
        assertFalse(p0.useNativeByteBudget)
        assertTrue(p0.boosted)

        val p1 = DownloadBoostPolicy.resolve(baseEligibleInput(), backoffLevel = 1, override = custom)
        assertEquals(4, p1.connectionsCount)
        assertEquals(4 * 1024 * 1024, p1.byteBudget)
        assertEquals(1, p1.backoffLevel)

        val p2 = DownloadBoostPolicy.resolve(baseEligibleInput(), backoffLevel = 2, override = custom)
        assertEquals(2, p2.connectionsCount)
        assertEquals(2 * 1024 * 1024, p2.byteBudget)
        assertTrue(p2.useNativeByteBudget)
        assertFalse(p2.boosted)
    }
}
