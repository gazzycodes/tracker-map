@file:Suppress("unused", "UNUSED_PARAMETER")
package androidx.activity.compose

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionContext

fun ComponentActivity.setContent(parent: CompositionContext? = null, content: @Composable () -> Unit) {}

@Composable fun BackHandler(enabled: Boolean = true, onBack: () -> Unit) {}

/** Does nothing when launched, so the screens that ask for a permission can still be drawn on a desktop. */
class ManagedActivityResultLauncher<I, O> : androidx.activity.result.ActivityResultLauncher<I>() { override fun launch(input: I) {} }

@Composable fun <I, O> rememberLauncherForActivityResult(
    contract: androidx.activity.result.contract.ActivityResultContract<I, O>, onResult: (O) -> Unit,
): ManagedActivityResultLauncher<I, O> = ManagedActivityResultLauncher()
