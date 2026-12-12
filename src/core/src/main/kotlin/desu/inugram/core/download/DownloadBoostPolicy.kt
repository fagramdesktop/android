package desu.inugram.core.download

/**
 * Pure download-boost policy and per-(account, DC) flood-wait backoff state.
 * Kept free of Android/Telegram dependencies so it can be unit-tested in InuCore.
 */
object DownloadBoostPolicy {
    const val MIN_BOOST_FILE_BYTES: Long = 10L * 1024L * 1024L
    const val STOCK_CONNECTIONS: Int = 2
    const val PREMIUM_CONNECTIONS: Int = 8
    const val STOCK_BUDGET_BYTES: Int = 2 * 1024 * 1024
    const val PREMIUM_BUDGET_BYTES: Int = 16 * 1024 * 1024
    const val BOOST_LEVEL_0_CONNECTIONS: Int = 8
    const val BOOST_LEVEL_0_BUDGET_BYTES: Int = 8 * 1024 * 1024
    const val BOOST_LEVEL_1_CONNECTIONS: Int = 4
    const val BOOST_LEVEL_1_BUDGET_BYTES: Int = 4 * 1024 * 1024
    const val DEFAULT_COOLDOWN_MS: Long = 10L * 60L * 1000L
    const val MAX_BACKOFF_LEVEL: Int = 2

    data class BoostOverride(
        val level: Int? = null,
        val connections: Int? = null,
        val budgetBytes: Int? = null,
    )

    data class EligibilityInput(
        val fasterDownloadsEnabled: Boolean,
        val genuinelyPremium: Boolean,
        val totalBytes: Long,
        val chunkSize: Int,
        val useDownloadByteBudget: Boolean,
        val forceSmallChunk: Boolean,
        val isStory: Boolean,
        val isStream: Boolean,
        val isStreaming: Boolean,
        val isCdn: Boolean,
        val isPreload: Boolean,
        val preloadPrefixSize: Int,
        val isEncrypted: Boolean,
    )

    data class DownloadParams(
        val connectionsCount: Int,
        val byteBudget: Int,
        val maxRequests: Int,
        val useNativeByteBudget: Boolean,
        val boosted: Boolean,
        val backoffLevel: Int,
    )

    fun isEligible(input: EligibilityInput): Boolean {
        return input.fasterDownloadsEnabled &&
            !input.genuinelyPremium &&
            input.useDownloadByteBudget &&
            input.totalBytes >= MIN_BOOST_FILE_BYTES &&
            input.chunkSize > 0 &&
            !input.forceSmallChunk &&
            !input.isStory &&
            !input.isStream &&
            !input.isStreaming &&
            !input.isCdn &&
            !input.isPreload &&
            input.preloadPrefixSize == 0 &&
            !input.isEncrypted
    }

    fun resolve(
        input: EligibilityInput,
        backoffLevel: Int,
        maxConnections: Int = PREMIUM_CONNECTIONS,
        override: BoostOverride? = null,
    ): DownloadParams {
        if (!input.useDownloadByteBudget || input.chunkSize <= 0) {
            return DownloadParams(
                connectionsCount = STOCK_CONNECTIONS,
                byteBudget = 0,
                maxRequests = 0,
                useNativeByteBudget = false,
                boosted = false,
                backoffLevel = 0,
            )
        }

        if (input.genuinelyPremium) {
            val conns = maxConnections.coerceAtLeast(STOCK_CONNECTIONS)
            return DownloadParams(
                connectionsCount = conns,
                byteBudget = PREMIUM_BUDGET_BYTES,
                maxRequests = maxOf(1, PREMIUM_BUDGET_BYTES / input.chunkSize),
                useNativeByteBudget = true,
                boosted = false,
                backoffLevel = 0,
            )
        }

        if (!isEligible(input)) {
            return DownloadParams(
                connectionsCount = STOCK_CONNECTIONS,
                byteBudget = STOCK_BUDGET_BYTES,
                maxRequests = maxOf(1, STOCK_BUDGET_BYTES / input.chunkSize),
                useNativeByteBudget = true,
                boosted = false,
                backoffLevel = 0,
            )
        }

        val clampedBackoff = backoffLevel.coerceIn(0, MAX_BACKOFF_LEVEL)
        val effectiveLevel = if (override?.level != null) {
            maxOf(override.level.coerceIn(0, MAX_BACKOFF_LEVEL), clampedBackoff)
        } else {
            clampedBackoff
        }

        val (conns, budget) = if (
            clampedBackoff == 0 &&
            (override?.connections != null || override?.budgetBytes != null)
        ) {
            val baseConns = when (effectiveLevel) {
                0 -> minOf(BOOST_LEVEL_0_CONNECTIONS, maxConnections)
                1 -> minOf(BOOST_LEVEL_1_CONNECTIONS, maxConnections)
                else -> STOCK_CONNECTIONS
            }
            val baseBudget = when (effectiveLevel) {
                0 -> BOOST_LEVEL_0_BUDGET_BYTES
                1 -> BOOST_LEVEL_1_BUDGET_BYTES
                else -> STOCK_BUDGET_BYTES
            }
            val overriddenConns = override.connections?.let { normalizeConnections(it, maxConnections) } ?: baseConns
            val overriddenBudget = override.budgetBytes?.let { normalizeBudgetBytes(it) } ?: baseBudget
            overriddenConns to overriddenBudget
        } else {
            when (effectiveLevel) {
                0 -> minOf(BOOST_LEVEL_0_CONNECTIONS, maxConnections) to BOOST_LEVEL_0_BUDGET_BYTES
                1 -> minOf(BOOST_LEVEL_1_CONNECTIONS, maxConnections) to BOOST_LEVEL_1_BUDGET_BYTES
                else -> STOCK_CONNECTIONS to STOCK_BUDGET_BYTES
            }
        }

        val boosted = budget > STOCK_BUDGET_BYTES || conns > STOCK_CONNECTIONS
        val useNativeBudget = budget <= STOCK_BUDGET_BYTES
        return DownloadParams(
            connectionsCount = conns,
            byteBudget = budget,
            maxRequests = maxOf(1, budget / input.chunkSize),
            useNativeByteBudget = useNativeBudget,
            boosted = boosted,
            backoffLevel = effectiveLevel,
        )
    }

    private fun normalizeConnections(requested: Int, maxConnections: Int): Int {
        val clamped = requested.coerceIn(STOCK_CONNECTIONS, maxOf(STOCK_CONNECTIONS, maxConnections))
        return when {
            clamped >= 8 && maxConnections >= 8 -> 8
            clamped >= 4 && maxConnections >= 4 -> 4
            else -> STOCK_CONNECTIONS
        }
    }

    private fun normalizeBudgetBytes(requestedBytes: Int): Int {
        val mib = 1024 * 1024
        return when {
            requestedBytes >= 8 * mib -> 8 * mib
            requestedBytes >= 4 * mib -> 4 * mib
            else -> STOCK_BUDGET_BYTES
        }
    }
}

class DownloadBoostBackoff(
    private val cooldownMs: Long = DownloadBoostPolicy.DEFAULT_COOLDOWN_MS,
) {
    private data class Key(val account: Int, val dcId: Int)
    private data class State(val level: Int, val lastFloodAtMs: Long)

    private val states = HashMap<Key, State>()

    @Synchronized
    fun currentLevel(account: Int, dcId: Int, nowMs: Long): Int {
        val key = Key(account, dcId)
        val state = states[key] ?: return 0
        if (nowMs - state.lastFloodAtMs >= cooldownMs) {
            states.remove(key)
            return 0
        }
        return state.level
    }

    @Synchronized
    fun recordFloodWait(account: Int, dcId: Int, nowMs: Long): Int {
        val current = currentLevel(account, dcId, nowMs)
        val next = minOf(current + 1, DownloadBoostPolicy.MAX_BACKOFF_LEVEL)
        states[Key(account, dcId)] = State(level = next, lastFloodAtMs = nowMs)
        return next
    }

    @Synchronized
    fun reset() {
        states.clear()
    }
}
