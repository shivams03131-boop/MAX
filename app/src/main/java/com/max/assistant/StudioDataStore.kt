package com.max.assistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * Persistent data store for MAX Social Media Studio, Marketing & Business Studio,
 * and Website & Coding Studio. Zero fabricated analytics or fake external publishing.
 */
object StudioDataStore {

    enum class SocialPlatform(val label: String) {
        INSTAGRAM("Instagram"),
        FACEBOOK("Facebook"),
        YOUTUBE("YouTube")
    }

    enum class PostStatus(val label: String) {
        DRAFT("Draft"),
        SCHEDULED_REMINDER("Reminder Set"),
        SHARED_VIA_APP("Shared via App")
    }

    data class SocialPostDraft(
        val id: String = UUID.randomUUID().toString(),
        val platform: SocialPlatform = SocialPlatform.INSTAGRAM,
        val title: String,
        val caption: String,
        val hashtags: String = "",
        val attachedImagePath: String = "",
        val scheduleLabel: String = "",
        val status: PostStatus = PostStatus.DRAFT,
        val createdAtMs: Long = System.currentTimeMillis()
    )

    data class MarketingBusinessProfile(
        val businessName: String = "",
        val category: String = "",
        val audience: String = "",
        val goal: String = "",
        val brandVoice: String = "Friendly & Trustworthy"
    )

    data class CampaignPlan(
        val id: String = UUID.randomUUID().toString(),
        val title: String,
        val channel: String,
        val timeline: String,
        val deliverables: String,
        val createdAtMs: Long = System.currentTimeMillis()
    )

    data class ManualPerformanceEntry(
        val id: String = UUID.randomUUID().toString(),
        val campaignTitle: String,
        val platform: String,
        val impressionsOrReach: String,
        val clicksOrLeads: String,
        val note: String = "",
        val loggedAtMs: Long = System.currentTimeMillis()
    )

    data class CodingWorkspace(
        val indexHtml: String = DEFAULT_HTML,
        val stylesCss: String = DEFAULT_CSS,
        val appJs: String = DEFAULT_JS,
        val androidKt: String = DEFAULT_KOTLIN,
        val lastNotes: String = ""
    )

    private const val FILE_STUDIO = "max_studio_data.json"
    private val lock = Any()

    private const val DEFAULT_HTML = """<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="UTF-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  <title>MAX Studio Preview</title>
  <style>{{CSS}}</style>
</head>
<body>
  <main class="card">
    <span class="badge">MAX AI Coding Studio</span>
    <h1>Golden Sunlit Portfolio</h1>
    <p>Edit HTML, CSS, or JS directly or generate with Gemini AI, then test live below.</p>
    <button id="greetBtn" onclick="greetUser()">Say Hello</button>
    <p id="statusMsg"></p>
  </main>
  <script>{{JS}}</script>
</body>
</html>"""

    private const val DEFAULT_CSS = """body {
  margin: 0; font-family: system-ui, sans-serif;
  background: #07070A; color: #FAF9F5;
  display: flex; min-height: 100vh; align-items: center; justify-content: center;
  padding: 20px; box-sizing: border-box;
}
.card {
  max-width: 420px; width: 100%; background: #121218;
  border: 1px solid #F5C43D55; border-radius: 18px; padding: 22px;
  box-shadow: 0 12px 32px rgba(245, 196, 61, 0.14);
}
.badge {
  display: inline-block; background: #3D2E00; color: #F5C43D;
  padding: 4px 10px; border-radius: 99px; font-size: 12px; font-weight: 600;
}
button {
  background: #F5C43D; color: #1B1400; border: none; border-radius: 12px;
  padding: 10px 16px; font-weight: 700; cursor: pointer; margin-top: 8px;
}"""

    private const val DEFAULT_JS = """function greetUser() {
  var el = document.getElementById('statusMsg');
  if (el) el.textContent = 'Interactive JS running live inside MAX preview!';
}"""

    private val DEFAULT_KOTLIN = """@Composable
fun MaxGreetingCard(name: String) {
    Card(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
        Text(text = "Namaste, ${'$'}name!", style = MaterialTheme.typography.titleMedium)
    }
}"""

    fun loadSocialDrafts(ctx: Context): List<SocialPostDraft> = synchronized(lock) {
        val root = readRootLocked(ctx)
        val arr = root.optJSONArray("socialDrafts") ?: return emptyList()
        (0 until arr.length()).mapNotNull { idx ->
            val o = arr.optJSONObject(idx) ?: return@mapNotNull null
            val platform = SocialPlatform.entries.firstOrNull { it.name == o.optString("platform") }
                ?: SocialPlatform.INSTAGRAM
            val status = PostStatus.entries.firstOrNull { it.name == o.optString("status") }
                ?: PostStatus.DRAFT
            SocialPostDraft(
                id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
                platform = platform,
                title = o.optString("title"),
                caption = o.optString("caption"),
                hashtags = o.optString("hashtags"),
                attachedImagePath = o.optString("attachedImagePath"),
                scheduleLabel = o.optString("scheduleLabel"),
                status = status,
                createdAtMs = o.optLong("createdAtMs", 0L)
            )
        }
    }

    fun upsertSocialDraft(ctx: Context, draft: SocialPostDraft) {
        synchronized(lock) {
            val root = readRootLocked(ctx)
            val list = loadSocialDrafts(ctx).toMutableList()
            val idx = list.indexOfFirst { it.id == draft.id }
            if (idx >= 0) list[idx] = draft else list.add(0, draft)
            val arr = JSONArray()
            list.forEach { d ->
                arr.put(
                    JSONObject()
                        .put("id", d.id)
                        .put("platform", d.platform.name)
                        .put("title", d.title)
                        .put("caption", d.caption)
                        .put("hashtags", d.hashtags)
                        .put("attachedImagePath", d.attachedImagePath)
                        .put("scheduleLabel", d.scheduleLabel)
                        .put("status", d.status.name)
                        .put("createdAtMs", d.createdAtMs)
                )
            }
            root.put("socialDrafts", arr)
            writeRootLocked(ctx, root)
        }
    }

    fun deleteSocialDraft(ctx: Context, id: String) {
        synchronized(lock) {
            val root = readRootLocked(ctx)
            val updated = loadSocialDrafts(ctx).filterNot { it.id == id }
            val arr = JSONArray()
            updated.forEach { d ->
                arr.put(
                    JSONObject()
                        .put("id", d.id)
                        .put("platform", d.platform.name)
                        .put("title", d.title)
                        .put("caption", d.caption)
                        .put("hashtags", d.hashtags)
                        .put("attachedImagePath", d.attachedImagePath)
                        .put("scheduleLabel", d.scheduleLabel)
                        .put("status", d.status.name)
                        .put("createdAtMs", d.createdAtMs)
                )
            }
            root.put("socialDrafts", arr)
            writeRootLocked(ctx, root)
        }
    }

    fun loadBusinessProfile(ctx: Context): MarketingBusinessProfile = synchronized(lock) {
        val o = readRootLocked(ctx).optJSONObject("businessProfile") ?: return MarketingBusinessProfile()
        MarketingBusinessProfile(
            businessName = o.optString("businessName"),
            category = o.optString("category"),
            audience = o.optString("audience"),
            goal = o.optString("goal"),
            brandVoice = o.optString("brandVoice", "Friendly & Trustworthy")
        )
    }

    fun saveBusinessProfile(ctx: Context, profile: MarketingBusinessProfile) {
        synchronized(lock) {
            val root = readRootLocked(ctx)
            root.put(
                "businessProfile",
                JSONObject()
                    .put("businessName", profile.businessName)
                    .put("category", profile.category)
                    .put("audience", profile.audience)
                    .put("goal", profile.goal)
                    .put("brandVoice", profile.brandVoice)
            )
            writeRootLocked(ctx, root)
        }
    }

    fun loadCampaigns(ctx: Context): List<CampaignPlan> = synchronized(lock) {
        val arr = readRootLocked(ctx).optJSONArray("campaigns") ?: return emptyList()
        (0 until arr.length()).mapNotNull { idx ->
            val o = arr.optJSONObject(idx) ?: return@mapNotNull null
            CampaignPlan(
                id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
                title = o.optString("title"),
                channel = o.optString("channel"),
                timeline = o.optString("timeline"),
                deliverables = o.optString("deliverables"),
                createdAtMs = o.optLong("createdAtMs", 0L)
            )
        }
    }

    fun addCampaign(ctx: Context, plan: CampaignPlan) {
        synchronized(lock) {
            val root = readRootLocked(ctx)
            val list = loadCampaigns(ctx).toMutableList()
            list.add(0, plan)
            val arr = JSONArray()
            list.forEach { c ->
                arr.put(
                    JSONObject()
                        .put("id", c.id)
                        .put("title", c.title)
                        .put("channel", c.channel)
                        .put("timeline", c.timeline)
                        .put("deliverables", c.deliverables)
                        .put("createdAtMs", c.createdAtMs)
                )
            }
            root.put("campaigns", arr)
            writeRootLocked(ctx, root)
        }
    }

    fun deleteCampaign(ctx: Context, id: String) {
        synchronized(lock) {
            val root = readRootLocked(ctx)
            val list = loadCampaigns(ctx).filterNot { it.id == id }
            val arr = JSONArray()
            list.forEach { c ->
                arr.put(
                    JSONObject()
                        .put("id", c.id)
                        .put("title", c.title)
                        .put("channel", c.channel)
                        .put("timeline", c.timeline)
                        .put("deliverables", c.deliverables)
                        .put("createdAtMs", c.createdAtMs)
                )
            }
            root.put("campaigns", arr)
            writeRootLocked(ctx, root)
        }
    }

    fun loadManualPerformanceLogs(ctx: Context): List<ManualPerformanceEntry> = synchronized(lock) {
        val arr = readRootLocked(ctx).optJSONArray("performanceLogs") ?: return emptyList()
        (0 until arr.length()).mapNotNull { idx ->
            val o = arr.optJSONObject(idx) ?: return@mapNotNull null
            ManualPerformanceEntry(
                id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
                campaignTitle = o.optString("campaignTitle"),
                platform = o.optString("platform"),
                impressionsOrReach = o.optString("impressionsOrReach"),
                clicksOrLeads = o.optString("clicksOrLeads"),
                note = o.optString("note"),
                loggedAtMs = o.optLong("loggedAtMs", 0L)
            )
        }
    }

    fun addManualPerformanceLog(ctx: Context, entry: ManualPerformanceEntry) {
        synchronized(lock) {
            val root = readRootLocked(ctx)
            val list = loadManualPerformanceLogs(ctx).toMutableList()
            list.add(0, entry)
            val arr = JSONArray()
            list.forEach { e ->
                arr.put(
                    JSONObject()
                        .put("id", e.id)
                        .put("campaignTitle", e.campaignTitle)
                        .put("platform", e.platform)
                        .put("impressionsOrReach", e.impressionsOrReach)
                        .put("clicksOrLeads", e.clicksOrLeads)
                        .put("note", e.note)
                        .put("loggedAtMs", e.loggedAtMs)
                )
            }
            root.put("performanceLogs", arr)
            writeRootLocked(ctx, root)
        }
    }

    fun loadCodingWorkspace(ctx: Context): CodingWorkspace = synchronized(lock) {
        val o = readRootLocked(ctx).optJSONObject("codingWorkspace") ?: return CodingWorkspace()
        CodingWorkspace(
            indexHtml = o.optString("indexHtml").ifBlank { DEFAULT_HTML },
            stylesCss = o.optString("stylesCss").ifBlank { DEFAULT_CSS },
            appJs = o.optString("appJs").ifBlank { DEFAULT_JS },
            androidKt = o.optString("androidKt").ifBlank { DEFAULT_KOTLIN },
            lastNotes = o.optString("lastNotes")
        )
    }

    fun saveCodingWorkspace(ctx: Context, workspace: CodingWorkspace) {
        synchronized(lock) {
            val root = readRootLocked(ctx)
            root.put(
                "codingWorkspace",
                JSONObject()
                    .put("indexHtml", workspace.indexHtml)
                    .put("stylesCss", workspace.stylesCss)
                    .put("appJs", workspace.appJs)
                    .put("androidKt", workspace.androidKt)
                    .put("lastNotes", workspace.lastNotes)
            )
            writeRootLocked(ctx, root)
        }
    }

    fun buildCombinedHtmlPreview(workspace: CodingWorkspace): String {
        val base = workspace.indexHtml
        return when {
            base.contains("{{CSS}}") || base.contains("{{JS}}") ->
                base.replace("{{CSS}}", workspace.stylesCss).replace("{{JS}}", workspace.appJs)
            else -> buildString {
                append(base)
                if (!base.contains("<style", ignoreCase = true) && workspace.stylesCss.isNotBlank()) {
                    append("\n<style>\n").append(workspace.stylesCss).append("\n</style>")
                }
                if (!base.contains("<script", ignoreCase = true) && workspace.appJs.isNotBlank()) {
                    append("\n<script>\n").append(workspace.appJs).append("\n</script>")
                }
            }
        }
    }

    fun exportJson(ctx: Context): JSONObject = synchronized(lock) {
        readRootLocked(ctx)
    }

    fun importJson(ctx: Context, root: JSONObject) {
        synchronized(lock) {
            writeRootLocked(ctx, root)
        }
    }

    private fun readRootLocked(ctx: Context): JSONObject {
        val file = File(ctx.filesDir, FILE_STUDIO)
        if (!file.isFile) return JSONObject()
        return runCatching { JSONObject(file.readText()) }.getOrElse { JSONObject() }
    }

    private fun writeRootLocked(ctx: Context, obj: JSONObject) {
        File(ctx.filesDir, FILE_STUDIO).writeText(obj.toString())
    }
}
