package com.nitin.jarvis

import android.content.ContentValues
import android.content.Context
import android.graphics.*
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.cos
import kotlin.math.sin

data class AttachedItem(
    val uri: Uri?,
    val name: String,
    val mime: String,
    val isImage: Boolean,
    val localFilePath: String = "",
    val textSnippet: String = "",
    val width: Int = 0,
    val height: Int = 0,
    val sizeBytes: Long = 0L,
    val imageB64: String = ""
)

// Handles photo/file attachments, Gemini Vision resizing, and 100% offline PNG poster/logo/wallpaper creation
object MediaStudio {

    const val STYLE_CRIMSON = 0
    const val STYLE_NEON = 1
    const val STYLE_OCEAN = 2
    const val STYLE_SUNSET = 3
    const val STYLE_MINIMAL = 4
    const val STYLE_AURORA = 5
    const val STYLE_GOLD = 6

    val styleNames = listOf("Crimson", "Neon", "Ocean", "Sunset", "Minimal", "Aurora", "Gold")
    val ratioNames = listOf("1:1 Square", "9:16 Phone", "16:9 Banner")

    private val NANO_BANANA_MODELS = listOf(
        "gemini-nano-banana-2.1",
        "gemini-3.1-flash-image",
        "gemini-2.5-flash-image"
    )

    fun aspectRatioString(ratioIdx: Int): String = when (ratioIdx) {
        1 -> "9:16"
        2 -> "16:9"
        else -> "1:1"
    }

    fun dimensionsForRatio(ratioIdx: Int): Pair<Int, Int> = when (ratioIdx) {
        1 -> 720 to 1280
        2 -> 1280 to 720
        else -> 1024 to 1024
    }

    fun inspectUri(c: Context, uri: Uri): AttachedItem {
        var name = "attachment"
        var size = 0L
        val mime = c.contentResolver.getType(uri) ?: "application/octet-stream"
        try {
            c.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cur ->
                if (cur.moveToFirst()) {
                    val ni = cur.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val si = cur.getColumnIndex(OpenableColumns.SIZE)
                    if (ni >= 0 && !cur.isNull(ni)) name = cur.getString(ni)
                    if (si >= 0 && !cur.isNull(si)) size = cur.getLong(si)
                }
            }
        } catch (_: Exception) {}

        val isImg = mime.startsWith("image/") ||
            name.lowercase().let { it.endsWith(".jpg") || it.endsWith(".jpeg") || it.endsWith(".png") || it.endsWith(".webp") }

        if (isImg) {
            var bmp: Bitmap? = null
            var w = 0
            var h = 0
            var b64 = ""
            var savedPath = ""
            try {
                // Decode bounds first
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                c.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                w = opts.outWidth
                h = opts.outHeight

                // Subsample safely for 6 GB RAM phones
                var sample = 1
                val maxSide = maxOf(w, h)
                while (maxSide / sample > 900) sample *= 2
                val decOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                bmp = c.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decOpts) }
                if (bmp != null) {
                    val scaled = scaleDown(bmp, 768)
                    val bos = ByteArrayOutputStream()
                    scaled.compress(Bitmap.CompressFormat.JPEG, 78, bos)
                    b64 = Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP)

                    val outDir = File(c.filesDir, "media").apply { mkdirs() }
                    val f = File(outDir, "attach_${System.currentTimeMillis()}.jpg")
                    FileOutputStream(f).use { it.write(bos.toByteArray()) }
                    savedPath = f.absolutePath
                    if (scaled != bmp) scaled.recycle()
                }
            } catch (_: Exception) {} finally {
                bmp?.recycle()
            }
            return AttachedItem(uri, name, mime, true, savedPath, "", w, h, size, b64)
        }

        // Text/code file snippet
        val snippet = try {
            val isText = mime.startsWith("text/") ||
                name.lowercase().let {
                    it.endsWith(".txt") || it.endsWith(".md") || it.endsWith(".json") || it.endsWith(".py") ||
                        it.endsWith(".kt") || it.endsWith(".java") || it.endsWith(".js") || it.endsWith(".html") ||
                        it.endsWith(".css") || it.endsWith(".xml") || it.endsWith(".csv")
                }
            if (isText) {
                c.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText().take(6000) } ?: ""
            } else {
                ""
            }
        } catch (_: Exception) { "" }

        return AttachedItem(uri, name, mime, false, "", snippet, 0, 0, size, "")
    }

    private fun scaleDown(src: Bitmap, maxDim: Int): Bitmap {
        val w = src.width
        val h = src.height
        if (w <= maxDim && h <= maxDim) return src
        val ratio = maxDim.toFloat() / maxOf(w, h).toFloat()
        return Bitmap.createScaledBitmap(src, (w * ratio).toInt().coerceAtLeast(1), (h * ratio).toInt().coerceAtLeast(1), true)
    }

    fun dominantColorHex(path: String): String {
        return try {
            val bmp = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = 8 }) ?: return "#unknown"
            var r = 0L; var g = 0L; var b = 0L; var cnt = 0L
            for (y in 0 until bmp.height step 2) {
                for (x in 0 until bmp.width step 2) {
                    val px = bmp.getPixel(x, y)
                    r += Color.red(px); g += Color.green(px); b += Color.blue(px); cnt++
                }
            }
            bmp.recycle()
            if (cnt == 0L) "#unknown" else String.format("#%02X%02X%02X", r / cnt, g / cnt, b / cnt)
        } catch (_: Exception) { "#unknown" }
    }

    // Cloud Nano Banana 2 (Gemini native image generation / editing) — requires internet + Gemini API key with image billing.
    // Returns Pair(bitmap, errorMessageOrModelUsed).
    fun generateNanoBanana(
        c: Context,
        promptRaw: String,
        ratioIdx: Int,
        refImageB64: String = ""
    ): Result<Pair<Bitmap, String>> {
        val prompt = promptRaw.trim()
        if (prompt.isBlank()) return Result.failure(IllegalArgumentException("Image prompt khali hai."))
        if (!NetworkUtils.isOnline(c)) {
            return Result.failure(IllegalStateException("Internet band hai — Nano Banana 2 cloud AI image ke liye internet chahiye. Offline HD Studio bina internet chalta hai!"))
        }
        val key = (c.getSharedPreferences("j", Context.MODE_PRIVATE).getString("key", "") ?: "")
            .filter { !it.isWhitespace() }
        if (key.isBlank()) {
            return Result.failure(IllegalStateException("Control Center > Optional Gemini API Key mein key daalein (Nano Banana 2 API cloud model hai; billing required)."))
        }

        val aspect = aspectRatioString(ratioIdx)
        val parts = org.json.JSONArray().put(org.json.JSONObject().put("text", prompt))
        if (refImageB64.isNotBlank()) {
            parts.put(
                org.json.JSONObject().put(
                    "inlineData",
                    org.json.JSONObject().put("mimeType", "image/jpeg").put("data", refImageB64)
                )
            )
        }
        val body = org.json.JSONObject()
            .put("contents", org.json.JSONArray().put(org.json.JSONObject().put("parts", parts)))
            .put(
                "generationConfig",
                org.json.JSONObject()
                    .put("responseModalities", org.json.JSONArray().put("IMAGE").put("TEXT"))
                    .put("imageConfig", org.json.JSONObject().put("aspectRatio", aspect))
            )
        val payloadBytes = body.toString().toByteArray()
        val errs = StringBuilder()

        for (model in NANO_BANANA_MODELS) {
            try {
                val conn = java.net.URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                    .openConnection() as java.net.HttpURLConnection
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.connectTimeout = 10_000
                conn.readTimeout = 45_000
                conn.setRequestProperty("x-goog-api-key", key)
                conn.setRequestProperty("content-type", "application/json")
                conn.outputStream.use { it.write(payloadBytes) }
                val code = conn.responseCode
                val respStr = (if (code < 300) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText().orEmpty()
                conn.disconnect()

                if (code in 200..299) {
                    val root = org.json.JSONObject(respStr)
                    val outParts = root.optJSONArray("candidates")?.optJSONObject(0)
                        ?.optJSONObject("content")?.optJSONArray("parts")
                    if (outParts != null) {
                        for (i in 0 until outParts.length()) {
                            val po = outParts.optJSONObject(i) ?: continue
                            val inline = po.optJSONObject("inlineData") ?: po.optJSONObject("inline_data") ?: continue
                            val b64 = inline.optString("data")
                            if (b64.isNotBlank()) {
                                val bytes = Base64.decode(b64, Base64.DEFAULT)
                                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                                if (bmp != null) return Result.success(bmp to model)
                            }
                        }
                    }
                    errs.append("$model: no image returned; ")
                } else {
                    if (code == 402 || code == 403 || code == 401) {
                        return Result.failure(
                            IllegalStateException("Gemini API error ($code): Nano Banana 2 ke liye valid paid-tier Gemini API key chahiye. Abhi Offline HD Studio use kar sakte ho.")
                        )
                    }
                    if (code == 429) {
                        return Result.failure(IllegalStateException("Rate limit (429) — thodi der baad dobara try karein."))
                    }
                    errs.append("$model: HTTP $code; ")
                }
            } catch (e: Exception) {
                errs.append("$model: ${e.javaClass.simpleName}; ")
            }
        }
        return Result.failure(
            IllegalStateException("Nano Banana 2 fail (${errs.toString().replace(key, "[KEY]").take(160)}). Offline HD Studio turant available hai!")
        )
    }

    // Upgraded 100% offline HD graphic generator: radial mesh glow, bokeh lights, diagonal sheen, shadow typography & 7 styles
    fun generateGraphic(titleRaw: String, subtitleRaw: String, style: Int, ratioIdx: Int): Bitmap {
        val (w, h) = dimensionsForRatio(ratioIdx)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        val (c1, c2, accent, fg) = when (style) {
            STYLE_NEON -> listOf(0xFF14072A.toInt(), 0xFF0A2A52.toInt(), 0xFF00F5D4.toInt(), 0xFFFFFFFF.toInt())
            STYLE_OCEAN -> listOf(0xFF043D5D.toInt(), 0xFF0E9AA7.toInt(), 0xFFC5F6FA.toInt(), 0xFFFFFFFF.toInt())
            STYLE_SUNSET -> listOf(0xFFFF5E62.toInt(), 0xFFFF9966.toInt(), 0xFFFFF3B0.toInt(), 0xFF280D1B.toInt())
            STYLE_MINIMAL -> listOf(0xFFFFF6F8.toInt(), 0xFFFCE2E8.toInt(), 0xFFD7193F.toInt(), 0xFF26161A.toInt())
            STYLE_AURORA -> listOf(0xFF0B1F3A.toInt(), 0xFF1B7A6E.toInt(), 0xFF8CFFDA.toInt(), 0xFFFFFFFF.toInt())
            STYLE_GOLD -> listOf(0xFF2B0B14.toInt(), 0xFF5A1624.toInt(), 0xFFFFD166.toInt(), 0xFFFFF8E8.toInt())
            else -> listOf(0xFFFF2A55.toInt(), 0xFF6B0419.toInt(), 0xFFFFE082.toInt(), 0xFFFFFFFF.toInt())
        }

        // 1. Base rich gradient
        p.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), c1, c2, Shader.TileMode.CLAMP)
        cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)

        val minD = minOf(w, h).toFloat()
        val cx = w / 2f
        val cy = h / 2f

        // 2. Soft dual radial mesh glows
        val glow1 = Color.argb(if (style == STYLE_MINIMAL) 45 else 95, Color.red(accent), Color.green(accent), Color.blue(accent))
        p.shader = RadialGradient(w * 0.22f, h * 0.24f, minD * 0.65f, glow1, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)

        val glow2 = Color.argb(if (style == STYLE_MINIMAL) 30 else 80, Color.red(c1), Color.green(c1), Color.blue(c1))
        p.shader = RadialGradient(w * 0.82f, h * 0.78f, minD * 0.72f, glow2, Color.TRANSPARENT, Shader.TileMode.CLAMP)
        cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        p.shader = null

        // 3. Diagonal light sheen
        val sheenPath = Path().apply {
            moveTo(0f, h * 0.12f); lineTo(w * 0.55f, 0f); lineTo(w * 0.78f, 0f); lineTo(0f, h * 0.42f); close()
        }
        p.color = Color.WHITE
        p.alpha = if (style == STYLE_MINIMAL) 55 else 18
        cv.drawPath(sheenPath, p)

        // 4. Seeded subtle bokeh orbs
        val seed = (titleRaw.hashCode() * 31 + style * 7)
        val rng = java.util.Random(seed.toLong())
        for (i in 0 until 18) {
            val bx = rng.nextFloat() * w
            val by = rng.nextFloat() * h
            val br = minD * (0.015f + rng.nextFloat() * 0.055f)
            p.color = if (i % 3 == 0) accent else Color.WHITE
            p.alpha = if (style == STYLE_MINIMAL) 16 + rng.nextInt(18) else 10 + rng.nextInt(26)
            cv.drawCircle(bx, by, br, p)
        }

        // 5. Layered orbital geometry
        p.style = Paint.Style.STROKE
        p.strokeWidth = minD * 0.006f
        p.color = accent
        p.alpha = if (style == STYLE_MINIMAL) 120 else 95
        cv.drawCircle(cx, cy, minD * 0.37f, p)
        p.strokeWidth = minD * 0.003f
        p.alpha = 65
        cv.drawCircle(cx, cy, minD * 0.45f, p)

        p.style = Paint.Style.FILL
        for (k in 0 until 16) {
            val ang = k * (Math.PI * 2.0 / 16.0)
            val rad = minD * (if (k % 2 == 0) 0.37f else 0.45f)
            val px = cx + (cos(ang) * rad).toFloat()
            val py = cy + (sin(ang) * rad).toFloat()
            p.alpha = if (k % 2 == 0) 210 else 130
            cv.drawCircle(px, py, minD * (if (k % 2 == 0) 0.010f else 0.006f), p)
        }

        // 6. Outer crisp gallery border
        val framePad = minD * 0.04f
        p.style = Paint.Style.STROKE
        p.strokeWidth = minD * 0.004f
        p.color = accent
        p.alpha = 70
        cv.drawRoundRect(RectF(framePad, framePad, w - framePad, h - framePad), minD * 0.03f, minD * 0.03f, p)

        // 7. Frosted center card with shadow
        val padX = w * 0.09f
        val cardH = minD * 0.49f
        val rect = RectF(padX, cy - cardH / 2f, w - padX, cy + cardH / 2f)
        p.style = Paint.Style.FILL
        p.color = Color.argb(if (style == STYLE_MINIMAL) 28 else 70, 0, 0, 0)
        cv.drawRoundRect(RectF(rect.left, rect.top + minD * 0.014f, rect.right, rect.bottom + minD * 0.014f), minD * 0.055f, minD * 0.055f, p)

        p.color = if (style == STYLE_MINIMAL) 0xF0FFFFFF.toInt() else 0x2BFFFFFF
        cv.drawRoundRect(rect, minD * 0.055f, minD * 0.055f, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = 3f
        p.color = accent
        p.alpha = 140
        cv.drawRoundRect(rect, minD * 0.055f, minD * 0.055f, p)

        // 8. Centered wrapped title text with subtle depth shadow
        val title = titleRaw.trim().ifBlank { "Sarvesh Studio" }
        val subtitle = subtitleRaw.trim().ifBlank { "Created with Sarvesh V2.9.4" }
        p.style = Paint.Style.FILL
        p.alpha = 255
        p.textAlign = Paint.Align.CENTER
        p.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        var tSize = minD * 0.098f
        p.textSize = tSize
        val maxTextW = rect.width() * 0.84f
        while (tSize > minD * 0.044f && p.measureText(title) > maxTextW * 1.9f) {
            tSize -= 4f
            p.textSize = tSize
        }

        val lines = wrapText(title, p, maxTextW).take(3)
        val lineH = tSize * 1.18f
        var y = cy - ((lines.size - 1) * lineH) / 2f + tSize * 0.10f
        if (style != STYLE_MINIMAL) p.setShadowLayer(minD * 0.015f, 0f, minD * 0.006f, 0x88000000.toInt())
        p.color = fg
        for (ln in lines) {
            cv.drawText(ln, cx, y, p)
            y += lineH
        }
        p.clearShadowLayer()

        // Accent pill bar
        p.color = accent
        p.alpha = 240
        cv.drawRoundRect(RectF(cx - minD * 0.11f, y - lineH * 0.44f, cx + minD * 0.11f, y - lineH * 0.36f), 6f, 6f, p)

        // Subtitle
        p.color = fg
        p.alpha = 220
        p.typeface = Typeface.DEFAULT
        p.textSize = minD * 0.034f
        cv.drawText(subtitle.take(48), cx, y + minD * 0.035f, p)

        // Crisp spark emblem top-right of card
        val sx = rect.right - minD * 0.06f
        val sy = rect.top + minD * 0.06f
        val sr = minD * 0.032f
        p.color = accent
        p.alpha = 255
        val spark = Path().apply {
            moveTo(sx, sy - sr); lineTo(sx + sr * 0.28f, sy - sr * 0.28f); lineTo(sx + sr, sy)
            lineTo(sx + sr * 0.28f, sy + sr * 0.28f); lineTo(sx, sy + sr); lineTo(sx - sr * 0.28f, sy + sr * 0.28f)
            lineTo(sx - sr, sy); lineTo(sx - sr * 0.28f, sy - sr * 0.28f); close()
        }
        cv.drawPath(spark, p)

        return bmp
    }

    private fun wrapText(text: String, paint: Paint, maxW: Float): List<String> {
        val words = text.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return listOf(text)
        val out = ArrayList<String>()
        var cur = words[0]
        for (i in 1 until words.size) {
            val cand = "$cur ${words[i]}"
            if (paint.measureText(cand) <= maxW) cur = cand else { out.add(cur); cur = words[i] }
        }
        out.add(cur)
        return out
    }

    fun saveToAppFiles(c: Context, bmp: Bitmap, prefix: String = "sarvesh_img"): File {
        val dir = File(c.filesDir, "media").apply { mkdirs() }
        val f = File(dir, "${prefix}_${System.currentTimeMillis()}.png")
        FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.PNG, 95, it) }
        return f
    }

    fun saveToGallery(c: Context, bmp: Bitmap, title: String): Uri? {
        return try {
            val fname = "Sarvesh_${System.currentTimeMillis()}.png"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fname)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.DESCRIPTION, title)
                if (Build.VERSION.SDK_INT >= 29) {
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Sarvesh")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
            }
            val uri = c.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            c.contentResolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            if (Build.VERSION.SDK_INT >= 29) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                c.contentResolver.update(uri, values, null, null)
            }
            uri
        } catch (_: Exception) {
            null
        }
    }
}
