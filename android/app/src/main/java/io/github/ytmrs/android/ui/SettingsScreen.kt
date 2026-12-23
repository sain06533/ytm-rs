package io.github.ytmrs.android.ui

import android.content.Intent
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.ytmrs.android.AppViewModel
import io.github.ytmrs.android.Page

@Composable
fun SettingsScreen(vm: AppViewModel) {
    val context = LocalContext.current
    val signedIn by vm.signedIn.collectAsStateWithLifecycle()

    // The system's folder picker: the app only gets the one folder the person chooses.
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            } catch (e: SecurityException) {
                // The folder can still be used for this session.
            }
            vm.chooseDownloadFolder(uri)
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
    ) {
        Heading("Account")
        if (signedIn) {
            Text("You're signed in with Google.")
            Text(
                "The session is stored encrypted on this device. Signing out removes it.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = { vm.signOut() }) { Text("Sign out") }
        } else {
            Text("Not signed in. Sign in to use your library, playlists and likes.")
            Spacer(Modifier.height(8.dp))
            Button(onClick = { vm.page = Page.LOGIN }) { Text("Sign in with Google") }
        }

        HorizontalDivider(Modifier.padding(vertical = 20.dp))

        Heading("Downloads")
        Text("Save songs to")
        Text(
            vm.downloadFolder ?: "No folder chosen yet",
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { folderPicker.launch(null) }) {
                Text(if (vm.downloadFolder == null) "Choose folder" else "Change folder")
            }
            OutlinedButton(onClick = { vm.page = Page.DOWNLOADS }) { Text("Open downloads") }
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Folder per album or playlist")
                Text(
                    "Downloaded albums and playlists go in a folder named after them.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = vm.perListFolders, onCheckedChange = { vm.updatePerListFolders(it) })
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Artist folder for albums")
                Text(
                    "An album goes in its artist's folder: Artist / Album. Needs the setting above.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = vm.artistFolders, onCheckedChange = { vm.updateArtistFolders(it) }, enabled = vm.perListFolders)
        }
        Spacer(Modifier.height(8.dp))
        Text(
            "Songs are saved as .m4a (AAC) files named \"Artist - Title\". Downloaded songs play from the file, with no data use.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        HorizontalDivider(Modifier.padding(vertical = 20.dp))

        TextButton(onClick = { vm.page = Page.ABOUT }) { Text("About, credits and license") }
    }
}

@Composable
private fun Heading(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(bottom = 8.dp),
    )
}
