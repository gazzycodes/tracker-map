package com.urujlabs.trackermap

import android.content.Context
import com.urujlabs.trackermap.core.rules.BlockingLevel

/**
 * Google Play build: monitoring and whole-app blocking only, because Play does not allow apps that
 * block other apps' ads. Pro features are meant to be sold with Google Play Billing.
 *
 * TODO(billing): add com.android.billingclient:billing-ktx, query the "pro" product, and return
 * true from [PlayEntitlements.has] once the purchase is acknowledged. Until then everything is unlocked
 * so the app can be tested end to end.
 */
object StoreConfig {
    val blockingLevel = BlockingLevel.APPS_ONLY
    fun entitlements(context: Context): Entitlements = PlayEntitlements(context)
}

class PlayEntitlements(context: Context) : Entitlements {
    private val sp = context.getSharedPreferences("entitlements", Context.MODE_PRIVATE)
    override fun has(f: Feature): Boolean = sp.getBoolean("pro", true)
}
