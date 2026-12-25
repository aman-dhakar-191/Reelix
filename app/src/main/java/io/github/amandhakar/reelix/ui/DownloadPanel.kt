package io.github.amandhakar.reelix.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** What's happening with the current reel: progress, the saved result, or what went wrong. */
@Composable
fun DownloadPanel(
    state: DownloadState,
    onRetry: (String?) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    doneLabel: String = "Done",
) {
    val context = LocalContext.current
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (state) {
            DownloadState.Idle -> Unit
            is DownloadState.Working -> {
                Text(state.step, style = MaterialTheme.typography.titleMedium)
                val progress = state.progress
                if (progress == null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                }
            }
            is DownloadState.Saved -> {
                val photos = state.uris.count { isPhoto(context, it) }
                val videos = state.uris.size - photos
                val title = when {
                    state.songAdded -> "Added this post's song"
                    state.alreadyHad -> "You already saved this post"
                    state.uris.size > 1 || state.song != null -> "Saved " + listOfNotNull(
                        countOf(photos, "photo"),
                        countOf(videos, "video"),
                        "the song".takeIf { state.song != null },
                    ).joinToString(" and ")
                    else -> "Saved to your gallery"
                }
                val where = listOfNotNull(
                    if (videos > 0) "Movies/Reelix" else null,
                    if (photos > 0) "Pictures/Reelix" else null,
                ).joinToString(" and ")
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    listOfNotNull(
                        state.username?.let { "From @$it." },
                        "It's in $where.",
                        "The song is in Music/Reelix.".takeIf { state.song != null },
                        "Instagram didn't share the song file.".takeIf { state.songMissing },
                    ).joinToString(" "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { open(context, state.uris.first()) }) { Text("Open") }
                    OutlinedButton(onClick = { share(context, state.uris) }) { Text("Share") }
                    TextButton(onClick = onDone) { Text(doneLabel) }
                }
            }
            is DownloadState.Failed -> {
                Text("Couldn't save it", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(state.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.text != null) Button(onClick = { onRetry(state.text) }) { Text("Try again") }
                    TextButton(onClick = onDone) { Text(doneLabel) }
                }
            }
        }
    }
}

private fun countOf(n: Int, noun: String): String? = when (n) {
    0 -> null
    1 -> "1 $noun"
    else -> "$n ${noun}s"
}

private fun isPhoto(context: android.content.Context, uri: Uri): Boolean =
    runCatching { context.contentResolver.getType(uri) }.getOrNull()?.startsWith("image/") == true

private fun typeOf(context: android.content.Context, uris: List<Uri>): String {
    val types = uris.mapNotNull { runCatching { context.contentResolver.getType(it) }.getOrNull() }.toSet()
    return when {
        types.size == 1 -> types.first()
        types.all { it.startsWith("image/") } -> "image/*"
        types.all { it.startsWith("video/") } -> "video/*"
        else -> "*/*"
    }
}

fun open(context: android.content.Context, uri: Uri) {
    val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, typeOf(context, listOf(uri)))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}

fun share(context: android.content.Context, uris: List<Uri>) {
    val intent = if (uris.size == 1) {
        Intent(Intent.ACTION_SEND).setType(typeOf(context, uris)).putExtra(Intent.EXTRA_STREAM, uris.first())
    } else {
        Intent(Intent.ACTION_SEND_MULTIPLE).setType(typeOf(context, uris))
            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
    }.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    runCatching {
        context.startActivity(Intent.createChooser(intent, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

