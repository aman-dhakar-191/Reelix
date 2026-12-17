package io.github.amandhakar.reelix.ui

import android.webkit.WebView
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

/**
 * Keeps the fetcher's WebView attached to the window (1 dp, invisible), so Chrome runs its
 * pages and timers at full speed instead of treating them as hidden.
 */
@Composable
fun HiddenWebView(webView: WebView) {
    AndroidView(factory = { webView }, modifier = Modifier.size(1.dp).alpha(0f))
}
