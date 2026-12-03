package com.max.assistant

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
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
        data class Disabled(val appLabel: String) : LaunchOutcome
        data class NoLauncherActivity(val appLabel: String) : LaunchOutcome
        data class LaunchFailed(val appLabel: String) : LaunchOutcome
        data class NotInstalled(val spokenName: String) : LaunchOutcome
    }

    internal val HINDI_ENGLISH_ALIASES = mapOf(
        // Core 12 & common system apps
        "यूट्यूब" to "youtube",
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
        "व्हाट्स ऐप" to "whatsapp",
        "whats app" to "whatsapp",
        "what's app" to "whatsapp",
        "इंस्टाग्राम" to "instagram",
        "इंस्टा" to "instagram",
        "insta" to "instagram",
        "कैलकुलेटर" to "calculator",
        "कैलक्यूलेटर" to "calculator",
        "केलकुलेटर" to "calculator",
        "calc" to "calculator",
        "गूगल मैप्स" to "google maps",
        "मैप्स" to "maps",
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
        "dialer" to "phone",
        "मैसेज" to "messages",
        "मैसेजेस" to "messages",
        "मेसेज" to "messages",
        "संदेश" to "messages",
        "sms" to "messages",
        "एसएमएस" to "messages",
        // Additional popular Hindi pronunciations
        "कॉन्टैक्ट" to "contacts",
        "कॉन्टैक्ट्स" to "contacts",
        "फेसबुक" to "facebook",
        "टेलीग्राम" to "telegram",
        "स्नैपचैट" to "snapchat",
        "गूगल" to "google",
        "जीमेल" to "gmail",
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
        "स्पॉटिफाई" to "spotify",
        "स्पोटिफाई" to "spotify",
        "स्पॉटीफाई" to "spotify",
        "फेस बुक" to "facebook",
        "इंस्टा ग्राम" to "instagram",
        "कैलक्युलेटर" to "calculator"
    )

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
     * Discovers installed launchable apps (plus INFO-only, disabled, and secondary-profile entries)
     * across Android 8.0 (API 26) through Android 16+ while respecting Android 11+ <queries> rules.
     */
    fun discoverLaunchableApps(ctx: Context): List<InstalledAppInfo> {
        val pm = ctx.packageManager
        val discovered = LinkedHashMap<String, InstalledAppInfo>()

        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val enabledResults = queryActivitiesCompat(pm, launcherIntent, 0)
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

            val activityLabel = safeLoadLabel(pm, ri)
            val appLabel = safeLoadAppLabel(pm, ai.applicationInfo)
            val displayLabel = activityLabel.ifBlank { appLabel }.ifBlank { readablePackageTail(pkg) }
            val alternates = buildList {
                if (activityLabel.isNotBlank()) add(activityLabel)
                if (appLabel.isNotBlank() && !appLabel.equals(activityLabel, ignoreCase = true)) {
                    add(appLabel)
                }
                val tail = readablePackageTail(pkg)
                if (tail.isNotBlank()) add(tail)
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
        disabledAwareResults.forEach { record(it, isLauncher = true) }
        infoResults.forEach { record(it, isLauncher = false) }
        discoverLauncherAppsProfiles(ctx, pm, discovered)

        return discovered.values.toList()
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

                val label = try {
                    info.label?.toString()?.trim().orEmpty()
                } catch (_: Exception) {
                    ""
                }
                val appLabel = safeLoadAppLabel(pm, info.applicationInfo)
                val displayLabel = label.ifBlank { appLabel }.ifBlank { readablePackageTail(pkg) }
                val alternates = buildList {
                    if (label.isNotBlank()) add(label)
                    if (appLabel.isNotBlank() && !appLabel.equals(label, ignoreCase = true)) {
                        add(appLabel)
                    }
                    val tail = readablePackageTail(pkg)
                    if (tail.isNotBlank()) add(tail)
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
    ): List<InstalledAppInfo> {
        val raw = discoverLaunchableApps(ctx)
        val byPackage = LinkedHashMap<String, InstalledAppInfo>()
        for (app in raw) {
            if (!includeDisabled && !app.isEnabled) continue
            val existing = byPackage[app.packageName]
            if (existing == null || (!existing.hasLauncherActivity && app.hasLauncherActivity)) {
                byPackage[app.packageName] = app
            }
        }
        return byPackage.values.sortedBy { it.displayLabel.lowercase() }
    }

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
        if (cleaned.isBlank()) return LaunchOutcome.NotInstalled(spokenRaw.trim())

        val installed = discoverLaunchableApps(ctx)
        val decision = matchApps(cleaned, installed)

        return when (decision) {
            is MatchDecision.ExactOrBest -> launchInstalledApp(ctx, decision.app, isHindi)
            is MatchDecision.Ambiguous -> LaunchOutcome.Ambiguous(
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
            MatchDecision.NoMatch -> {
                val aliasTarget = HINDI_ENGLISH_ALIASES[cleaned.lowercase()] ?: cleaned.lowercase()
                trySystemCategoryIntent(ctx, aliasTarget, cleaned, isHindi)
                    ?: LaunchOutcome.NotInstalled(cleaned)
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

    internal fun launchInstalledApp(
        ctx: Context,
        app: InstalledAppInfo,
        isHindi: Boolean = true
    ): LaunchOutcome {
        if (!app.isEnabled) {
            return LaunchOutcome.Disabled(app.displayLabel)
        }

        val pm = ctx.packageManager
        val launchIntent = safeGetLaunchIntentForPackage(pm, app.packageName)
            ?: if (app.hasLauncherActivity && app.activityName.isNotBlank()) {
                Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_LAUNCHER)
                    .setClassName(app.packageName, app.activityName)
            } else {
                null
            }

        // Secondary profile (e.g., Work Profile / Android 15+ Private Space) uses LauncherApps
        if (app.userHandle != null && app.userHandle != Process.myUserHandle()) {
            when (val eligibility = BackgroundLaunchPolicy.evaluateLaunchEligibility(ctx)) {
                is BackgroundLaunchPolicy.LaunchEligibility.BlockedByLockScreen -> {
                    return LaunchOutcome.BlockedByBackgroundRestriction(
                        appLabel = app.displayLabel,
                        packageName = app.packageName,
                        notificationPosted = false,
                        isLockScreen = true,
                        reasonDetail = if (isHindi) eligibility.reasonHi else eligibility.reasonEn
                    )
                }
                is BackgroundLaunchPolicy.LaunchEligibility.BlockedByBackgroundRestriction -> {
                    val fallbackPosted = if (launchIntent != null && isIntentResolvable(pm, launchIntent)) {
                        BackgroundLaunchPolicy.postLaunchActionNotification(
                            ctx = ctx,
                            appLabel = app.displayLabel,
                            packageName = app.packageName,
                            launchIntent = launchIntent,
                            isHindi = isHindi,
                            isLockScreen = false
                        ).posted
                    } else {
                        false
                    }
                    return LaunchOutcome.BlockedByBackgroundRestriction(
                        appLabel = app.displayLabel,
                        packageName = app.packageName,
                        notificationPosted = fallbackPosted,
                        isLockScreen = false,
                        reasonDetail = if (isHindi) eligibility.reasonHi else eligibility.reasonEn
                    )
                }
                is BackgroundLaunchPolicy.LaunchEligibility.Allowed -> {
                    return if (startViaLauncherApps(ctx, app.packageName, app.activityName, app.userHandle)) {
                        LaunchOutcome.Launched(app.displayLabel, app.packageName)
                    } else {
                        LaunchOutcome.LaunchFailed(app.displayLabel)
                    }
                }
            }
        }

        val resolvableLaunchIntent = launchIntent?.takeIf { isIntentResolvable(pm, it) }
        val launcherAppsComponentReady = app.hasLauncherActivity &&
            app.activityName.isNotBlank() &&
            isLauncherAppsActivityEnabled(ctx, app.packageName, app.activityName, Process.myUserHandle())

        if (resolvableLaunchIntent == null && !launcherAppsComponentReady) {
            Log.w(TAG, "No resolvable launcher activity for ${app.packageName}")
            return LaunchOutcome.NoLauncherActivity(app.displayLabel)
        }

        val notificationIntent = resolvableLaunchIntent ?: Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setClassName(app.packageName, app.activityName)
        notificationIntent.addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        )

        when (val eligibility = BackgroundLaunchPolicy.evaluateLaunchEligibility(ctx)) {
            is BackgroundLaunchPolicy.LaunchEligibility.BlockedByLockScreen -> {
                val fallback = if (resolvableLaunchIntent != null) {
                    BackgroundLaunchPolicy.postLaunchActionNotification(
                        ctx = ctx,
                        appLabel = app.displayLabel,
                        packageName = app.packageName,
                        launchIntent = notificationIntent,
                        isHindi = isHindi,
                        isLockScreen = true
                    )
                } else {
                    BackgroundLaunchPolicy.NotificationFallbackResult(posted = false, notificationsAllowed = false)
                }
                return LaunchOutcome.BlockedByBackgroundRestriction(
                    appLabel = app.displayLabel,
                    packageName = app.packageName,
                    notificationPosted = fallback.posted,
                    isLockScreen = true,
                    reasonDetail = if (isHindi) eligibility.reasonHi else eligibility.reasonEn
                )
            }
            is BackgroundLaunchPolicy.LaunchEligibility.BlockedByBackgroundRestriction -> {
                val fallback = BackgroundLaunchPolicy.postLaunchActionNotification(
                    ctx = ctx,
                    appLabel = app.displayLabel,
                    packageName = app.packageName,
                    launchIntent = notificationIntent,
                    isHindi = isHindi,
                    isLockScreen = false
                )
                return LaunchOutcome.BlockedByBackgroundRestriction(
                    appLabel = app.displayLabel,
                    packageName = app.packageName,
                    notificationPosted = fallback.posted,
                    isLockScreen = false,
                    reasonDetail = if (isHindi) eligibility.reasonHi else eligibility.reasonEn
                )
            }
            is BackgroundLaunchPolicy.LaunchEligibility.Allowed -> {
                if (resolvableLaunchIntent != null && startActivitySafely(ctx, notificationIntent)) {
                    return LaunchOutcome.Launched(app.displayLabel, app.packageName)
                }
                if (app.hasLauncherActivity && app.activityName.isNotBlank() &&
                    startViaLauncherApps(ctx, app.packageName, app.activityName, Process.myUserHandle())
                ) {
                    return LaunchOutcome.Launched(app.displayLabel, app.packageName)
                }
                return LaunchOutcome.LaunchFailed(app.displayLabel)
            }
        }
    }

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
        val alias = HINDI_ENGLISH_ALIASES[lower]
        val transliterated = if (hasDevanagari(lower)) devanagariToLatin(lower) else null
        val diphthongVariants = if (transliterated != null && transliterated.contains(Regex("a+i"))) {
            listOf(
                transliterated.replace(Regex("a+i"), "i"),
                transliterated.replace(Regex("a+i([bcdfghjklmnpqrstvwxz]+)$"), "i$1e")
            )
        } else {
            emptyList()
        }
        val vendorStripped = (listOfNotNull(lower, alias, transliterated) + diphthongVariants)
            .mapNotNull { candidate ->
                when {
                    candidate.startsWith("google ") && candidate.length > 7 ->
                        candidate.removePrefix("google ").trim()
                    candidate.startsWith("microsoft ") && candidate.length > 10 ->
                        candidate.removePrefix("microsoft ").trim()
                    else -> null
                }
            }
        return (listOfNotNull(lower, alias, transliterated) + diphthongVariants + vendorStripped)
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
            .replace(Regex("\\s+(?:app|ऐप|एप|application)$", RegexOption.IGNORE_CASE), "")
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
            "gallery", "photos" -> "Gallery" to Intent.makeMainSelectorActivity(
                Intent.ACTION_MAIN,
                Intent.CATEGORY_APP_GALLERY
            )
            "calculator" -> "Calculator" to Intent.makeMainSelectorActivity(
                Intent.ACTION_MAIN,
                Intent.CATEGORY_APP_CALCULATOR
            )
            "maps" -> "Maps" to Intent.makeMainSelectorActivity(
                Intent.ACTION_MAIN,
                Intent.CATEGORY_APP_MAPS
            )
            "play store" -> "Play Store" to Intent.makeMainSelectorActivity(
                Intent.ACTION_MAIN,
                Intent.CATEGORY_APP_MARKET
            )
            "browser" -> "Browser" to Intent.makeMainSelectorActivity(
                Intent.ACTION_MAIN,
                Intent.CATEGORY_APP_BROWSER
            )
            "calendar" -> "Calendar" to Intent.makeMainSelectorActivity(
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
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pkg = intent.component?.packageName ?: normalizedTarget
        return when (val eligibility = BackgroundLaunchPolicy.evaluateLaunchEligibility(ctx)) {
            is BackgroundLaunchPolicy.LaunchEligibility.BlockedByLockScreen -> {
                val fallback = BackgroundLaunchPolicy.postLaunchActionNotification(
                    ctx = ctx,
                    appLabel = label,
                    packageName = pkg,
                    launchIntent = intent,
                    isHindi = isHindi,
                    isLockScreen = true
                )
                LaunchOutcome.BlockedByBackgroundRestriction(
                    appLabel = label,
                    packageName = pkg,
                    notificationPosted = fallback.posted,
                    isLockScreen = true,
                    reasonDetail = if (isHindi) eligibility.reasonHi else eligibility.reasonEn
                )
            }
            is BackgroundLaunchPolicy.LaunchEligibility.BlockedByBackgroundRestriction -> {
                val fallback = BackgroundLaunchPolicy.postLaunchActionNotification(
                    ctx = ctx,
                    appLabel = label,
                    packageName = pkg,
                    launchIntent = intent,
                    isHindi = isHindi,
                    isLockScreen = false
                )
                LaunchOutcome.BlockedByBackgroundRestriction(
                    appLabel = label,
                    packageName = pkg,
                    notificationPosted = fallback.posted,
                    isLockScreen = false,
                    reasonDetail = if (isHindi) eligibility.reasonHi else eligibility.reasonEn
                )
            }
            is BackgroundLaunchPolicy.LaunchEligibility.Allowed -> {
                if (startActivitySafely(ctx, intent)) {
                    LaunchOutcome.Launched(label, intent.component?.packageName ?: "")
                } else {
                    LaunchOutcome.LaunchFailed(label)
                }
            }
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

    private fun isLauncherAppsActivityEnabled(
        ctx: Context,
        packageName: String,
        activityName: String,
        userHandle: UserHandle
    ): Boolean {
        if (activityName.isBlank()) return false
        return try {
            val launcherApps = ctx.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps
                ?: return false
            launcherApps.isActivityEnabled(ComponentName(packageName, activityName), userHandle)
        } catch (_: Exception) {
            false
        }
    }

    private fun startViaLauncherApps(
        ctx: Context,
        packageName: String,
        activityName: String,
        userHandle: UserHandle
    ): Boolean {
        if (activityName.isBlank()) return false
        return try {
            val launcherApps = ctx.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps
                ?: return false
            val component = ComponentName(packageName, activityName)
            if (!launcherApps.isActivityEnabled(component, userHandle)) return false
            launcherApps.startMainActivity(component, userHandle, null, null)
            true
        } catch (e: Exception) {
            Log.w(TAG, "LauncherApps startMainActivity failed for $packageName: ${e.message}")
            false
        }
    }

    private fun safeGetLaunchIntentForPackage(pm: PackageManager, packageName: String): Intent? =
        try {
            pm.getLaunchIntentForPackage(packageName)
        } catch (_: Exception) {
            null
        }

    private fun startActivitySafely(ctx: Context, intent: Intent): Boolean {
        return try {
            ctx.startActivity(intent)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Unable to launch activity: ${e::class.java.simpleName}: ${e.message}")
            false
        }
    }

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
