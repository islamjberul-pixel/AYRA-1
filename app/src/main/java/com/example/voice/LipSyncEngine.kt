package com.example.voice

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Phonetic mouth shape visemes for real-time Bengali & English avatar lip synchronization.
 */
enum class Viseme {
    REST,
    AE_AA,          // Open wide jaw: আ, অ, a
    EE_IH,          // Wide horizontal smile-spread: ই, ঈ, এ, ঐ, e, i
    OO_UH,          // Rounded puckered lips: উ, ঊ, ও, ঔ, o, u
    MBP_CLOSED,     // Pressed closed lips: প, ব, ভ, ম, m, b, p
    FV_DENTAL,      // Light lower-lip tuck: ফ, f, v
    CONSONANT_OPEN  // Mid neutral articulation
}

data class LipSyncFrame(
    val viseme: Viseme = Viseme.REST,
    val jawOpen: Float = 0f,
    val mouthWidth: Float = 0.48f,
    val lipPucker: Float = 0f,
    val smile: Float = 0.28f,
    val energy: Float = 0f,
    val spectrumBars: List<Float> = LipSyncEngine.IDLE_WAVEFORM_BARS
)

data class PcmAcousticSample(
    val rmsEnergy: Float,
    val zeroCrossingRate: Float,
    val isVoicedSpeech: Boolean,
    val barSpectrum: List<Float>
)

data class TimedLipSyncWindow(
    val startFrame: Long,
    val endFrame: Long,
    val sample: PcmAcousticSample,
    val viseme: Viseme
)

object LipSyncEngine {
    const val WAVEFORM_BAR_COUNT = 16
    val IDLE_WAVEFORM_BARS: List<Float> = List(WAVEFORM_BAR_COUNT) { 0.08f }

    /**
     * Converts a Bengali/English/Banglish utterance into a compact viseme timeline
     * preserving natural speech cadence across Bengali matras and consonants.
     */
    fun textToVisemeSequence(text: String): List<Viseme> {
        val clean = text.trim()
        if (clean.isEmpty()) return emptyList()
        val visemes = ArrayList<Viseme>(clean.length)

        for (ch in clean) {
            val v = when (ch) {
                // Bengali open vowels & matras (আ, অ, া)
                'অ', 'আ', '\u09BE', 'a', 'A' -> Viseme.AE_AA
                // Bengali front/spread vowels & matras (ই, ঈ, এ, ঐ, ি, ী, ে, ৈ)
                'ই', 'ঈ', 'এ', 'ঐ', '\u09BF', '\u09C0', '\u09C7', '\u09C8',
                'e', 'E', 'i', 'I', 'y', 'Y' -> Viseme.EE_IH
                // Bengali rounded vowels & matras (উ, ঊ, ও, ঔ, ু, ূ, ো, ৌ)
                'উ', 'ঊ', 'ও', 'ঔ', '\u09C1', '\u09C2', '\u09CB', '\u09CC',
                'o', 'O', 'u', 'U', 'w', 'W' -> Viseme.OO_UH
                // Bilabial closures (প, ব, ভ, ম, p, b, m)
                'প', 'ব', 'ভ', 'ম', 'p', 'P', 'b', 'B', 'm', 'M' -> Viseme.MBP_CLOSED
                // Labiodental (ফ, f, v)
                'ফ', 'f', 'F', 'v', 'V' -> Viseme.FV_DENTAL
                // Sibilants / dentals with slight narrow spread
                'স', 'শ', 'ষ', 'চ', 'ছ', 'জ', 'ঝ', 'য', 'ৎ',
                's', 'S', 'z', 'Z', 'c', 'C', 't', 'T', 'd', 'D' -> Viseme.EE_IH
                // Pause punctuation
                '।', '.', ',', '!', '?', ';', ':', '\n', ' ' -> Viseme.REST
                else -> {
                    if (ch in '\u0980'..'\u09FF' || ch.isLetter()) {
                        Viseme.CONSONANT_OPEN
                    } else {
                        null
                    }
                }
            }
            if (v != null) {
                // Collapse repeated REST markers to keep pacing natural
                if (v == Viseme.REST && visemes.lastOrNull() == Viseme.REST) continue
                visemes.add(v)
            }
        }
        return visemes
    }

    /**
     * Fast single-pass PCM s16le 24kHz analyzer optimized for low-RAM 32-bit ARM devices (Nokia C30).
     * Extracts real speech amplitude (RMS), Zero-Crossing Rate (voiced vowels vs fricatives),
     * and a symmetric 16-bar spectral profile for real-time audio waveform rendering.
     */
    fun analyzePcm16Mono(pcmBytes: ByteArray): PcmAcousticSample {
        if (pcmBytes.size < 4) {
            return PcmAcousticSample(
                rmsEnergy = 0f,
                zeroCrossingRate = 0f,
                isVoicedSpeech = false,
                barSpectrum = IDLE_WAVEFORM_BARS
            )
        }

        val totalSamples = pcmBytes.size / 2
        val subBands = 8
        val bandEnergy = DoubleArray(subBands)
        val bandCounts = IntArray(subBands)

        var sumSq = 0.0
        var zeroCrossings = 0
        var prevSample = 0.0
        var sampleIdx = 0
        var i = 0

        // Step 2 samples (4 bytes) on large chunks to minimize CPU overhead while staying accurate
        val byteStep = if (totalSamples > 1200) 4 else 2
        val samplesPerBand = (totalSamples / subBands).coerceAtLeast(1)

        while (i + 1 < pcmBytes.size) {
            val lo = pcmBytes[i].toInt() and 0xFF
            val hi = pcmBytes[i + 1].toInt()
            val sample = ((hi shl 8) or lo).toShort().toDouble() / 32768.0
            val sq = sample * sample
            sumSq += sq

            if (sampleIdx > 0 && ((prevSample >= 0.0 && sample < 0.0) || (prevSample < 0.0 && sample >= 0.0))) {
                zeroCrossings++
            }
            prevSample = sample

            val bandIdx = ((i / 2) / samplesPerBand).coerceIn(0, subBands - 1)
            bandEnergy[bandIdx] += sq
            bandCounts[bandIdx]++

            sampleIdx++
            i += byteStep
        }

        if (sampleIdx == 0) {
            return PcmAcousticSample(0f, 0f, false, IDLE_WAVEFORM_BARS)
        }

        val rmsRaw = sqrt(sumSq / sampleIdx).toFloat()
        // Speech gate: noise floor below ~0.014 RMS closes the mouth cleanly between phrases
        val gatedRms = if (rmsRaw < 0.014f) {
            0f
        } else {
            ((rmsRaw - 0.014f) * 3.6f).coerceIn(0.05f, 1.0f)
        }

        val zcr = (zeroCrossings.toFloat() / sampleIdx.toFloat()).coerceIn(0f, 1f)
        val isVoiced = gatedRms > 0.06f

        // Mirror 8 temporal sub-bands symmetrically across 16 center-weighted waveform bars
        val leftHalf = FloatArray(subBands)
        for (b in 0 until subBands) {
            val cnt = bandCounts[b].coerceAtLeast(1)
            val bRms = sqrt(bandEnergy[b] / cnt).toFloat()
            val centerWeight = 0.72f + (b.toFloat() / subBands) * 0.45f
            val normalized = if (gatedRms <= 0f) 0.07f else (0.10f + bRms * 3.8f * centerWeight).coerceIn(0.07f, 1.0f)
            leftHalf[b] = normalized
        }

        val bars = ArrayList<Float>(WAVEFORM_BAR_COUNT)
        for (b in 0 until subBands) bars.add(leftHalf[b])
        for (b in (subBands - 1) downTo 0) bars.add(leftHalf[b])

        return PcmAcousticSample(
            rmsEnergy = gatedRms,
            zeroCrossingRate = zcr,
            isVoicedSpeech = isVoiced,
            barSpectrum = bars
        )
    }

    /**
     * Combines live acoustic PCM measurement with the mapped phonetic viseme to produce smooth,
     * physically plausible mouth & jaw articulation parameters.
     */
    fun buildLipSyncFrame(
        sample: PcmAcousticSample,
        textViseme: Viseme
    ): LipSyncFrame {
        if (!sample.isVoicedSpeech || sample.rmsEnergy <= 0.04f) {
            return LipSyncFrame(
                viseme = Viseme.REST,
                jawOpen = 0f,
                mouthWidth = 0.48f,
                lipPucker = 0f,
                smile = 0.28f,
                energy = 0f,
                spectrumBars = sample.barSpectrum
            )
        }

        val energy = sample.rmsEnergy.coerceIn(0.05f, 1f)

        // Refine viseme using live acoustic brightness (ZCR) if text viseme is neutral/rest
        val effectiveViseme = when {
            textViseme == Viseme.REST && sample.zeroCrossingRate > 0.22f -> Viseme.EE_IH
            textViseme == Viseme.REST && energy > 0.35f -> Viseme.AE_AA
            textViseme == Viseme.REST -> Viseme.CONSONANT_OPEN
            else -> textViseme
        }

        return when (effectiveViseme) {
            Viseme.REST -> LipSyncFrame(
                viseme = Viseme.REST,
                jawOpen = (energy * 0.14f).coerceIn(0f, 0.16f),
                mouthWidth = 0.48f,
                lipPucker = 0f,
                smile = 0.25f,
                energy = energy,
                spectrumBars = sample.barSpectrum
            )
            Viseme.AE_AA -> LipSyncFrame(
                viseme = Viseme.AE_AA,
                jawOpen = (0.28f + energy * 0.72f).coerceIn(0.28f, 1f),
                mouthWidth = (0.52f + energy * 0.14f).coerceIn(0.50f, 0.68f),
                lipPucker = 0.05f,
                smile = 0.18f,
                energy = energy,
                spectrumBars = sample.barSpectrum
            )
            Viseme.EE_IH -> LipSyncFrame(
                viseme = Viseme.EE_IH,
                jawOpen = (0.14f + energy * 0.38f).coerceIn(0.14f, 0.55f),
                mouthWidth = (0.68f + energy * 0.24f).coerceIn(0.66f, 0.94f),
                lipPucker = 0f,
                smile = (0.42f + energy * 0.22f).coerceIn(0.35f, 0.68f),
                energy = energy,
                spectrumBars = sample.barSpectrum
            )
            Viseme.OO_UH -> LipSyncFrame(
                viseme = Viseme.OO_UH,
                jawOpen = (0.20f + energy * 0.44f).coerceIn(0.20f, 0.65f),
                mouthWidth = (0.30f - energy * 0.08f).coerceIn(0.22f, 0.34f),
                lipPucker = (0.55f + energy * 0.35f).coerceIn(0.50f, 0.92f),
                smile = 0.05f,
                energy = energy,
                spectrumBars = sample.barSpectrum
            )
            Viseme.MBP_CLOSED -> LipSyncFrame(
                viseme = Viseme.MBP_CLOSED,
                jawOpen = 0.03f,
                mouthWidth = 0.46f,
                lipPucker = 0.12f,
                smile = 0.15f,
                energy = energy,
                spectrumBars = sample.barSpectrum
            )
            Viseme.FV_DENTAL -> LipSyncFrame(
                viseme = Viseme.FV_DENTAL,
                jawOpen = (0.09f + energy * 0.16f).coerceIn(0.08f, 0.26f),
                mouthWidth = 0.56f,
                lipPucker = 0.08f,
                smile = 0.20f,
                energy = energy,
                spectrumBars = sample.barSpectrum
            )
            Viseme.CONSONANT_OPEN -> LipSyncFrame(
                viseme = Viseme.CONSONANT_OPEN,
                jawOpen = (0.18f + energy * 0.46f).coerceIn(0.18f, 0.68f),
                mouthWidth = (0.50f + energy * 0.14f).coerceIn(0.48f, 0.66f),
                lipPucker = 0.06f,
                smile = 0.22f,
                energy = energy,
                spectrumBars = sample.barSpectrum
            )
        }
    }

    /**
     * Synthesizes a LipSyncFrame for offline Android TTS word range callbacks (`onRangeStart`).
     */
    fun buildFrameFromTtsRange(
        fullText: String,
        startIndex: Int,
        endIndex: Int
    ): LipSyncFrame {
        val safeStart = startIndex.coerceIn(0, fullText.length)
        val safeEnd = endIndex.coerceIn(safeStart, fullText.length)
        val slice = fullText.substring(safeStart, safeEnd)
        val visemes = textToVisemeSequence(slice)
        val chosen = visemes.firstOrNull { it != Viseme.REST } ?: Viseme.CONSONANT_OPEN
        val wordLenFactor = ((safeEnd - safeStart).coerceIn(1, 12) / 12f)
        val syntheticEnergy = (0.44f + wordLenFactor * 0.46f).coerceIn(0.40f, 0.92f)
        val syntheticBars = List(WAVEFORM_BAR_COUNT) { idx ->
            val center = 1f - (abs(idx - (WAVEFORM_BAR_COUNT - 1) / 2f) / (WAVEFORM_BAR_COUNT / 2f))
            (0.16f + syntheticEnergy * (0.45f + 0.45f * center)).coerceIn(0.10f, 0.98f)
        }
        return buildLipSyncFrame(
            sample = PcmAcousticSample(
                rmsEnergy = syntheticEnergy,
                zeroCrossingRate = if (chosen == Viseme.EE_IH) 0.26f else 0.12f,
                isVoicedSpeech = true,
                barSpectrum = syntheticBars
            ),
            textViseme = chosen
        )
    }

    /**
     * Builds animated microphone-reactive bars for Listening Mode from mic RMS level.
     */
    fun buildListeningWaveformBars(micRmsNormalized: Float, pulsePhase: Float): List<Float> {
        val rms = micRmsNormalized.coerceIn(0f, 1f)
        return List(WAVEFORM_BAR_COUNT) { idx ->
            val center = 1f - (abs(idx - (WAVEFORM_BAR_COUNT - 1) / 2f) / (WAVEFORM_BAR_COUNT / 2f))
            val shimmer = 0.5f + 0.5f * kotlin.math.sin((pulsePhase * 6.283f + idx * 0.7f).toDouble()).toFloat()
            val height = 0.10f + (0.22f + rms * 0.72f) * center * (0.55f + 0.45f * shimmer)
            height.coerceIn(0.08f, 1.0f)
        }
    }
}
