package com.max.assistant

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MaxStudiosAndOcrTest {

    private lateinit var ctx: Context

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        File(ctx.filesDir, "max_studio_data.json").delete()
        File(ctx.filesDir, "max_scan_history.json").delete()
        File(ctx.filesDir, "scans").deleteRecursively()
        File(ctx.filesDir, "generated_images").deleteRecursively()
    }

    @After
    fun tearDown() {
        File(ctx.filesDir, "max_studio_data.json").delete()
        File(ctx.filesDir, "max_scan_history.json").delete()
        File(ctx.filesDir, "scans").deleteRecursively()
        File(ctx.filesDir, "generated_images").deleteRecursively()
    }

    @Test
    fun `StudioDataStore persists social drafts, marketing campaigns, metrics, and coding workspace`() {
        val draft = StudioDataStore.SocialPostDraft(
            platform = StudioDataStore.SocialPlatform.INSTAGRAM,
            title = "Festive Offer Reel",
            caption = "Celebrate golden vibes with our handcrafted collection!",
            hashtags = "#GoldenVibes #MadeInIndia",
            scheduleLabel = "Tomorrow 6 PM"
        )
        StudioDataStore.upsertSocialDraft(ctx, draft)
        val loadedDrafts = StudioDataStore.loadSocialDrafts(ctx)
        assertEquals(1, loadedDrafts.size)
        assertEquals("Festive Offer Reel", loadedDrafts.first().title)

        val profile = StudioDataStore.MarketingBusinessProfile(
            businessName = "Aarav Roasters",
            category = "Specialty Coffee",
            audience = "College students & remote workers",
            goal = "Increase weekend footfall"
        )
        StudioDataStore.saveBusinessProfile(ctx, profile)
        assertEquals("Aarav Roasters", StudioDataStore.loadBusinessProfile(ctx).businessName)

        StudioDataStore.addCampaign(
            ctx,
            StudioDataStore.CampaignPlan(
                title = "Weekend Espresso Pass",
                channel = "Instagram + WhatsApp",
                timeline = "Fri-Sun",
                deliverables = "3 Reels, 1 Poster"
            )
        )
        assertEquals(1, StudioDataStore.loadCampaigns(ctx).size)

        StudioDataStore.addManualPerformanceLog(
            ctx,
            StudioDataStore.ManualPerformanceEntry(
                campaignTitle = "Weekend Espresso Pass",
                platform = "Instagram",
                impressionsOrReach = "4200",
                clicksOrLeads = "38"
            )
        )
        assertEquals("4200", StudioDataStore.loadManualPerformanceLogs(ctx).first().impressionsOrReach)

        val ws = StudioDataStore.CodingWorkspace(
            indexHtml = "<html><head><style>{{CSS}}</style></head><body><h1>MAX</h1><script>{{JS}}</script></body></html>",
            stylesCss = "h1 { color: gold; }",
            appJs = "console.log('ready');",
            androidKt = "@Composable fun Demo() {}",
            lastNotes = "Hero card"
        )
        StudioDataStore.saveCodingWorkspace(ctx, ws)
        val reloadedWs = StudioDataStore.loadCodingWorkspace(ctx)
        val preview = StudioDataStore.buildCombinedHtmlPreview(reloadedWs)
        assertTrue(preview.contains("h1 { color: gold; }"))
        assertTrue(preview.contains("console.log('ready');"))
    }

    @Test
    fun `ScannerManager merges Devanagari Hindi and Latin text cleanly and exports history`() {
        val mergedBilingual = ScannerManager.mergeRecognizedText(
            latin = "MAX AI Invoice #102",
            devanagari = "मैक्स एआई रसीद #102"
        )
        assertTrue(mergedBilingual.contains("मैक्स एआई"))
        assertTrue(mergedBilingual.contains("MAX AI Invoice"))

        val mergedEnglishOnly = ScannerManager.mergeRecognizedText(
            latin = "Total Due: Rs. 499",
            devanagari = "Total Due: Rs. 499"
        )
        assertEquals("Total Due: Rs. 499", mergedEnglishOnly)

        val scan = ScannerManager.ScanRecord(
            title = "Receipt #102",
            imagePath = "",
            extractedText = "Total Due: Rs. 499",
            aiSummary = "Invoice total Rs. 499"
        )
        ScannerManager.saveScanRecord(ctx, scan)
        assertEquals(1, ScannerManager.loadScanHistory(ctx).size)
        ScannerManager.deleteScanRecord(ctx, scan.id)
        assertTrue(ScannerManager.loadScanHistory(ctx).isEmpty())

        val uriOutFile = File(ctx.cacheDir, "ocr_export_test.txt")
        val exported = ScannerManager.exportTextToUri(ctx, "Hello OCR", Uri.fromFile(uriOutFile))
        assertTrue(exported)
        assertEquals("Hello OCR", uriOutFile.readText())
        uriOutFile.delete()
    }

    @Test
    fun `ImageGenManager rejects empty prompt cleanly without fake image fallback`() = runBlocking {
        val res = ImageGenManager.generateOrEdit(
            ctx = ctx,
            prompt = "   ",
            isHindi = false
        )
        assertTrue(res is ImageGenManager.GenerationResult.Error)
        assertTrue((res as ImageGenManager.GenerationResult.Error).message.contains("prompt", ignoreCase = true))
        assertTrue(ImageGenManager.listGeneratedImages(ctx).isEmpty())
    }

    @Test
    fun `BiometricLockHelper returns truthful availability status without throwing`() {
        val avail = BiometricLockHelper.inspectAvailability(ctx)
        assertNotNull(avail.statusSummary)
        assertTrue(avail.statusSummary.isNotBlank())
    }
}
