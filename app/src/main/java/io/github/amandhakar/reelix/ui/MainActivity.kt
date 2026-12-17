package io.github.amandhakar.reelix.ui

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Size
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import io.github.amandhakar.reelix.R
import io.github.amandhakar.reelix.save.ReelSaver
import io.github.amandhakar.reelix.save.SavedReel
import io.github.amandhakar.reelix.ui.theme.ReelixTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private lateinit var webView: WebView
    private lateinit var controller: DownloadController
    private var resumes by mutableStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        webView = WebView(this)
        controller = DownloadController(applicationContext, webView, lifecycleScope)
        setContent { ReelixTheme { MainScreen(controller, webView, resumes) } }
    }

    override fun onResume() {
        super.onResume()
        // Reels saved from the share sheet while this screen was in the background.
        resumes++
    }

    override fun onDestroy() {
        webView.destroy()
        super.onDestroy()
    }
}

@Composable
private fun MainScreen(controller: DownloadController, webView: WebView, resumes: Int) {
    val context = LocalContext.current
    val saver = remember { ReelSaver(context.applicationContext) }
    var link by rememberSaveable { mutableStateOf("") }
    val saved by produceState(emptyList<SavedReel>(), controller.savedVersion, resumes) {
        value = withContext(Dispatchers.IO) { runCatching { saver.savedReels() }.getOrDefault(emptyList()) }
    }

    Scaffold { padding ->
        Box(Modifier.fillMaxSize()) {
            HiddenWebView(webView)
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                contentPadding = PaddingValues(
                    start = 16.dp, end = 16.dp,
                    top = padding.calculateTopPadding() + 16.dp,
                    bottom = padding.calculateBottomPadding() + 24.dp,
                ),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) { Header() }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    LinkCard(
                        link = link,
                        onLinkChange = { link = it },
                        busy = controller.isBusy,
                        onPaste = { clipboardText(context)?.let { link = it } },
                        onSave = { controller.start(link) },
                    )
                }
                if (controller.state != DownloadState.Idle) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                            DownloadPanel(
                                state = controller.state,
                                onRetry = { controller.start(it) },
                                onDone = { controller.reset(); link = "" },
                                modifier = Modifier.padding(20.dp),
                            )
                        }
                    }
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        if (saved.isEmpty()) "What you save shows up here." else "Saved",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
                    )
                }
                items(saved, key = { it.uri.toString() }) { reel -> SavedTile(reel) }
            }
        }
    }
}

@Composable
private fun Header() {
    Column(Modifier.padding(bottom = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(R.drawable.ic_reelix_mark), contentDescription = null, modifier = Modifier.size(36.dp))
            Spacer(Modifier.width(12.dp))
            Text(
                "Reelix",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            val context = LocalContext.current
            IconButton(onClick = { context.startActivity(Intent(context, SettingsActivity::class.java)) }) {
                Icon(Icons.Filled.Settings, contentDescription = "Settings")
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "In Instagram, tap Share on a reel or post and pick Reelix. Or paste its link here.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun LinkCard(
    link: String,
    onLinkChange: (String) -> Unit,
    busy: Boolean,
    onPaste: () -> Unit,
    onSave: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = link,
            onValueChange = onLinkChange,
            label = { Text("Reel link") },
            placeholder = { Text("https://www.instagram.com/reel/…") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onSave, enabled = link.isNotBlank() && !busy) { Text("Save") }
            TextButton(onClick = onPaste, enabled = !busy) { Text("Paste") }
        }
    }
}

@Composable
private fun SavedTile(reel: SavedReel) {
    val context = LocalContext.current
    val thumb by produceState<ImageBitmap?>(null, reel.uri) {
        value = withContext(Dispatchers.IO) {
            runCatching { context.contentResolver.loadThumbnail(reel.uri, Size(320, 568), null).asImageBitmap() }.getOrNull()
        }
    }
    Box(
        Modifier
            .aspectRatio(9f / 16f)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable { open(context, reel.uri) },
    ) {
        thumb?.let { Image(it, contentDescription = reel.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
    }
}

private fun clipboardText(context: Context): String? {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return null
    return clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
}
