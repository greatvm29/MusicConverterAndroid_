package com.musicconverter.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    sharedUrl: String?,
    onSharedUrlConsumed: () -> Unit
) {
    val context = LocalContext.current
    val state by Converter.state.collectAsState()

    var url by rememberSaveable { mutableStateOf("") }
    var menuOpen by remember { mutableStateOf(false) }

    // A link shared from the YouTube app fills the field and starts extraction.
    LaunchedEffect(sharedUrl) {
        if (sharedUrl != null) {
            url = sharedUrl
            onSharedUrlConsumed()
            Converter.extract(context, sharedUrl)
        }
    }

    fun beginConversion() {
        Converter.convert(context)
        ConversionService.start(context)
    }

    // Android 13+ needs a runtime permission to show the progress notification.
    // Conversion works either way; this only affects whether the notification is visible.
    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { beginConversion() }

    fun onStartClicked() {
        val needsPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        if (needsPermission) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            beginConversion()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Music Playlist Converter") },
                actions = {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = "More")
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("Update yt-dlp") },
                            enabled = !state.busy,
                            onClick = {
                                menuOpen = false
                                Converter.updateEngine(context)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Reset history") },
                            enabled = !state.busy,
                            onClick = {
                                menuOpen = false
                                Converter.resetHistory(context)
                            }
                        )
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .padding(horizontal = 16.dp)
                .fillMaxSize()
        ) {
            Text(
                "Extract and convert YouTube playlists into MP3 files.",
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(Modifier.height(12.dp))

            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                label = { Text("YouTube playlist URL") },
                singleLine = true,
                enabled = !state.busy,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = { Converter.extract(context, url) },
                enabled = !state.busy,
                modifier = Modifier.fillMaxWidth()
            ) { Text("Extract Playlist") }

            Spacer(Modifier.height(16.dp))
            Text(
                if (state.songs.isEmpty()) "Playlist Songs" else "Playlist Songs (${state.songs.size})",
                style = MaterialTheme.typography.titleMedium
            )
            Spacer(Modifier.height(4.dp))

            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
                itemsIndexed(state.songs, key = { index, item -> "$index-${item.song.url}" }) { _, item ->
                    SongRow(item)
                    HorizontalDivider()
                }
            }

            Spacer(Modifier.height(12.dp))
            Text(state.progressLabel, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(6.dp))

            when (state.phase) {
                Phase.EXTRACTING, Phase.UPDATING ->
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                else -> {
                    val total = state.songs.size
                    val partial = if (state.phase == Phase.CONVERTING) state.currentSongProgress / 100f else 0f
                    val fraction =
                        if (total == 0) 0f else ((state.doneCount + partial) / total).coerceIn(0f, 1f)
                    LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                }
            }

            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (state.phase == Phase.CONVERTING) {
                    Button(onClick = { Converter.cancel() }) { Text("Stop") }
                } else {
                    Button(
                        onClick = { onStartClicked() },
                        enabled = !state.busy && state.songs.isNotEmpty()
                    ) { Text("Start Conversion") }
                }
                OutlinedButton(onClick = { openMusicFolder(context) }) { Text("Open Folder") }
                Spacer(Modifier.weight(1f))
                TextButton(
                    onClick = {
                        url = ""
                        Converter.clear(context)
                    },
                    enabled = !state.busy
                ) { Text("Clear") }
            }

            Spacer(Modifier.height(4.dp))
            Text(
                state.statusText,
                style = MaterialTheme.typography.bodySmall,
                color = if (state.statusIsError) MaterialTheme.colorScheme.error else Color(0xFF2E7D32)
            )
            Spacer(Modifier.height(8.dp))
        }
    }

    state.summary?.let { s ->
        AlertDialog(
            onDismissRequest = { Converter.dismissSummary() },
            title = { Text(if (s.stopped) "Conversion Stopped" else "Conversion Summary") },
            text = {
                Text(
                    "Total: ${s.total}\nCompleted: ${s.completed}\nFailed: ${s.failed}\nSkipped: ${s.skipped}\n\n" +
                        "Saved to Music/${MusicLibrary.FOLDER_NAME}"
                )
            },
            confirmButton = { TextButton(onClick = { Converter.dismissSummary() }) { Text("OK") } }
        )
    }

    state.dialog?.let { d ->
        AlertDialog(
            onDismissRequest = { Converter.dismissDialog() },
            title = { Text(d.title) },
            text = { Text(d.message) },
            confirmButton = { TextButton(onClick = { Converter.dismissDialog() }) { Text("OK") } }
        )
    }
}

@Composable
private fun SongRow(item: SongItem) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(item.song.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                item.song.artist,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (item.status == SongStatus.FAILED && !item.error.isNullOrBlank()) {
                Text(
                    item.error,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(
            item.status.label,
            style = MaterialTheme.typography.labelMedium,
            color = when (item.status) {
                SongStatus.COMPLETED -> Color(0xFF2E7D32)
                SongStatus.FAILED -> MaterialTheme.colorScheme.error
                SongStatus.CONVERTING -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
        )
    }
}

/** ui.py: open_downloads - opens Music/MusicConverter in the system file manager. */
private fun openMusicFolder(context: Context) {
    try {
        val uri = DocumentsContract.buildDocumentUri(
            "com.android.externalstorage.documents",
            "primary:Music/${MusicLibrary.FOLDER_NAME}"
        )
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, DocumentsContract.Document.MIME_TYPE_DIR)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    } catch (e: Exception) {
        Toast.makeText(
            context,
            "Your songs are in Music/${MusicLibrary.FOLDER_NAME}",
            Toast.LENGTH_LONG
        ).show()
    }
}
