package io.github.ytmrs.android.ui

import android.provider.OpenableColumns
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.ytmrs.android.AppViewModel
import io.github.ytmrs.android.ImportPhase
import io.github.ytmrs.android.ImportRow

/** Bring a playlist over from another app: Spotify link, CSV/text file, or a pasted list. */
@Composable
fun ImportScreen(vm: AppViewModel) {
    val m = vm.transfer
    when (m.phase) {
        ImportPhase.INPUT -> ImportInput(vm)
        ImportPhase.READING -> StatusBox("Reading the playlist…")
        ImportPhase.MATCHING -> Column(
            Modifier.fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text("Finding songs on YouTube Music", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(12.dp))
            LinearProgressIndicator(
                progress = { if (m.total == 0) 0f else m.done.toFloat() / m.total },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            Text("${m.done} of ${m.total}")
            Spacer(Modifier.height(16.dp))
            OutlinedButton(onClick = { vm.importReset() }) { Text("Cancel") }
        }
        ImportPhase.REVIEW -> ImportReview(vm)
        ImportPhase.SAVING -> StatusBox("Creating the playlist…")
        ImportPhase.DONE -> Column(
            Modifier.fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text("Playlist created", style = MaterialTheme.typography.titleLarge)
            Text(m.name, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(16.dp))
            m.createdId?.let { id ->
                Button(onClick = { vm.openCollection(id, m.name) }) { Text("Open it") }
            }
            TextButton(onClick = { vm.importReset() }) { Text("Import another") }
        }
    }
}

@Composable
private fun StatusBox(text: String) {
    Column(
        Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        LoadingBox(Modifier.weight(1f))
        Text(text, modifier = Modifier.padding(bottom = 48.dp))
    }
}

@Composable
private fun ImportInput(vm: AppViewModel) {
    val context = LocalContext.current
    var link by rememberSaveable { mutableStateOf("") }
    var pasted by rememberSaveable { mutableStateOf("") }
    var titleFirst by rememberSaveable { mutableStateOf(false) }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val name = try {
                context.contentResolver.query(uri, null, null, null, null)?.use { c ->
                    val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (i >= 0 && c.moveToFirst()) c.getString(i) else null
                }
            } catch (e: Exception) {
                null
            }
            vm.importFromFile(uri, name)
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
    ) {
        Text(
            "Bring a playlist from another app. Each song is searched on YouTube Music, and you check the matches before the playlist is created in your library.",
            style = MaterialTheme.typography.bodyMedium,
        )
        vm.transfer.error?.let {
            Spacer(Modifier.height(8.dp))
            Text(it, color = MaterialTheme.colorScheme.error)
        }

        Section("Spotify playlist link")
        OutlinedTextField(
            value = link,
            onValueChange = { link = it },
            singleLine = true,
            placeholder = { Text("https://open.spotify.com/playlist/…") },
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            "The playlist must be public. Spotify shows at most 100 songs this way; for the whole playlist use a CSV file.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        Button(onClick = { vm.importFromSpotify(link) }, enabled = link.isNotBlank()) { Text("Import from Spotify") }

        HorizontalDivider(Modifier.padding(vertical = 20.dp))

        Section("CSV or text file")
        Text(
            "A CSV export from Exportify, TuneMyMusic and similar tools (columns for the song title and artist), or a text file with one \"Artist - Title\" per line.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        Button(onClick = { filePicker.launch(arrayOf("*/*")) }) { Text("Choose file…") }

        HorizontalDivider(Modifier.padding(vertical = 20.dp))

        Section("Paste a list")
        OutlinedTextField(
            value = pasted,
            onValueChange = { pasted = it },
            minLines = 4,
            maxLines = 8,
            placeholder = { Text("Daft Punk - One More Time\nDrake - One Dance") },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Lines are \"Title - Artist\"", modifier = Modifier.weight(1f))
            Switch(checked = titleFirst, onCheckedChange = { titleFirst = it })
        }
        Spacer(Modifier.height(8.dp))
        Button(onClick = { vm.importFromText(pasted, artistFirst = !titleFirst) }, enabled = pasted.isNotBlank()) {
            Text("Match songs")
        }
    }
}

@Composable
private fun Section(text: String) {
    Spacer(Modifier.height(16.dp))
    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
    Spacer(Modifier.height(6.dp))
}

@Composable
private fun ImportReview(vm: AppViewModel) {
    val m = vm.transfer
    val signedIn by vm.signedIn.collectAsStateWithLifecycle()
    val sure = m.rows.count { it.match?.sure == true }
    val unsure = m.rows.count { it.match != null && !it.match.sure }
    val missing = m.rows.count { it.match == null }
    val chosen = m.rows.count { it.include && it.match != null }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            OutlinedTextField(
                value = m.name,
                onValueChange = { m.name = it },
                singleLine = true,
                label = { Text("Playlist name") },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            Text("$sure matched, $unsure to check, $missing not found", style = MaterialTheme.typography.bodyMedium)
            m.note?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            m.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Row {
                TextButton(onClick = { vm.importSetAll(true, onlySure = true) }) { Text("Only matched") }
                TextButton(onClick = { vm.importSetAll(true, onlySure = false) }) { Text("Select all") }
                TextButton(onClick = { vm.importSetAll(false, onlySure = false) }) { Text("None") }
            }
        }
        HorizontalDivider()
        LazyColumn(Modifier.weight(1f)) {
            items(m.rows) { row -> ReviewRow(row) }
        }
        HorizontalDivider()
        Button(
            onClick = { vm.importCreate(m.name.trim().ifEmpty { "Imported playlist" }) },
            enabled = chosen > 0,
            modifier = Modifier.fillMaxWidth().padding(16.dp),
        ) {
            Text(
                if (signedIn) "Create playlist ($chosen ${if (chosen == 1) "song" else "songs"})"
                else "Sign in to create the playlist",
            )
        }
    }
}

@Composable
private fun ReviewRow(row: ImportRow) {
    val match = row.match
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = row.include && match != null, onCheckedChange = { row.include = it }, enabled = match != null)
        Column(Modifier.weight(1f)) {
            Text(
                listOfNotNull(row.source.name, row.source.artistLine.ifEmpty { null }).joinToString(" — "),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (match == null) {
                Text("Not found", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            } else {
                Text(
                    (if (match.sure) "→ " else "? ") + listOfNotNull(match.track.title, match.track.artistLine.ifEmpty { null }).joinToString(" — "),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = if (match.sure) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.tertiary,
                )
            }
        }
        Spacer(Modifier.width(4.dp))
    }
}
