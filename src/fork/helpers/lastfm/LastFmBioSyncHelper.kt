package desu.inugram.helpers.lastfm

import android.text.TextUtils
import android.util.Log
import android.util.SparseArray
import desu.inugram.core.lastfm.LastFmCore
import org.telegram.messenger.AndroidUtilities
import org.telegram.messenger.MessagesController
import org.telegram.messenger.MessagesStorage
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.UserConfig
import org.telegram.tgnet.ConnectionsManager
import org.telegram.tgnet.TLRPC
import org.telegram.tgnet.tl.TL_account

object LastFmBioSyncHelper {

    private const val TAG = "FAgramLastFm"
    private const val DEBOUNCE_MS = 1000L

    private val syncRunnables = SparseArray<Runnable>()
    private val pendingObservers = SparseArray<NotificationCenter.NotificationCenterDelegate>()

    /**
     * Called when the username setting changes.
     * Trailing-edge debounce with 1000ms delay per account.
     */
    @JvmStatic
    fun onUsernameChanged(account: Int = UserConfig.selectedAccount) {
        Log.d(TAG, "onUsernameChanged(account=$account)")
        val existing = syncRunnables.get(account)
        if (existing != null) {
            AndroidUtilities.cancelRunOnUIThread(existing)
        }
        val runnable = Runnable {
            syncRunnables.remove(account)
            syncNow(account)
        }
        syncRunnables.put(account, runnable)
        AndroidUtilities.runOnUIThread(runnable, DEBOUNCE_MS)
    }

    /**
     * Called when the "Show on my profile" toggle flips.
     * Executes immediately without debounce.
     */
    @JvmStatic
    fun onShowOnProfileToggled(account: Int = UserConfig.selectedAccount) {
        Log.d(TAG, "onShowOnProfileToggled(account=$account)")
        val existing = syncRunnables.get(account)
        if (existing != null) {
            AndroidUtilities.cancelRunOnUIThread(existing)
            syncRunnables.remove(account)
        }
        syncNow(account)
    }

    fun cleanBio(bio: String?): String = LastFmCore.cleanBio(bio)

    fun computeTargetBio(currentBio: String, username: String, showOnProfile: Boolean, limit: Int): String =
        LastFmCore.computeTargetBio(currentBio, username, showOnProfile, limit)

    private fun ensureUserFullAndRetry(account: Int, clientUserId: Long) {
        val messagesController = MessagesController.getInstance(account)
        val selfUser = UserConfig.getInstance(account).currentUser ?: messagesController.getUser(clientUserId)
        if (selfUser == null) {
            Log.w(TAG, "syncNow: cannot loadFullUser, selfUser is null for account=$account")
            return
        }
        val nc = NotificationCenter.getInstance(account)
        if (pendingObservers.get(account) == null) {
            val delegate = object : NotificationCenter.NotificationCenterDelegate {
                override fun didReceivedNotification(id: Int, acc: Int, vararg args: Any?) {
                    if (id == NotificationCenter.userInfoDidLoad && args.isNotEmpty() && (args[0] as? Long) == clientUserId) {
                        nc.removeObserver(this, NotificationCenter.userInfoDidLoad)
                        pendingObservers.remove(account)
                        Log.d(TAG, "userInfoDidLoad received for self account=$account; retrying bio sync")
                        syncNow(account)
                    }
                }
            }
            pendingObservers.put(account, delegate)
            nc.addObserver(delegate, NotificationCenter.userInfoDidLoad)
        }
        Log.d(TAG, "syncNow: userFull null for account=$account, requesting loadFullUser")
        messagesController.loadFullUser(selfUser, 0, true)
    }

    @JvmStatic
    fun syncNow(account: Int = UserConfig.selectedAccount) {
        val clientUserId = UserConfig.getInstance(account).clientUserId
        if (clientUserId == 0L) {
            Log.d(TAG, "syncNow skipped: clientUserId=0 for account=$account")
            return
        }

        val messagesController = MessagesController.getInstance(account)
        val userFull = messagesController.getUserFull(clientUserId)
        if (userFull == null) {
            ensureUserFullAndRetry(account, clientUserId)
            return
        }
        val currentBio = userFull.about ?: ""

        val username = LastFmStorage.getUsername(account)
        val showOnProfile = LastFmStorage.isShowOnProfile(account)
        val limit = messagesController.aboutLimit

        val targetBio = computeTargetBio(currentBio, username, showOnProfile, limit)
        if (TextUtils.equals(currentBio, targetBio)) {
            Log.d(TAG, "syncNow: bio already up to date for account=$account show=$showOnProfile user=$username")
            return
        }

        val req = TL_account.updateProfile().apply {
            about = targetBio
            flags = flags or 4
        }

        Log.d(TAG, "syncNow: sending TL_account.updateProfile account=$account show=$showOnProfile user=$username targetLen=${targetBio.length}")
        ConnectionsManager.getInstance(account).sendRequest(req) { response, error ->
            if (error == null && response is TLRPC.User) {
                Log.d(TAG, "syncNow: updateProfile succeeded for account=$account")
                AndroidUtilities.runOnUIThread {
                    userFull.about = targetBio
                    NotificationCenter.getInstance(account).postNotificationName(
                        NotificationCenter.userInfoDidLoad, response.id, userFull
                    )
                    val users = arrayListOf(response)
                    messagesController.putUsers(users, false)
                    MessagesStorage.getInstance(account).putUsersAndChats(users, null, true, true)
                }
            } else {
                Log.w(TAG, "syncNow: updateProfile failed account=$account code=${error?.code} text=${error?.text}")
            }
        }
    }
}
