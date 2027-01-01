package com.nitin.jarvis

import android.app.ActivityManager
import android.app.DownloadManager
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.Locale

data class ModelDownloadState(
    val id: Long,
    val status: Int,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val reason: Int = 0
) {
    val progress: Int
        get() = if (totalBytes > 0) ((downloadedBytes * 100) / totalBytes).toInt().coerceIn(0, 100) else 0
}

data class DeviceHealth(
    val availRamMb: Long,
    val totalRamMb: Long,
    val lowMemory: Boolean,
    val availStorageMb: Long,
    val totalStorageMb: Long
)

data class LoadCheck(
    val hardBlock: String? = null,
    val warning: String? = null,
    val missingModel: Boolean = false,
    val missingNative: Boolean = false,
    val recommendedCtx: Int = 1024
)

class WifiOnlyDownloadException(message: String) : IllegalStateException(message)

object ModelDownloadManager {
    const val MODEL_NAME = "Qwen2.5-1.5B-Instruct (Q4_K_M)"
    const val MODEL_FILE = "qwen2.5-1.5b-instruct-q4_k_m.gguf"
    const val MODEL_URL =
        "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf"
    const val EXPECTED_BYTES = 1_117_320_736L // Verified HF Content-Length (~1.04 GiB / 1.12 GB decimal)
    private const val PREFS = "sarvesh_model"
    private const val KEY_ID = "download_id"
    private const val MIN_BYTES = 900L * 1024L * 1024L
    private const val MIN_IMPORT_BYTES = 50L * 1024L * 1024L
    const val MIN_FREE_STORAGE_MB = 1500L
    const val MIN_FREE_RAM_MB = 1600L
    const val HARD_MIN_RAM_MB = 850L

    @Volatile
    var isDirectDownloading: Boolean = false
        private set

    @Volatile
    var directDownloadedBytes: Long = 0L
        private set

    @Volatile
    var directTotalBytes: Long = EXPECTED_BYTES
        private set

    @Volatile
    var directSpeedMBs: Double = 0.0
        private set

    @Volatile
    var directStatusText: String = ""
        private set

    @Volatile
    private var directCancelRequested: Boolean = false

    @Volatile
    private var activeConnection: HttpURLConnection? = null

    private fun downloadTarget(context: Context): File =
        File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir, MODEL_FILE)

    private fun partialTarget(context: Context): File =
        File(downloadTarget(context).parentFile ?: context.filesDir, "$MODEL_FILE.part")

    private fun importedTarget(context: Context): File =
        File(File(context.filesDir, "models").apply { mkdirs() }, MODEL_FILE)

    fun modelFile(context: Context): File {
        val imp = importedTarget(context)
        if (imp.isFile) return imp
        return downloadTarget(context)
    }

    fun partialDownloadBytes(context: Context): Long {
        val part = partialTarget(context)
        return if (part.isFile) part.length() else 0L
    }

    fun existingValidModel(context: Context): File? {
        val imp = importedTarget(context)
        if (imp.isFile && imp.length() >= MIN_IMPORT_BYTES && hasGgufHeader(imp)) return imp
        val dl = downloadTarget(context)
        if (dl.isFile && dl.length() >= MIN_BYTES && hasGgufHeader(dl)) return dl
        return null
    }

    fun deviceHealth(context: Context): DeviceHealth {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mi = ActivityManager.MemoryInfo()
        am.getMemoryInfo(mi)
        val stat = StatFs((context.getExternalFilesDir(null) ?: context.filesDir).absolutePath)
        val availStorageMb = stat.availableBytes / (1024L * 1024L)
        val totalStorageMb = stat.totalBytes / (1024L * 1024L)
        return DeviceHealth(
            availRamMb = mi.availMem / (1024L * 1024L),
            totalRamMb = mi.totalMem / (1024L * 1024L),
            lowMemory = mi.lowMemory,
            availStorageMb = availStorageMb,
            totalStorageMb = totalStorageMb
        )
    }

    fun formatDeviceSummary(context: Context, lang: String): Pair<String, String> {
        val h = deviceHealth(context)
        val online = NetworkUtils.isOnline(context)
        val mode = NetworkUtils.brainMode(context)
        val aiState = when {
            LlamaCppEngine.isReady() -> "Local Qwen2.5 loaded (${LlamaCppEngine.shared?.contextSize} ctx)"
            existingValidModel(context) != null -> "GGUF ready (not loaded)"
            isDirectDownloading -> "Downloading (${directProgressPercent()}%)"
            else -> "Built-in offline engine"
        }
        val netState = if (online) "Online" else "Offline / Airplane"
        val hi = lang == "hi"
        val say = if (hi) {
            "RAM ${h.availRamMb} MB खाली है, स्टोरेज ${String.format(Locale.US, "%.1f", h.availStorageMb / 1024.0)} GB खाली है।"
        } else {
            "RAM ${h.availRamMb} MB khali hai, storage ${String.format(Locale.US, "%.1f", h.availStorageMb / 1024.0)} GB khali hai."
        }
        val detail = """
Sarvesh V${BuildConfig.VERSION_NAME} Device Status:
• Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE})
• ABI: ${Build.SUPPORTED_ABIS.joinToString(", ")}
• RAM: ${h.availRamMb} MB free / ${h.totalRamMb} MB total${if (h.lowMemory) " (LOW)" else ""}
• Storage: ${String.format(Locale.US, "%.1f", h.availStorageMb / 1024.0)} GB free / ${String.format(Locale.US, "%.1f", h.totalStorageMb / 1024.0)} GB total
• Network: $netState
• Brain Mode: $mode
• Offline AI: $aiState
• Native llama.cpp: ${if (LlamaCppEngine.nativeReady) "available" else "not ready (${LlamaCppEngine.nativeLoadError})"}
        """.trimIndent()
        return say to detail
    }

    fun evaluateLoadPreconditions(
        nativeReady: Boolean,
        nativeError: String,
        hasModelFile: Boolean,
        availRamMb: Long,
        lowMemory: Boolean,
        requestedCtx: Int
    ): LoadCheck {
        val safeRequested = requestedCtx.coerceIn(512, 2048)
        if (!nativeReady) {
            val suffix = if (nativeError.isNotBlank()) "\nError: $nativeError" else ""
            return LoadCheck(
                hardBlock = "Is APK mein native llama.cpp engine load nahi hua.$suffix\nBuilt-in offline engine aur Gemini abhi bhi kaam karenge.",
                missingNative = true,
                recommendedCtx = safeRequested
            )
        }
        if (!hasModelFile) {
            return LoadCheck(
                hardBlock = "Qwen2.5 model file abhi phone mein nahi hai. Pehle 'Download' ya 'Import .gguf' dabao.",
                missingModel = true,
                recommendedCtx = safeRequested
            )
        }
        if (lowMemory || availRamMb < HARD_MIN_RAM_MB) {
            return LoadCheck(
                hardBlock = "Free RAM bahut kam hai ($availRamMb MB / min ${HARD_MIN_RAM_MB} MB chahiye). Background apps band karke dobara koshish karo.",
                recommendedCtx = 512
            )
        }
        if (availRamMb < MIN_FREE_RAM_MB) {
            val recCtx = 512
            return LoadCheck(
                warning = "Free RAM abhi medium-low hai ($availRamMb MB; recommended ${MIN_FREE_RAM_MB} MB). $recCtx ctx ke saath try kar sakte hain — kya load karein?",
                recommendedCtx = recCtx
            )
        }
        return LoadCheck(recommendedCtx = safeRequested)
    }

    fun canLoadSafely(context: Context): String? {
        val h = deviceHealth(context)
        val hasFile = existingValidModel(context) != null
        return evaluateLoadPreconditions(
            nativeReady = LlamaCppEngine.nativeReady,
            nativeError = LlamaCppEngine.nativeLoadError,
            hasModelFile = hasFile,
            availRamMb = h.availRamMb,
            lowMemory = h.lowMemory,
            requestedCtx = 1024
        ).hardBlock
    }

    fun directProgressPercent(): Int {
        val tot = if (directTotalBytes > 0L) directTotalBytes else EXPECTED_BYTES
        return ((directDownloadedBytes * 100L) / tot).toInt().coerceIn(0, 100)
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 MB"
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024.0) {
            String.format(Locale.US, "%.2f GB", mb / 1024.0)
        } else {
            String.format(Locale.US, "%.0f MB", mb)
        }
    }

    fun isRedirectCode(code: Int): Boolean =
        code == HttpURLConnection.HTTP_MOVED_PERM ||
            code == HttpURLConnection.HTTP_MOVED_TEMP ||
            code == HttpURLConnection.HTTP_SEE_OTHER ||
            code == 307 || code == 308

    fun resolveRedirectUrl(baseUrl: String, location: String): String {
        val trimmed = location.trim()
        return try {
            URI(baseUrl).resolve(trimmed).toString()
        } catch (_: Exception) {
            trimmed
        }
    }

    fun hasGgufMagic(bytes: ByteArray): Boolean =
        bytes.size >= 4 &&
            bytes[0] == 0x47.toByte() &&
            bytes[1] == 0x47.toByte() &&
            bytes[2] == 0x55.toByte() &&
            bytes[3] == 0x46.toByte()

    fun pausedReasonText(reason: Int): String = when (reason) {
        DownloadManager.PAUSED_QUEUED_FOR_WIFI ->
            "Wi-Fi ka wait kar raha hai! 'Sirf Wi-Fi par' switch OFF karein ya Direct Download dabao."
        DownloadManager.PAUSED_WAITING_FOR_NETWORK ->
            "Network ka wait kar raha hai — Mobile Data ya Wi-Fi check karein."
        DownloadManager.PAUSED_WAITING_TO_RETRY ->
            "Network slow/band hai — retry ka wait kar raha hai."
        else -> "Download ruka hua hai (code $reason)."
    }

    fun failedReasonText(reason: Int): String = when (reason) {
        DownloadManager.ERROR_INSUFFICIENT_SPACE ->
            "Storage kam hai (~1.5 GB free chahiye)."
        DownloadManager.ERROR_HTTP_DATA_ERROR,
        DownloadManager.ERROR_CANNOT_RESUME ->
            "Network/CDN redirect error (code $reason). Direct Download se dobara try karein."
        DownloadManager.ERROR_FILE_ALREADY_EXISTS ->
            "Purani file conflict hai. 'Delete Model' dabakar dobara download karein."
        DownloadManager.ERROR_DEVICE_NOT_FOUND ->
            "External storage available nahi hai."
        in 400..599 ->
            "Server error HTTP $reason — thodi der baad dobara try karein."
        else -> "Download fail hui (code $reason)."
    }

    /**
     * Primary reliable downloader: resumable direct HTTPS streaming with manual cross-host
     * redirect resolution (avoids Android DownloadManager stalls on HuggingFace signed CDN URLs
     * and Android 16 mobile-data pauses).
     */
    fun startDirectDownload(
        context: Context,
        wifiOnly: Boolean,
        onProgress: (pct: Int, downloaded: Long, total: Long, speedMBs: Double, status: String) -> Unit,
        onFinished: (Result<File>) -> Unit
    ): Result<Unit> {
        if (isDirectDownloading) {
            return Result.failure(IllegalStateException("Qwen2.5 download pehle se chal rahi hai (${directProgressPercent()}%)."))
        }
        val appCtx = context.applicationContext
        val part = partialTarget(appCtx)
        val dest = downloadTarget(appCtx)
        part.parentFile?.mkdirs()

        val alreadyBytes = if (part.isFile) part.length() else 0L
        val h = deviceHealth(appCtx)
        val remainingMb = ((EXPECTED_BYTES - alreadyBytes).coerceAtLeast(0L) / (1024L * 1024L))
        val requiredMb = if (alreadyBytes > 0L) (remainingMb + 250L).coerceAtLeast(400L) else MIN_FREE_STORAGE_MB
        if (h.availStorageMb < requiredMb) {
            return Result.failure(
                IllegalStateException("Storage kam hai: ${h.availStorageMb} MB free (kam se kam $requiredMb MB chahiye).")
            )
        }
        if (!NetworkUtils.hasInternetCapability(appCtx)) {
            return Result.failure(
                IllegalStateException("Internet band hai. Mobile Data ya Wi-Fi ON karein, ya local .gguf import karein.")
            )
        }
        if (wifiOnly && !NetworkUtils.isUnmeteredWifi(appCtx)) {
            return Result.failure(
                WifiOnlyDownloadException("'Sirf Wi-Fi par' switch ON hai aur abhi Mobile Data chal raha hai.")
            )
        }

        // Stop any stale system DownloadManager job so both don't collide on the same file.
        cancelLegacyDownloadManager(appCtx)

        isDirectDownloading = true
        directCancelRequested = false
        directDownloadedBytes = alreadyBytes
        directTotalBytes = EXPECTED_BYTES
        directSpeedMBs = 0.0
        directStatusText = if (alreadyBytes > 0L) {
            "Resume ho raha hai (${formatBytes(alreadyBytes)} saved)…"
        } else {
            "HuggingFace se connect ho raha hai…"
        }
        onProgress(directProgressPercent(), directDownloadedBytes, directTotalBytes, 0.0, directStatusText)

        Thread({
            var wakeLock: PowerManager.WakeLock? = null
            try {
                try {
                    val pm = appCtx.getSystemService(Context.POWER_SERVICE) as PowerManager
                    wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sarvesh:qwen_dl")
                    wakeLock.setReferenceCounted(false)
                    wakeLock.acquire(45L * 60L * 1000L)
                } catch (_: Exception) {
                    wakeLock = null
                }

                val maxAttempts = 4
                var lastErr: Exception? = null
                var doneFile: File? = null

                for (attempt in 1..maxAttempts) {
                    if (directCancelRequested) throw InterruptedException("Download cancel kar di gayi.")
                    try {
                        val existing = if (part.isFile) part.length() else 0L
                        val statusPrefix = if (attempt > 1) "Retry $attempt/$maxAttempts: " else ""
                        directStatusText = "${statusPrefix}HuggingFace se connect ho raha hai…"
                        onProgress(directProgressPercent(), existing, directTotalBytes, 0.0, directStatusText)

                        val conn = openWithRedirects(MODEL_URL, existing)
                        activeConnection = conn
                        try {
                            val code = conn.responseCode
                            if (code == 416) {
                                // Requested range past EOF — either already finished or stale partial file.
                                if (part.isFile && part.length() >= MIN_BYTES && hasGgufHeader(part)) {
                                    doneFile = finalizePartFile(part, dest)
                                    break
                                }
                                part.delete()
                                throw IllegalStateException("Resume offset mismatch (HTTP 416), dubara shuru ho raha hai.")
                            }
                            if (code != HttpURLConnection.HTTP_OK && code != HttpURLConnection.HTTP_PARTIAL) {
                                throw IllegalStateException("Server ne HTTP $code bheja (model download URL check karein).")
                            }

                            val isPartial = code == HttpURLConnection.HTTP_PARTIAL
                            val startOffset = if (isPartial) existing else 0L
                            val contentLen = conn.contentLengthLong
                            val totalFromRange = parseTotalFromContentRange(conn.getHeaderField("Content-Range"))
                            val resolvedTotal = when {
                                totalFromRange > 0L -> totalFromRange
                                contentLen > 0L -> startOffset + contentLen
                                else -> EXPECTED_BYTES
                            }
                            directTotalBytes = resolvedTotal
                            var downloaded = startOffset
                            directDownloadedBytes = downloaded

                            val buf = ByteArray(64 * 1024)
                            var lastUiMs = System.currentTimeMillis()
                            var lastSampleBytes = downloaded
                            var smoothSpeed = 0.0

                            conn.inputStream.use { input ->
                                FileOutputStream(part, isPartial).use { output ->
                                    while (true) {
                                        if (directCancelRequested) {
                                            throw InterruptedException("Download cancel kar di gayi.")
                                        }
                                        val read = input.read(buf)
                                        if (read <= 0) break
                                        output.write(buf, 0, read)
                                        downloaded += read
                                        directDownloadedBytes = downloaded

                                        val now = System.currentTimeMillis()
                                        val dt = now - lastUiMs
                                        if (dt >= 400L) {
                                            val instSpeed = ((downloaded - lastSampleBytes) / (1024.0 * 1024.0)) / (dt / 1000.0)
                                            smoothSpeed = if (smoothSpeed == 0.0) instSpeed else (smoothSpeed * 0.65 + instSpeed * 0.35)
                                            directSpeedMBs = smoothSpeed
                                            val pct = directProgressPercent()
                                            directStatusText = String.format(
                                                Locale.US,
                                                "Downloading Qwen2.5… %d%% (%s / %s • %.1f MB/s)",
                                                pct, formatBytes(downloaded), formatBytes(resolvedTotal), smoothSpeed
                                            )
                                            onProgress(pct, downloaded, resolvedTotal, smoothSpeed, directStatusText)
                                            lastUiMs = now
                                            lastSampleBytes = downloaded
                                        }
                                    }
                                    output.flush()
                                }
                            }

                            if (directCancelRequested) throw InterruptedException("Download cancel kar di gayi.")
                            val finalLen = part.length()
                            if (resolvedTotal > 0L && finalLen < resolvedTotal) {
                                throw IllegalStateException(
                                    "Network beech mein ruka (${formatBytes(finalLen)} / ${formatBytes(resolvedTotal)})."
                                )
                            }
                            if (finalLen < MIN_BYTES || !hasGgufHeader(part)) {
                                part.delete()
                                throw IllegalStateException("Download file valid GGUF nahi hai (${formatBytes(finalLen)}).")
                            }
                            doneFile = finalizePartFile(part, dest)
                            break
                        } finally {
                            try { conn.disconnect() } catch (_: Exception) {}
                            if (activeConnection === conn) activeConnection = null
                        }
                    } catch (ie: InterruptedException) {
                        throw ie
                    } catch (e: Exception) {
                        lastErr = e
                        if (attempt < maxAttempts && !directCancelRequested) {
                            val waitMs = attempt * 2000L
                            directStatusText = "Network error, ${waitMs / 1000}s mein resume… (${e.message ?: "retry"})"
                            onProgress(directProgressPercent(), directDownloadedBytes, directTotalBytes, 0.0, directStatusText)
                            try { Thread.sleep(waitMs) } catch (_: InterruptedException) {
                                throw InterruptedException("Download cancel kar di gayi.")
                            }
                        }
                    }
                }

                if (doneFile != null) {
                    directStatusText = "Download & GGUF verify complete (${modelSizeLabel(doneFile)})!"
                    directSpeedMBs = 0.0
                    onProgress(100, doneFile.length(), doneFile.length(), 0.0, directStatusText)
                    onFinished(Result.success(doneFile))
                } else {
                    val saved = if (part.isFile) part.length() else 0L
                    val msg = buildString {
                        append(lastErr?.message ?: "Download fail hui.")
                        if (saved > 0L) append(" (${formatBytes(saved)} saved — dobara 'Download' dabao resume ke liye.)")
                    }
                    directStatusText = msg
                    onFinished(Result.failure(IllegalStateException(msg)))
                }
            } catch (ie: InterruptedException) {
                val saved = if (part.isFile) part.length() else 0L
                val msg = if (saved > 0L) {
                    "Download ruki (${formatBytes(saved)} saved). Dobara 'Download' dabakar resume karein."
                } else {
                    "Download cancel ho gayi."
                }
                directStatusText = msg
                onFinished(Result.failure(IllegalStateException(msg)))
            } catch (t: Throwable) {
                val msg = "Download error: ${t.message ?: t.javaClass.simpleName}"
                directStatusText = msg
                onFinished(Result.failure(IllegalStateException(msg)))
            } finally {
                isDirectDownloading = false
                directSpeedMBs = 0.0
                activeConnection = null
                try { wakeLock?.let { if (it.isHeld) it.release() } } catch (_: Exception) {}
            }
        }, "SarveshQwenDL").apply { isDaemon = true }.start()

        return Result.success(Unit)
    }

    private fun openWithRedirects(initialUrl: String, rangeOffset: Long): HttpURLConnection {
        var currentUrl = initialUrl
        for (hop in 0..8) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 15_000
                readTimeout = 25_000
                requestMethod = "GET"
                setRequestProperty("User-Agent", "Sarvesh-Android/${BuildConfig.VERSION_NAME}")
                setRequestProperty("Accept", "*/*")
                setRequestProperty("Accept-Encoding", "identity")
                if (rangeOffset > 0L) {
                    setRequestProperty("Range", "bytes=$rangeOffset-")
                }
            }
            val code = conn.responseCode
            if (isRedirectCode(code)) {
                val loc = conn.getHeaderField("Location")
                conn.disconnect()
                if (loc.isNullOrBlank()) {
                    throw IllegalStateException("Redirect URL missing (HTTP $code).")
                }
                currentUrl = resolveRedirectUrl(currentUrl, loc)
                continue
            }
            return conn
        }
        throw IllegalStateException("Bahut zyada HTTP redirects mile.")
    }

    private fun parseTotalFromContentRange(header: String?): Long {
        if (header.isNullOrBlank()) return -1L
        val slash = header.lastIndexOf('/')
        if (slash < 0 || slash >= header.length - 1) return -1L
        val total = header.substring(slash + 1).trim()
        return if (total == "*") -1L else total.toLongOrNull() ?: -1L
    }

    private fun finalizePartFile(part: File, dest: File): File {
        if (dest.exists()) dest.delete()
        if (!part.renameTo(dest)) {
            part.copyTo(dest, overwrite = true)
            part.delete()
        }
        return dest
    }

    fun startDownload(context: Context, wifiOnly: Boolean = false): Result<Long> {
        return try {
            val h = deviceHealth(context)
            if (h.availStorageMb < MIN_FREE_STORAGE_MB) {
                return Result.failure(IllegalStateException("Storage kam hai: ${h.availStorageMb} MB free (kam se kam ${MIN_FREE_STORAGE_MB} MB chahiye)."))
            }
            if (!NetworkUtils.hasInternetCapability(context)) {
                return Result.failure(IllegalStateException("Internet band hai. Pehle Mobile Data ya Wi-Fi chalu karo ya local .gguf file import karo."))
            }
            cancelDownload(context)
            val file = downloadTarget(context)
            file.parentFile?.mkdirs()
            if (file.exists()) file.delete()
            val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
                ?: return Result.failure(IllegalStateException("System DownloadManager available nahi hai."))
            val request = DownloadManager.Request(Uri.parse(MODEL_URL))
                .setTitle("Sarvesh Offline AI Model")
                .setDescription("$MODEL_NAME (~1.12 GB, Apache-2.0)")
                .setMimeType("application/octet-stream")
                .setAllowedOverMetered(!wifiOnly)
                .setAllowedOverRoaming(false)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationUri(Uri.fromFile(file))
            val id = dm.enqueue(request)
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong(KEY_ID, id).apply()
            Result.success(id)
        } catch (e: Exception) {
            Result.failure(IllegalStateException("System DownloadManager error: ${e.message ?: e.javaClass.simpleName}"))
        }
    }

    private fun cancelLegacyDownloadManager(context: Context) {
        val id = savedDownloadId(context)
        if (id >= 0L) {
            try {
                (context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).remove(id)
            } catch (_: Exception) {}
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_ID).apply()
    }

    fun cancelDownload(context: Context) {
        directCancelRequested = true
        try { activeConnection?.disconnect() } catch (_: Exception) {}
        cancelLegacyDownloadManager(context)
    }

    fun importFromUri(context: Context, uri: Uri): Result<File> {
        return try {
            val h = deviceHealth(context)
            if (h.availStorageMb < MIN_FREE_STORAGE_MB) {
                return Result.failure(IllegalStateException("Storage kam hai (${h.availStorageMb} MB free). Kam se kam ${MIN_FREE_STORAGE_MB} MB chahiye."))
            }
            val dest = importedTarget(context)
            val tmp = File(dest.parentFile, "$MODEL_FILE.part")
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tmp).use { output ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        output.write(buf, 0, read)
                    }
                    output.flush()
                }
            } ?: return Result.failure(IllegalStateException("Selected file nahi khul payi."))

            if (!hasGgufHeader(tmp)) {
                tmp.delete()
                return Result.failure(IllegalStateException("Ye valid GGUF model file nahi lag rahi (header mismatch)."))
            }
            if (dest.exists()) dest.delete()
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            Result.success(dest)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun deleteModel(context: Context): Boolean {
        LlamaCppEngine.unloadShared()
        cancelDownload(context)
        directDownloadedBytes = 0L
        directStatusText = ""
        var removed = false
        for (f in listOf(importedTarget(context), downloadTarget(context), partialTarget(context))) {
            if (f.exists() && f.delete()) removed = true
        }
        return removed
    }

    fun savedDownloadId(context: Context): Long =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_ID, -1L)

    fun query(context: Context, id: Long): ModelDownloadState? {
        if (id < 0) return null
        return try {
            val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager ?: return null
            val cursor: Cursor = dm.query(DownloadManager.Query().setFilterById(id)) ?: return null
            cursor.use {
                if (!it.moveToFirst()) return null
                fun int(c: String): Int { val i = it.getColumnIndex(c); return if (i >= 0) it.getInt(i) else 0 }
                fun long(c: String): Long { val i = it.getColumnIndex(c); return if (i >= 0) it.getLong(i) else 0L }
                ModelDownloadState(
                    id,
                    int(DownloadManager.COLUMN_STATUS),
                    long(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR),
                    long(DownloadManager.COLUMN_TOTAL_SIZE_BYTES),
                    int(DownloadManager.COLUMN_REASON)
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    fun validateDownloadedModel(context: Context): File? = existingValidModel(context)

    fun modelSizeLabel(file: File): String =
        String.format(Locale.US, "%.2f GB", file.length() / (1024.0 * 1024.0 * 1024.0))

    private fun hasGgufHeader(file: File): Boolean = try {
        RandomAccessFile(file, "r").use {
            val magic = ByteArray(4)
            it.readFully(magic)
            hasGgufMagic(magic)
        }
    } catch (_: Exception) {
        false
    }
}
