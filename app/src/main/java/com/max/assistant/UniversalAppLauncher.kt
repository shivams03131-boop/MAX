package com.max.assistant

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.net.Uri
import android.os.Build
import android.os.Process
import android.os.UserHandle
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import android.util.Log
import kotlin.math.max
import kotlin.math.min

/**
 * Universal Android 8.0 (API 26) through Android 16+ PackageManager & LauncherApps discovery,
 * Android 11+ package visibility compliance (without QUERY_ALL_PACKAGES),
 * Hindi/English/Hinglish phonetic matching, disambiguation, and crash-safe app launching.
 */
object UniversalAppLauncher {

    private const val TAG = "UniversalAppLauncher"

    data class InstalledAppInfo(
        val packageName: String,
        val activityName: String,
        val displayLabel: String,
        val alternateLabels: List<String> = emptyList(),
        val isEnabled: Boolean = true,
        val hasLauncherActivity: Boolean = true,
        val userHandle: UserHandle? = null
    )

    data class AppChoice(
        val label: String,
        val packageName: String,
        val activityName: String,
        val userHandle: UserHandle? = null
    )

    sealed interface MatchDecision {
        data class ExactOrBest(val app: InstalledAppInfo) : MatchDecision
        data class Ambiguous(val candidates: List<InstalledAppInfo>) : MatchDecision
        data object NoMatch : MatchDecision
    }

    sealed interface LaunchOutcome {
        data class Launched(val appLabel: String, val packageName: String) : LaunchOutcome
        data class BlockedByBackgroundRestriction(
            val appLabel: String,
            val packageName: String,
            val notificationPosted: Boolean,
            val isLockScreen: Boolean,
            val reasonDetail: String
        ) : LaunchOutcome
        data class Ambiguous(val query: String, val choices: List<AppChoice>) : LaunchOutcome
        data class Disabled(val appLabel: String, val packageName: String = "") : LaunchOutcome
        data class NoLauncherActivity(val appLabel: String, val packageName: String = "") : LaunchOutcome
        data class LaunchFailed(val appLabel: String, val packageName: String = "") : LaunchOutcome
        data class NotInstalled(val spokenName: String) : LaunchOutcome
    }

    internal val HINDI_ENGLISH_ALIASES = mapOf(
        // Core 12 & common system apps
        "यूट्यूब" to "youtube",
        "युट्यूब" to "youtube",
        "युट्युब" to "youtube",
        "यूटयूब" to "youtube",
        "यू ट्यूब" to "youtube",
        "you tube" to "youtube",
        "u tube" to "youtube",
        "yt" to "youtube",
        "यूट्यूब म्यूजिक" to "youtube music",
        "yt music" to "youtube music",
        "वाइटी म्यूजिक" to "youtube music",
        "क्रोम" to "chrome",
        "क्रॉम" to "chrome",
        "गूगल क्रोम" to "chrome",
        "google chrome" to "chrome",
        "व्हाट्सएप" to "whatsapp",
        "व्हाट्सऐप" to "whatsapp",
        "वॉट्सऐप" to "whatsapp",
        "वाट्सऐप" to "whatsapp",
        "व्हॉट्सॲप" to "whatsapp",
        "व्हॉट्सएप" to "whatsapp",
        "व्हाट्स ऐप" to "whatsapp",
        "whats app" to "whatsapp",
        "what's app" to "whatsapp",
        "इंस्टाग्राम" to "instagram",
        "इंस्टा" to "instagram",
        "insta" to "instagram",
        "कैलकुलेटर" to "calculator",
        "कैलक्यूलेटर" to "calculator",
        "केलकुलेटर" to "calculator",
        "कैल्कुलेटर" to "calculator",
        "calc" to "calculator",
        "गूगल मैप्स" to "google maps",
        "गूगल मैप" to "google maps",
        "मैप्स" to "maps",
        "मॅप्स" to "maps",
        "मैप" to "maps",
        "नक्शा" to "maps",
        "google map" to "google maps",
        "सेटिंग" to "settings",
        "सेटिंग्स" to "settings",
        "सेटिंगस" to "settings",
        "कैमरा" to "camera",
        "कैमेरा" to "camera",
        "गैलरी" to "gallery",
        "गेलरी" to "gallery",
        "गैलेरी" to "gallery",
        "फोटो" to "photos",
        "फ़ोटो" to "photos",
        "फोटोज" to "photos",
        "प्ले स्टोर" to "play store",
        "प्लेस्टोर" to "play store",
        "playstore" to "play store",
        "गूगल प्ले" to "play store",
        "गूगल प्ले स्टोर" to "play store",
        "google play" to "play store",
        "google play store" to "play store",
        "फोन" to "phone",
        "फ़ोन" to "phone",
        "डायलर" to "phone",
        "डायल" to "phone",
        "dialer" to "phone",
        "मैसेज" to "messages",
        "मैसेजेस" to "messages",
        "मैसेजिंग" to "messages",
        "मेसेज" to "messages",
        "संदेश" to "messages",
        "टेक्स्ट" to "messages",
        "sms" to "messages",
        "एसएमएस" to "messages",
        // Additional popular Hindi pronunciations
        "कॉन्टैक्ट" to "contacts",
        "कॉन्टैक्ट्स" to "contacts",
        "फेसबुक" to "facebook",
        "फ़ेसबुक" to "facebook",
        "fb" to "facebook",
        "एफबी" to "facebook",
        "टेलीग्राम" to "telegram",
        "स्नैपचैट" to "snapchat",
        "गूगल" to "google",
        "जीमेल" to "gmail",
        "ब्राउज़र" to "browser",
        "स्पॉटिफाई" to "spotify",
        "नेटफ्लिक्स" to "netflix",
        "घड़ी" to "clock",
        "अलार्म" to "clock",
        "कैलेंडर" to "calendar",
        "फाइल्स" to "files",
        "फ़ाइल मैनेजर" to "files",
        "ड्राइव" to "drive",
        "पेटीएम" to "paytm",
        "फोनपे" to "phonepe",
        "फ़ोनपे" to "phonepe",
        "जीपे" to "google pay",
        "गूगल पे" to "google pay",
        "gpay" to "google pay",
        "अमेज़न" to "amazon",
        "फ्लिपकार्ट" to "flipkart",
        "स्विगी" to "swiggy",
        "ज़ोमैटो" to "zomato",
        "जोमैटो" to "zomato",
        "मीशो" to "meesho",
        "ब्लिंकिट" to "blinkit",
        "ज़ेप्टो" to "zepto",
        "ट्रूकॉलर" to "truecaller",
        "हॉटस्टार" to "hotstar",
        "जियोसिनेमा" to "jiocinema",
        "कैनवा" to "canva",
        "रेडिट" to "reddit",
        "उबर" to "uber",
        "ओला" to "ola",
        "ज़ूम" to "zoom",
        "स्पोटिफाई" to "spotify",
        "स्पॉटीफाई" to "spotify",
        "फेस बुक" to "facebook",
        "इंस्टा ग्राम" to "instagram",
        "कैलक्युलेटर" to "calculator",
        "गणक" to "calculator",
        "नक्शे" to "maps",
        "मानचित्र" to "maps",
        "गूगल मानचित्र" to "google maps",
        "क्रोम ब्राउज़र" to "chrome",
        "व्हाट्सएप्प" to "whatsapp",
        "यूट्यूब ऐप" to "youtube",
        "इंस्टाग्राम ऐप" to "instagram",
        "सेटिंग ऐप" to "settings",
        "जीमेल ऐप" to "gmail",
        "गूगल फोटोज" to "photos"
    )

    /**
     * Canonical Android package IDs for popular apps, verified strictly at runtime against the
     * real PackageManager (never returned unless actually installed on the device).
     */
    internal val KNOWN_APP_PACKAGES: Map<String, List<String>> = mapOf(
        "youtube" to listOf("com.google.android.youtube"),
        "youtube music" to listOf("com.google.android.apps.youtube.music"),
        "whatsapp" to listOf("com.whatsapp", "com.whatsapp.w4b"),
        "whatsapp business" to listOf("com.whatsapp.w4b"),
        "chrome" to listOf("com.android.chrome", "com.chrome.beta"),
        "google chrome" to listOf("com.android.chrome", "com.chrome.beta"),
        "browser" to listOf("com.android.chrome", "com.sec.android.app.sbrowser", "org.mozilla.firefox"),
        "instagram" to listOf("com.instagram.android", "com.instagram.lite"),
        "maps" to listOf("com.google.android.apps.maps", "com.google.android.apps.mapslite"),
        "google maps" to listOf("com.google.android.apps.maps", "com.google.android.apps.mapslite"),
        "calculator" to listOf(
            "com.google.android.calculator",
            "com.android.calculator2",
            "com.sec.android.app.popupcalculator",
            "com.miui.calculator",
            "com.oneplus.calculator",
            "com.coloros.calculator",
            "com.oplus.calculator"
        ),
        "google calculator" to listOf("com.google.android.calculator"),
        "settings" to listOf("com.android.settings"),
        "play store" to listOf("com.android.vending"),
        "google play" to listOf("com.android.vending"),
        "google play store" to listOf("com.android.vending"),
        "gmail" to listOf("com.google.android.gm"),
        "photos" to listOf("com.google.android.apps.photos"),
        "gallery" to listOf("com.google.android.apps.photos", "com.android.gallery3d", "com.miui.gallery"),
        "camera" to listOf("com.android.camera2", "com.sec.android.app.camera"),
        "phone" to listOf("com.google.android.dialer", "com.android.dialer", "com.samsung.android.dialer"),
        "messages" to listOf("com.google.android.apps.messaging", "com.android.mms", "com.samsung.android.messaging"),
        "contacts" to listOf("com.google.android.contacts", "com.android.contacts"),
        "calendar" to listOf("com.google.android.calendar"),
        "clock" to listOf("com.google.android.deskclock", "com.android.deskclock"),
        "drive" to listOf("com.google.android.apps.docs"),
        "files" to listOf("com.google.android.apps.nbu.files", "com.android.documentsui"),
        "facebook" to listOf("com.facebook.katana", "com.facebook.lite"),
        "messenger" to listOf("com.facebook.orca"),
        "telegram" to listOf("org.telegram.messenger"),
        "spotify" to listOf("com.spotify.music"),
        "snapchat" to listOf("com.snapchat.android"),
        "twitter" to listOf("com.twitter.android"),
        "x" to listOf("com.twitter.android"),
        "linkedin" to listOf("com.linkedin.android"),
        "netflix" to listOf("com.netflix.mediaclient"),
        "amazon" to listOf("in.amazon.mShop.android.shopping"),
        "flipkart" to listOf("com.flipkart.android"),
        "phonepe" to listOf("com.phonepe.app"),
        "paytm" to listOf("net.one97.paytm"),
        "google pay" to listOf("com.google.android.apps.nbu.paisa.user"),
        "zomato" to listOf("com.application.zomato"),
        "swiggy" to listOf("in.swiggy.android"),
        "blinkit" to listOf("com.grofers.customerapp"),
        "zepto" to listOf("com.zeptoconsumerapp"),
        "canva" to listOf("com.canva.editor"),
        "truecaller" to listOf("com.truecaller"),
        "hotstar" to listOf("in.startv.hotstar"),
        "jiocinema" to listOf("com.jio.media.ondemand")
    )

    private val REVERSE_ALIAS_GROUPS: Map<String, List<String>> by lazy {
        val grouped = HashMap<String, LinkedHashSet<String>>()
        for ((aliasKey, targetValue) in HINDI_ENGLISH_ALIASES) {
            val target = targetValue.lowercase()
            val bucket = grouped.getOrPut(target) { LinkedHashSet() }
            bucket.add(aliasKey.lowercase())
        }
        grouped.mapValues { it.value.toList() }
    }

    private val NON_APP_QUERY_STOPWORDS = setOf(
        "explain", "explaining", "tell", "write", "about", "what", "why", "how", "when", "where",
        "who", "which", "meaning", "conversation", "story", "poem", "joke", "recipe",
        "क्या", "क्यों", "कैसे", "कब", "कहाँ", "कौन", "बताओ", "समझाओ", "लिखो", "मतलब"
    )

    fun isLikelyNonAppSentence(spokenQuery: String): Boolean {
        val cleaned = spokenQuery.trim().lowercase()
        if (cleaned.isBlank()) return true
        val words = cleaned.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.size > 4) return true
        return words.any { it in NON_APP_QUERY_STOPWORDS }
    }

    /**
     * Discovers installed launchable apps and refreshes the central AppLaunchManager registry
     * across Android 8.0 (API 26) through Android 16+ while respecting Android 11+ <queries> rules.
     */
    fun discoverLaunchableApps(ctx: Context): List<InstalledAppInfo> =
        AppLaunchManager.refreshRegistry(ctx)

    internal fun queryRawLaunchableApps(ctx: Context): List<InstalledAppInfo> {
        val pm = ctx.packageManager
        val discovered = LinkedHashMap<String, InstalledAppInfo>()

        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val enabledResults = queryActivitiesCompat(pm, launcherIntent, 0)
        val directBootFlags = PackageManager.MATCH_DIRECT_BOOT_AWARE or PackageManager.MATCH_DIRECT_BOOT_UNAWARE
        val directBootResults = queryActivitiesCompat(pm, launcherIntent, directBootFlags)
        val allLauncherResults = queryActivitiesCompat(pm, launcherIntent, PackageManager.MATCH_ALL)
        val disabledAwareResults = queryActivitiesCompat(
            pm,
            launcherIntent,
            PackageManager.MATCH_DISABLED_COMPONENTS
        )

        val infoIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_INFO)
        val infoResults = queryActivitiesCompat(pm, infoIntent, 0)

        fun record(ri: ResolveInfo, isLauncher: Boolean) {
            val ai = ri.activityInfo ?: return
            val pkg = ai.packageName ?: return
            val act = ai.name ?: return
            val key = "$pkg/$act"
            if (discovered.containsKey(key)) return

            val activityLabel = cleanDisplayLabel(safeLoadLabel(pm, ri))
            val appLabel = cleanDisplayLabel(safeLoadAppLabel(pm, ai.applicationInfo))
            val displayLabel = activityLabel.ifBlank { appLabel }.ifBlank { readablePackageTail(pkg) }
            val alternates = buildList {
                if (activityLabel.isNotBlank()) add(activityLabel)
                if (appLabel.isNotBlank() && !appLabel.equals(activityLabel, ignoreCase = true)) {
                    add(appLabel)
                }
                val tail = readablePackageTail(pkg)
                if (tail.isNotBlank()) add(tail)
                canonicalAliasesForPackage(pkg).forEach { add(it) }
            }.distinct()

            val componentState = try {
                pm.getComponentEnabledSetting(ComponentName(pkg, act))
            } catch (_: Exception) {
                PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
            }
            val appEnabled = ai.applicationInfo?.enabled ?: true
            val compEnabled = when (componentState) {
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
                PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED -> false
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
                else -> ai.enabled
            }
            val isEnabled = appEnabled && compEnabled
            val launchable = isLauncher || safeGetLaunchIntentForPackage(pm, pkg) != null

            discovered[key] = InstalledAppInfo(
                packageName = pkg,
                activityName = act,
                displayLabel = displayLabel,
                alternateLabels = alternates,
                isEnabled = isEnabled,
                hasLauncherActivity = launchable
            )
        }

        enabledResults.forEach { record(it, isLauncher = true) }
        directBootResults.forEach { record(it, isLauncher = true) }
        allLauncherResults.forEach { record(it, isLauncher = true) }
        disabledAwareResults.forEach { record(it, isLauncher = true) }
        infoResults.forEach { record(it, isLauncher = false) }
        discoverLauncherAppsProfiles(ctx, pm, discovered)
        discoverCanonicalPackages(pm, discovered)

        Log.d(TAG, "Discovered ${discovered.size} app entries via PackageManager/LauncherApps.")
        return discovered.values.toList()
    }

    private fun discoverCanonicalPackages(
        pm: PackageManager,
        discovered: LinkedHashMap<String, InstalledAppInfo>
    ) {
        val seenPackages = discovered.values.map { it.packageName }.toHashSet()
        for ((canonicalName, pkgs) in KNOWN_APP_PACKAGES) {
            for (pkg in pkgs) {
                if (pkg in seenPackages) continue
                val probed = probeInstalledPackageInfo(pm, pkg, canonicalName) ?: continue
                seenPackages.add(pkg)
                val key = if (probed.activityName.isNotBlank()) {
                    "$pkg/${probed.activityName}"
                } else {
                    "$pkg/main"
                }
                discovered[key] = probed
            }
        }
    }

    private fun discoverLauncherAppsProfiles(
        ctx: Context,
        pm: PackageManager,
        discovered: LinkedHashMap<String, InstalledAppInfo>
    ) {
        val launcherApps = try {
            ctx.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps
        } catch (_: Exception) {
            null
        } ?: return

        val myUser = Process.myUserHandle()
        val profiles = try {
            launcherApps.profiles.orEmpty()
        } catch (_: Exception) {
            emptyList()
        }

        for (profile in profiles) {
            val activities = try {
                launcherApps.getActivityList(null, profile).orEmpty()
            } catch (_: Exception) {
                emptyList()
            }
            for (info in activities) {
                val component = info.componentName ?: continue
                val pkg = component.packageName ?: continue
                val act = component.className ?: continue
                val isPrimary = profile == myUser
                val key = if (isPrimary) "$pkg/$act" else "$pkg/$act#${profile.hashCode()}"
                if (discovered.containsKey(key)) continue

                val label = cleanDisplayLabel(
                    try {
                        info.label?.toString()?.trim().orEmpty()
                    } catch (_: Exception) {
                        ""
                    }
                )
                val appLabel = cleanDisplayLabel(safeLoadAppLabel(pm, info.applicationInfo))
                val displayLabel = label.ifBlank { appLabel }.ifBlank { readablePackageTail(pkg) }
                val alternates = buildList {
                    if (label.isNotBlank()) add(label)
                    if (appLabel.isNotBlank() && !appLabel.equals(label, ignoreCase = true)) {
                        add(appLabel)
                    }
                    val tail = readablePackageTail(pkg)
                    if (tail.isNotBlank()) add(tail)
                    canonicalAliasesForPackage(pkg).forEach { add(it) }
                }.distinct()

                val isEnabled = try {
                    launcherApps.isPackageEnabled(pkg, profile)
                } catch (_: Exception) {
                    true
                }

                discovered[key] = InstalledAppInfo(
                    packageName = pkg,
                    activityName = act,
                    displayLabel = displayLabel,
                    alternateLabels = alternates,
                    isEnabled = isEnabled,
                    hasLauncherActivity = true,
                    userHandle = if (isPrimary) null else profile
                )
            }
        }
    }

    /**
     * Returns deduplicated launchable apps installed on the device, sorted alphabetically by label.
     */
    fun listLaunchableAppsSorted(
        ctx: Context,
        includeDisabled: Boolean = true
    ): List<InstalledAppInfo> =
        AppLaunchManager.listLaunchableAppsSorted(ctx, includeDisabled)

    /**
     * Searches actual installed launchable apps matching [query] across Hindi, English, and Hinglish.
     */
    fun searchInstalledApps(ctx: Context, query: String): List<InstalledAppInfo> {
        val installed = listLaunchableAppsSorted(ctx, includeDisabled = true)
        val cleaned = cleanSpokenAppName(query)
        if (cleaned.isBlank()) return installed
        val variants = buildQueryVariants(cleaned)
        return installed
            .map { app -> app to scoreCandidate(variants, app) }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
            .map { it.first }
    }

    fun resolveAndLaunch(ctx: Context, spokenRaw: String, isHindi: Boolean = true): LaunchOutcome {
        val cleaned = cleanSpokenAppName(spokenRaw)
        if (cleaned.isBlank()) {
            Log.w(TAG, "resolveAndLaunch skipped blank query from raw='$spokenRaw'")
            return LaunchOutcome.NotInstalled(spokenRaw.trim())
        }

        val pm = ctx.packageManager
        val installed = discoverLaunchableApps(ctx)

        // Direct package ID match (e.g., user or automation passes "com.whatsapp")
        if (cleaned.contains('.') && PACKAGE_NAME_REGEX.matches(cleaned)) {
            val directMatch = installed.firstOrNull { it.packageName.equals(cleaned, ignoreCase = true) }
                ?: probeInstalledPackageInfo(pm, cleaned, null)
            if (directMatch != null) {
                Log.i(TAG, "Direct package match resolved '$cleaned' -> ${directMatch.packageName}")
                return launchInstalledApp(ctx, directMatch, isHindi)
            }
        }

        val decision = matchApps(cleaned, installed)
        return when (decision) {
            is MatchDecision.ExactOrBest -> {
                Log.i(
                    TAG,
                    "Matched '$cleaned' -> ${decision.app.displayLabel} (${decision.app.packageName}, enabled=${decision.app.isEnabled})"
                )
                launchInstalledApp(ctx, decision.app, isHindi)
            }
            is MatchDecision.Ambiguous -> {
                Log.i(
                    TAG,
                    "Ambiguous match for '$cleaned': ${decision.candidates.joinToString { "${it.displayLabel}(${it.packageName})" }}"
                )
                LaunchOutcome.Ambiguous(
                    query = cleaned,
                    choices = decision.candidates.map {
                        AppChoice(
                            label = it.displayLabel,
                            packageName = it.packageName,
                            activityName = it.activityName,
                            userHandle = it.userHandle
                        )
                    }
                )
            }
            MatchDecision.NoMatch -> {
                val aliasTarget = normalizeAliasTarget(cleaned)
                val directPackageFallback = probeKnownPackageForQuery(pm, aliasTarget, cleaned)
                if (directPackageFallback != null) {
                    Log.i(
                        TAG,
                        "Canonical PackageManager fallback matched '$cleaned' -> ${directPackageFallback.displayLabel} (${directPackageFallback.packageName})"
                    )
                    return launchInstalledApp(ctx, directPackageFallback, isHindi)
                }

                val categoryResult = trySystemCategoryIntent(ctx, aliasTarget, cleaned, isHindi)
                if (categoryResult != null) {
                    Log.i(TAG, "System category fallback for '$cleaned' ('$aliasTarget') -> $categoryResult")
                    return categoryResult
                }

                Log.w(
                    TAG,
                    "App '$cleaned' (alias='$aliasTarget') not found among ${installed.size} discovered apps."
                )
                LaunchOutcome.NotInstalled(cleaned)
            }
        }
    }

    fun launchChoice(ctx: Context, choice: AppChoice, isHindi: Boolean = true): LaunchOutcome {
        val info = InstalledAppInfo(
            packageName = choice.packageName,
            activityName = choice.activityName,
            displayLabel = choice.label,
            isEnabled = true,
            hasLauncherActivity = true,
            userHandle = choice.userHandle
        )
        return launchInstalledApp(ctx, info, isHindi)
    }

    internal fun buildLaunchIntentForApp(pm: PackageManager, app: InstalledAppInfo): Intent? {
        return safeGetLaunchIntentForPackage(pm, app.packageName)
            ?: if (app.hasLauncherActivity && app.activityName.isNotBlank()) {
                Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                    .setClassName(app.packageName, app.activityName)
            } else {
                null
            }
    }

    internal fun launchInstalledApp(
        ctx: Context,
        app: InstalledAppInfo,
        isHindi: Boolean = true
    ): LaunchOutcome =
        AppLaunchManager.launchInstalledApp(ctx, app, isHindi)

    internal fun matchApps(rawQuery: String, installedApps: List<InstalledAppInfo>): MatchDecision {
        val cleaned = cleanSpokenAppName(rawQuery)
        if (cleaned.isBlank() || installedApps.isEmpty()) return MatchDecision.NoMatch

        val queryVariants = buildQueryVariants(cleaned)
        val scored = mutableListOf<Pair<InstalledAppInfo, Int>>()

        for (app in installedApps) {
            val bestScore = scoreCandidate(queryVariants, app)
            if (bestScore > 0) {
                scored.add(app to bestScore)
            }
        }

        if (scored.isEmpty()) return MatchDecision.NoMatch

        // Deduplicate by packageName keeping highest score for that package
        val byPackage = LinkedHashMap<String, Pair<InstalledAppInfo, Int>>()
        for ((app, score) in scored.sortedByDescending { it.second }) {
            val existing = byPackage[app.packageName]
            if (existing == null || score > existing.second) {
                byPackage[app.packageName] = app to score
            }
        }
        val ranked = byPackage.values.sortedWith(
            compareByDescending<Pair<InstalledAppInfo, Int>> { it.second }
                .thenByDescending { it.first.hasLauncherActivity }
                .thenBy { it.first.displayLabel.length }
        )

        val topScore = ranked.first().second

        // Exact / alias-exact tier: select immediately unless multiple distinct packages both match exactly
        if (topScore >= SCORE_COMPACT_EXACT) {
            val exactMatches = ranked.filter { it.second >= SCORE_COMPACT_EXACT }.map { it.first }
            return if (exactMatches.size == 1) {
                MatchDecision.ExactOrBest(exactMatches.first())
            } else {
                MatchDecision.Ambiguous(exactMatches.take(MAX_DISAMBIGUATION_CHOICES))
            }
        }

        // Near-tie check for partial/token/fuzzy matches so MAX never launches an unrelated app blindly
        val closeMatches = ranked
            .filter { topScore - it.second <= AMBIGUITY_MARGIN }
            .map { it.first }

        return if (closeMatches.size > 1) {
            MatchDecision.Ambiguous(closeMatches.take(MAX_DISAMBIGUATION_CHOICES))
        } else {
            MatchDecision.ExactOrBest(ranked.first().first)
        }
    }

    private fun buildQueryVariants(cleaned: String): List<String> {
        val lower = cleaned.lowercase()
        val withoutArticle = lower.replace(Regex("^(?:the|my|a|an)\\s+"), "").trim()
            .takeIf { it.isNotBlank() && it != lower }
        val alias = HINDI_ENGLISH_ALIASES[lower] ?: withoutArticle?.let { HINDI_ENGLISH_ALIASES[it] }
        val canonicalKey = (alias ?: withoutArticle ?: lower).lowercase()
        val reverseAliases = REVERSE_ALIAS_GROUPS[canonicalKey].orEmpty()
        val transliterated = if (hasDevanagari(lower)) devanagariToLatin(lower) else null
        val diphthongVariants = if (transliterated != null && transliterated.contains(Regex("a+i"))) {
            listOf(
                transliterated.replace(Regex("a+i"), "i"),
                transliterated.replace(Regex("a+i([bcdfghjklmnpqrstvwxz]+)$"), "i$1e")
            )
        } else {
            emptyList()
        }
        val vendorStripped = (listOfNotNull(lower, withoutArticle, alias, transliterated) + diphthongVariants)
            .mapNotNull { candidate ->
                when {
                    candidate.startsWith("google ") && candidate.length > 7 ->
                        candidate.removePrefix("google ").trim()
                    candidate.startsWith("microsoft ") && candidate.length > 10 ->
                        candidate.removePrefix("microsoft ").trim()
                    else -> null
                }
            }
        val extraReverseAliases = vendorStripped.flatMap { REVERSE_ALIAS_GROUPS[it].orEmpty() }
        return (listOfNotNull(lower, withoutArticle, alias, transliterated) +
            diphthongVariants +
            vendorStripped +
            reverseAliases +
            extraReverseAliases)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
    }

    private fun scoreCandidate(queryVariants: List<String>, app: InstalledAppInfo): Int {
        val labels = (listOf(app.displayLabel) + app.alternateLabels)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()

        var maxScore = 0
        for (q in queryVariants) {
            val qCompact = compactAlphaNum(q)
            val qPhonetic = phoneticKey(q)
            for (label in labels) {
                val lLower = label.lowercase()
                val lCompact = compactAlphaNum(lLower)
                val lPhonetic = phoneticKey(lLower)

                val score = when {
                    lLower == q -> SCORE_EXACT
                    qCompact.isNotEmpty() && lCompact == qCompact -> SCORE_COMPACT_EXACT
                    qPhonetic.length >= 3 && lPhonetic == qPhonetic -> SCORE_PHONETIC_EXACT
                    isWholeWordMatch(q, lLower) -> SCORE_WORD_EXACT
                    qCompact.length >= 4 && lCompact.startsWith(qCompact) -> SCORE_PREFIX
                    qCompact.length >= 4 && lCompact.contains(qCompact) -> SCORE_CONTAINS
                    qCompact.length >= 4 && lCompact.length >= 4 -> {
                        val sim = max(
                            similarity(qCompact, lCompact),
                            if (qPhonetic.length >= 3 && lPhonetic.length >= 3) {
                                similarity(qPhonetic, lPhonetic)
                            } else {
                                0.0
                            }
                        )
                        if (sim >= FUZZY_THRESHOLD) {
                            SCORE_FUZZY_BASE + ((sim - FUZZY_THRESHOLD) * 350.0).toInt()
                        } else {
                            0
                        }
                    }
                    else -> 0
                }
                if (score > maxScore) maxScore = score
            }
        }
        return maxScore
    }

    private fun isWholeWordMatch(query: String, labelLower: String): Boolean {
        val qTokens = query.split(Regex("[\\s._-]+")).filter { it.isNotBlank() }
        if (qTokens.size != 1) return false
        val qTok = qTokens.first()
        if (qTok.length < 3) return false
        val lTokens = labelLower.split(Regex("[\\s._-]+")).filter { it.isNotBlank() }
        return lTokens.size > 1 && lTokens.any { it == qTok }
    }

    internal fun cleanSpokenAppName(raw: String): String =
        raw.trim()
            .trimEnd('.', '?', '!', '।', ',')
            .replace(
                Regex(
                    "^(?:मेरे\\s+(?:फोन|फ़ोन|मोबाइल|डिवाइस)\\s+में|मेरे\\s+फोन\\s+पे|(?:फोन|फ़ोन|मोबाइल)\\s+में|mere\\s+(?:phone|mobile)\\s+(?:mein|me|mai)|(?:in|on)\\s+(?:my\\s+)?(?:phone|mobile|device))\\s+",
                    RegexOption.IGNORE_CASE
                ),
                ""
            )
            .replace(
                Regex(
                    "\\s+(?:in\\s+(?:my\\s+)?(?:phone|mobile)|on\\s+(?:my\\s+)?phone|(?:फोन|फ़ोन)\\s+में)$",
                    RegexOption.IGNORE_CASE
                ),
                ""
            )
            .replace(Regex("\\s+(?:को|ko)$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+(?:app|ऐप|एप|application)$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+(?:को|ko)$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+"), " ")
            .trim()

    @Volatile
    private var lastLaunchedPackage: String = ""

    @Volatile
    private var lastLaunchedAtMs: Long = 0L

    fun shouldBlockDuplicateLaunch(packageName: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (packageName.isBlank()) return false
        return packageName == lastLaunchedPackage && (nowMs - lastLaunchedAtMs) in 0L until DUPLICATE_LAUNCH_WINDOW_MS
    }

    fun recordAppLaunch(packageName: String, nowMs: Long = System.currentTimeMillis()) {
        if (packageName.isBlank()) return
        lastLaunchedPackage = packageName
        lastLaunchedAtMs = nowMs
    }

    internal fun resetLaunchGuardForTesting() {
        lastLaunchedPackage = ""
        lastLaunchedAtMs = 0L
    }

    internal fun hasDevanagari(text: String): Boolean = text.any { it in '\u0900'..'\u097F' }

    /**
     * Converts Devanagari pronunciation (as output by hi-IN SpeechRecognizer for English app names)
     * into an approximate Latin spelling so unseen apps match installed English labels cleanly.
     */
    internal fun devanagariToLatin(input: String): String {
        val consonants = mapOf(
            'क' to "k", 'ख' to "kh", 'ग' to "g", 'घ' to "gh", 'ङ' to "n",
            'च' to "ch", 'छ' to "chh", 'ज' to "j", 'झ' to "jh", 'ञ' to "n",
            'ट' to "t", 'ठ' to "th", 'ड' to "d", 'ढ' to "dh", 'ण' to "n",
            'त' to "t", 'थ' to "th", 'द' to "d", 'ध' to "dh", 'न' to "n",
            'प' to "p", 'फ' to "f", 'ब' to "b", 'भ' to "bh", 'म' to "m",
            'य' to "y", 'र' to "r", 'ल' to "l", 'व' to "v", 'श' to "sh",
            'ष' to "sh", 'स' to "s", 'ह' to "h",
            '\u0958' to "q", '\u0959' to "kh", '\u095A' to "g",
            '\u095B' to "z", '\u095C' to "r", '\u095D' to "rh", '\u095E' to "f"
        )
        val nuktaOverrides = mapOf(
            'क' to "q", 'ख' to "kh", 'ग' to "g", 'ज' to "z", 'ड' to "r", 'ढ' to "rh", 'फ' to "f"
        )
        val independentVowels = mapOf(
            'अ' to "a", 'आ' to "aa", 'इ' to "i", 'ई' to "i", 'उ' to "u", 'ऊ' to "u",
            'ए' to "e", 'ऐ' to "ae", 'ओ' to "o", 'औ' to "au", 'ऑ' to "o", 'ऍ' to "e", 'ऋ' to "ri"
        )
        val matras = mapOf(
            'ा' to "aa", 'ि' to "i", 'ी' to "i", 'ु' to "u", 'ू' to "u",
            'े' to "e", 'ै' to "ae", 'ो' to "o", 'ौ' to "au", 'ॉ' to "o", 'ॅ' to "e", 'ृ' to "ri"
        )
        val sb = StringBuilder()
        var i = 0
        while (i < input.length) {
            val ch = input[i]
            val hasNukta = input.getOrNull(i + 1) == '\u093C'
            val mappedConsonant = when {
                hasNukta -> nuktaOverrides[ch] ?: consonants[ch]
                else -> consonants[ch]
            }
            if (mappedConsonant != null) {
                if (hasNukta) i += 1
                sb.append(mappedConsonant)
                val next = input.getOrNull(i + 1)
                when {
                    next == '\u094D' -> i += 1
                    next != null && matras.containsKey(next) -> {
                        sb.append(matras[next])
                        i += 1
                    }
                    next != null && !next.isWhitespace() && next != 'ं' && next != 'ँ' -> {
                        sb.append('a')
                    }
                }
            } else when {
                independentVowels.containsKey(ch) -> sb.append(independentVowels[ch])
                matras.containsKey(ch) -> sb.append(matras[ch])
                ch == 'ं' || ch == 'ँ' -> sb.append('n')
                ch == 'ः' -> sb.append('h')
                ch != '\u094D' && ch != '\u093C' -> sb.append(ch)
            }
            i += 1
        }
        return sb.toString()
    }

    internal fun phoneticKey(raw: String): String {
        val base = (if (hasDevanagari(raw)) devanagariToLatin(raw) else raw)
            .lowercase()
            .replace(Regex("[^a-z0-9]"), "")
            .replace("ph", "f")
            .replace("gh", "g")
            .replace("kh", "k")
            .replace("sh", "s")
            .replace("ch", "c")
            .replace("th", "t")
            .replace("dh", "d")
            .replace("bh", "b")
            .replace("ee", "i")
            .replace("ea", "i")
            .replace("oo", "u")
            .replace("ai", "e")
            .replace("ae", "e")
            .replace("au", "o")
            .replace("aa", "a")
            .replace('q', 'k')
            .replace('c', 'k')
            .replace('w', 'v')
            .replace('z', 'j')
            .replace('y', 'i')
        val silentETrimmed = if (base.length >= 4) {
            base.replace(Regex("([bcdfghjklmnpqrstvwxz])e$"), "$1")
        } else {
            base
        }
        // Collapse repeated adjacent characters
        val collapsed = StringBuilder()
        var prev = '\u0000'
        for (c in silentETrimmed) {
            if (c != prev) {
                collapsed.append(c)
                prev = c
            }
        }
        return collapsed.toString()
    }

    private fun compactAlphaNum(raw: String): String =
        raw.lowercase().replace(Regex("[^\\p{L}\\p{N}]"), "")

    internal fun similarity(a: String, b: String): Double {
        if (a == b) return 1.0
        val maxLen = max(a.length, b.length)
        if (maxLen == 0) return 1.0
        val dist = levenshtein(a, b)
        return 1.0 - (dist.toDouble() / maxLen.toDouble())
    }

    private fun levenshtein(a: String, b: String): Int {
        val m = a.length
        val n = b.length
        val dp = IntArray(n + 1) { it }
        for (i in 1..m) {
            var prev = dp[0]
            dp[0] = i
            for (j in 1..n) {
                val temp = dp[j]
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                dp[j] = min(min(dp[j] + 1, dp[j - 1] + 1), prev + cost)
                prev = temp
            }
        }
        return dp[n]
    }

    private fun trySystemCategoryIntent(
        ctx: Context,
        normalizedTarget: String,
        spokenLabel: String,
        isHindi: Boolean
    ): LaunchOutcome? {
        val (label, intent) = when (normalizedTarget) {
            "phone" -> "Phone" to Intent(Intent.ACTION_DIAL)
            "messages" -> "Messages" to Intent.makeMainSelectorActivity(
                Intent.ACTION_MAIN,
                Intent.CATEGORY_APP_MESSAGING
            )
            "camera" -> "Camera" to Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
            "settings" -> "Settings" to Intent(Settings.ACTION_SETTINGS)
            "contacts" -> "Contacts" to Intent(
                Intent.ACTION_VIEW,
                ContactsContract.Contacts.CONTENT_URI
            )
            "gallery", "photos", "google photos" -> "Gallery" to Intent.makeMainSelectorActivity(
                Intent.ACTION_MAIN,
                Intent.CATEGORY_APP_GALLERY
            )
            "calculator", "google calculator" -> "Calculator" to Intent.makeMainSelectorActivity(
                Intent.ACTION_MAIN,
                Intent.CATEGORY_APP_CALCULATOR
            )
            "maps", "google maps", "map", "google map" -> "Maps" to Intent.makeMainSelectorActivity(
                Intent.ACTION_MAIN,
                Intent.CATEGORY_APP_MAPS
            )
            "play store", "google play", "google play store", "playstore" -> "Play Store" to Intent.makeMainSelectorActivity(
                Intent.ACTION_MAIN,
                Intent.CATEGORY_APP_MARKET
            )
            "browser" -> "Browser" to Intent.makeMainSelectorActivity(
                Intent.ACTION_MAIN,
                Intent.CATEGORY_APP_BROWSER
            )
            "calendar", "google calendar" -> "Calendar" to Intent.makeMainSelectorActivity(
                Intent.ACTION_MAIN,
                Intent.CATEGORY_APP_CALENDAR
            )
            "music" -> "Music" to Intent.makeMainSelectorActivity(
                Intent.ACTION_MAIN,
                Intent.CATEGORY_APP_MUSIC
            )
            "email", "mail" -> "Email" to Intent.makeMainSelectorActivity(
                Intent.ACTION_MAIN,
                Intent.CATEGORY_APP_EMAIL
            )
            "files", "file manager" -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    "Files" to Intent.makeMainSelectorActivity(
                        Intent.ACTION_MAIN,
                        Intent.CATEGORY_APP_FILES
                    )
                } else {
                    return null
                }
            }
            else -> return null
        }

        val pm = ctx.packageManager
        if (!isIntentResolvable(pm, intent)) {
            return LaunchOutcome.NotInstalled(spokenLabel)
        }
        val resolvedPkg = intent.component?.packageName
            ?: resolveActivityCompat(pm, intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
            ?: normalizedTarget
        return when (val result = AppLaunchManager.launchExternalIntent(ctx, label, resolvedPkg, intent, isHindi)) {
            PhoneActions.LaunchAttemptResult.Launched -> LaunchOutcome.Launched(label, resolvedPkg)
            is PhoneActions.LaunchAttemptResult.BlockedInBackground -> LaunchOutcome.BlockedByBackgroundRestriction(
                appLabel = label,
                packageName = resolvedPkg,
                notificationPosted = result.notificationPosted,
                isLockScreen = result.isLockScreen,
                reasonDetail = result.reasonDetail
            )
            PhoneActions.LaunchAttemptResult.Failed -> LaunchOutcome.LaunchFailed(label, resolvedPkg)
        }
    }

    internal fun isIntentResolvable(pm: PackageManager, intent: Intent): Boolean {
        return try {
            intent.resolveActivity(pm) != null ||
                resolveActivityCompat(pm, intent, PackageManager.MATCH_DEFAULT_ONLY) != null ||
                queryActivitiesCompat(pm, intent, 0).isNotEmpty()
        } catch (_: Exception) {
            false
        }
    }

    private fun safeGetLaunchIntentForPackage(pm: PackageManager, packageName: String): Intent? =
        try {
            pm.getLaunchIntentForPackage(packageName)
        } catch (_: Exception) {
            null
        }

    internal fun normalizeAliasTarget(cleanedQuery: String): String {
        val lower = cleanedQuery.lowercase().trim()
        return HINDI_ENGLISH_ALIASES[lower] ?: lower
    }

    internal fun findKnownPackageIds(spokenQuery: String): List<String> {
        val cleaned = cleanSpokenAppName(spokenQuery)
        if (cleaned.isBlank()) return emptyList()
        val lower = cleaned.lowercase()
        val alias = HINDI_ENGLISH_ALIASES[lower] ?: lower
        val transliterated = if (hasDevanagari(lower)) devanagariToLatin(lower).lowercase() else null
        val keys = listOfNotNull(lower, alias, transliterated).distinct()
        val matches = LinkedHashSet<String>()
        for (key in keys) {
            KNOWN_APP_PACKAGES[key]?.let { matches.addAll(it) }
        }
        return matches.toList()
    }

    internal fun buildPlayStoreFallbackIntent(ctx: Context, spokenQuery: String): Intent? {
        val cleaned = cleanSpokenAppName(spokenQuery)
        if (cleaned.isBlank() || isLikelyNonAppSentence(cleaned)) return null
        val pm = ctx.packageManager
        val knownPkg = findKnownPackageIds(cleaned).firstOrNull()
        val marketUri = if (knownPkg != null) {
            Uri.parse("market://details?id=$knownPkg")
        } else {
            Uri.parse("market://search?q=${Uri.encode(cleaned)}&c=apps")
        }
        val vendingIntent = Intent(Intent.ACTION_VIEW, marketUri).setPackage("com.android.vending")
        if (isIntentResolvable(pm, vendingIntent)) {
            return vendingIntent
        }
        val genericMarketIntent = Intent(Intent.ACTION_VIEW, marketUri)
        if (isIntentResolvable(pm, genericMarketIntent)) {
            return genericMarketIntent
        }
        return null
    }

    internal fun buildAppDetailsSettingsIntent(ctx: Context, packageName: String): Intent? {
        if (packageName.isBlank() || !packageName.contains('.')) return null
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", packageName, null)
        )
        return intent.takeIf { isIntentResolvable(ctx.packageManager, it) }
    }

    private fun probeKnownPackageForQuery(
        pm: PackageManager,
        aliasTarget: String,
        originalQuery: String
    ): InstalledAppInfo? {
        val candidatePackages = buildList {
            KNOWN_APP_PACKAGES[aliasTarget]?.let { addAll(it) }
            KNOWN_APP_PACKAGES[originalQuery.lowercase()]?.let { addAll(it) }
        }.distinct()
        if (candidatePackages.isEmpty()) return null

        val foundApps = candidatePackages.mapNotNull { pkg ->
            probeInstalledPackageInfo(pm, pkg, aliasTarget)
        }
        if (foundApps.isEmpty()) return null
        return foundApps.firstOrNull { it.isEnabled && it.hasLauncherActivity }
            ?: foundApps.firstOrNull { it.isEnabled }
            ?: foundApps.first()
    }

    private fun probeInstalledPackageInfo(
        pm: PackageManager,
        pkg: String,
        canonicalAlias: String?
    ): InstalledAppInfo? {
        val directLaunch = safeGetLaunchIntentForPackage(pm, pkg)
        val scopedResolve = directLaunch?.let {
            resolveActivityCompat(pm, it, PackageManager.MATCH_DEFAULT_ONLY)
        } ?: queryActivitiesCompat(
            pm,
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg),
            PackageManager.MATCH_DISABLED_COMPONENTS
        ).firstOrNull()
        val appInfo = getApplicationInfoCompat(pm, pkg, PackageManager.MATCH_DISABLED_COMPONENTS)
            ?: scopedResolve?.activityInfo?.applicationInfo
        if (directLaunch == null && appInfo == null && scopedResolve == null) return null

        val resolvedActivityName = directLaunch?.component?.className
            ?: scopedResolve?.activityInfo?.name
            .orEmpty()
        val resolveLabel = scopedResolve?.let { cleanDisplayLabel(safeLoadLabel(pm, it)) }.orEmpty()
        val appLabel = cleanDisplayLabel(safeLoadAppLabel(pm, appInfo))
        val fallbackLabel = canonicalAlias
            ?.split(' ')
            ?.joinToString(" ") { w -> w.replaceFirstChar { it.uppercaseChar() } }
            ?: readablePackageTail(pkg)
        val displayLabel = resolveLabel.ifBlank { appLabel }.ifBlank { fallbackLabel }.ifBlank { pkg }
        val alternates = buildList {
            if (resolveLabel.isNotBlank()) add(resolveLabel)
            if (appLabel.isNotBlank()) add(appLabel)
            if (!canonicalAlias.isNullOrBlank()) add(canonicalAlias)
            val tail = readablePackageTail(pkg)
            if (tail.isNotBlank()) add(tail)
            canonicalAliasesForPackage(pkg).forEach { add(it) }
        }.distinct()
        val isEnabled = (appInfo?.enabled ?: true) && (scopedResolve?.activityInfo?.enabled ?: true)
        val hasLauncher = directLaunch != null ||
            (resolvedActivityName.isNotBlank() && isEnabled)

        return InstalledAppInfo(
            packageName = pkg,
            activityName = resolvedActivityName,
            displayLabel = displayLabel,
            alternateLabels = alternates,
            isEnabled = isEnabled,
            hasLauncherActivity = hasLauncher
        )
    }

    private fun canonicalAliasesForPackage(pkg: String): List<String> =
        KNOWN_APP_PACKAGES.entries
            .filter { pkg in it.value }
            .map { it.key }

    internal fun cleanDisplayLabel(raw: String): String =
        raw.replace(Regex("[\u200B\u200C\u200D\u200E\u200F\u2060\uFEFF]"), "")
            .replace('\u00A0', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()

    @Suppress("DEPRECATION")
    internal fun queryActivitiesCompat(
        pm: PackageManager,
        intent: Intent,
        flags: Int
    ): List<ResolveInfo> {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(flags.toLong()))
            } else {
                pm.queryIntentActivities(intent, flags)
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    @Suppress("DEPRECATION")
    internal fun resolveActivityCompat(
        pm: PackageManager,
        intent: Intent,
        flags: Int = PackageManager.MATCH_DEFAULT_ONLY
    ): ResolveInfo? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.resolveActivity(intent, PackageManager.ResolveInfoFlags.of(flags.toLong()))
            } else {
                pm.resolveActivity(intent, flags)
            }
        } catch (_: Exception) {
            null
        }
    }

    @Suppress("DEPRECATION")
    internal fun getApplicationInfoCompat(
        pm: PackageManager,
        packageName: String,
        flags: Int = 0
    ): ApplicationInfo? {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(flags.toLong()))
            } else {
                pm.getApplicationInfo(packageName, flags)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun safeLoadLabel(pm: PackageManager, ri: ResolveInfo): String =
        try {
            ri.loadLabel(pm)?.toString()?.trim().orEmpty()
        } catch (_: Exception) {
            ""
        }

    private fun safeLoadAppLabel(
        pm: PackageManager,
        appInfo: ApplicationInfo?
    ): String {
        if (appInfo == null) return ""
        return try {
            pm.getApplicationLabel(appInfo).toString().trim()
        } catch (_: Exception) {
            ""
        }
    }

    private fun readablePackageTail(pkg: String): String {
        val raw = pkg.substringAfterLast('.')
        if (raw.length < 3 || raw in setOf("android", "app", "mobile", "client", "katana", "vending")) {
            return ""
        }
        return raw.replace('_', ' ').replace('-', ' ')
    }

    private val PACKAGE_NAME_REGEX = Regex("^[a-zA-Z0-9_]+(\\.[a-zA-Z0-9_]+)+$")
    private const val SCORE_EXACT = 1000
    private const val SCORE_COMPACT_EXACT = 920
    private const val SCORE_PHONETIC_EXACT = 850
    private const val SCORE_WORD_EXACT = 760
    private const val SCORE_PREFIX = 650
    private const val SCORE_CONTAINS = 580
    private const val SCORE_FUZZY_BASE = 460
    private const val FUZZY_THRESHOLD = 0.78
    private const val AMBIGUITY_MARGIN = 65
    private const val MAX_DISAMBIGUATION_CHOICES = 4
    private const val DUPLICATE_LAUNCH_WINDOW_MS = 1200L
}
