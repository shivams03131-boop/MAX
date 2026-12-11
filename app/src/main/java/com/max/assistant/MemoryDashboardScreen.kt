package com.max.assistant

import android.Manifest
import android.annotation.SuppressLint
import android.webkit.WebView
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
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.max.assistant.ui.theme.MaxPrimary
import com.max.assistant.ui.theme.MaxSecondary
import com.max.assistant.ui.theme.MaxSurface
import com.max.assistant.ui.theme.MaxSurfaceVariant
import org.json.JSONObject

/**
 * Full Memory Management Dashboard accessible from MAX Settings & Studios:
 * - My Identity (Edit/Inspect)
 * - Saved Names (Individual removal, zero duplicate profiles)
 * - People I Know (Add, Edit, Delete, Same-name relationship distinction, Contacts privacy guard)
 * - Conversation Memory & Chat History (Add, Edit, Delete Individual Memory)
 * - Export Memory (JSON via SAF), Import Memory (JSON via SAF), Clear All Memory (Confirmation-gated)
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MemoryDashboardScreen(
    onBack: () -> Unit,
    onOpenSettingsIdentity: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val ctx = LocalContext.current

    var profile by remember { mutableStateOf(UserIdentityStore.loadProfile(ctx)) }
    var people by remember { mutableStateOf(UserIdentityStore.loadPeople(ctx)) }
    var memories by remember { mutableStateOf(MaxMindStore.loadMemories(ctx)) }
    var chats by remember { mutableStateOf(MaxMindStore.loadChats(ctx)) }
    var hasContactsPerm by remember { mutableStateOf(UserIdentityStore.hasContactsPermission(ctx)) }
    var feedbackMsg by remember { mutableStateOf<String?>(null) }

    // Dialog states
    var showClearAllConfirm by remember { mutableStateOf(false) }
    var showAddPersonDialog by remember { mutableStateOf(false) }
    var editingPerson by remember { mutableStateOf<UserIdentityStore.PersonMemoryEntry?>(null) }
    var editingMemory by remember { mutableStateOf<MaxMindStore.MemoryEntry?>(null) }
    var newMemoryInput by remember { mutableStateOf("") }
    var newMemoryCat by remember { mutableStateOf(MaxMindStore.MemoryCategory.REMINDER) }

    var showWebDashboard by remember { mutableStateOf(false) }
    var webSyncRevision by remember { mutableIntStateOf(0) }

    fun reloadAll(bumpWebRevision: Boolean = true) {
        profile = UserIdentityStore.loadProfile(ctx)
        people = UserIdentityStore.loadPeople(ctx)
        memories = MaxMindStore.loadMemories(ctx)
        chats = MaxMindStore.loadChats(ctx)
        hasContactsPerm = UserIdentityStore.hasContactsPermission(ctx)
        if (bumpWebRevision) {
            webSyncRevision++
        }
        if (MaxController.isInitialized()) {
            MaxController.refreshUserIdentityState(ctx)
        }
    }

    val contactsPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasContactsPerm = granted || UserIdentityStore.hasContactsPermission(ctx)
        feedbackMsg = if (hasContactsPerm) {
            "Contacts permission granted for voice calling. MAX still keeps Contacts offline and never sends them to Gemini."
        } else {
            "Contacts permission declined. People I Know remains purely local and manual."
        }
    }

    val exportMemoryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            val ok = runCatching {
                val payload = UserIdentityStore.exportAllMemoryJson(ctx).toString(2)
                ctx.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(payload) } != null
            }.getOrDefault(false)
            feedbackMsg = if (ok) "Exported MAX Memory JSON cleanly." else "Failed to export Memory JSON."
        }
    }

    val exportWebHtmlLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/html")
    ) { uri ->
        if (uri != null) {
            val ok = runCatching {
                val html = WebProfileSyncManager.buildWebDashboardHtml(ctx)
                ctx.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(html) } != null
            }.getOrDefault(false)
            feedbackMsg = if (ok) {
                "Exported interactive Web Dashboard HTML (max_web_dashboard.html)."
            } else {
                "Failed to export Web Dashboard HTML."
            }
        }
    }

    val importMemoryLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            runCatching {
                val raw = ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }.orEmpty()
                val json = JSONObject(raw)
                val summary = UserIdentityStore.importAllMemoryJson(ctx, json)
                reloadAll()
                val blockedNote = if (summary.blockedSensitiveCount > 0) {
                    " (${summary.blockedSensitiveCount} sensitive items blocked)"
                } else {
                    ""
                }
                feedbackMsg = "Imported ${summary.peopleImported} people, ${summary.memoriesImported} memories, ${summary.chatsImported} chats$blockedNote."
            }.onFailure { err ->
                feedbackMsg = "Import failed: ${err.message ?: "Invalid JSON file"}"
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("memory_dashboard_screen"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.size(48.dp).testTag("memory_dashboard_back")
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "Memory Management Dashboard",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    "Offline identity, saved names, people & conversation memory",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaxPrimary
                )
            }
        }

        feedbackMsg?.let { msg ->
            Surface(
                color = MaxSurfaceVariant,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().testTag("memory_dashboard_feedback")
            ) {
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaxPrimary,
                    modifier = Modifier.padding(10.dp)
                )
            }
        }

        // 1. MY IDENTITY
        Surface(
            color = MaxSurface,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().testTag("dashboard_section_identity")
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Filled.Person, contentDescription = null, tint = MaxPrimary, modifier = Modifier.size(18.dp))
                        Text("My Identity", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    }
                    TextButton(
                        onClick = onOpenSettingsIdentity,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("dashboard_edit_identity_btn")
                    ) {
                        Text("Edit Identity")
                    }
                }
                Text("My Name: ${profile.fullName.ifBlank { "Not set" }}", style = MaterialTheme.typography.bodySmall)
                Text(
                    "Assistant Name: ${profile.resolvedAssistantName()}",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaxPrimary
                )
                Text("Preferred Name: ${profile.preferredName.ifBlank { "Not set" }}", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                Text("Nickname: ${profile.nickname.ifBlank { "Not set" }}", style = MaterialTheme.typography.bodySmall)
                Text("Pronunciation: ${profile.pronunciation.ifBlank { "Default" }}", style = MaterialTheme.typography.bodySmall)
                Text("Language: ${profile.languagePreference.labelEn}", style = MaterialTheme.typography.bodySmall, color = MaxSecondary)
                Text("Address Style: ${profile.addressMode.labelEn}", style = MaterialTheme.typography.bodySmall, color = MaxSecondary)
            }
        }

        // 1B. WEB PROFILE DASHBOARD & TWO-WAY SYNC
        Surface(
            color = MaxSurface,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().testTag("dashboard_section_web_sync")
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Filled.Sync, contentDescription = "Profile sync", tint = MaxPrimary, modifier = Modifier.size(18.dp))
                    Text(
                        "Web Profile Dashboard & Sync",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Text(
                    "Edit My Name, Assistant Name (${profile.resolvedAssistantName()}), and Nickname from the interactive Web Dashboard — synced live with Android Settings & SharedPreferences.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaxSecondary
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { showWebDashboard = !showWebDashboard },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("dashboard_open_web_sync_btn")
                    ) {
                        Text(if (showWebDashboard) "Hide Web Dashboard" else "Open Web Dashboard Sync", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = { exportWebHtmlLauncher.launch("max_web_dashboard.html") },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("dashboard_export_web_html_btn")
                    ) {
                        Icon(Icons.Filled.Download, contentDescription = "Export Web Dashboard HTML", modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Export HTML", maxLines = 1)
                    }
                }
                if (showWebDashboard) {
                    @SuppressLint("SetJavaScriptEnabled")
                    AndroidView(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(380.dp)
                            .testTag("dashboard_web_sync_webview"),
                        factory = { viewCtx ->
                            WebView(viewCtx).apply {
                                settings.javaScriptEnabled = true
                                settings.domStorageEnabled = false
                                settings.allowFileAccess = false
                                settings.allowContentAccess = false
                                addJavascriptInterface(
                                    WebProfileSyncManager.WebProfileBridge(viewCtx) { _, msg ->
                                        reloadAll(bumpWebRevision = false)
                                        feedbackMsg = msg
                                    },
                                    WebProfileSyncManager.BRIDGE_NAME
                                )
                                tag = webSyncRevision
                                loadDataWithBaseURL(
                                    "https://max-assistant.local/",
                                    WebProfileSyncManager.buildWebDashboardHtml(viewCtx),
                                    "text/html",
                                    "UTF-8",
                                    null
                                )
                            }
                        },
                        update = { webView ->
                            if (webView.tag != webSyncRevision) {
                                webView.tag = webSyncRevision
                                webView.loadDataWithBaseURL(
                                    "https://max-assistant.local/",
                                    WebProfileSyncManager.buildWebDashboardHtml(webView.context),
                                    "text/html",
                                    "UTF-8",
                                    null
                                )
                            }
                        }
                    )
                }
            }
        }

        // 2. SAVED NAMES
        Surface(
            color = MaxSurface,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().testTag("dashboard_section_saved_names")
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "Saved Names (${profile.savedNames.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                if (profile.savedNames.isEmpty()) {
                    Text(
                        "No saved user names yet. Tell MAX 'मेरा नाम ... है' or configure in Settings.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaxSecondary
                    )
                } else {
                    profile.savedNames.forEachIndexed { idx, nameItem ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            val isActive = nameItem.equals(profile.activeDisplayName(), ignoreCase = true)
                            Text(
                                text = if (isActive) "$nameItem (Active)" else nameItem,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = {
                                    UserIdentityStore.removeSavedName(ctx, nameItem)
                                    reloadAll()
                                    feedbackMsg = "Removed saved name '$nameItem'."
                                },
                                modifier = Modifier.size(48.dp).testTag("delete_saved_name_$idx")
                            ) {
                                Icon(Icons.Filled.Delete, contentDescription = "Delete $nameItem")
                            }
                        }
                    }
                }
            }
        }

        // 3. PEOPLE I KNOW
        Surface(
            color = MaxSurface,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().testTag("dashboard_section_people")
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        "People I Know (${people.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    OutlinedButton(
                        onClick = { showAddPersonDialog = true },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("dashboard_add_person_btn")
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Add Person")
                    }
                }

                // Android Contacts Permission & Privacy notice
                Surface(color = MaxSurfaceVariant, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Filled.Shield, contentDescription = null, tint = MaxPrimary, modifier = Modifier.size(18.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (hasContactsPerm) "Contacts permission: Granted (never synced to Gemini/Firebase)"
                                else "Contacts permission: Not granted (People memory stays manual & private)",
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                        if (!hasContactsPerm) {
                            TextButton(
                                onClick = { contactsPermLauncher.launch(Manifest.permission.READ_CONTACTS) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) { Text("Allow") }
                        }
                    }
                }

                if (people.isEmpty()) {
                    Text(
                        "No people saved yet. Say 'मेरे दोस्त Rahul को याद रखना' or tap Add Person.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaxSecondary
                    )
                } else {
                    people.forEachIndexed { idx, person ->
                        Surface(color = MaxSurfaceVariant, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    val rel = if (person.relationship.isNotBlank()) " · ${person.relationship}" else ""
                                    Text("${person.name}$rel", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                    if (person.notes.isNotBlank()) {
                                        Text(person.notes, style = MaterialTheme.typography.bodySmall, color = MaxSecondary)
                                    }
                                }
                                IconButton(
                                    onClick = { editingPerson = person },
                                    modifier = Modifier.size(48.dp).testTag("edit_person_$idx")
                                ) {
                                    Icon(Icons.Filled.Edit, contentDescription = "Edit ${person.name}")
                                }
                                IconButton(
                                    onClick = {
                                        UserIdentityStore.deletePerson(ctx, person.id)
                                        reloadAll()
                                        feedbackMsg = "Deleted ${person.name}."
                                    },
                                    modifier = Modifier.size(48.dp).testTag("delete_person_$idx")
                                ) {
                                    Icon(Icons.Filled.Delete, contentDescription = "Delete ${person.name}")
                                }
                            }
                        }
                    }
                }
            }
        }

        // 4. CONVERSATION MEMORY (Approved Facts + Recent Chats + Edit + Individual Delete)
        Surface(
            color = MaxSurface,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().testTag("dashboard_section_conversation_memory")
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Filled.Psychology, contentDescription = null, tint = MaxPrimary, modifier = Modifier.size(18.dp))
                    Text(
                        "Conversation Memory (${memories.size} facts · ${chats.size} turns)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                OutlinedTextField(
                    value = newMemoryInput,
                    onValueChange = { newMemoryInput = it },
                    label = { Text("Add a memory note (secrets auto-blocked)") },
                    modifier = Modifier.fillMaxWidth().testTag("dashboard_new_memory_input"),
                    maxLines = 2
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MaxMindStore.MemoryCategory.entries.forEach { cat ->
                        FilterChip(
                            selected = newMemoryCat == cat,
                            onClick = { newMemoryCat = cat },
                            label = { Text(cat.labelEn) },
                            modifier = Modifier.heightIn(min = 48.dp)
                        )
                    }
                }
                Button(
                    onClick = {
                        when (val res = MaxMindStore.saveMemory(ctx, newMemoryInput, newMemoryCat)) {
                            is MaxMindStore.SaveMemoryResult.Saved -> {
                                newMemoryInput = ""
                                reloadAll()
                                feedbackMsg = "Memory saved."
                            }
                            is MaxMindStore.SaveMemoryResult.BlockedSensitive -> feedbackMsg = res.reason
                            is MaxMindStore.SaveMemoryResult.Invalid -> feedbackMsg = res.reason
                        }
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("dashboard_save_memory_btn")
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Save Conversation Memory")
                }

                memories.forEachIndexed { idx, mem ->
                    Surface(color = MaxSurfaceVariant, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(mem.category.labelEn, style = MaterialTheme.typography.labelSmall, color = MaxPrimary)
                                Text(mem.content, style = MaterialTheme.typography.bodySmall)
                            }
                            IconButton(
                                onClick = { editingMemory = mem },
                                modifier = Modifier.size(48.dp).testTag("edit_memory_$idx")
                            ) {
                                Icon(Icons.Filled.Edit, contentDescription = "Edit memory")
                            }
                            IconButton(
                                onClick = {
                                    MaxMindStore.deleteMemory(ctx, mem.id)
                                    reloadAll()
                                    feedbackMsg = "Deleted memory item."
                                },
                                modifier = Modifier.size(48.dp).testTag("delete_memory_$idx")
                            ) {
                                Icon(Icons.Filled.Delete, contentDescription = "Delete memory")
                            }
                        }
                    }
                }
            }
        }

        // 5. EXPORT / IMPORT / CLEAR ALL MEMORY
        Surface(
            color = MaxSurface,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().testTag("dashboard_section_actions")
        ) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Export, Import & Reset Memory", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { exportMemoryLauncher.launch("max_memory_export.json") },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("dashboard_export_memory_btn")
                    ) {
                        Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Export Memory", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = { importMemoryLauncher.launch(arrayOf("application/json", "text/plain")) },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("dashboard_import_memory_btn")
                    ) {
                        Icon(Icons.Filled.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Import Memory", maxLines = 1)
                    }
                }
                Button(
                    onClick = { showClearAllConfirm = true },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("dashboard_clear_all_btn")
                ) {
                    Icon(Icons.Filled.DeleteForever, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Clear All Memory")
                }
            }
        }
    }

    if (showClearAllConfirm) {
        AlertDialog(
            onDismissRequest = { showClearAllConfirm = false },
            title = { Text("Clear All MAX Memory?") },
            text = {
                Text("This permanently clears your saved Name, Preferred Name, Nickname, People I Know, Saved Memories, and Conversation History on this device.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (MaxController.isInitialized()) {
                            MaxController.clearAllUserMemory(ctx)
                        } else {
                            UserIdentityStore.clearAllMemory(ctx)
                        }
                        showClearAllConfirm = false
                        reloadAll()
                        feedbackMsg = "Cleared all personal identity, people, and conversation memory."
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("confirm_clear_all_memory_btn")
                ) { Text("Clear Everything") }
            },
            dismissButton = {
                TextButton(
                    onClick = { showClearAllConfirm = false },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Cancel") }
            }
        )
    }

    if (showAddPersonDialog || editingPerson != null) {
        val target = editingPerson
        var pName by remember(target) { mutableStateOf(target?.name.orEmpty()) }
        var pRel by remember(target) { mutableStateOf(target?.relationship.orEmpty()) }
        var pNotes by remember(target) { mutableStateOf(target?.notes.orEmpty()) }

        AlertDialog(
            onDismissRequest = {
                showAddPersonDialog = false
                editingPerson = null
            },
            title = { Text(if (target == null) "Remember a Person" else "Edit Person Memory") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = pName,
                        onValueChange = { pName = it },
                        label = { Text("Name (e.g. Rahul)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("person_dialog_name_input")
                    )
                    OutlinedTextField(
                        value = pRel,
                        onValueChange = { pRel = it },
                        label = { Text("Relationship (e.g. Friend, Colleague, Sister)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("person_dialog_rel_input")
                    )
                    OutlinedTextField(
                        value = pNotes,
                        onValueChange = { pNotes = it },
                        label = { Text("Notes / Context") },
                        maxLines = 3,
                        modifier = Modifier.fillMaxWidth().testTag("person_dialog_notes_input")
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val outcome = if (target == null) {
                            UserIdentityStore.addOrUpdatePerson(ctx, pName, pRel, pNotes)
                        } else {
                            UserIdentityStore.editPerson(ctx, target.id, pName, pRel, pNotes)
                        }
                        when (outcome) {
                            is UserIdentityStore.SaveOutcome.Saved -> {
                                showAddPersonDialog = false
                                editingPerson = null
                                reloadAll()
                                feedbackMsg = "Saved ${outcome.data.name}."
                            }
                            is UserIdentityStore.SaveOutcome.BlockedSensitive -> feedbackMsg = outcome.reason
                            is UserIdentityStore.SaveOutcome.Invalid -> feedbackMsg = outcome.reason
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("person_dialog_save_btn")
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showAddPersonDialog = false
                        editingPerson = null
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Cancel") }
            }
        )
    }

    editingMemory?.let { target ->
        var mText by remember(target) { mutableStateOf(target.content) }
        var mCat by remember(target) { mutableStateOf(target.category) }
        AlertDialog(
            onDismissRequest = { editingMemory = null },
            title = { Text("Edit Memory") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = mText,
                        onValueChange = { mText = it },
                        label = { Text("Memory text") },
                        modifier = Modifier.fillMaxWidth().testTag("edit_memory_dialog_input"),
                        maxLines = 3
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        MaxMindStore.MemoryCategory.entries.forEach { cat ->
                            FilterChip(
                                selected = mCat == cat,
                                onClick = { mCat = cat },
                                label = { Text(cat.labelEn) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        when (val res = MaxMindStore.updateMemory(ctx, target.id, mText, mCat)) {
                            is MaxMindStore.SaveMemoryResult.Saved -> {
                                editingMemory = null
                                reloadAll()
                                feedbackMsg = "Updated memory."
                            }
                            is MaxMindStore.SaveMemoryResult.BlockedSensitive -> feedbackMsg = res.reason
                            is MaxMindStore.SaveMemoryResult.Invalid -> feedbackMsg = res.reason
                        }
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("edit_memory_dialog_save_btn")
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(
                    onClick = { editingMemory = null },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) { Text("Cancel") }
            }
        )
    }
}
