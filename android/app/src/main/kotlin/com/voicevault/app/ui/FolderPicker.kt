package com.voicevault.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.voicevault.app.R
import com.voicevault.app.data.ApiException
import com.voicevault.app.data.Folder
import com.voicevault.app.data.asTree

/** Lists every folder, with those inside others indented, and lets the user add a new one. */
@Composable
fun FolderPicker(title: String, selectedId: String?, onPick: (Folder) -> Unit, onDismiss: () -> Unit) {
    val folders by vaultApp().vault.folders.collectAsStateWithLifecycle()
    var creating by remember { mutableStateOf(false) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(bottom = 16.dp)) {
            Text(title, Modifier.padding(horizontal = 24.dp, vertical = 8.dp), style = MaterialTheme.typography.titleLarge)
            LazyColumn {
                item {
                    PickerRow(depth = 0, onClick = { creating = true }) {
                        VaultIcon(R.drawable.ic_create_new_folder, null, Modifier.padding(12.dp), MaterialTheme.colorScheme.primary)
                        Text("New folder", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
                    }
                }
                items(folders.orEmpty().asTree(), key = { it.first.id }) { (folder, depth) ->
                    PickerRow(depth, onClick = { onPick(folder) }) {
                        RadioButton(folder.id == selectedId, onClick = null, Modifier.padding(12.dp))
                        Text(folder.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(files(folder.fileCount), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
    if (creating) NewFolderDialog(parentId = null, onCreated = onPick, onDismiss = { creating = false })
}

@Composable
private fun PickerRow(depth: Int, onClick: () -> Unit, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 12.dp + 24.dp * depth, end = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
fun NewFolderDialog(parentId: String?, onCreated: (Folder) -> Unit = {}, onDismiss: () -> Unit) {
    val app = vaultApp()
    TextDialog(
        title = "New folder",
        label = "Folder name",
        action = "Create",
        onSubmit = { name ->
            try {
                onCreated(app.vault.createFolder(name, parentId))
                null
            } catch (e: ApiException) {
                e.message
            }
        },
        onDismiss = onDismiss,
    )
}
