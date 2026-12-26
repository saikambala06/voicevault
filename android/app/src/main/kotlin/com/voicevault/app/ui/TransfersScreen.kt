package com.voicevault.app.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.voicevault.app.R
import com.voicevault.app.transfer.Transfer
import com.voicevault.app.transfer.Transfer.Status
import kotlinx.coroutines.launch

/** Everything on its way to or from the vault. */
@Composable
fun TransfersScreen(onBack: () -> Unit) {
    val app = vaultApp()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val items by app.transfers.items.collectAsStateWithLifecycle()
    val moved by app.transfers.moved.collectAsStateWithLifecycle()
    var cancelling by remember { mutableStateOf<Transfer?>(null) }

    val cancel = { item: Transfer -> scope.launch { app.runner.cancel(item.id) }; Unit }
    val open = { item: Transfer ->
        item.savedTo?.let {
            val view = Intent(Intent.ACTION_VIEW).setDataAndType(it.toUri(), item.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            try { context.startActivity(view) } catch (_: ActivityNotFoundException) { app.say("No app on this phone can open ${item.name}") }
        }
        Unit
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Transfers") },
                navigationIcon = { IconAction(R.drawable.ic_arrow_back, "Back", onClick = onBack) },
                actions = {
                    if (items.any { it.status == Status.DONE }) TextButton({ app.transfers.remove { it.status == Status.DONE } }) { Text("Clear finished") }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 16.dp)) {
            if (items.isEmpty()) item { Message(R.drawable.ic_swap_vert, "Nothing is being saved or downloaded") }
            items(items.asReversed(), key = { it.id }) { item ->
                TransferRow(
                    item, moved[item.id] ?: 0,
                    onCancel = { if (item.deleteSource && item.status != Status.DONE) cancelling = item else cancel(item) },
                    onRetry = { app.retry(item) },
                    onOpen = { open(item) },
                    modifier = Modifier.animateItem(),
                )
            }
        }
    }
    cancelling?.let { item ->
        ConfirmDialog(
            title = "Cancel saving ${item.name}?",
            detail = "It is not in your vault yet. If you took it with VoiceVault, this is the only copy.",
            action = "Delete it",
            onConfirm = { cancel(item) },
            onDismiss = { cancelling = null },
        )
    }
}

@Composable
private fun TransferRow(item: Transfer, moved: Long, onCancel: () -> Unit, onRetry: () -> Unit, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val (icon, tint) = when (item.status) {
        Status.DONE -> R.drawable.ic_check_circle to scheme.primary
        Status.FAILED -> R.drawable.ic_error to scheme.error
        Status.WAITING -> R.drawable.ic_schedule to scheme.onSurfaceVariant
        Status.RUNNING -> (if (item.isUpload) R.drawable.ic_cloud_upload else R.drawable.ic_download) to scheme.primary
    }
    val detail = when (item.status) {
        Status.RUNNING -> when {
            item.preparing -> "Preparing original · ${formatSize(moved)} of ${formatSize(item.size)}"
            else -> "${formatSize(moved)} of ${formatSize(item.size)}"
        }
        Status.WAITING -> item.message ?: "Waiting"
        Status.FAILED -> item.message ?: "Something went wrong"
        Status.DONE -> item.message ?: if (item.isUpload) "Saved in ${item.folderName}" else "Saved on this phone"
    }
    Row(modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        VaultIcon(icon, null, tint = tint)
        Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
            Text(item.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            if (item.status == Status.RUNNING) LinearProgressIndicator({ if (item.size > 0) (moved.toFloat() / item.size).coerceIn(0f, 1f) else 0f }, Modifier.fillMaxWidth())
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = if (item.status == Status.FAILED) scheme.error else scheme.onSurfaceVariant)
        }
        when {
            item.status == Status.FAILED -> IconAction(R.drawable.ic_refresh, "Try again", onClick = onRetry)
            item.savedTo != null -> TextButton(onOpen) { Text("Open") }
        }
        IconAction(R.drawable.ic_close, if (item.isOpen) "Cancel" else "Remove from list", onClick = onCancel)
    }
}
