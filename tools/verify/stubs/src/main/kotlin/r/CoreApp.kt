@file:Suppress("unused", "UNUSED_PARAMETER")
package androidx.core.app

import android.content.Context

class NotificationManagerCompat private constructor() {
    fun areNotificationsEnabled(): Boolean = TODO()
    companion object { @JvmStatic fun from(context: Context): NotificationManagerCompat = TODO() }
}
