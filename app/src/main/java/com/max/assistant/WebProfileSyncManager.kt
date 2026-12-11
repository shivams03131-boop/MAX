package com.max.assistant

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import org.json.JSONObject

/**
 * Two-way Profile Sync & Web Dashboard manager keeping Android Settings, SharedPreferences,
 * Gemini AI context, and the Web Profile Dashboard synchronized cleanly.
 */
object WebProfileSyncManager {

    const val BRIDGE_NAME = "MaxProfileBridge"

    fun exportProfileSyncJson(ctx: Context, syncSource: String = "android"): JSONObject {
        val profile = UserIdentityStore.loadProfile(ctx)
        val prefs = MaxPreferenceStore(ctx)
        return JSONObject()
            .put("schemaVersion", 1)
            .put("syncSource", syncSource)
            .put("syncedAtMs", System.currentTimeMillis())
            .put("assistantName", profile.resolvedAssistantName())
            .put("personalityMode", prefs.loadPersonalityMode().name)
            .put("identityProfile", UserIdentityStore.profileToJson(profile))
    }

    fun applyProfileSyncJson(
        ctx: Context,
        root: JSONObject
    ): UserIdentityStore.SaveOutcome<UserIdentityStore.UserIdentityProfile> {
        val idObj = root.optJSONObject("identityProfile") ?: root
        val current = UserIdentityStore.loadProfile(ctx)
        val candidate = UserIdentityStore.UserIdentityProfile(
            fullName = idObj.optString("fullName", current.fullName),
            preferredName = idObj.optString("preferredName", current.preferredName),
            nickname = idObj.optString("nickname", current.nickname),
            pronunciation = idObj.optString("pronunciation", current.pronunciation),
            assistantName = idObj.optString(
                "assistantName",
                root.optString("assistantName", current.resolvedAssistantName())
            ),
            languagePreference = UserIdentityStore.LanguagePreference.entries.firstOrNull {
                it.name == idObj.optString("languagePreference", current.languagePreference.name)
            } ?: current.languagePreference,
            addressMode = UserIdentityStore.AddressMode.entries.firstOrNull {
                it.name == idObj.optString("addressMode", current.addressMode.name)
            } ?: current.addressMode,
            confirmedName = idObj.optString("fullName", "").isNotBlank() ||
                idObj.optString("preferredName", "").isNotBlank() ||
                idObj.optString("nickname", "").isNotBlank(),
            savedNames = current.savedNames
        )
        val outcome = UserIdentityStore.saveProfile(ctx, candidate)
        if (outcome is UserIdentityStore.SaveOutcome.Saved && MaxController.isInitialized()) {
            MaxController.refreshUserIdentityState(ctx)
        }
        return outcome
    }

    fun buildWebDashboardHtml(ctx: Context): String {
        val initialJson = exportProfileSyncJson(ctx, syncSource = "web_dashboard").toString()
        val quotedInitialJson = JSONObject.quote(initialJson)
        return """<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="UTF-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1.0" />
  <title>MAX AI · Profile Sync Web Dashboard</title>
  <style>
    :root {
      --bg: #08080D;
      --surface: #13131C;
      --surface-2: #1C1C29;
      --primary: #F5C43D;
      --primary-ink: #1B1400;
      --text: #FAF9F5;
      --muted: #B6B3C2;
      --border: rgba(245, 196, 61, 0.28);
    }
    * { box-sizing: border-box; }
    body {
      margin: 0;
      font-family: system-ui, -apple-system, sans-serif;
      background: var(--bg);
      color: var(--text);
      padding: 14px;
    }
    .card {
      max-width: 520px;
      margin: 0 auto;
      background: var(--surface);
      border: 1px solid var(--border);
      border-radius: 16px;
      padding: 16px;
    }
    .badge {
      display: inline-block;
      background: rgba(245, 196, 61, 0.16);
      color: var(--primary);
      padding: 4px 10px;
      border-radius: 999px;
      font-size: 11px;
      font-weight: 700;
      letter-spacing: 0.3px;
    }
    h1 { font-size: 18px; margin: 8px 0 4px; }
    .sub { font-size: 12px; color: var(--muted); margin: 0 0 12px; }
    .preview-box {
      background: var(--surface-2);
      border-left: 3px solid var(--primary);
      border-radius: 10px;
      padding: 10px 12px;
      font-size: 13px;
      margin-bottom: 14px;
    }
    label {
      display: block;
      font-size: 12px;
      font-weight: 600;
      color: var(--muted);
      margin: 10px 0 4px;
    }
    input, select {
      width: 100%;
      min-height: 44px;
      background: var(--surface-2);
      color: var(--text);
      border: 1px solid rgba(255,255,255,0.14);
      border-radius: 10px;
      padding: 8px 12px;
      font-size: 14px;
    }
    .presets {
      display: flex;
      flex-wrap: wrap;
      gap: 6px;
      margin-top: 6px;
    }
    .chip {
      background: var(--surface-2);
      color: var(--text);
      border: 1px solid var(--border);
      border-radius: 999px;
      padding: 6px 12px;
      font-size: 12px;
      font-weight: 600;
      cursor: pointer;
    }
    .chip.active {
      background: var(--primary);
      color: var(--primary-ink);
      border-color: var(--primary);
    }
    .actions {
      display: flex;
      gap: 8px;
      margin-top: 14px;
      flex-wrap: wrap;
    }
    button.primary {
      flex: 1;
      min-height: 46px;
      background: var(--primary);
      color: var(--primary-ink);
      border: none;
      border-radius: 12px;
      font-weight: 700;
      font-size: 14px;
      cursor: pointer;
    }
    button.secondary {
      min-height: 46px;
      background: transparent;
      color: var(--text);
      border: 1px solid var(--border);
      border-radius: 12px;
      padding: 0 14px;
      font-weight: 600;
      cursor: pointer;
    }
    .status {
      margin-top: 10px;
      font-size: 12px;
      color: var(--primary);
      min-height: 18px;
    }
  </style>
</head>
<body>
  <main class="card">
    <span class="badge">Web Dashboard · Android Live Sync</span>
    <h1>Personal Name & Assistant Profile</h1>
    <p class="sub">Changes here sync directly with Android Settings, SharedPreferences, and Gemini AI memory.</p>

    <div class="preview-box" id="greetingPreview"></div>

    <label for="fullName">My Name</label>
    <input id="fullName" type="text" placeholder="e.g. Shivam" oninput="renderPreview()" />

    <label for="assistantName">Assistant Name</label>
    <input id="assistantName" type="text" placeholder="MAX / SONA / JARVIS" oninput="renderPreview()" />
    <div class="presets">
      <button type="button" class="chip" onclick="pickAssistant('MAX')">MAX</button>
      <button type="button" class="chip" onclick="pickAssistant('SONA')">SONA</button>
      <button type="button" class="chip" onclick="pickAssistant('JARVIS')">JARVIS</button>
      <button type="button" class="chip" onclick="pickAssistant('My Assistant')">My Assistant</button>
    </div>

    <label for="preferredName">Preferred Name</label>
    <input id="preferredName" type="text" placeholder="Preferred greeting name" oninput="renderPreview()" />

    <label for="nickname">Nickname</label>
    <input id="nickname" type="text" placeholder="Optional nickname (e.g. Shivu)" oninput="renderPreview()" />

    <label for="languagePreference">Language Preference</label>
    <select id="languagePreference" onchange="renderPreview()">
      <option value="AUTO">Auto (Hindi / English / Hinglish)</option>
      <option value="HINDI">Hindi (हिंदी)</option>
      <option value="ENGLISH">English</option>
      <option value="HINGLISH">Hinglish</option>
    </select>

    <label for="addressMode">Address Style</label>
    <select id="addressMode" onchange="renderPreview()">
      <option value="PREFERRED_NAME">Preferred Name</option>
      <option value="NICKNAME">Nickname</option>
      <option value="FULL_NAME">My Full Name</option>
      <option value="NATURAL">Natural / Context-Aware</option>
    </select>

    <div class="actions">
      <button type="button" class="primary" onclick="saveProfile()">Sync to Android App</button>
      <button type="button" class="secondary" onclick="resetProfile()">Reset</button>
    </div>
    <div class="status" id="syncStatus">Synced cleanly with Android device storage.</div>
  </main>

  <script>
    var embedded = JSON.parse($quotedInitialJson);
    function loadInitial() {
      var data = embedded;
      try {
        if (window.${BRIDGE_NAME} && typeof window.${BRIDGE_NAME}.getProfileJson === 'function') {
          data = JSON.parse(window.${BRIDGE_NAME}.getProfileJson());
        }
      } catch (e) {}
      var p = data.identityProfile || {};
      document.getElementById('fullName').value = p.fullName || '';
      document.getElementById('assistantName').value = p.assistantName || data.assistantName || 'MAX';
      document.getElementById('preferredName').value = p.preferredName || '';
      document.getElementById('nickname').value = p.nickname || '';
      document.getElementById('languagePreference').value = p.languagePreference || 'AUTO';
      document.getElementById('addressMode').value = p.addressMode || 'PREFERRED_NAME';
      renderPreview();
    }

    function pickAssistant(name) {
      document.getElementById('assistantName').value = name;
      renderPreview();
    }

    function renderPreview() {
      var ai = (document.getElementById('assistantName').value || 'MAX').trim() || 'MAX';
      var full = document.getElementById('fullName').value.trim();
      var pref = document.getElementById('preferredName').value.trim();
      var nick = document.getElementById('nickname').value.trim();
      var mode = document.getElementById('addressMode').value;
      var active = mode === 'NICKNAME' ? (nick || pref || full)
                 : mode === 'FULL_NAME' ? (full || pref || nick)
                 : (pref || nick || full);
      var lang = document.getElementById('languagePreference').value;
      var previewEl = document.getElementById('greetingPreview');
      if (lang === 'ENGLISH') {
        previewEl.textContent = active
          ? ('Greeting Preview: "Hello ' + active + "! I'm " + ai + ', how can I help you today?"')
          : ('Greeting Preview: "Hi there! I\'m ' + ai + '. How can I help you?"');
      } else {
        previewEl.textContent = active
          ? ('Greeting Preview: "Hello ' + active + '! मैं ' + ai + ' हूँ, आज मैं आपकी क्या मदद कर सकती हूँ?"')
          : ('Greeting Preview: "हाय! मैं ' + ai + ' हूँ, बताइए आज मैं आपकी क्या मदद कर सकती हूँ?"');
      }
      document.querySelectorAll('.chip').forEach(function(btn) {
        btn.classList.toggle('active', btn.textContent.trim().toLowerCase() === ai.toLowerCase());
      });
    }

    function saveProfile() {
      var full = document.getElementById('fullName').value.trim();
      var pref = document.getElementById('preferredName').value.trim() || full;
      var nick = document.getElementById('nickname').value.trim();
      var ai = (document.getElementById('assistantName').value || 'MAX').trim() || 'MAX';
      var payload = {
        syncSource: 'web_dashboard',
        identityProfile: {
          fullName: full,
          preferredName: pref,
          nickname: nick,
          assistantName: ai,
          languagePreference: document.getElementById('languagePreference').value,
          addressMode: document.getElementById('addressMode').value
        }
      };
      var status = document.getElementById('syncStatus');
      if (window.${BRIDGE_NAME} && typeof window.${BRIDGE_NAME}.saveProfileFromWeb === 'function') {
        var res = JSON.parse(window.${BRIDGE_NAME}.saveProfileFromWeb(JSON.stringify(payload)));
        status.textContent = res.message || 'Synced!';
      } else {
        var blob = new Blob([JSON.stringify(payload, null, 2)], { type: 'application/json' });
        var url = URL.createObjectURL(blob);
        var a = document.createElement('a');
        a.href = url;
        a.download = 'max_profile_sync.json';
        a.click();
        URL.revokeObjectURL(url);
        status.textContent = 'Exported max_profile_sync.json — import it in MAX Memory Dashboard.';
      }
      renderPreview();
    }

    function resetProfile() {
      var status = document.getElementById('syncStatus');
      if (window.${BRIDGE_NAME} && typeof window.${BRIDGE_NAME}.resetProfileFromWeb === 'function') {
        var res = JSON.parse(window.${BRIDGE_NAME}.resetProfileFromWeb());
        loadInitial();
        status.textContent = res.message || 'Profile reset to MAX.';
      } else {
        document.getElementById('fullName').value = '';
        document.getElementById('preferredName').value = '';
        document.getElementById('nickname').value = '';
        document.getElementById('assistantName').value = 'MAX';
        renderPreview();
        status.textContent = 'Reset preview to defaults.';
      }
    }

    loadInitial();
  </script>
</body>
</html>"""
    }

    class WebProfileBridge(
        private val ctx: Context,
        private val onSyncedFromWeb: (UserIdentityStore.UserIdentityProfile, String) -> Unit
    ) {
        private val mainHandler = Handler(Looper.getMainLooper())

        @JavascriptInterface
        fun getProfileJson(): String = exportProfileSyncJson(ctx, syncSource = "web_dashboard").toString()

        @JavascriptInterface
        fun saveProfileFromWeb(jsonStr: String): String {
            return try {
                val obj = JSONObject(jsonStr)
                when (val outcome = applyProfileSyncJson(ctx, obj)) {
                    is UserIdentityStore.SaveOutcome.Saved -> {
                        val msg = "Synced Web Dashboard -> Android (${outcome.data.resolvedAssistantName()})."
                        mainHandler.post { onSyncedFromWeb(outcome.data, msg) }
                        JSONObject().put("ok", true).put("message", msg).toString()
                    }
                    is UserIdentityStore.SaveOutcome.BlockedSensitive -> {
                        JSONObject().put("ok", false).put("message", outcome.reason).toString()
                    }
                    is UserIdentityStore.SaveOutcome.Invalid -> {
                        JSONObject().put("ok", false).put("message", outcome.reason).toString()
                    }
                }
            } catch (e: Exception) {
                JSONObject()
                    .put("ok", false)
                    .put("message", e.message ?: "Invalid profile sync payload")
                    .toString()
            }
        }

        @JavascriptInterface
        fun resetProfileFromWeb(): String {
            val defaults = if (MaxController.isInitialized()) {
                MaxController.resetUserIdentityProfile()
            } else {
                UserIdentityStore.resetProfile(ctx)
            }
            val msg = "Profile reset to default assistant (${defaults.resolvedAssistantName()})."
            mainHandler.post { onSyncedFromWeb(defaults, msg) }
            return JSONObject().put("ok", true).put("message", msg).toString()
        }
    }
}
