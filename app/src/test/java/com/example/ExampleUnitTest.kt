package com.example

import com.example.accessibility.ScreenSnapshot
import com.example.action.ActionEngine
import com.example.action.ContactMatch
import com.example.action.ContactResolutionResult
import com.example.ai.AIEngine
import com.example.ai.AyraIdentityHelper
import com.example.ai.AyraIntentType
import com.example.ai.IdentityResolution
import com.example.ai.LiveInfoService
import com.example.ai.SentenceStreamSplitter
import com.example.data.repository.AiProviderType
import com.example.data.repository.AyraSettings
import com.example.data.repository.LanguagePreference
import com.example.data.repository.LowEndModeOption
import com.example.data.repository.SettingsRepository
import com.example.location.LocationHelper
import com.example.notification.NotificationBridge
import com.example.permissions.PermissionStatusBadge
import com.example.screen.ScreenQueryMode
import com.example.screen.ScreenUnderstandingEngine
import com.example.screen.SecureScreenGuard
import com.example.session.AssistantCoordinator
import com.example.session.AssistantPhase
import com.example.session.AssistantSessionStateHolder
import com.example.voice.AmbientWakeAudioEngine
import com.example.voice.CartesiaTtsClient
import com.example.voice.CartesiaVoiceInfo
import com.example.voice.DetectedLanguage
import com.example.voice.FemaleVoicePolicy
import com.example.voice.LipSyncEngine
import com.example.voice.Viseme
import com.example.voice.VoiceEngine
import com.example.voice.VoiceGenderClassification
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {

    @Test
    fun `default settings enforce permanent Bengali language, optional cloud sync, and AYRA AI identity`() {
        val defaults = AyraSettings()
        assertEquals(LanguagePreference.BENGALI, defaults.languagePreference)
        assertFalse(defaults.cloudSyncEnabled)
        assertFalse(defaults.trustedWhatsAppSend)
        assertFalse(defaults.onboardingCompleted)
        assertFalse(defaults.isCustomVoiceActive)
        assertEquals("AYRA AI", defaults.assistantName)
        assertTrue(defaults.greetingEnabled)
        assertEquals(AiProviderType.GEMINI, defaults.primaryAiProvider)
        assertEquals(AiProviderType.GROQ, defaults.fallbackAiProvider)
        assertEquals("", defaults.geminiModelId)
        assertEquals("", defaults.groqModelId)
        assertEquals("", defaults.optionalModelId)
        assertEquals("", defaults.cartesiaTtsModelId)
        assertFalse(defaults.geminiConnectedMeta)
        assertFalse(defaults.groqEnabled)
        assertFalse(defaults.groqConnectedMeta)
        assertFalse(defaults.optionalEnabled)
        assertFalse(defaults.optionalConnectedMeta)
        assertFalse(defaults.cartesiaConnectedMeta)
        assertTrue(defaults.geminiAvailableModels.isEmpty())
        assertTrue(defaults.groqAvailableModels.isEmpty())
        assertTrue(defaults.optionalAvailableModels.isEmpty())
        assertTrue(defaults.cartesiaAvailableTtsModels.isEmpty())
        assertEquals(LowEndModeOption.AUTO, defaults.lowEndModeOption)
        assertFalse(defaults.silentModeEnabled)
        assertFalse(defaults.proactiveScreenAwarenessEnabled)
        assertFalse(defaults.ambientListeningEnabled)
        assertFalse(defaults.heyAyraWakeWordEnabled)

        // Language preference must permanently resolve to Bengali regardless of stored code
        assertEquals(LanguagePreference.BENGALI, LanguagePreference.fromStoredCode("auto"))
        assertEquals(LanguagePreference.BENGALI, LanguagePreference.fromStoredCode("banglish"))
        assertEquals(LanguagePreference.BENGALI, LanguagePreference.fromStoredCode(null))
        assertEquals(LanguagePreference.BENGALI, LanguagePreference.fromStoredCode("en"))
        assertEquals(1, LanguagePreference.entries.size)
    }

    @Test
    fun `three-slot AI provider ordering respects primary, fallback, and key availability`() {
        val allConfigured = AyraSettings(
            primaryAiProvider = AiProviderType.GEMINI,
            fallbackAiProvider = AiProviderType.GROQ,
            groqEnabled = true,
            optionalEnabled = true
        )
        assertEquals(
            emptyList<AiProviderType>(),
            AIEngine.resolveProviderOrder(
                allConfigured,
                hasGeminiReady = false,
                hasGroqReady = false,
                hasOptionalReady = false
            )
        )
        assertEquals(
            listOf(AiProviderType.GEMINI, AiProviderType.GROQ, AiProviderType.OPTIONAL),
            AIEngine.resolveProviderOrder(
                allConfigured,
                hasGeminiReady = true,
                hasGroqReady = true,
                hasOptionalReady = true
            )
        )
        assertEquals(
            listOf(AiProviderType.GEMINI, AiProviderType.OPTIONAL),
            AIEngine.resolveProviderOrder(
                allConfigured,
                hasGeminiReady = true,
                hasGroqReady = false,
                hasOptionalReady = true
            )
        )
        assertEquals(
            listOf(AiProviderType.GROQ),
            AIEngine.resolveProviderOrder(
                allConfigured,
                hasGeminiReady = false,
                hasGroqReady = true,
                hasOptionalReady = false
            )
        )
        assertEquals(
            listOf(AiProviderType.OPTIONAL),
            AIEngine.resolveProviderOrder(
                allConfigured,
                hasGeminiReady = false,
                hasGroqReady = false,
                hasOptionalReady = true
            )
        )

        val groqPrimary = AyraSettings(
            primaryAiProvider = AiProviderType.GROQ,
            fallbackAiProvider = AiProviderType.OPTIONAL,
            groqEnabled = true,
            optionalEnabled = true
        )
        assertEquals(
            listOf(AiProviderType.GROQ, AiProviderType.OPTIONAL, AiProviderType.GEMINI),
            AIEngine.resolveProviderOrder(
                groqPrimary,
                hasGeminiReady = true,
                hasGroqReady = true,
                hasOptionalReady = true
            )
        )
    }

    @Test
    fun `sentence stream splitter emits Bengali and English sentences smoothly without waiting for full response`() {
        val splitter = SentenceStreamSplitter()
        val first = splitter.append("হ্যালো শাহী, আমি AYRA। আজকে ")
        assertEquals(listOf("হ্যালো শাহী, আমি AYRA।"), first)
        val second = splitter.append("আবহাওয়া বেশ ভালো আছে!")
        assertEquals(listOf("আজকে আবহাওয়া বেশ ভালো আছে!"), second)
        val third = splitter.append(" আর কিছু লাগবে")
        assertTrue(third.isEmpty())
        assertEquals("আর কিছু লাগবে", splitter.flushRemaining())
    }

    @Test
    fun `ambient wake engine recognizes Hey AYRA phrases, strips prefix, and computes RMS cleanly`() {
        assertTrue(AmbientWakeAudioEngine.isHeyAyraWakePhrase("Hey AYRA"))
        assertTrue(AmbientWakeAudioEngine.isHeyAyraWakePhrase("হেই আয়রা, সময় কয়টা?"))
        assertTrue(AmbientWakeAudioEngine.isHeyAyraWakePhrase("হেই আয়রা"))
        assertFalse(AmbientWakeAudioEngine.isHeyAyraWakePhrase("ইউটিউব খোলো"))

        assertEquals(
            "আজকের আবহাওয়া বলো",
            AmbientWakeAudioEngine.stripWakePhrasePrefix("হেই আয়রা, আজকের আবহাওয়া বলো")
        )
        assertEquals(
            "open YouTube",
            AmbientWakeAudioEngine.stripWakePhrasePrefix("Hey AYRA, open YouTube")
        )

        val silence = ShortArray(160) { 0 }
        assertEquals(0f, AmbientWakeAudioEngine.computeAudioFrameRms(silence, silence.size), 0.001f)
        val loud = ShortArray(160) { 16384 }
        assertEquals(0.5f, AmbientWakeAudioEngine.computeAudioFrameRms(loud, loud.size), 0.02f)
    }

    @Test
    fun `live info city extractor and WMO Bengali weather descriptions are deterministic`() {
        assertEquals("Dhaka", LiveInfoService.extractCityFromWeatherQuery("ঢাকার আবহাওয়া কেমন?"))
        assertEquals("Chattogram", LiveInfoService.extractCityFromWeatherQuery("চট্টগ্রামে আজ বৃষ্টি হবে?"))
        assertEquals("London", LiveInfoService.extractCityFromWeatherQuery("Weather in London today"))
        assertEquals("", LiveInfoService.extractCityFromWeatherQuery("আজকের আবহাওয়া কেমন?"))

        assertEquals("পরিষ্কার আকাশ", LiveInfoService.describeWmoCodeBn(0))
        assertEquals("বৃষ্টি", LiveInfoService.describeWmoCodeBn(61))
        assertEquals("বজ্রসহ বৃষ্টি", LiveInfoService.describeWmoCodeBn(95))
    }

    @Test
    fun `effective cartesia voice switches cleanly between default female and active custom clone`() {
        val defaultOnly = AyraSettings(
            cartesiaDefaultVoiceId = "cart_fem_1",
            cartesiaDefaultVoiceName = "Ananya",
            customVoiceId = "cart_clone_1",
            customVoiceName = "আমার ভয়েস",
            isCustomVoiceActive = false
        )
        assertEquals("cart_fem_1", defaultOnly.effectiveCartesiaVoiceId())
        assertEquals("Ananya", defaultOnly.effectiveCartesiaVoiceName())

        val customActive = defaultOnly.copy(isCustomVoiceActive = true)
        assertEquals("cart_clone_1", customActive.effectiveCartesiaVoiceId())
        assertEquals("আমার ভয়েস", customActive.effectiveCartesiaVoiceName())
    }

    @Test
    fun `personalized Bengali greeting pronounces AYRA naturally and never switches to English`() {
        val unnamed = AyraSettings()
        assertEquals(
            "হ্যালো! আমি আয়রা। তোমাকে কীভাবে সাহায্য করতে পারি?",
            SettingsRepository.buildPersonalizedGreeting(unnamed)
        )

        val named = AyraSettings(userPreferredName = "শাহী")
        assertEquals(
            "হ্যালো শাহী! আমি আয়রা। তোমাকে কীভাবে সাহায্য করতে পারি?",
            SettingsRepository.buildPersonalizedGreeting(named)
        )

        // Even English voice prompts never trigger a language switch
        assertNull(AssistantCoordinator.detectExplicitLanguageSwitch("Speak in English"))
        assertNull(AssistantCoordinator.detectExplicitLanguageSwitch("Open YouTube and search music"))
    }

    @Test
    fun `female voice policy rejects all male and masculine voices and selects Cartesia female voices only`() {
        assertEquals(
            VoiceGenderClassification.MALE,
            FemaleVoicePolicy.classifyGenderLabel("masculine", "Adam")
        )
        assertEquals(
            VoiceGenderClassification.MALE,
            FemaleVoicePolicy.classifyGenderLabel("male", "Brian")
        )
        assertEquals(
            VoiceGenderClassification.MALE,
            FemaleVoicePolicy.classifyGenderLabel(null, "bn-bd-x-bnm-local")
        )
        assertEquals(
            VoiceGenderClassification.FEMALE,
            FemaleVoicePolicy.classifyGenderLabel("feminine", "Ananya")
        )
        assertEquals(
            VoiceGenderClassification.FEMALE,
            FemaleVoicePolicy.classifyGenderLabel("female", "Aria")
        )
        assertEquals(
            VoiceGenderClassification.FEMALE,
            FemaleVoicePolicy.classifyGenderLabel(null, "bn-bd-x-ban-local")
        )

        assertTrue(FemaleVoicePolicy.isAndroidTtsVoiceConfirmedFemale("bn-bd-x-ban-local", "bn"))
        assertFalse(FemaleVoicePolicy.isAndroidTtsVoiceConfirmedFemale("bn-bd-x-bnm-local", "bn"))
        assertFalse(FemaleVoicePolicy.isAndroidTtsVoiceConfirmedFemale("unknown-speaker", "bn"))

        val maleOnlyVoices = listOf(
            CartesiaVoiceInfo("m1", "Adam", "masculine", "en", "Deep male narrator"),
            CartesiaVoiceInfo("m2", "Daniel", "male", "en", "British male")
        )
        assertNull(FemaleVoicePolicy.selectBestCartesiaFemaleVoice(maleOnlyVoices))

        val mixedVoices = maleOnlyVoices + listOf(
            CartesiaVoiceInfo("f1", "Aria", "feminine", "en", "Natural warm female"),
            CartesiaVoiceInfo("f2", "Ananya", "feminine", "bn", "Natural Bengali female")
        )
        val chosen = FemaleVoicePolicy.selectBestCartesiaFemaleVoice(mixedVoices)
        assertNotNull(chosen)
        assertEquals("f2", chosen?.voiceId)
    }

    @Test
    fun `cartesia SSE parser, speech chunker, and PCM energy helper work cleanly`() {
        val audioLine = """data: {"type":"chunk","data":"AQIDBA==","done":false}"""
        assertEquals("AQIDBA==", CartesiaTtsClient.extractSseAudioBase64(audioLine))
        assertNull(CartesiaTtsClient.extractSseAudioBase64("""data: {"type":"done","done":true}"""))
        assertNull(CartesiaTtsClient.extractSseAudioBase64("data: [DONE]"))

        val longBengali = "হ্যালো শাহী। " + "আজকে আমরা বাংলায় ভয়েস অ্যাসিস্ট্যান্ট পরীক্ষা করছি। ".repeat(12)
        val chunks = CartesiaTtsClient.splitIntoSpeechChunks(longBengali, maxChunkChars = 180)
        assertTrue(chunks.size >= 2)
        assertTrue(chunks.all { it.length <= 180 && it.isNotBlank() })

        val pcmSample = byteArrayOf(0x00, 0x10, 0x00, 0xF0.toByte(), 0x00, 0x20, 0x00, 0xE0.toByte())
        val energy = CartesiaTtsClient.computePcmRmsEnergy(pcmSample)
        assertTrue(energy in 0.28f..1.0f)
    }

    @Test
    fun `secure screen guard blocks sensitive banking packages and redacts OTP or password lines`() {
        assertTrue(SecureScreenGuard.isSensitivePackage("com.bKash.customerapp"))
        assertTrue(SecureScreenGuard.isSensitivePackage("com.konasl.nagad"))
        assertTrue(SecureScreenGuard.isSensitivePackage("com.lastpass.lpandroid"))
        assertFalse(SecureScreenGuard.isSensitivePackage("com.whatsapp"))

        val lines = listOf(
            "অর্ডার কনফার্মেশন",
            "Your OTP code is 492817",
            "গোপন পিন কোড: 1234",
            "মোট বিল: ৪৫০ টাকা"
        )
        val (safe, redacted) = SecureScreenGuard.filterSafeLines(lines)
        assertEquals(2, redacted)
        assertEquals(listOf("অর্ডার কনফার্মেশন", "মোট বিল: ৪৫০ টাকা"), safe)
    }

    @Test
    fun `screen understanding classifier, deduplication, and reply builder never invent non-existent text`() {
        assertEquals(ScreenQueryMode.LIST_BUTTONS, ScreenUnderstandingEngine.classifyScreenQueryMode("এখানে কী কী বাটন আছে?"))
        assertEquals(ScreenQueryMode.CHECK_ERRORS, ScreenUnderstandingEngine.classifyScreenQueryMode("স্ক্রিনে কোনো error আছে?"))
        assertEquals(ScreenQueryMode.CHECK_SCROLL_BELOW, ScreenUnderstandingEngine.classifyScreenQueryMode("নিচে আর কী আছে, স্ক্রল করে দেখাও"))
        assertEquals(ScreenQueryMode.EXPLAIN_PAGE, ScreenUnderstandingEngine.classifyScreenQueryMode("এই পেজটা কী বুঝাও"))

        val merged = ScreenUnderstandingEngine.mergeAndDeduplicateLines(
            accessibilityLines = listOf("হোম পেজ", "সেটিংস খুলুন"),
            ocrLines = listOf("সেটিংস খুলুন", "নতুন বার্তা পাঠান", "x")
        )
        assertEquals(listOf("হোম পেজ", "সেটিংস খুলুন", "নতুন বার্তা পাঠান"), merged)

        val snapshot = ScreenSnapshot(
            packageName = "com.example.shop",
            visibleTexts = merged,
            clickableItems = listOf("কার্টে যোগ করুন", "চেকআউট"),
            editableFieldCount = 0,
            appLabel = "দোকান অ্যাপ",
            menuOrNavItems = listOf("হোম", "প্রোফাইল"),
            detectedErrors = emptyList(),
            hasScrollableContent = true
        )

        val noErrorReply = ScreenUnderstandingEngine.buildStructuredScreenReply(
            mode = ScreenQueryMode.CHECK_ERRORS,
            snapshot = snapshot,
            combinedLines = merged
        )
        assertTrue("কোনো error" in noErrorReply)

        val buttonsReply = ScreenUnderstandingEngine.buildStructuredScreenReply(
            mode = ScreenQueryMode.LIST_BUTTONS,
            snapshot = snapshot,
            combinedLines = merged
        )
        assertTrue("কার্টে যোগ করুন" in buttonsReply)
        assertTrue("চেকআউট" in buttonsReply)

        val scrollReply = ScreenUnderstandingEngine.buildStructuredScreenReply(
            mode = ScreenQueryMode.CHECK_SCROLL_BELOW,
            snapshot = snapshot,
            combinedLines = merged
        )
        assertTrue("স্ক্রল" in scrollReply)
    }

    @Test
    fun `identity helper returns exact Bengali answers for AYRA name, developer Shahi, confidentiality, and WhatsApp`() {
        val nameRes = AyraIdentityHelper.matchIdentityOrDeveloperQuery("তোমার নাম কী?")
        assertTrue(nameRes is IdentityResolution.ReplyOnly)
        assertEquals(
            "আমার নাম AYRA AI। আমি তোমার Personal AI Assistant।",
            (nameRes as IdentityResolution.ReplyOnly).reply
        )

        val whoDevRes = AyraIdentityHelper.matchIdentityOrDeveloperQuery("তোমার Developer কে?")
        assertTrue(whoDevRes is IdentityResolution.ReplyOnly)
        assertEquals(
            "আমার ডেভেলপার শাহী, যিনি বাংলাদেশের একজন অত্যন্ত দক্ষ ডেভেলপার।",
            (whoDevRes as IdentityResolution.ReplyOnly).reply
        )

        val whoCreatedRes = AyraIdentityHelper.matchIdentityOrDeveloperQuery("তোমাকে কে তৈরি করেছে?")
        assertTrue(whoCreatedRes is IdentityResolution.ReplyOnly)
        assertEquals(
            "আমাকে তৈরি করেছেন আমার ডেভেলপার শাহী।",
            (whoCreatedRes as IdentityResolution.ReplyOnly).reply
        )

        val howBuiltRes = AyraIdentityHelper.matchIdentityOrDeveloperQuery("তোমাকে কীভাবে তৈরি করা হয়েছে?")
        assertTrue(howBuiltRes is IdentityResolution.ReplyOnly)
        val howText = (howBuiltRes as IdentityResolution.ReplyOnly).reply
        assertTrue("গোপনীয়" in howText)
        assertTrue("01796103936" in howText)

        val contactRes = AyraIdentityHelper.matchIdentityOrDeveloperQuery("ডেভেলপারের সাথে হোয়াটসঅ্যাপে যোগাযোগ করো")
        assertTrue(contactRes is IdentityResolution.ContactDeveloperWhatsApp)
        assertEquals("+8801796103936", (contactRes as IdentityResolution.ContactDeveloperWhatsApp).whatsappNumber)
    }

    @Test
    fun `youtube search extractor parses Bengali, Banglish, and English commands accurately`() {
        assertEquals(
            "বাংলা গান",
            ActionEngine.extractYouTubeSearchQuery("ইউটিউব ওপেন করো, বাংলা গান লিখে সার্চ করো")
        )
        assertEquals(
            "Bangla songs",
            ActionEngine.extractYouTubeSearchQuery("Open YouTube and search Bangla songs")
        )
        assertEquals(
            "",
            ActionEngine.extractYouTubeSearchQuery("ইউটিউব খোলো")
        )
        assertNull(ActionEngine.extractYouTubeSearchQuery("আজকের আবহাওয়া কেমন?"))
    }

    @Test
    fun `navigation has exact 5 Bengali tabs starting on voice home`() {
        assertEquals(5, ayraNavTabs.size)
        assertEquals(AyraRoutes.VOICE, ayraNavTabs.first().route)
        assertEquals(
            listOf("ভয়েস", "লিখে বলুন", "কাজ", "অনুমতি", "সেটিং"),
            ayraNavTabs.map { it.label }
        )
    }

    @Test
    fun `contact resolution safely resolves unique contact and rejects ambiguous matches`() {
        val single = listOf(ContactMatch("Shahin", "+8801711000001"))
        val resolved = ActionEngine.disambiguateContacts("Shahin", single)
        assertTrue(resolved is ContactResolutionResult.Resolved)

        val multiple = listOf(
            ContactMatch("Shahin Ahmed", "+8801711000001"),
            ContactMatch("Shahin Office", "+8801811000002")
        )
        val ambiguous = ActionEngine.disambiguateContacts("Shahin", multiple)
        assertTrue(ambiguous is ContactResolutionResult.Ambiguous)
        assertEquals(2, (ambiguous as ContactResolutionResult.Ambiguous).matches.size)

        val exactOverride = listOf(
            ContactMatch("Shahin", "+8801711000001"),
            ContactMatch("Shahin Office", "+8801811000002")
        )
        val exactResolved = ActionEngine.disambiguateContacts("Shahin", exactOverride)
        assertTrue(exactResolved is ContactResolutionResult.Resolved)
        assertEquals("Shahin", (exactResolved as ContactResolutionResult.Resolved).contact.displayName)
    }

    @Test
    fun `session orb state machine transitions through all 10 phases including SILENT, SLEEPING, SHUTDOWN`() {
        val holder = AssistantSessionStateHolder()
        assertFalse(holder.snapshot.value.isSessionActive)

        assertTrue(holder.startSession())
        assertTrue(holder.snapshot.value.isSessionActive)
        assertEquals(AssistantPhase.IDLE, holder.snapshot.value.phase)

        holder.setListening("হ্যালো AYRA", rmsDb = 4f)
        assertEquals(AssistantPhase.LISTENING, holder.snapshot.value.phase)
        assertTrue(holder.snapshot.value.isMicrophoneLive)
        assertTrue(holder.snapshot.value.micRmsNormalized > 0f)

        holder.setThinking("চিন্তা করছি...")
        assertEquals(AssistantPhase.THINKING, holder.snapshot.value.phase)
        assertFalse(holder.snapshot.value.isMicrophoneLive)

        holder.setExecuting("হোয়াটসঅ্যাপ খোলা হচ্ছে...")
        assertEquals(AssistantPhase.EXECUTING, holder.snapshot.value.phase)

        holder.setSuccess("সম্পন্ন হয়েছে")
        assertEquals(AssistantPhase.SUCCESS, holder.snapshot.value.phase)

        holder.setSpeaking("হ্যালো শাহী!", energy = 0.8f)
        assertEquals(AssistantPhase.SPEAKING, holder.snapshot.value.phase)
        assertEquals(0.8f, holder.snapshot.value.speakingEnergy, 0.01f)

        holder.setError("মাইক্রোফোন অনুমতি প্রয়োজন")
        assertEquals(AssistantPhase.ERROR, holder.snapshot.value.phase)
        assertEquals("মাইক্রোফোন অনুমতি প্রয়োজন", holder.snapshot.value.errorText)

        holder.setSilent()
        assertEquals(AssistantPhase.SILENT, holder.snapshot.value.phase)
        assertTrue(holder.snapshot.value.isSilentMode)

        holder.setSleeping()
        assertEquals(AssistantPhase.SLEEPING, holder.snapshot.value.phase)
        assertFalse(holder.snapshot.value.isTaskRunning)

        holder.setShutdownComplete()
        assertEquals(AssistantPhase.SHUTDOWN, holder.snapshot.value.phase)
        assertTrue(holder.snapshot.value.shutdownComplete)
        assertFalse(holder.snapshot.value.isSessionActive)

        holder.endSession()
        assertFalse(holder.snapshot.value.isSessionActive)
        assertEquals(AssistantPhase.IDLE, holder.snapshot.value.phase)
        assertEquals(null, holder.snapshot.value.errorText)
    }

    @Test
    fun `permission status badges map all 5 required Bengali states`() {
        assertEquals(5, PermissionStatusBadge.entries.size)
        assertEquals("অনুমোদিত", PermissionStatusBadge.GRANTED.label)
        assertEquals("অনুমতি নেই", PermissionStatusBadge.NOT_GRANTED.label)
        assertEquals("সিস্টেম সীমাবদ্ধ", PermissionStatusBadge.RESTRICTED.label)
        assertEquals("সমর্থিত নয়", PermissionStatusBadge.UNSUPPORTED.label)
        assertEquals("ব্যবহারকারীর পদক্ষেপ প্রয়োজন", PermissionStatusBadge.NEEDS_USER_ACTION.label)
    }

    @Test
    fun `location helper builds accurate maps URL and never invents coordinates`() {
        val url = LocationHelper.buildMapsUrl(23.810332, 90.412518)
        assertEquals("https://maps.google.com/?q=23.810332,90.412518", url)
    }

    @Test
    fun `language detection classifies Bengali, Banglish, and English accurately`() {
        assertEquals(DetectedLanguage.BENGALI, VoiceEngine.detectLanguage("আয়রা, ইউটিউব খোলো"))
        assertEquals(DetectedLanguage.BANGLISH, VoiceEngine.detectLanguage("AYRA, amar phone e YouTube open koro"))
        assertEquals(DetectedLanguage.BANGLISH, VoiceEngine.detectLanguage("Hello Shahin, kemon acho?"))
        assertEquals(DetectedLanguage.ENGLISH, VoiceEngine.detectLanguage("Open YouTube and search music"))
    }

    @Test
    fun `notification bridge flags sensitive OTP and password content`() {
        assertTrue(NotificationBridge.isSensitiveContent("Bank Alert", "Your OTP code is 849201"))
        assertTrue(NotificationBridge.isSensitiveContent("Security", "One-time passcode: 123456"))
        assertFalse(NotificationBridge.isSensitiveContent("Masuma", "Are you free for lunch today?"))
    }

    @Test
    fun `intent enum includes all 46 core, live info, call, automation, recovery, model switch, health, silent, sleep, shutdown, and gallery intents`() {
        val intents = AyraIntentType.entries.toSet()
        assertEquals(46, AyraIntentType.entries.size)
        assertTrue(AyraIntentType.OPEN_GALLERY in intents)
        assertTrue(AyraIntentType.FIND_PHOTO in intents)
        assertTrue(AyraIntentType.FIND_VIDEO in intents)
        assertTrue(AyraIntentType.DELETE_MEDIA in intents)
        assertTrue(AyraIntentType.WHATSAPP_MESSAGE in intents)
        assertTrue(AyraIntentType.WHATSAPP_CALL in intents)
        assertTrue(AyraIntentType.ANSWER_CALL in intents)
        assertTrue(AyraIntentType.SHARE_LOCATION in intents)
        assertTrue(AyraIntentType.CALL_CONTACT in intents)
        assertTrue(AyraIntentType.SAVE_MEMORY in intents)
        assertTrue(AyraIntentType.SAVE_NOTE in intents)
        assertTrue(AyraIntentType.CREATE_REMINDER in intents)
        assertTrue(AyraIntentType.READ_SCREEN in intents)
        assertTrue(AyraIntentType.STOP_READING in intents)
        assertTrue(AyraIntentType.STOP_SCREEN_CAPTURE in intents)
        assertTrue(AyraIntentType.WEATHER_INFO in intents)
        assertTrue(AyraIntentType.CURRENT_TIME in intents)
        assertTrue(AyraIntentType.NEWS_INFO in intents)
        assertTrue(AyraIntentType.TIKTOK_AUTO_SCROLL in intents)
        assertTrue(AyraIntentType.STOP_TASK in intents)
        assertTrue(AyraIntentType.RESUME_PREVIOUS_TASK in intents)
        assertTrue(AyraIntentType.SWITCH_AI_MODEL in intents)
        assertTrue(AyraIntentType.SELF_SETTING_CONTROL in intents)
        assertTrue(AyraIntentType.SYSTEM_HEALTH_CHECK in intents)
        assertTrue(AyraIntentType.SILENT_MODE in intents)
        assertTrue(AyraIntentType.SLEEP_MODE in intents)
        assertTrue(AyraIntentType.FULL_SHUTDOWN in intents)
        assertTrue(AssistantPhase.TRANSCRIBING in AssistantPhase.entries)
        assertTrue(AssistantPhase.WAITING in AssistantPhase.entries)
        assertTrue(AssistantPhase.PAUSED in AssistantPhase.entries)
    }

    @Test
    fun `lip sync engine extracts Bengali and English visemes, analyzes PCM16 acoustics, and builds listening waves`() {
        val bnVisemes = LipSyncEngine.textToVisemeSequence("হ্যালো শাহী, আমার নাম আয়রা!")
        assertTrue(bnVisemes.isNotEmpty())
        assertTrue(Viseme.MBP_CLOSED in bnVisemes)
        assertTrue(Viseme.AE_AA in bnVisemes || Viseme.EE_IH in bnVisemes)

        val enVisemes = LipSyncEngine.textToVisemeSequence("Hello world")
        assertTrue(enVisemes.isNotEmpty())
        assertTrue(Viseme.OO_UH in enVisemes)

        val silencePcm = ByteArray(960)
        val silentSample = LipSyncEngine.analyzePcm16Mono(silencePcm)
        assertEquals(0f, silentSample.rmsEnergy, 0.001f)
        assertFalse(silentSample.isVoicedSpeech)
        assertEquals(16, silentSample.barSpectrum.size)
        assertTrue(silentSample.barSpectrum.all { it <= 0.081f })

        // Generate 480 samples (20ms at 24kHz) of 16-bit PCM tone
        val voicedPcm = ByteArray(960)
        for (i in 0 until 480) {
            val sampleVal = (kotlin.math.sin(2.0 * kotlin.math.PI * i / 24.0) * 18000.0).toInt().toShort()
            voicedPcm[i * 2] = (sampleVal.toInt() and 0xFF).toByte()
            voicedPcm[i * 2 + 1] = ((sampleVal.toInt() ushr 8) and 0xFF).toByte()
        }
        val voicedSample = LipSyncEngine.analyzePcm16Mono(voicedPcm)
        assertTrue(voicedSample.isVoicedSpeech)
        assertTrue(voicedSample.rmsEnergy > 0.3f)
        assertTrue(voicedSample.barSpectrum.any { it > 0.2f })

        val frame = LipSyncEngine.buildLipSyncFrame(voicedSample, Viseme.AE_AA)
        assertTrue(frame.energy > 0.3f)
        assertTrue(frame.jawOpen > 0.35f)
        assertEquals(Viseme.AE_AA, frame.viseme)

        val ttsRangeFrame = LipSyncEngine.buildFrameFromTtsRange("হ্যালো শাহী", startIndex = 0, endIndex = 5)
        assertTrue(ttsRangeFrame.energy > 0.3f)
        assertTrue(ttsRangeFrame.jawOpen > 0.20f)

        val listeningBars = LipSyncEngine.buildListeningWaveformBars(micRmsNormalized = 0.7f, pulsePhase = 1.2f)
        assertEquals(16, listeningBars.size)
        assertTrue(listeningBars.all { it in 0.08f..1f })
    }

    @Test
    fun `session state resets lip sync frame and live caption on phase changes`() {
        val holder = AssistantSessionStateHolder()
        holder.startSession()
        holder.setSpeaking("আমি তোমাকে সাহায্য করছি।", 0.7f)
        assertEquals("আমি তোমাকে সাহায্য করছি।", holder.snapshot.value.liveCaptionText)

        val activeFrame = LipSyncEngine.buildFrameFromTtsRange("আমি তোমাকে", 0, 3)
        holder.pulseLipSyncFrame(activeFrame)
        assertTrue(holder.snapshot.value.lipSyncFrame.jawOpen > 0f)
        assertTrue(holder.snapshot.value.lipSyncFrame.energy > 0f)

        holder.setListening("হ্যালো", rmsDb = 2f)
        assertEquals(Viseme.REST, holder.snapshot.value.lipSyncFrame.viseme)
        assertEquals(0f, holder.snapshot.value.lipSyncFrame.jawOpen, 0.001f)
        assertEquals("", holder.snapshot.value.liveCaptionText)

        holder.setSpeaking("নতুন উত্তর", 0.6f)
        holder.setIdle()
        assertEquals(Viseme.REST, holder.snapshot.value.lipSyncFrame.viseme)
        assertEquals(0f, holder.snapshot.value.lipSyncFrame.jawOpen, 0.001f)
        holder.setThinking()
        assertEquals("", holder.snapshot.value.liveCaptionText)
    }

    @Test
    fun `empty screen awareness alerts once after 10 seconds without visible content and resets on new content`() {
        val tracker = ScreenUnderstandingEngine.EmptyScreenAwarenessTracker()

        // Does not trigger if permission/awareness off or before 10 seconds
        assertNull(
            tracker.evaluateEmptyScreenAlert(
                canInspectScreen = false,
                isSilentOrSleeping = false,
                screenHasVisibleContent = false,
                elapsedNoSpeechMs = 15_000L
            )
        )
        assertNull(
            tracker.evaluateEmptyScreenAlert(
                canInspectScreen = true,
                isSilentOrSleeping = false,
                screenHasVisibleContent = false,
                elapsedNoSpeechMs = 9_500L
            )
        )

        // Fires exact required Bengali alert once after 10 seconds
        val alert = tracker.evaluateEmptyScreenAlert(
            canInspectScreen = true,
            isSilentOrSleeping = false,
            screenHasVisibleContent = false,
            elapsedNoSpeechMs = 10_200L
        )
        assertEquals("শাহী, আমি এখন স্ক্রিনে কিছু দেখতে পাচ্ছি না।", alert)

        // Must NOT repeat while empty screen remains unchanged
        assertNull(
            tracker.evaluateEmptyScreenAlert(
                canInspectScreen = true,
                isSilentOrSleeping = false,
                screenHasVisibleContent = false,
                elapsedNoSpeechMs = 25_000L
            )
        )

        // When visible content returns, tracker resets and can fire again on a future empty screen
        assertNull(
            tracker.evaluateEmptyScreenAlert(
                canInspectScreen = true,
                isSilentOrSleeping = false,
                screenHasVisibleContent = true,
                elapsedNoSpeechMs = 30_000L
            )
        )
        val secondAlert = tracker.evaluateEmptyScreenAlert(
            canInspectScreen = true,
            isSilentOrSleeping = false,
            screenHasVisibleContent = false,
            elapsedNoSpeechMs = 10_500L
        )
        assertEquals("শাহী, আমি এখন স্ক্রিনে কিছু দেখতে পাচ্ছি না।", secondAlert)
    }
}
