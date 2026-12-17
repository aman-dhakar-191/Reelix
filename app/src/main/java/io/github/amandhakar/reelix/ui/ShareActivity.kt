package io.github.amandhakar.reelix.ui

import android.content.Intent
import android.os.Bundle
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.lifecycle.lifecycleScope
import io.github.amandhakar.reelix.R
import io.github.amandhakar.reelix.ui.theme.ReelixTheme

/** Opens over Instagram when a reel is shared to Reelix, saves it, and gets out of the way. */
class ShareActivity : ComponentActivity() {

    private lateinit var webView: WebView
    private lateinit var controller: DownloadController

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        webView = WebView(this)
        controller = DownloadController(applicationContext, webView, lifecycleScope)
        setContent {
            ReelixTheme {
                ShareSheet(controller, webView, onClose = { finish() })
            }
        }
        controller.start(sharedText(intent))
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        controller.start(sharedText(intent))
    }

    override fun onDestroy() {
        webView.destroy()
        super.onDestroy()
    }

    private fun sharedText(intent: Intent?): String? = when (intent?.action) {
        Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT) ?: intent.getStringExtra(Intent.EXTRA_SUBJECT)
        Intent.ACTION_VIEW -> intent.dataString
        else -> null
    }
}

@Composable
private fun ShareSheet(controller: DownloadController, webView: WebView, onClose: () -> Unit) {
    val state = controller.state
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.45f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                // Tapping outside closes once there's nothing left running.
                if (!controller.isBusy) onClose()
            },
        contentAlignment = Alignment.BottomCenter,
    ) {
        HiddenWebView(webView)
        Surface(
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier
                .fillMaxWidth()
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { },
        ) {
            Column(Modifier.navigationBarsPadding().padding(24.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(painterResource(R.drawable.ic_reelix_mark), contentDescription = null, modifier = Modifier.size(28.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("Reelix", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.size(16.dp))
                DownloadPanel(
                    state = state,
                    onRetry = { controller.start(it) },
                    onDone = onClose,
                )
            }
        }
    }
}
