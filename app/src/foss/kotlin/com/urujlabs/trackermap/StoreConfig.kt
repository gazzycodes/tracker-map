package com.urujlabs.trackermap

import android.content.Context
import com.urujlabs.trackermap.core.rules.BlockingLevel

/** GitHub / F-Droid build: free and open source, every feature on, full tracker blocking. */
object StoreConfig {
    val blockingLevel = BlockingLevel.FULL
    fun entitlements(@Suppress("UNUSED_PARAMETER") context: Context): Entitlements = AllUnlocked
}
