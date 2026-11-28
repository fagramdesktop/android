package desu.inugram.helpers.premium

import org.telegram.tgnet.TLRPC
import desu.inugram.InuConfig

object LocalPremiumHelper {

    @JvmStatic
    fun canShowPremiumFor(user: TLRPC.User?): Boolean =
        InuConfig.LOCAL_PREMIUM.value && user != null && user.self
}