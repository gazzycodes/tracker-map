// Signature-only stand-ins. Never shipped: the real app gets these from androidx on Google's Maven.
@file:Suppress("unused", "UNUSED_PARAMETER")
package androidx.activity

import android.app.Activity

open class ComponentActivity : Activity() {
    fun <I, O> registerForActivityResult(
        contract: androidx.activity.result.contract.ActivityResultContract<I, O>,
        callback: androidx.activity.result.ActivityResultCallback<O>,
    ): androidx.activity.result.ActivityResultLauncher<I> = TODO()
}

class SystemBarStyle private constructor() {
    companion object {
        @JvmStatic fun light(scrim: Int, darkScrim: Int): SystemBarStyle = TODO()
        @JvmStatic fun dark(scrim: Int): SystemBarStyle = TODO()
    }
}

fun ComponentActivity.enableEdgeToEdge(statusBarStyle: SystemBarStyle = TODO(), navigationBarStyle: SystemBarStyle = TODO()) {}
