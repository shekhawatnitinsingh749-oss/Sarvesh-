package com.nitin.jarvis

import android.app.ActivityManager
import android.app.DownloadManager
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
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

object ModelDownloadManager {
    const val MODEL_NAME = "Qwen2.5-1.5B-Instruct (Q4_K_M)"
    const val MODEL_FILE = "qwen2.5-1.5b-instruct-q4_k_m.gguf"
    const val MODEL_URL =
        "https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/qwen2.5-1.5b-instruct-q4_k_m.gguf"
    private const val PREFS = "sarvesh_model"
    private const val KEY_ID = "download_id"
    private const val MIN_BYTES = 900L * 1024L * 1024L
    const val MIN_FREE_STORAGE_MB = 1600L
    const val MIN_FREE_RAM_MB = 1600L

    private fun downloadTarget(context: Context): File =
        File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir, MODEL_FILE)

    private fun importedTarget(context: Context): File =
        File(File(context.filesDir, "models").apply { mkdirs() }, MODEL_FILE)

    fun modelFile(context: Context): File {
        val imp = importedTarget(context)
        if (imp.isFile) return imp
        return downloadTarget(context)
    }

    private const val MIN_IMPORT_BYTES = 50L * 1024L * 1024L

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
Sarvesh V2.9 Device Status:
• Device: ${Build.MANUFACTURER} ${Build.MODEL} (Android ${Build.VERSION.RELEASE})
• ABI: ${Build.SUPPORTED_ABIS.joinToString(", ")}
• RAM: ${h.availRamMb} MB free / ${h.totalRamMb} MB total${if (h.lowMemory) " (LOW)" else ""}
• Storage: ${String.format(Locale.US, "%.1f", h.availStorageMb / 1024.0)} GB free / ${String.format(Locale.US, "%.1f", h.totalStorageMb / 1024.0)} GB total
• Network: $netState
• Brain Mode: $mode
• Offline AI: $aiState
• Native llama.cpp: ${if (LlamaCppEngine.nativeReady) "available" else "not bundled"}
        """.trimIndent()
        return say to detail
    }

    fun canLoadSafely(context: Context): String? {
        if (!LlamaCppEngine.nativeReady) {
            return "Is APK build mein native llama.cpp engine include nahi hai. Built-in offline engine aur Gemini abhi bhi kaam karenge."
        }
        val h = deviceHealth(context)
        if (h.lowMemory || h.availRamMb < MIN_FREE_RAM_MB) {
            return "Free RAM abhi kam hai (${h.availRamMb} MB / min ${MIN_FREE_RAM_MB} MB chahiye). Baaki apps band karke dobara koshish karo."
        }
        return null
    }

    fun startDownload(context: Context, wifiOnly: Boolean = true): Result<Long> {
        val h = deviceHealth(context)
        if (h.availStorageMb < MIN_FREE_STORAGE_MB) {
            return Result.failure(IllegalStateException("Storage kam hai: ${h.availStorageMb} MB free (kam se kam ${MIN_FREE_STORAGE_MB} MB chahiye)."))
        }
        if (!NetworkUtils.isOnline(context)) {
            return Result.failure(IllegalStateException("Internet band hai. Pehle Wi-Fi chalu karo ya local .gguf file import karo."))
        }
        val file = downloadTarget(context)
        file.parentFile?.mkdirs()
        if (file.exists()) file.delete()
        val request = DownloadManager.Request(Uri.parse(MODEL_URL))
            .setTitle("Sarvesh Offline AI Model")
            .setDescription("$MODEL_NAME (~1.12 GB, Apache-2.0)")
            .setMimeType("application/octet-stream")
            .setAllowedOverMetered(!wifiOnly)
            .setAllowedOverRoaming(false)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationUri(Uri.fromFile(file))
        val id = (context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).enqueue(request)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong(KEY_ID, id).apply()
        return Result.success(id)
    }

    fun cancelDownload(context: Context) {
        val id = savedDownloadId(context)
        if (id >= 0L) {
            try {
                (context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager).remove(id)
            } catch (_: Exception) {}
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_ID).apply()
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
        var removed = false
        for (f in listOf(importedTarget(context), downloadTarget(context))) {
            if (f.exists() && f.delete()) removed = true
        }
        return removed
    }

    fun savedDownloadId(context: Context): Long =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_ID, -1L)

    fun query(context: Context, id: Long): ModelDownloadState? {
        if (id < 0) return null
        val cursor: Cursor = (context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager)
            .query(DownloadManager.Query().setFilterById(id)) ?: return null
        cursor.use {
            if (!it.moveToFirst()) return null
            fun int(c: String): Int { val i = it.getColumnIndex(c); return if (i >= 0) it.getInt(i) else 0 }
            fun long(c: String): Long { val i = it.getColumnIndex(c); return if (i >= 0) it.getLong(i) else 0L }
            return ModelDownloadState(
                id,
                int(DownloadManager.COLUMN_STATUS),
                long(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR),
                long(DownloadManager.COLUMN_TOTAL_SIZE_BYTES),
                int(DownloadManager.COLUMN_REASON)
            )
        }
    }

    fun validateDownloadedModel(context: Context): File? = existingValidModel(context)

    fun modelSizeLabel(file: File): String =
        String.format(Locale.US, "%.2f GB", file.length() / (1024.0 * 1024.0 * 1024.0))

    private fun hasGgufHeader(file: File): Boolean = try {
        RandomAccessFile(file, "r").use {
            val magic = ByteArray(4)
            it.readFully(magic)
            magic.contentEquals(byteArrayOf(0x47, 0x47, 0x55, 0x46))
        }
    } catch (_: Exception) {
        false
    }
}
