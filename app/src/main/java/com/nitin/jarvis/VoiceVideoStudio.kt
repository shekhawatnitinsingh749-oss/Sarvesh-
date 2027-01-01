package com.nitin.jarvis

import android.content.ContentValues
import android.content.Context
import android.graphics.*
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.io.File
import java.io.FileInputStream
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

// 100% On-Device Offline Creator Engine for Prompt -> Voice (.wav) and Prompt -> Video (.mp4).
// Zero external binaries, zero server cost, zero API key required!
object VoiceVideoStudio {

    // Pure JVM-testable storyboard splitter for Prompt -> Video animated captions
    fun splitScenes(prompt: String, durationSec: Int): List<String> {
        val clean = prompt.trim().replace(Regex("\\s+"), " ")
        if (clean.isBlank()) return listOf("Sarvesh Creator Studio")
        val targetScenes = when {
            durationSec <= 6 -> 2
            durationSec <= 11 -> 3
            else -> 4
        }
        val sentenceParts = clean.split(Regex("[.!?।;\\n]+")).map { it.trim() }.filter { it.isNotBlank() }
        if (sentenceParts.size >= targetScenes) return sentenceParts.take(targetScenes)
        val words = clean.split(' ').filter { it.isNotBlank() }
        if (words.size <= 5) return listOf(clean)
        val chunk = ((words.size + targetScenes - 1) / targetScenes).coerceAtLeast(2)
        val out = ArrayList<String>()
        var i = 0
        while (i < words.size && out.size < targetScenes) {
            out.add(words.subList(i, minOf(words.size, i + chunk)).joinToString(" "))
            i += chunk
        }
        return if (out.isEmpty()) listOf(clean) else out
    }

    // Generates a real playable .wav audio file on device using Android TextToSpeech.synthesizeToFile
    fun synthesizeVoiceWav(
        c: Context,
        tts: TextToSpeech,
        text: String,
        lang: String,
        pitch: Float,
        rate: Float,
        onDone: (Result<File>) -> Unit
    ) {
        val clean = text.trim()
        if (clean.isBlank()) {
            onDone(Result.failure(IllegalArgumentException("Pehle voice prompt/script likho!")))
            return
        }
        val dir = File(c.getExternalFilesDir(Environment.DIRECTORY_MUSIC) ?: c.filesDir, "sarvesh_audio")
        if (!dir.exists()) dir.mkdirs()
        val outFile = File(dir, "voice_${System.currentTimeMillis()}.wav")
        val uttId = "sv_wav_${System.currentTimeMillis()}"

        VoicePresets.applyTts(c, tts, langOverride = lang, pitchOverride = pitch, rateOverride = rate)
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                if (utteranceId == uttId) onDone(Result.failure(RuntimeException("Audio synthesis failed")))
            }
            override fun onError(utteranceId: String?, errorCode: Int) {
                if (utteranceId == uttId) onDone(Result.failure(RuntimeException("Audio synthesis error $errorCode")))
            }
            override fun onDone(utteranceId: String?) {
                if (utteranceId == uttId) {
                    if (outFile.exists() && outFile.length() > 100L) onDone(Result.success(outFile))
                    else onDone(Result.failure(RuntimeException("Generated audio file empty")))
                }
            }
        })
        val rc = tts.synthesizeToFile(clean, null, outFile, uttId)
        if (rc != TextToSpeech.SUCCESS) {
            onDone(Result.failure(RuntimeException("TTS synthesizeToFile unavailable (code $rc)")))
        }
    }

    fun saveAudioToGallery(c: Context, file: File, label: String): Uri? {
        val safeName = label.replace(Regex("[^a-zA-Z0-9]+"), "_").trim('_').ifBlank { "sarvesh_voice" }.take(28)
        val cv = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, "${safeName}_${System.currentTimeMillis()}.wav")
            put(MediaStore.Audio.Media.MIME_TYPE, "audio/wav")
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/Sarvesh")
            }
        }
        return try {
            val uri = c.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cv) ?: return null
            c.contentResolver.openOutputStream(uri)?.use { out ->
                FileInputStream(file).use { inp -> inp.copyTo(out) }
            }
            uri
        } catch (_: Exception) {
            null
        }
    }

    private fun styleColors(styleIdx: Int): Triple<Int, Int, Int> = when (styleIdx) {
        MediaStudio.STYLE_NEON -> Triple(0xFF0A0F2C.toInt(), 0xFF7B2CBF.toInt(), 0xFF00F5D4.toInt())
        MediaStudio.STYLE_OCEAN -> Triple(0xFF062C43.toInt(), 0xFF054569.toInt(), 0xFF5591A9.toInt())
        MediaStudio.STYLE_SUNSET -> Triple(0xFF4A1942.toInt(), 0xFFC84B31.toInt(), 0xFFF2A365.toInt())
        MediaStudio.STYLE_MINIMAL -> Triple(0xFF141418.toInt(), 0xFF282834.toInt(), 0xFFE5E7EB.toInt())
        MediaStudio.STYLE_AURORA -> Triple(0xFF09203F.toInt(), 0xFF1E5F74.toInt(), 0xFF52E5A8.toInt())
        MediaStudio.STYLE_GOLD -> Triple(0xFF1C140A.toInt(), 0xFF5C4008.toInt(), 0xFFF5C451.toInt())
        else -> Triple(0xFF2A0510.toInt(), 0xFFB91C3C.toInt(), 0xFFFF9DB2.toInt())
    }

    private fun videoSize(ratioIdx: Int): Pair<Int, Int> = when (ratioIdx) {
        1 -> 720 to 1280 // 9:16 Reel/Short
        2 -> 960 to 540  // 16:9 Landscape
        else -> 720 to 720 // 1:1 Square
    }

    // Generates a REAL playable H.264 .mp4 video completely offline via MediaCodec InputSurface + MediaMuxer!
    fun generateMotionVideoMp4(
        c: Context,
        prompt: String,
        subtitle: String,
        styleIdx: Int,
        ratioIdx: Int,
        durationSec: Int,
        onProgress: (Int) -> Unit = {}
    ): Result<File> {
        val cleanPrompt = prompt.trim().ifBlank { "Sarvesh AI Studio" }
        val dur = durationSec.coerceIn(4, 15)
        val fps = 20
        val totalFrames = dur * fps
        val (w, h) = videoSize(ratioIdx)
        val scenes = splitScenes(cleanPrompt, dur)
        val (c1, c2, accent) = styleColors(styleIdx)

        val dir = File(c.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: c.filesDir, "sarvesh_video")
        if (!dir.exists()) dir.mkdirs()
        val outFile = File(dir, "video_${System.currentTimeMillis()}.mp4")

        var codec: MediaCodec? = null
        var muxer: MediaMuxer? = null
        var inputSurface: android.view.Surface? = null
        var muxerStarted = false

        return try {
            val fmt = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, w, h).apply {
                setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                setInteger(MediaFormat.KEY_BIT_RATE, 2_200_000)
                setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            }
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
            codec.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            inputSurface = codec.createInputSurface()
            codec.start()

            muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val bufferInfo = MediaCodec.BufferInfo()
            var trackIndex = -1

            fun drainEncoder(eos: Boolean) {
                if (eos) codec.signalEndOfInputStream()
                var loop = 0
                while (loop++ < 200) {
                    val outIdx = codec.dequeueOutputBuffer(bufferInfo, 10_000L)
                    when {
                        outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!eos) return
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            if (muxerStarted) break
                            trackIndex = muxer.addTrack(codec.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                        outIdx >= 0 -> {
                            val buf = codec.getOutputBuffer(outIdx)
                            if (buf != null && bufferInfo.size > 0 && (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && muxerStarted) {
                                buf.position(bufferInfo.offset)
                                buf.limit(bufferInfo.offset + bufferInfo.size)
                                muxer.writeSampleData(trackIndex, buf, bufferInfo)
                            }
                            codec.releaseOutputBuffer(outIdx, false)
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return
                        }
                    }
                }
            }

            val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textAlign = Paint.Align.CENTER
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(215, 255, 255, 255)
                textAlign = Paint.Align.CENTER
            }
            val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(190, 255, 255, 255)
                textAlign = Paint.Align.CENTER
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }

            for (f in 0 until totalFrames) {
                val p = f.toFloat() / totalFrames.toFloat()
                val sceneIdx = ((p * scenes.size).toInt()).coerceIn(0, scenes.size - 1)
                val sceneLocal = ((p * scenes.size) - sceneIdx).coerceIn(0f, 1f)
                val sceneText = scenes[sceneIdx]

                val canvas = inputSurface.lockCanvas(null)
                try {
                    // Animated drifting diagonal gradient
                    val shift = sin(p * Math.PI * 2.0).toFloat() * 0.25f
                    bgPaint.shader = LinearGradient(
                        w * (0.1f + shift), 0f,
                        w * (0.9f - shift), h.toFloat(),
                        c1, c2, Shader.TileMode.CLAMP
                    )
                    canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bgPaint)
                    bgPaint.shader = null

                    // Floating bokeh energy orbs
                    for (k in 0 until 6) {
                        val angle = p * Math.PI * 2.0 + k * 1.1
                        val ox = w * (0.5f + 0.34f * cos(angle + k * 0.5).toFloat())
                        val oy = h * (0.28f + 0.11f * k + 0.08f * sin(angle * 1.3).toFloat())
                        val rad = minOf(w, h) * (0.10f + 0.04f * (k % 3))
                        glowPaint.color = Color.argb(42, Color.red(accent), Color.green(accent), Color.blue(accent))
                        canvas.drawCircle(ox, oy, rad, glowPaint)
                    }

                    // Kinetic subtle card behind caption
                    val padX = w * 0.08f
                    val cardTop = h * 0.34f
                    val cardBot = h * 0.66f
                    glowPaint.color = Color.argb(95, 10, 10, 16)
                    canvas.drawRoundRect(RectF(padX, cardTop, w - padX, cardBot), 34f, 34f, glowPaint)

                    // Top brand pill
                    badgePaint.textSize = minOf(w, h) * 0.036f
                    canvas.drawText("SARVESH CREATOR STUDIO", w / 2f, h * 0.11f, badgePaint)

                    // Scene index dot indicator
                    badgePaint.textSize = minOf(w, h) * 0.032f
                    canvas.drawText("SCENE ${sceneIdx + 1} / ${scenes.size}", w / 2f, cardTop + minOf(w, h) * 0.065f, badgePaint)

                    // Word-wrapped animated caption with smooth pop-in alpha & slight Ken Burns lift
                    val alpha = (minOf(1f, sceneLocal * 5f) * 255f).toInt().coerceIn(40, 255)
                    val lift = (1f - minOf(1f, sceneLocal * 3f)) * 22f
                    textPaint.alpha = alpha
                    textPaint.textSize = minOf(w, h) * 0.068f
                    drawWrappedCentered(canvas, sceneText, w / 2f, h * 0.49f + lift, w * 0.76f, textPaint, 3)

                    // Subtitle footer
                    val foot = subtitle.trim().ifBlank { "Created offline on-device • v2.9.8" }
                    subPaint.textSize = minOf(w, h) * 0.033f
                    canvas.drawText(foot.take(44), w / 2f, h * 0.87f, subPaint)

                    // Smooth bottom progress bar
                    val barY = h * 0.92f
                    glowPaint.color = Color.argb(70, 255, 255, 255)
                    canvas.drawRoundRect(RectF(w * 0.1f, barY, w * 0.9f, barY + 12f), 6f, 6f, glowPaint)
                    glowPaint.color = accent
                    val progW = w * 0.8f * p.coerceAtLeast(0.02f)
                    canvas.drawRoundRect(RectF(w * 0.1f, barY, w * 0.1f + progW, barY + 12f), 6f, 6f, glowPaint)
                } finally {
                    inputSurface.unlockCanvasAndPost(canvas)
                }

                drainEncoder(false)
                if (f % 6 == 0 || f == totalFrames - 1) {
                    onProgress(((f + 1) * 100) / totalFrames)
                }
            }

            drainEncoder(true)
            if (outFile.exists() && outFile.length() > 1000L) Result.success(outFile)
            else Result.failure(RuntimeException("MP4 video output empty"))
        } catch (e: Exception) {
            Result.failure(RuntimeException("Video render fail: ${e.message ?: e.javaClass.simpleName}"))
        } finally {
            try { inputSurface?.release() } catch (_: Exception) {}
            try { codec?.stop(); codec?.release() } catch (_: Exception) {}
            try { if (muxerStarted) muxer?.stop(); muxer?.release() } catch (_: Exception) {}
        }
    }

    private fun drawWrappedCentered(cv: Canvas, text: String, cx: Float, centerY: Float, maxW: Float, p: Paint, maxLines: Int) {
        val words = text.split(Regex("\\s+")).filter { it.isNotBlank() }
        val lines = ArrayList<String>()
        var cur = ""
        for (w in words) {
            val cand = if (cur.isEmpty()) w else "$cur $w"
            if (p.measureText(cand) <= maxW || cur.isEmpty()) {
                cur = cand
            } else {
                lines.add(cur)
                cur = w
                if (lines.size >= maxLines - 1) break
            }
        }
        if (cur.isNotBlank() && lines.size < maxLines) lines.add(cur)
        val lh = p.textSize * 1.28f
        var y = centerY - ((lines.size - 1) * lh) / 2f
        for (ln in lines) {
            cv.drawText(ln, cx, y, p)
            y += lh
        }
    }

    fun saveVideoToGallery(c: Context, file: File, label: String): Uri? {
        val safeName = label.replace(Regex("[^a-zA-Z0-9]+"), "_").trim('_').ifBlank { "sarvesh_video" }.take(28)
        val cv = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "${safeName}_${System.currentTimeMillis()}.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= 29) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/Sarvesh")
            }
        }
        return try {
            val uri = c.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cv) ?: return null
            c.contentResolver.openOutputStream(uri)?.use { out ->
                FileInputStream(file).use { inp -> inp.copyTo(out) }
            }
            uri
        } catch (_: Exception) {
            null
        }
    }
}
