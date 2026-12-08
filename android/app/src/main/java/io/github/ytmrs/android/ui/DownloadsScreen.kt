package io.github.ytmrs.android.ui

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.ytmrs.android.AppViewModel
import io.github.ytmrs.android.Page
import io.github.ytmrs.android.R
import io.github.ytmrs.android.downloads.DownloadManager

@Composable
fun DownloadsScreen(vm: AppViewModel, currentId: String?) {
    val queue = vm.downloadQueue
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Column(Modifier.padding(16.dp)) {
                Text(
                    vm.downloadFolder?.let { "Saving to: $it" } ?: "No download folder chosen yet",
                    style = MaterialTheme.typography.bodyMedium,
                )
                TextButton(onClick = { vm.page = Page.SETTINGS }) {
                    Text(if (vm.downloadFolder == null) "Choose a folder" else "Change folder")
                }
            }
        }

        if (queue.isNotEmpty()) {
            item {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("In progress", style = MaterialTheme.typography.titleMedium)
                    Row {
                        if (queue.any { it.status == DownloadManager.Status.FAILED }) {
                            TextButton(onClick = { vm.retryDownloads() }) { Text("Retry failed") }
                        }
                        if (queue.any { it.status == DownloadManager.Status.DONE || it.status == DownloadManager.Status.FAILED }) {
                            TextButton(onClick = { vm.clearFinishedDownloads() }) { Text("Clear") }
                        }
                        if (queue.any { it.status == DownloadManager.Status.QUEUED || it.status == DownloadManager.Status.DOWNLOADING }) {
                            TextButton(onClick = { vm.cancelAllDownloads() }) { Text("Cancel all") }
                        }
                    }
                }
            }
            items(queue) { item -> QueueRow(vm, item) }
        }

        item {
            Text(
                "Downloaded (${vm.downloaded.size})",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
            )
            if (vm.downloaded.isEmpty()) {
                Text(
                    "Songs you download show up here and play without internet.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }
        itemsIndexed(vm.downloaded) { index, d ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { vm.playDownloaded(index) }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Cover(d.thumb, 48.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        d.title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = if (d.videoId == currentId) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        d.artists.joinToString(", "),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { vm.removeDownload(d.videoId) }) {
                    Icon(painterResource(R.drawable.ic_close), contentDescription = "Remove download")
                }
            }
        }
    }
}

@Composable
private fun QueueRow(vm: AppViewModel, item: DownloadManager.Item) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(item.track.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
            when (item.status) {
                DownloadManager.Status.DOWNLOADING -> {
                    Spacer(Modifier.height(4.dp))
                    if (item.total > 0) {
                        LinearProgressIndicator(
                            progress = { (item.done.toFloat() / item.total).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
                DownloadManager.Status.QUEUED -> Text("Waiting", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                DownloadManager.Status.DONE -> Text("Done", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                DownloadManager.Status.FAILED -> Text(
                    item.error ?: "Failed",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (item.status == DownloadManager.Status.QUEUED || item.status == DownloadManager.Status.DOWNLOADING) {
            IconButton(onClick = { vm.cancelDownload(item.track.videoId) }) {
                Icon(painterResource(R.drawable.ic_close), contentDescription = "Cancel")
            }
        }
    }
}
