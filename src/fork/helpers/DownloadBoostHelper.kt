package desu.inugram.helpers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.SystemClock
import android.util.Log
import desu.inugram.InuConfig
import desu.inugram.core.download.DownloadBoostBackoff
import desu.inugram.core.download.DownloadBoostPolicy
import org.telegram.messenger.BuildConfig
import org.telegram.messenger.FileLoadOperation
import org.telegram.messenger.FileLoaderPriorityQueue
import org.telegram.tgnet.ConnectionsManager
import java.util.Locale

object DownloadBoostHelper {
    private const val TAG = "FABoost"
    private const val ACTION_DEBUG_OVERRIDE = "desu.inugram.FABOOST_OVERRIDE"

    private val backoff = DownloadBoostBackoff()
    @Volatile
    private var debugOverride: DownloadBoostPolicy.BoostOverride? = null
    private var receiverRegistered = false

    private val debugReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!BuildConfig.DEBUG || intent.action != ACTION_DEBUG_OVERRIDE) return
            if (intent.getBooleanExtra("clear", false)) {
                debugOverride = null
                backoff.reset()
                Log.d(TAG, "override cleared, backoff reset")
                return
            }
            val level = if (intent.hasExtra("level")) intent.getIntExtra("level", 0) else null
            val conns = if (intent.hasExtra("conns")) intent.getIntExtra("conns", 8) else null
            val budgetMb = if (intent.hasExtra("budget_mb")) intent.getIntExtra("budget_mb", 8) else null
            debugOverride = DownloadBoostPolicy.BoostOverride(
                level = level,
                connections = conns,
                budgetBytes = budgetMb?.let { it * 1024 * 1024 },
            )
            backoff.reset()
            Log.d(TAG, "override updated: level=$level conns=$conns budgetMb=$budgetMb")
        }
    }

    @JvmStatic
    fun registerDebugReceiver(context: Context) {
        if (!BuildConfig.DEBUG || receiverRegistered) return
        try {
            val filter = IntentFilter(ACTION_DEBUG_OVERRIDE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                context.registerReceiver(debugReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                context.registerReceiver(debugReceiver, filter)
            }
            receiverRegistered = true
        } catch (e: Exception) {
            Log.d(TAG, "failed to register debug receiver: ${e.message}")
        }
    }

    @JvmStatic
    fun resolveParams(
        account: Int,
        dcId: Int,
        genuinelyPremium: Boolean,
        totalBytes: Long,
        chunkSize: Int,
        useDownloadByteBudget: Boolean,
        forceSmallChunk: Boolean,
        isStory: Boolean,
        isStream: Boolean,
        isStreaming: Boolean,
        isCdn: Boolean,
        isPreload: Boolean,
        preloadPrefixSize: Int,
        isEncrypted: Boolean,
    ): DownloadBoostPolicy.DownloadParams {
        val input = DownloadBoostPolicy.EligibilityInput(
            fasterDownloadsEnabled = InuConfig.FASTER_DOWNLOADS.value,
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
        val level = backoff.currentLevel(account, dcId, SystemClock.elapsedRealtime())
        val override = if (BuildConfig.DEBUG) debugOverride else null
        val res = DownloadBoostPolicy.resolve(
            input = input,
            backoffLevel = level,
            maxConnections = ConnectionsManager.DownloadConnectionsCount,
            override = override,
        )
        if (BuildConfig.DEBUG && totalBytes >= DownloadBoostPolicy.MIN_BOOST_FILE_BYTES) {
            val sizeMb = totalBytes / (1024.0 * 1024.0)
            Log.d(
                TAG,
                String.format(
                    Locale.US,
                    "params dc=%d sizeMB=%.1f premium=%b boosted=%b level=%d chunkKiB=%d conns=%d maxReqs=%d nativeBudget=%b",
                    dcId,
                    sizeMb,
                    genuinelyPremium,
                    res.boosted,
                    res.backoffLevel,
                    chunkSize / 1024,
                    res.connectionsCount,
                    res.maxRequests,
                    res.useNativeByteBudget,
                ),
            )
        }
        return res
    }

    @JvmStatic
    fun onFloodWait(account: Int, dcId: Int): Int {
        val level = backoff.recordFloodWait(account, dcId, SystemClock.elapsedRealtime())
        if (BuildConfig.DEBUG) {
            Log.d(TAG, "flood_wait dc=$dcId account=$account newLevel=$level")
        }
        return level
    }

    @JvmStatic
    fun logComplete(dcId: Int, bytes: Long, startTimeMs: Long, boosted: Boolean, floodWaits: Int) {
        if (!BuildConfig.DEBUG || bytes < DownloadBoostPolicy.MIN_BOOST_FILE_BYTES || startTimeMs <= 0L) return
        val elapsedMs = maxOf(1L, System.currentTimeMillis() - startTimeMs)
        val avgMbps = (bytes * 8.0) / (elapsedMs * 1000.0)
        Log.d(
            TAG,
            String.format(
                Locale.US,
                "complete dc=%d bytes=%d elapsedMs=%d avgMbps=%.2f boosted=%b floodWaits=%d",
                dcId,
                bytes,
                elapsedMs,
                avgMbps,
                boosted,
                floodWaits,
            ),
        )
    }

    @JvmStatic
    fun shouldCapLargeQueue(operations: List<FileLoadOperation>): Boolean {
        if (!InuConfig.FASTER_DOWNLOADS.value) return false
        for (i in 0 until operations.size) {
            val op = operations[i]
            if (!op.isStory && !op.preFinished && op.inu_isBoostCandidate()) {
                return true
            }
        }
        return false
    }

    @JvmStatic
    fun hasActiveUserBoostedLarge(activeOps: List<FileLoadOperation>): Boolean {
        if (!InuConfig.FASTER_DOWNLOADS.value) return false
        for (i in 0 until activeOps.size) {
            val op = activeOps[i]
            if (!op.isStory &&
                !op.preFinished &&
                op.priority > FileLoaderPriorityQueue.PRIORITY_VALUE_LOW &&
                op.inu_isBoostCandidate()
            ) {
                return true
            }
        }
        return false
    }
}
