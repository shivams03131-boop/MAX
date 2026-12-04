package com.max.assistant

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.max.assistant.ui.theme.MaxPrimary
import com.max.assistant.ui.theme.MaxSecondary
import com.max.assistant.ui.theme.MaxSurface
import com.max.assistant.ui.theme.MaxSurfaceVariant
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MindScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val brain = remember { GeminiBrain(ctx.applicationContext) }

    var searchQuery by remember { mutableStateOf("") }
    var newMemoryText by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf(MaxMindStore.MemoryCategory.PREFERENCE) }
    var memories by remember { mutableStateOf(MaxMindStore.searchMemories(ctx, "")) }
    var chats by remember { mutableStateOf(MaxMindStore.searchChats(ctx, "")) }
    var lastSummary by remember { mutableStateOf(MaxMindStore.loadLastSummary(ctx)) }
    var feedbackMsg by remember { mutableStateOf<String?>(null) }
    var isSummarizing by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("mind_screen"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp).testTag("mind_back")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("MAX AI Mind · Memory & Chat", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("Offline local storage · Passwords, PINs, OTPs & API tokens are strictly blocked", style = MaterialTheme.typography.labelSmall, color = MaxPrimary)
            }
        }

        OutlinedTextField(
            value = searchQuery,
            onValueChange = {
                searchQuery = it
                memories = MaxMindStore.searchMemories(ctx, it)
                chats = MaxMindStore.searchChats(ctx, it)
            },
            label = { Text("Search memories & conversation history") },
            modifier = Modifier.fillMaxWidth().testTag("mind_search_input"),
            singleLine = true
        )

        Surface(color = MaxSurface, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Add Long-Term User Memory", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                OutlinedTextField(
                    value = newMemoryText,
                    onValueChange = { newMemoryText = it },
                    label = { Text("e.g. Call me Aarav / Prefer concise Hindi replies") },
                    modifier = Modifier.fillMaxWidth().testTag("mind_new_memory_input"),
                    maxLines = 2
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MaxMindStore.MemoryCategory.entries.forEach { cat ->
                        FilterChip(
                            selected = selectedCategory == cat,
                            onClick = { selectedCategory = cat },
                            label = { Text(cat.labelEn) },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                    }
                }
                Button(
                    onClick = {
                        when (val res = MaxMindStore.saveMemory(ctx, newMemoryText, selectedCategory)) {
                            is MaxMindStore.SaveMemoryResult.Saved -> {
                                newMemoryText = ""
                                memories = MaxMindStore.searchMemories(ctx, searchQuery)
                                feedbackMsg = "Saved memory safely."
                            }
                            is MaxMindStore.SaveMemoryResult.BlockedSensitive -> feedbackMsg = res.reason
                            is MaxMindStore.SaveMemoryResult.Invalid -> feedbackMsg = res.reason
                        }
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("mind_save_memory_button")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Save Memory")
                }
            }
        }

        feedbackMsg?.let { msg ->
            Surface(color = MaxSurfaceVariant, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().testTag("mind_feedback_banner")) {
                Text(msg, style = MaterialTheme.typography.bodySmall, color = MaxPrimary, modifier = Modifier.padding(10.dp))
            }
        }

        Text("Saved Memories (${memories.size})", style = MaterialTheme.typography.titleMedium, color = MaxSecondary)
        memories.forEach { mem ->
            Surface(color = MaxSurface, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(mem.category.labelEn, style = MaterialTheme.typography.labelSmall, color = MaxPrimary)
                        Text(mem.content, style = MaterialTheme.typography.bodySmall)
                    }
                    IconButton(
                        onClick = {
                            MaxMindStore.deleteMemory(ctx, mem.id)
                            memories = MaxMindStore.searchMemories(ctx, searchQuery)
                        },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(Icons.Filled.Delete, contentDescription = "Delete memory")
                    }
                }
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    val sample = chats.take(15).joinToString("\n") { "User: ${it.userText}\nMAX: ${it.assistantReply}" }
                    if (sample.isBlank()) {
                        feedbackMsg = "No conversation history to summarize yet."
                    } else {
                        isSummarizing = true
                        scope.launch {
                            val res = brain.generateStudioText("Summarize these recent MAX conversations cleanly in 3 short sentences:\n$sample")
                            isSummarizing = false
                            when (res) {
                                is GeminiBrain.Result.Success -> {
                                    MaxMindStore.saveLastSummary(ctx, res.reply)
                                    lastSummary = res.reply
                                }
                                is GeminiBrain.Result.Error -> feedbackMsg = res.message
                            }
                        }
                    }
                },
                enabled = !isSummarizing,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("mind_summarize_button")
            ) {
                Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(if (isSummarizing) "Summarizing…" else "Summarize Chat")
            }
            OutlinedButton(
                onClick = {
                    MaxMindStore.clearChats(ctx)
                    chats = emptyList()
                    lastSummary = ""
                },
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Clear Chats")
            }
        }

        if (lastSummary.isNotBlank()) {
            Surface(color = MaxSurfaceVariant, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text("Latest Conversation Summary", style = MaterialTheme.typography.titleSmall, color = MaxPrimary)
                    Text(lastSummary, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        Text("Conversation History (${chats.size})", style = MaterialTheme.typography.titleMedium, color = MaxSecondary)
        chats.take(30).forEach { turn ->
            Surface(color = MaxSurface, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("You: ${turn.userText}", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                    Text("MAX: ${turn.assistantReply}", style = MaterialTheme.typography.bodySmall, color = MaxSecondary)
                }
            }
        }
    }
}

@Composable
fun BackupScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val ctx = LocalContext.current
    val prefStore = remember { MaxPreferenceStore(ctx) }
    var personalization by remember { mutableStateOf(prefStore.loadPersonalization()) }
    var backups by remember { mutableStateOf(BackupRestoreManager.listBackups(ctx)) }
    var storage by remember { mutableStateOf(BackupRestoreManager.calculateStorageBreakdown(ctx)) }
    var statusMsg by remember { mutableStateOf<String?>(null) }
    var pendingRestoreFile by remember { mutableStateOf<String?>(null) }
    var pendingExportFile by remember { mutableStateOf<String?>(null) }

    val exportSafLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val f = pendingExportFile
        if (uri != null && f != null) {
            val ok = BackupRestoreManager.exportBackupToUri(ctx, f, uri)
            statusMsg = if (ok) "Exported backup JSON to selected folder." else "Export failed."
        }
        pendingExportFile = null
    }

    val importSafLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            when (val res = BackupRestoreManager.importBackupFromUri(ctx, uri)) {
                is BackupRestoreManager.RestoreResult.Restored -> {
                    MaxController.reloadPersistedPreferences(ctx)
                    personalization = prefStore.loadPersonalization()
                    storage = BackupRestoreManager.calculateStorageBreakdown(ctx)
                    statusMsg = "Imported & restored ${res.memories} memories and ${res.chats} chats (SHA-256 verified)."
                }
                is BackupRestoreManager.RestoreResult.ChecksumFailed ->
                    statusMsg = "Checksum mismatch! Backup file appears modified."
                is BackupRestoreManager.RestoreResult.Error ->
                    statusMsg = res.detail
            }
        }
    }

    pendingRestoreFile?.let { fileName ->
        AlertDialog(
            onDismissRequest = { pendingRestoreFile = null },
            title = { Text("Confirm Restore") },
            text = { Text("Restoring '$fileName' will replace current AI memories, chat log, preferences, automation rules, and studio drafts. Continue?") },
            confirmButton = {
                Button(onClick = {
                    when (val res = BackupRestoreManager.restoreFromFile(ctx, fileName)) {
                        is BackupRestoreManager.RestoreResult.Restored -> {
                            MaxController.reloadPersistedPreferences(ctx)
                            personalization = prefStore.loadPersonalization()
                            storage = BackupRestoreManager.calculateStorageBreakdown(ctx)
                            statusMsg = "Restored ${res.memories} memories & ${res.chats} chats cleanly."
                        }
                        is BackupRestoreManager.RestoreResult.ChecksumFailed ->
                            statusMsg = "Checksum verification failed (${res.expected.take(10)} vs ${res.actual.take(10)})."
                        is BackupRestoreManager.RestoreResult.Error ->
                            statusMsg = res.detail
                    }
                    pendingRestoreFile = null
                }) { Text("Restore") }
            },
            dismissButton = {
                TextButton(onClick = { pendingRestoreFile = null }) { Text("Cancel") }
            }
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("backup_screen"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp).testTag("backup_back")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Column(modifier = Modifier.weight(1f)) {
                Text("Backup & Restore", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("SHA-256 verified snapshots & SAF Import/Export", style = MaterialTheme.typography.labelSmall, color = MaxPrimary)
            }
        }

        Surface(color = MaxSurface, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Real Storage Usage: ${BackupRestoreManager.formatBytes(storage.totalBytes)}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text("• Mind & Chat: ${BackupRestoreManager.formatBytes(storage.mindBytes)}", style = MaterialTheme.typography.bodySmall)
                Text("• Saved Backups: ${BackupRestoreManager.formatBytes(storage.backupsBytes)}", style = MaterialTheme.typography.bodySmall)
                Text("• Generated Images: ${BackupRestoreManager.formatBytes(storage.generatedImagesBytes)}", style = MaterialTheme.typography.bodySmall)
                Text("• OCR Scans: ${BackupRestoreManager.formatBytes(storage.scansBytes)}", style = MaterialTheme.typography.bodySmall)
                Text("• Studios & Rules: ${BackupRestoreManager.formatBytes(storage.studiosBytes)}", style = MaterialTheme.typography.bodySmall)
                Text(
                    "Included: Memories, Chat History, Personality/RGB/Voice Prefs, Automation Rules, Studios.\nExcluded: Android system permissions, Firebase Auth tokens, binary image caches.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaxSecondary
                )
            }
        }

        Surface(color = MaxSurfaceVariant, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Daily Local Auto-Backup", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    Text("Creates automatic verified snapshots when app launches daily.", style = MaterialTheme.typography.labelSmall)
                }
                Switch(
                    checked = personalization.scheduledBackupEnabled,
                    onCheckedChange = { enabled ->
                        personalization = prefStore.savePersonalization(personalization.copy(scheduledBackupEnabled = enabled))
                    }
                )
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    val rec = BackupRestoreManager.createBackup(ctx, isAutoBackup = false)
                    backups = BackupRestoreManager.listBackups(ctx)
                    storage = BackupRestoreManager.calculateStorageBreakdown(ctx)
                    statusMsg = "Backup created (${rec.sha256.take(12)}…)."
                },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("backup_create_button")
            ) {
                Icon(Icons.Filled.Backup, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Backup Now")
            }
            OutlinedButton(
                onClick = { importSafLauncher.launch(arrayOf("application/json", "*/*")) },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("backup_import_button")
            ) {
                Icon(Icons.Filled.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Import JSON")
            }
        }

        statusMsg?.let { msg ->
            Surface(color = MaxSurfaceVariant, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                Text(msg, style = MaterialTheme.typography.bodySmall, color = MaxPrimary, modifier = Modifier.padding(10.dp))
            }
        }

        Text("Backup Snapshots (${backups.size})", style = MaterialTheme.typography.titleMedium, color = MaxSecondary)
        backups.forEach { b ->
            Surface(color = MaxSurface, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(b.fileName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        "Memories: ${b.memoryCount} · Chats: ${b.chatCount} · ${BackupRestoreManager.formatBytes(b.sizeBytes)} · SHA: ${b.sha256.take(10)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaxSecondary
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { pendingRestoreFile = b.fileName },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) {
                            Icon(Icons.Filled.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Restore")
                        }
                        OutlinedButton(
                            onClick = {
                                pendingExportFile = b.fileName
                                exportSafLauncher.launch(b.fileName)
                            },
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        ) {
                            Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Export")
                        }
                        IconButton(
                            onClick = {
                                BackupRestoreManager.deleteBackup(ctx, b.fileName)
                                backups = BackupRestoreManager.listBackups(ctx)
                                storage = BackupRestoreManager.calculateStorageBreakdown(ctx)
                            },
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(Icons.Filled.Delete, contentDescription = "Delete backup")
                        }
                    }
                }
            }
        }
    }
}
