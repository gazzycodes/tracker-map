@file:Suppress("unused", "UNUSED_PARAMETER")
package androidx.lifecycle.viewmodel.compose

import androidx.compose.runtime.Composable
import androidx.lifecycle.ViewModel

@Composable fun <VM : ViewModel> viewModel(key: String? = null, initializer: Any.() -> VM): VM = TODO()
