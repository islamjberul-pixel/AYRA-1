package com.example

import com.example.action.ActionEngine
import com.example.ai.AyraIntentType
import com.example.data.repository.AyraSettings
import com.example.health.DiagnosticLogEntry
import com.example.health.SubsystemCheckResult
import com.example.health.SubsystemHealthStatus
import com.example.health.SystemHealthMonitor
import com.example.screen.ScreenQueryMode
import com.example.screen.ScreenUnderstandingEngine
import com.example.session.AssistantSessionStateHolder
import com.example.voice.VoiceEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoicePipelineAndActionTest {

    @Test
    fun `session transcript card transitions cleanly from partial to final to clear`() {
        val holder = AssistantSessionStateHolder()
        holder.startSession()
        holder.setListening()
        assertEquals("", AssistantSessionStateHolder.buildTranscriptCardText(holder.snapshot.value))

        holder.updatePartialTranscript("আয়রা আয়রা ইউটিউব ইউটিউব খোলো")
        val partialCard = AssistantSessionStateHolder.buildTranscriptCardText(holder.snapshot.value)
        assertEquals("তুমি বলছো:\n\"আয়রা ইউটিউব খোলো\"", partialCard)

        holder.finalizeTranscript("আয়রা ইউটিউব খোলো")
        val finalCard = AssistantSessionStateHolder.buildTranscriptCardText(holder.snapshot.value)
        assertEquals("তোমার নির্দেশ:\n\"আয়রা ইউটিউব খোলো\"", finalCard)

        holder.clearTranscript()
        assertEquals("", AssistantSessionStateHolder.buildTranscriptCardText(holder.snapshot.value))
    }

    @Test
    fun `voice engine deduplicates repetitive partial hypotheses cleanly`() {
        val raw = "ঠিক আছে আছে আমি আমি ইউটিউব খোলো"
        assertEquals("ঠিক আছে আমি ইউটিউব খোলো", VoiceEngine.deduplicateIncrementalTranscript(raw))
        assertEquals("", VoiceEngine.deduplicateIncrementalTranscript("   "))
    }

    @Test
    fun `canonical app aliases resolve youtube without ever confusing with tiktok`() {
        val ytAliases = ActionEngine.resolveCanonicalAppAliases("হ্যালো আয়রা ইউটিউব টা খুইল্লা দে")
        assertEquals(listOf("com.google.android.youtube"), ytAliases)

        val tiktokScoreForYt = ActionEngine.scoreAppCandidate(
            query = "ইউটিউব",
            label = "TikTok",
            packageName = "com.zhiliaoapp.musically"
        )
        assertEquals(0, tiktokScoreForYt)

        val candidates = listOf(
            "TikTok" to "com.zhiliaoapp.musically",
            "YouTube" to "com.google.android.youtube",
            "YouTube Music" to "com.google.android.apps.youtube.music"
        )
        val res = ActionEngine.selectBestLaunchableCandidate("youtube", candidates)
        assertTrue(res is ActionEngine.AppLaunchResolution.Matched)
        assertEquals(
            "com.google.android.youtube",
            (res as ActionEngine.AppLaunchResolution.Matched).packageName
        )
    }

    @Test
    fun `ambiguous launchable candidates trigger disambiguation instead of guessing`() {
        val candidates = listOf(
            "WhatsApp" to "com.whatsapp",
            "WhatsApp Business" to "com.whatsapp.w4b"
        )
        val res = ActionEngine.selectBestLaunchableCandidate("whats", candidates)
        assertTrue(res is ActionEngine.AppLaunchResolution.Ambiguous)
        val amb = res as ActionEngine.AppLaunchResolution.Ambiguous
        assertEquals(2, amb.candidates.size)
    }

    @Test
    fun `natural bengali, sylheti, and banglish commands resolve accurately offline`() {
        val ytPlan = ActionEngine.matchOfflineCommand("হ্যালো আয়রা ইউটিউব টা ওপেন করে দাও")
        assertNotNull(ytPlan)
        assertEquals(AyraIntentType.OPEN_YOUTUBE, ytPlan?.intent)

        val sylhetiYtPlan = ActionEngine.matchOfflineCommand("ইউটিউব টা খুইল্লা দে")
        assertNotNull(sylhetiYtPlan)
        assertEquals(AyraIntentType.OPEN_YOUTUBE, sylhetiYtPlan?.intent)

        val healthPlan = ActionEngine.matchOfflineCommand("আয়রা সিস্টেম হেলথ চেক করো")
        assertNotNull(healthPlan)
        assertEquals(AyraIntentType.SYSTEM_HEALTH_CHECK, healthPlan?.intent)

        val statusPlan = ActionEngine.matchOfflineCommand("স্ট্যাটাস চেক করো")
        assertNotNull(statusPlan)
        assertEquals(AyraIntentType.SYSTEM_HEALTH_CHECK, statusPlan?.intent)

        val screenHelpPlan = ActionEngine.matchOfflineCommand("এখন কী করতে হবে বলো")
        assertNotNull(screenHelpPlan)
        assertEquals(AyraIntentType.READ_SCREEN, screenHelpPlan?.intent)

        val orbPlan = ActionEngine.matchOfflineCommand("ফ্লোটিং অর্ভ চালু করো")
        assertNotNull(orbPlan)
        assertEquals(AyraIntentType.SELF_SETTING_CONTROL, orbPlan?.intent)

        val voiceLoopPlan = ActionEngine.matchOfflineCommand("আমার সঙ্গে কথা বলো")
        assertNotNull(voiceLoopPlan)
        assertEquals(AyraIntentType.SELF_SETTING_CONTROL, voiceLoopPlan?.intent)
    }

    @Test
    fun `screen query mode classifies next step advice and button requests accurately`() {
        assertEquals(
            ScreenQueryMode.EXPLAIN_PAGE,
            ScreenUnderstandingEngine.classifyScreenQueryMode("এখন কী করতে হবে বলো")
        )
        assertEquals(
            ScreenQueryMode.LIST_BUTTONS,
            ScreenUnderstandingEngine.classifyScreenQueryMode("কোন বাটনে চাপব?")
        )
        assertEquals(
            ScreenQueryMode.CHECK_ERRORS,
            ScreenUnderstandingEngine.classifyScreenQueryMode("স্ক্রিনে কোনো error আছে?")
        )
    }

    @Test
    fun `system health monitor redacts all secrets and produces honest bengali reports`() {
        val gemKey = "AIzaSyFakeSecretGemini991122334455"
        val groqKey = "gsk_FakeSecretGroq8877665544"
        val optKey = "sk-proj-FakeSecretOptional123456"
        val cartKey = "sk_car_FakeSecretCartesia998877"

        val redacted = SystemHealthMonitor.sanitizeDiagnosticText(
            raw = "Auth failed key=$gemKey bearer $groqKey opt=$optKey cart=$cartKey",
            geminiKey = gemKey,
            groqKey = groqKey,
            optionalKey = optKey,
            cartesiaKey = cartKey
        )
        assertFalse(redacted.contains(gemKey))
        assertFalse(redacted.contains(groqKey))
        assertFalse(redacted.contains(optKey))
        assertFalse(redacted.contains(cartKey))

        val settings = AyraSettings(userPreferredName = "শাহী")
        val checks = listOf(
            SubsystemCheckResult("mic", "মাইক্রোফোন অনুমতি", SubsystemHealthStatus.OK, "চালু আছে"),
            SubsystemCheckResult(
                id = "accessibility",
                titleBn = "অ্যাক্সেসিবিলিটি সার্ভিস",
                status = SubsystemHealthStatus.WARNING,
                detailBn = "বন্ধ আছে",
                fixHintBn = "সেটিংস থেকে চালু করো"
            )
        )
        val spoken = SystemHealthMonitor.buildSpokenBengaliSummary(checks, settings)
        assertTrue(spoken.contains("শাহী"))
        assertTrue(spoken.contains("অ্যাক্সেসিবিলিটি"))

        val report = SystemHealthMonitor.buildBengaliDiagnosticsReport(
            checks = checks,
            recentLogs = listOf(DiagnosticLogEntry(1_700_000_000_000L, "VoiceEngine", "Ready timeout")),
            settings = settings
        )
        assertTrue(report.contains("সিস্টেম হেলথ রিপোর্ট"))
        assertTrue(report.contains("VoiceEngine: Ready timeout"))
    }
}
