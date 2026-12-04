package com.max.assistant

import android.content.Intent
import android.webkit.WebView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.ui.viewinterop.AndroidView
import com.max.assistant.ui.theme.MaxPrimary
import com.max.assistant.ui.theme.MaxSecondary
import com.max.assistant.ui.theme.MaxSurface
import com.max.assistant.ui.theme.MaxSurfaceVariant
import kotlinx.coroutines.launch

@Composable
fun SocialStudioScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val brain = remember { GeminiBrain(ctx.applicationContext) }

    var platform by remember { mutableStateOf(StudioDataStore.SocialPlatform.INSTAGRAM) }
    var title by remember { mutableStateOf("") }
    var caption by remember { mutableStateOf("") }
    var hashtags by remember { mutableStateOf("") }
    var scheduleText by remember { mutableStateOf("") }
    var attachedUri by remember { mutableStateOf("") }
    var drafts by remember { mutableStateOf(StudioDataStore.loadSocialDrafts(ctx)) }
    var isBusy by remember { mutableStateOf(false) }
    var statusMsg by remember { mutableStateOf<String?>(null) }
    var pendingShareDraft by remember { mutableStateOf<StudioDataStore.SocialPostDraft?>(null) }

    val mediaPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) attachedUri = uri.toString()
    }

    pendingShareDraft?.let { draft ->
        AlertDialog(
            onDismissRequest = { pendingShareDraft = null },
            title = { Text("Confirm Share to ${draft.platform.label}") },
            text = { Text("Android opens the official Share sheet so you review and publish on ${draft.platform.label}. MAX never posts automatically in the background.") },
            confirmButton = {
                Button(onClick = {
                    val shareText = buildString {
                        append(draft.caption.trim())
                        if (draft.hashtags.isNotBlank()) append("\n\n").append(draft.hashtags.trim())
                    }
                    val share = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, shareText)
                    }
                    ctx.startActivity(Intent.createChooser(share, "Share to ${draft.platform.label}"))
                    StudioDataStore.upsertSocialDraft(ctx, draft.copy(status = StudioDataStore.PostStatus.SHARED_VIA_APP))
                    drafts = StudioDataStore.loadSocialDrafts(ctx)
                    pendingShareDraft = null
                }) { Text("Open Share Sheet") }
            },
            dismissButton = {
                TextButton(onClick = { pendingShareDraft = null }) { Text("Cancel") }
            }
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("social_studio_screen"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Column {
                Text("Social Media Studio", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("Drafting · Hashtags · Reminders · Official Share Flow (No fake auto-post)", style = MaterialTheme.typography.labelSmall, color = MaxPrimary)
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StudioDataStore.SocialPlatform.entries.forEach { p ->
                FilterChip(
                    selected = platform == p,
                    onClick = { platform = p },
                    label = { Text(p.label) },
                    modifier = Modifier.heightIn(min = 48.dp)
                )
            }
        }

        OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("Post topic / title") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = caption, onValueChange = { caption = it }, label = { Text("Caption") }, modifier = Modifier.fillMaxWidth(), maxLines = 4)
        OutlinedTextField(value = hashtags, onValueChange = { hashtags = it }, label = { Text("Hashtags") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = scheduleText, onValueChange = { scheduleText = it }, label = { Text("Content calendar slot (e.g. Friday 7 PM)") }, modifier = Modifier.fillMaxWidth())

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    val topic = title.ifBlank { caption }.ifBlank { "Morning productivity tip" }
                    isBusy = true
                    scope.launch {
                        val res = brain.generateStudioText("Write a crisp ${platform.label} caption followed by 5 relevant hashtags on the second line for: $topic")
                        isBusy = false
                        when (res) {
                            is GeminiBrain.Result.Success -> {
                                val parts = res.reply.trim().lines().filter { it.isNotBlank() }
                                val tagLine = parts.lastOrNull { it.contains("#") }.orEmpty()
                                val body = parts.filterNot { it == tagLine }.joinToString("\n").ifBlank { res.reply }
                                caption = body
                                if (tagLine.isNotBlank()) hashtags = tagLine
                            }
                            is GeminiBrain.Result.Error -> statusMsg = res.message
                        }
                    }
                },
                enabled = !isBusy,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("social_generate_caption_button")
            ) {
                Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(if (isBusy) "Writing…" else "AI Caption")
            }

            OutlinedButton(
                onClick = {
                    mediaPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
            ) {
                Icon(Icons.Filled.PhotoLibrary, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(if (attachedUri.isBlank()) "Attach Media" else "Media Ready")
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = {
                    val draft = StudioDataStore.SocialPostDraft(
                        platform = platform,
                        title = title.ifBlank { "Untitled ${platform.label} Post" },
                        caption = caption,
                        hashtags = hashtags,
                        attachedImagePath = attachedUri,
                        scheduleLabel = scheduleText,
                        status = if (scheduleText.isBlank()) StudioDataStore.PostStatus.DRAFT else StudioDataStore.PostStatus.SCHEDULED_REMINDER
                    )
                    StudioDataStore.upsertSocialDraft(ctx, draft)
                    if (scheduleText.isNotBlank()) {
                        AutomationEngine.postReminderNotification(ctx, "Social Reminder: ${draft.title}", "${platform.label} slot: $scheduleText")
                    }
                    drafts = StudioDataStore.loadSocialDrafts(ctx)
                    statusMsg = "Saved draft to Social Studio."
                },
                enabled = caption.isNotBlank() || title.isNotBlank(),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("social_save_draft_button")
            ) {
                Icon(Icons.Filled.NotificationsActive, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Save Draft")
            }

            Button(
                onClick = {
                    pendingShareDraft = StudioDataStore.SocialPostDraft(
                        platform = platform,
                        title = title.ifBlank { platform.label },
                        caption = caption,
                        hashtags = hashtags,
                        attachedImagePath = attachedUri
                    )
                },
                enabled = caption.isNotBlank(),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
            ) {
                Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Share Post")
            }
        }

        statusMsg?.let { msg ->
            Surface(color = MaxSurfaceVariant, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                Text(msg, style = MaterialTheme.typography.bodySmall, color = MaxPrimary, modifier = Modifier.padding(10.dp))
            }
        }

        Text("Saved Drafts & Calendar (${drafts.size})", style = MaterialTheme.typography.titleMedium, color = MaxSecondary)
        drafts.forEach { d ->
            Surface(color = MaxSurface, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("${d.platform.label} · ${d.status.label} · ${d.title}", style = MaterialTheme.typography.titleSmall)
                        if (d.scheduleLabel.isNotBlank()) Text("Calendar: ${d.scheduleLabel}", style = MaterialTheme.typography.labelSmall, color = MaxPrimary)
                        Text(d.caption, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                    }
                    IconButton(onClick = { pendingShareDraft = d }, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Filled.Share, contentDescription = "Share draft")
                    }
                    IconButton(onClick = {
                        StudioDataStore.deleteSocialDraft(ctx, d.id)
                        drafts = StudioDataStore.loadSocialDrafts(ctx)
                    }, modifier = Modifier.size(48.dp)) {
                        Icon(Icons.Filled.Delete, contentDescription = "Delete draft")
                    }
                }
            }
        }
    }
}

@Composable
fun MarketingStudioScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val brain = remember { GeminiBrain(ctx.applicationContext) }

    var profile by remember { mutableStateOf(StudioDataStore.loadBusinessProfile(ctx)) }
    var campaigns by remember { mutableStateOf(StudioDataStore.loadCampaigns(ctx)) }
    var logs by remember { mutableStateOf(StudioDataStore.loadManualPerformanceLogs(ctx)) }
    var ideasOutput by remember { mutableStateOf("") }
    var isBusy by remember { mutableStateOf(false) }

    var newCampTitle by remember { mutableStateOf("") }
    var newCampChannel by remember { mutableStateOf("Instagram + YouTube") }
    var metricCamp by remember { mutableStateOf("") }
    var metricReach by remember { mutableStateOf("") }
    var metricClicks by remember { mutableStateOf("") }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("marketing_studio_screen"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Column {
                Text("Marketing & Business Studio", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("Business Profile · Gemini Campaigns · Manual Performance Log", style = MaterialTheme.typography.labelSmall, color = MaxPrimary)
            }
        }

        OutlinedTextField(
            value = profile.businessName,
            onValueChange = { profile = profile.copy(businessName = it) },
            label = { Text("Business / Brand Name") },
            modifier = Modifier.fillMaxWidth().testTag("marketing_business_name")
        )
        OutlinedTextField(
            value = profile.category,
            onValueChange = { profile = profile.copy(category = it) },
            label = { Text("Industry / Offer") },
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = profile.audience,
            onValueChange = { profile = profile.copy(audience = it) },
            label = { Text("Target Audience & Goal") },
            modifier = Modifier.fillMaxWidth()
        )

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { StudioDataStore.saveBusinessProfile(ctx, profile) },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("marketing_save_profile")
            ) { Text("Save Profile") }

            Button(
                onClick = {
                    StudioDataStore.saveBusinessProfile(ctx, profile)
                    isBusy = true
                    scope.launch {
                        val res = brain.generateStudioText(
                            "Create 3 actionable marketing content & campaign ideas for business '${profile.businessName}' (${profile.category}) targeting '${profile.audience}'."
                        )
                        isBusy = false
                        ideasOutput = when (res) {
                            is GeminiBrain.Result.Success -> res.reply
                            is GeminiBrain.Result.Error -> res.message
                        }
                    }
                },
                enabled = !isBusy,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
            ) {
                Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(if (isBusy) "Thinking…" else "AI Ideas")
            }
        }

        if (ideasOutput.isNotBlank()) {
            Surface(color = MaxSurfaceVariant, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                Text(ideasOutput, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp))
            }
        }

        Surface(color = MaxSurface, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Campaign Planner", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                OutlinedTextField(value = newCampTitle, onValueChange = { newCampTitle = it }, label = { Text("Campaign title") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = newCampChannel, onValueChange = { newCampChannel = it }, label = { Text("Channels & Timeline") }, modifier = Modifier.fillMaxWidth())
                Button(
                    onClick = {
                        if (newCampTitle.isNotBlank()) {
                            StudioDataStore.addCampaign(
                                ctx,
                                StudioDataStore.CampaignPlan(
                                    title = newCampTitle.trim(),
                                    channel = newCampChannel.trim(),
                                    timeline = "Active Plan",
                                    deliverables = profile.audience
                                )
                            )
                            newCampTitle = ""
                            campaigns = StudioDataStore.loadCampaigns(ctx)
                        }
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Add Campaign")
                }
                campaigns.forEach { c ->
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(c.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                            Text(c.channel, style = MaterialTheme.typography.labelSmall, color = MaxSecondary)
                        }
                        IconButton(onClick = {
                            StudioDataStore.deleteCampaign(ctx, c.id)
                            campaigns = StudioDataStore.loadCampaigns(ctx)
                        }, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Filled.Delete, contentDescription = "Delete campaign")
                        }
                    }
                }
            }
        }

        Surface(color = MaxSurface, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Manual Performance Log (User-Entered Metrics)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                OutlinedTextField(value = metricCamp, onValueChange = { metricCamp = it }, label = { Text("Campaign / Post Name") }, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = metricReach, onValueChange = { metricReach = it }, label = { Text("Reach / Views") }, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = metricClicks, onValueChange = { metricClicks = it }, label = { Text("Clicks / Leads") }, modifier = Modifier.weight(1f))
                }
                OutlinedButton(
                    onClick = {
                        if (metricCamp.isNotBlank()) {
                            StudioDataStore.addManualPerformanceLog(
                                ctx,
                                StudioDataStore.ManualPerformanceEntry(
                                    campaignTitle = metricCamp.trim(),
                                    platform = "Manual Log",
                                    impressionsOrReach = metricReach.trim(),
                                    clicksOrLeads = metricClicks.trim()
                                )
                            )
                            metricCamp = ""
                            metricReach = ""
                            metricClicks = ""
                            logs = StudioDataStore.loadManualPerformanceLogs(ctx)
                        }
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) { Text("Record Actual Performance") }
                logs.forEach { l ->
                    Text("• ${l.campaignTitle}: Reach=${l.impressionsOrReach}, Leads=${l.clicksOrLeads}", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
fun CodingStudioScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val brain = remember { GeminiBrain(ctx.applicationContext) }

    var workspace by remember { mutableStateOf(StudioDataStore.loadCodingWorkspace(ctx)) }
    var activeTab by remember { mutableStateOf(0) } // 0=HTML, 1=CSS, 2=JS, 3=Kotlin, 4=Preview
    var aiPrompt by remember { mutableStateOf("") }
    var aiNotes by remember { mutableStateOf(workspace.lastNotes) }
    var isBusy by remember { mutableStateOf(false) }
    var pendingAiOverwrite by remember { mutableStateOf<String?>(null) }

    val exportHtmlLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/html")
    ) { uri ->
        if (uri != null) {
            val html = StudioDataStore.buildCombinedHtmlPreview(workspace)
            ScannerManager.exportTextToUri(ctx, html, uri)
        }
    }

    pendingAiOverwrite?.let { newSnippet ->
        AlertDialog(
            onDismissRequest = { pendingAiOverwrite = null },
            title = { Text("Replace Current Code?") },
            text = { Text("Applying the Gemini output will overwrite the active ${listOf("HTML", "CSS", "JS", "Kotlin").getOrElse(activeTab) { "HTML" }} file. Proceed?") },
            confirmButton = {
                Button(onClick = {
                    val cleaned = newSnippet.replace(Regex("```[a-zA-Z]*\\n?"), "").replace("```", "").trim()
                    workspace = when (activeTab) {
                        1 -> workspace.copy(stylesCss = cleaned)
                        2 -> workspace.copy(appJs = cleaned)
                        3 -> workspace.copy(androidKt = cleaned)
                        else -> workspace.copy(indexHtml = cleaned)
                    }
                    StudioDataStore.saveCodingWorkspace(ctx, workspace)
                    pendingAiOverwrite = null
                }) { Text("Replace Code") }
            },
            dismissButton = {
                TextButton(onClick = { pendingAiOverwrite = null }) { Text("Keep Existing") }
            }
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("coding_studio_screen"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Column {
                Text("Website & Coding Studio", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text("HTML/CSS/JS Live Preview · Kotlin Helper · SAF Export", style = MaterialTheme.typography.labelSmall, color = MaxPrimary)
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("HTML", "CSS", "JS", "Kotlin", "Preview").forEachIndexed { idx, label ->
                FilterChip(
                    selected = activeTab == idx,
                    onClick = { activeTab = idx },
                    label = { Text(label) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("coding_tab_$label")
                )
            }
        }

        if (activeTab == 4) {
            val combinedHtml = remember(workspace) { StudioDataStore.buildCombinedHtmlPreview(workspace) }
            Surface(color = MaxSurface, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth().height(320.dp).testTag("coding_webview_container")) {
                AndroidView(
                    factory = { c ->
                        WebView(c).apply {
                            settings.javaScriptEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            loadDataWithBaseURL(null, combinedHtml, "text/html", "UTF-8", null)
                        }
                    },
                    update = { wv ->
                        wv.loadDataWithBaseURL(null, combinedHtml, "text/html", "UTF-8", null)
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
        } else {
            val currentText = when (activeTab) {
                1 -> workspace.stylesCss
                2 -> workspace.appJs
                3 -> workspace.androidKt
                else -> workspace.indexHtml
            }
            OutlinedTextField(
                value = currentText,
                onValueChange = { updated ->
                    workspace = when (activeTab) {
                        1 -> workspace.copy(stylesCss = updated)
                        2 -> workspace.copy(appJs = updated)
                        3 -> workspace.copy(androidKt = updated)
                        else -> workspace.copy(indexHtml = updated)
                    }
                    StudioDataStore.saveCodingWorkspace(ctx, workspace)
                },
                label = { Text("${listOf("index.html", "styles.css", "app.js", "Android.kt")[activeTab]} Editor") },
                modifier = Modifier.fillMaxWidth().heightIn(min = 180.dp).testTag("coding_editor"),
                maxLines = 12
            )
        }

        OutlinedTextField(
            value = aiPrompt,
            onValueChange = { aiPrompt = it },
            label = { Text("Ask Gemini: generate page, explain error, review code, or write docs") },
            modifier = Modifier.fillMaxWidth(),
            maxLines = 2
        )

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    val current = when (activeTab) {
                        1 -> workspace.stylesCss
                        2 -> workspace.appJs
                        3 -> workspace.androidKt
                        else -> workspace.indexHtml
                    }
                    isBusy = true
                    scope.launch {
                        val res = brain.generateStudioText(
                            "User request: ${aiPrompt.ifBlank { "Improve and modernize this code cleanly." }}\n\nCurrent code:\n$current\n\nOutput clean code only if generating code."
                        )
                        isBusy = false
                        when (res) {
                            is GeminiBrain.Result.Success -> pendingAiOverwrite = res.reply
                            is GeminiBrain.Result.Error -> aiNotes = res.message
                        }
                    }
                },
                enabled = !isBusy,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
            ) {
                Icon(Icons.Filled.Code, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(if (isBusy) "Working…" else "Generate / Update")
            }

            OutlinedButton(
                onClick = {
                    val current = when (activeTab) {
                        1 -> workspace.stylesCss
                        2 -> workspace.appJs
                        3 -> workspace.androidKt
                        else -> workspace.indexHtml
                    }
                    isBusy = true
                    scope.launch {
                        val res = brain.generateStudioText("Review this code for bugs, accessibility, or security issues and suggest brief docs:\n$current")
                        isBusy = false
                        aiNotes = when (res) {
                            is GeminiBrain.Result.Success -> {
                                workspace = workspace.copy(lastNotes = res.reply)
                                StudioDataStore.saveCodingWorkspace(ctx, workspace)
                                res.reply
                            }
                            is GeminiBrain.Result.Error -> res.message
                        }
                    }
                },
                enabled = !isBusy,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
            ) { Text("Review & Docs") }
        }

        OutlinedButton(
            onClick = { exportHtmlLauncher.launch("max_studio_page.html") },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
        ) {
            Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("Export Website (.html)")
        }

        if (aiNotes.isNotBlank()) {
            Surface(color = MaxSurfaceVariant, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                Text(aiNotes, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp))
            }
        }
    }
}
