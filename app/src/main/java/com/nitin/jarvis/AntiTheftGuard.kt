package com.nitin.jarvis

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PointF
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.FaceDetector
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.telephony.SmsManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

data class IntruderEvent(
    val ts: Long,
    val reason: String,
    val photoPath: String,
    val lat: Double?,
    val lng: Double?,
    val accuracyM: Float,
    val batteryPct: Int,
    val similarity: Float,
    val smsSent: Boolean
) {
    val mapsUrl: String
        get() = if (lat != null && lng != null) {
            String.format(Locale.US, "https://maps.google.com/?q=%.6f,%.6f", lat, lng)
        } else ""
}

// Transparent, user-consented Anti-Theft Face Guard for Sarvesh's owner:
// - Salted SHA-256 Owner PIN (disarms siren & guard; never stored in plaintext).
// - On-device FaceDetector + normalized 16x16 luma/contrast template (zero cloud upload!).
// - Loud emergency siren on STREAM_ALARM (even in silent/vibrate mode) until Owner PIN entered.
// - Intruder photo saved locally in private app storage (filesDir/intruder_logs/) + GPS Maps link.
// - Optional Trusted Emergency Contact SMS alert + opt-in remote SMS locate/siren command.
object AntiTheftGuard {
    private const val PREF = "sarvesh_guard"
    private const val KEY_ARMED = "armed"
    private const val KEY_PIN_HASH = "pin_hash"
    private const val KEY_PIN_SALT = "pin_salt"
    private const val KEY_FACE_VEC = "owner_face_vec"
    private const val KEY_THRESHOLD = "face_threshold"
    private const val KEY_CONTACT = "trusted_contact"
    private const val KEY_SMS_ALERT = "sms_alert_on"
    private const val KEY_REMOTE_SMS = "remote_sms_on"
    private const val KEY_SECRET_CODE = "secret_code"
    private const val KEY_EVENTS = "intruder_events"
    private const val KEY_GRACE_SEC = "grace_sec"
    private const val MAX_EVENTS = 25

    @Volatile private var sirenTrack: AudioTrack? = null
    @Volatile private var sirenThread: Thread? = null
    @Volatile var isSirenActive: Boolean = false
        private set
    @Volatile var lastMatchScore: Float = 0f

    // --- Pure JVM-testable PIN security helpers ---
    fun hashPin(pin: String, saltHex: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        val bytes = md.digest("$saltHex:$pin".toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun verifyPin(pin: String, saltHex: String, storedHash: String): Boolean {
        if (pin.isBlank() || saltHex.isBlank() || storedHash.isBlank()) return false
        return MessageDigest.isEqual(
            hashPin(pin.trim(), saltHex).toByteArray(Charsets.UTF_8),
            storedHash.toByteArray(Charsets.UTF_8)
        )
    }

    // --- Pure JVM-testable face template math ---
    fun normalizeVector(raw: FloatArray): FloatArray {
        if (raw.isEmpty()) return raw
        val mean = raw.sum() / raw.size
        val centered = FloatArray(raw.size) { raw[it] - mean }
        val norm = sqrt(centered.sumOf { (it * it).toDouble() }).toFloat()
        if (norm < 1e-6f) return FloatArray(raw.size)
        return FloatArray(raw.size) { centered[it] / norm }
    }

    fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        if (a.isEmpty() || a.size != b.size) return 0f
        var dot = 0.0
        var na = 0.0
        var nb = 0.0
        for (i in a.indices) {
            dot += a[i] * b[i]
            na += a[i] * a[i]
            nb += b[i] * b[i]
        }
        val denom = sqrt(na) * sqrt(nb)
        if (denom < 1e-9) return 0f
        return (dot / denom).toFloat().coerceIn(-1f, 1f)
    }

    fun averageVectors(samples: List<FloatArray>): FloatArray {
        if (samples.isEmpty()) return FloatArray(0)
        val dim = samples[0].size
        val acc = FloatArray(dim)
        for (v in samples) {
            if (v.size != dim) continue
            for (i in 0 until dim) acc[i] += v[i]
        }
        return normalizeVector(acc)
    }

    // --- Pure JVM-testable Trusted-Contact Remote SMS command parser ---
    // Returns "locate" | "siren" | "stop" | null. Strictly rejects unknown senders!
    fun parseRemoteSmsCommand(
        senderPhone: String,
        trustedPhone: String,
        body: String,
        secretKeyword: String
    ): String? {
        val sDigits = senderPhone.filter { it.isDigit() }.takeLast(10)
        val tDigits = trustedPhone.filter { it.isDigit() }.takeLast(10)
        if (sDigits.length < 7 || tDigits.length < 7 || sDigits != tDigits) return null

        val kw = secretKeyword.trim().lowercase(Locale.ROOT).ifBlank { "sarvesh" }
        val msg = body.trim().lowercase(Locale.ROOT)
        if (!msg.contains(kw)) return null
        return when {
            msg.contains("siren") || msg.contains("alarm") || msg.contains("ring") -> "siren"
            msg.contains("stop") || msg.contains("band") || msg.contains("off") -> "stop"
            msg.contains("locate") || msg.contains("location") || msg.contains("gps") || msg.contains("kahan") -> "locate"
            else -> null
        }
    }

    private fun prefs(c: Context) = c.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun isGuardArmed(c: Context): Boolean =
        prefs(c).getBoolean(KEY_ARMED, false) && hasPin(c) && hasEnrolledFace(c)

    fun isToggleOn(c: Context): Boolean = prefs(c).getBoolean(KEY_ARMED, false)

    fun setArmed(c: Context, armed: Boolean) {
        prefs(c).edit().putBoolean(KEY_ARMED, armed).apply()
    }

    fun hasPin(c: Context): Boolean = !prefs(c).getString(KEY_PIN_HASH, "").isNullOrBlank()

    fun setPin(c: Context, pin: String): Boolean {
        val clean = pin.trim()
        if (clean.length !in 4..6 || !clean.all { it.isDigit() }) return false
        val salt = ByteArray(12).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
        val hash = hashPin(clean, salt)
        prefs(c).edit().putString(KEY_PIN_SALT, salt).putString(KEY_PIN_HASH, hash).apply()
        return true
    }

    fun checkPin(c: Context, pin: String): Boolean {
        val sp = prefs(c)
        return verifyPin(pin, sp.getString(KEY_PIN_SALT, "") ?: "", sp.getString(KEY_PIN_HASH, "") ?: "")
    }

    fun hasEnrolledFace(c: Context): Boolean = !prefs(c).getString(KEY_FACE_VEC, "").isNullOrBlank()

    fun getThreshold(c: Context): Float = prefs(c).getFloat(KEY_THRESHOLD, 0.72f).coerceIn(0.55f, 0.90f)
    fun setThreshold(c: Context, v: Float) { prefs(c).edit().putFloat(KEY_THRESHOLD, v.coerceIn(0.55f, 0.90f)).apply() }

    fun getGraceSeconds(c: Context): Int = prefs(c).getInt(KEY_GRACE_SEC, 5).coerceIn(2, 12)
    fun setGraceSeconds(c: Context, sec: Int) { prefs(c).edit().putInt(KEY_GRACE_SEC, sec.coerceIn(2, 12)).apply() }

    fun getTrustedContact(c: Context): String = prefs(c).getString(KEY_CONTACT, "") ?: ""
    fun setTrustedContact(c: Context, num: String) { prefs(c).edit().putString(KEY_CONTACT, num.trim()).apply() }

    fun isSmsAlertEnabled(c: Context): Boolean = prefs(c).getBoolean(KEY_SMS_ALERT, true)
    fun setSmsAlertEnabled(c: Context, on: Boolean) { prefs(c).edit().putBoolean(KEY_SMS_ALERT, on).apply() }

    fun isRemoteSmsEnabled(c: Context): Boolean = prefs(c).getBoolean(KEY_REMOTE_SMS, false)
    fun setRemoteSmsEnabled(c: Context, on: Boolean) { prefs(c).edit().putBoolean(KEY_REMOTE_SMS, on).apply() }

    fun getSecretKeyword(c: Context): String = prefs(c).getString(KEY_SECRET_CODE, "SARVESH") ?: "SARVESH"
    fun setSecretKeyword(c: Context, kw: String) { prefs(c).edit().putString(KEY_SECRET_CODE, kw.trim().ifBlank { "SARVESH" }).apply() }

    fun saveFaceVector(c: Context, vec: FloatArray) {
        val arr = JSONArray()
        for (v in vec) arr.put(v.toDouble())
        prefs(c).edit().putString(KEY_FACE_VEC, arr.toString()).apply()
    }

    fun loadFaceVector(c: Context): FloatArray? {
        val raw = prefs(c).getString(KEY_FACE_VEC, "") ?: ""
        if (raw.isBlank()) return null
        return try {
            val arr = JSONArray(raw)
            FloatArray(arr.length()) { arr.optDouble(it, 0.0).toFloat() }
        } catch (_: Exception) {
            null
        }
    }

    fun clearFaceEnrollment(c: Context) {
        prefs(c).edit().remove(KEY_FACE_VEC).putBoolean(KEY_ARMED, false).apply()
    }

    // Detects largest face with built-in android.media.FaceDetector and builds a 16x16 luma + 4x4 gradient descriptor (272 floats)
    fun extractFaceDescriptor(src: Bitmap): Pair<Boolean, FloatArray?> {
        return try {
            val evenW = (src.width / 2) * 2
            val evenH = (src.height / 2) * 2
            if (evenW < 40 || evenH < 40) return false to null
            val rgb565 = Bitmap.createScaledBitmap(src, evenW, evenH, true)
                .copy(Bitmap.Config.RGB_565, false)

            val faces = arrayOfNulls<FaceDetector.Face>(3)
            val found = FaceDetector(rgb565.width, rgb565.height, 3).findFaces(rgb565, faces)
            if (found <= 0) {
                rgb565.recycle()
                return false to null
            }

            var best = faces[0]!!
            for (i in 1 until found) {
                val f = faces[i] ?: continue
                if (f.eyesDistance() > best.eyesDistance()) best = f
            }

            val mid = PointF()
            best.getMidPoint(mid)
            val eye = best.eyesDistance().coerceAtLeast(16f)
            val boxW = (eye * 2.6f).toInt()
            val boxH = (eye * 3.0f).toInt()
            val left = (mid.x - boxW / 2f).toInt().coerceIn(0, rgb565.width - 8)
            val top = (mid.y - eye * 1.15f).toInt().coerceIn(0, rgb565.height - 8)
            val right = (left + boxW).coerceAtMost(rgb565.width)
            val bottom = (top + boxH).coerceAtMost(rgb565.height)

            val crop = Bitmap.createBitmap(rgb565, left, top, (right - left).coerceAtLeast(8), (bottom - top).coerceAtLeast(8))
            val patch = Bitmap.createScaledBitmap(crop, 16, 16, true)
            rgb565.recycle()
            crop.recycle()

            val grid = FloatArray(16 * 16)
            for (y in 0 until 16) {
                for (x in 0 until 16) {
                    val px = patch.getPixel(x, y)
                    val luma = (Color.red(px) * 0.299f + Color.green(px) * 0.587f + Color.blue(px) * 0.114f) / 255f
                    grid[y * 16 + x] = luma
                }
            }
            patch.recycle()

            // Mirror-invariant blend (average with horizontal flip so slight head turn matches reliably)
            val sym = FloatArray(256)
            for (y in 0 until 16) {
                for (x in 0 until 16) {
                    sym[y * 16 + x] = 0.65f * grid[y * 16 + x] + 0.35f * grid[y * 16 + (15 - x)]
                }
            }

            // Add 4x4 coarse horizontal gradient energy (16 features)
            val feat = FloatArray(256 + 16)
            System.arraycopy(sym, 0, feat, 0, 256)
            var idx = 256
            for (by in 0 until 4) {
                for (bx in 0 until 4) {
                    var grad = 0f
                    for (dy in 0 until 4) {
                        for (dx in 0 until 3) {
                            val y = by * 4 + dy
                            val x = bx * 4 + dx
                            grad += abs(sym[y * 16 + x + 1] - sym[y * 16 + x])
                        }
                    }
                    feat[idx++] = grad / 12f
                }
            }
            true to normalizeVector(feat)
        } catch (_: Exception) {
            false to null
        }
    }

    fun compareWithOwner(c: Context, bmp: Bitmap): Pair<Boolean, Float> {
        val owner = loadFaceVector(c) ?: return false to 0f
        val (found, probe) = extractFaceDescriptor(bmp)
        if (!found || probe == null) return false to -1f
        val sim = cosineSimilarity(owner, probe)
        lastMatchScore = sim
        val ok = sim >= getThreshold(c)
        return ok to sim
    }

    // --- Loud emergency siren on STREAM_ALARM (respects clean Owner PIN disarm) ---
    fun startSiren(c: Context) {
        if (isSirenActive) return
        isSirenActive = true
        try {
            val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_ALARM)
            am.setStreamVolume(AudioManager.STREAM_ALARM, maxVol, 0)
        } catch (_: Exception) {}

        val sr = 22050
        val bufSamples = sr // 1-second alternating siren buffer
        val pcm = ShortArray(bufSamples)
        for (i in 0 until bufSamples) {
            val t = i.toDouble() / sr
            val freq = if (t < 0.5) 880.0 + 440.0 * (t * 2.0) else 1320.0 - 440.0 * ((t - 0.5) * 2.0)
            pcm[i] = (sin(2.0 * PI * freq * t) * 28000.0).toInt().toShort()
        }

        val t = Thread {
            try {
                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sr)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(pcm.size * 2)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                sirenTrack = track
                track.play()
                while (isSirenActive) {
                    track.write(pcm, 0, pcm.size)
                }
                track.stop()
                track.release()
            } catch (_: Exception) {
                isSirenActive = false
            } finally {
                sirenTrack = null
            }
        }
        sirenThread = t
        t.start()
    }

    fun stopSiren() {
        isSirenActive = false
        try { sirenTrack?.pause(); sirenTrack?.flush(); sirenTrack?.stop(); sirenTrack?.release() } catch (_: Exception) {}
        sirenTrack = null
        sirenThread = null
    }

    // --- Location & Battery ---
    fun readBatteryPct(c: Context): Int {
        return try {
            val bm = c.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).coerceIn(0, 100)
        } catch (_: Exception) {
            val bi = c.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val lvl = bi?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = bi?.getIntExtra(BatteryManager.EXTRA_SCALE, 100)?.coerceAtLeast(1) ?: 100
            if (lvl >= 0) (lvl * 100) / scale else 0
        }
    }

    @SuppressLint("MissingPermission")
    fun getBestLastLocation(c: Context): Location? {
        val fine = c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) return null
        val lm = c.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
        var best: Location? = null
        for (p in providers) {
            try {
                val loc = lm.getLastKnownLocation(p) ?: continue
                if (best == null || loc.time > best.time) best = loc
            } catch (_: Exception) {}
        }
        return best
    }

    @SuppressLint("MissingPermission")
    fun requestFreshLocation(c: Context, onResult: (Location?) -> Unit) {
        val fine = c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) {
            onResult(null)
            return
        }
        val lm = c.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val provider = when {
            fine && lm.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
            lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
            else -> {
                onResult(getBestLastLocation(c))
                return
            }
        }
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                lm.getCurrentLocation(provider, null, c.mainExecutor) { loc ->
                    onResult(loc ?: getBestLastLocation(c))
                }
            } else {
                @Suppress("DEPRECATION")
                lm.requestSingleUpdate(provider, object : LocationListener {
                    override fun onLocationChanged(location: Location) { onResult(location) }
                    @Deprecated("Deprecated in Java")
                    override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
                    override fun onProviderEnabled(p: String) {}
                    override fun onProviderDisabled(p: String) { onResult(getBestLastLocation(c)) }
                }, Looper.getMainLooper())
            }
        } catch (_: Exception) {
            onResult(getBestLastLocation(c))
        }
    }

    fun formatLocationText(c: Context, loc: Location?): String {
        val bat = readBatteryPct(c)
        return if (loc != null) {
            val url = String.format(Locale.US, "https://maps.google.com/?q=%.6f,%.6f", loc.latitude, loc.longitude)
            String.format(
                Locale.US,
                "Location: %.5f, %.5f (±%.0fm)\nGoogle Maps: %s\nBattery: %d%%",
                loc.latitude, loc.longitude, loc.accuracy, url, bat
            )
        } else {
            "Location abhi GPS se nahi mili (Location ON aur permission check karein).\nBattery: $bat%"
        }
    }

    // --- Intruder photo + evidence log + Trusted Contact SMS ---
    fun saveIntruderPhoto(c: Context, bmp: Bitmap): String {
        return try {
            val dir = File(c.filesDir, "intruder_logs").apply { mkdirs() }
            val f = File(dir, "intruder_${System.currentTimeMillis()}.jpg")
            FileOutputStream(f).use { out -> bmp.compress(Bitmap.CompressFormat.JPEG, 82, out) }
            f.absolutePath
        } catch (_: Exception) {
            ""
        }
    }

    @Suppress("DEPRECATION")
    fun sendSmsText(c: Context, number: String, text: String): Boolean {
        val num = number.filter { it.isDigit() || it == '+' }
        if (num.count { it.isDigit() } < 7) return false
        if (c.checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) return false
        return try {
            val sm = if (Build.VERSION.SDK_INT >= 31) c.getSystemService(SmsManager::class.java) else SmsManager.getDefault()
            sm.sendMultipartTextMessage(num, null, sm.divideMessage(text), null, null)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun recordIntruder(
        c: Context,
        reason: String,
        bmp: Bitmap?,
        similarity: Float,
        onComplete: (IntruderEvent) -> Unit = {}
    ) {
        val photoPath = if (bmp != null) saveIntruderPhoto(c, bmp) else ""
        val bat = readBatteryPct(c)
        val ts = System.currentTimeMillis()
        val last = getBestLastLocation(c)
        val df = SimpleDateFormat("d MMM, h:mm:ss a", Locale.ENGLISH)

        fun finalizeEvent(loc: Location?) {
            val url = if (loc != null) String.format(Locale.US, "https://maps.google.com/?q=%.6f,%.6f", loc.latitude, loc.longitude) else ""
            val contact = getTrustedContact(c)
            val smsOk = if (isSmsAlertEnabled(c) && contact.isNotBlank()) {
                val msg = buildString {
                    append("SARVESH ALERT! Phone unauthorized unlock ($reason) at ${df.format(Date(ts))}. ")
                    append("Battery: $bat%. ")
                    if (url.isNotBlank()) append("Location: $url") else append("Location unavailable (GPS off).")
                }
                sendSmsText(c, contact, msg)
            } else false

            val ev = IntruderEvent(ts, reason, photoPath, loc?.latitude, loc?.longitude, loc?.accuracy ?: 0f, bat, similarity, smsOk)
            val sp = prefs(c)
            val arr = try { JSONArray(sp.getString(KEY_EVENTS, "[]")) } catch (_: Exception) { JSONArray() }
            arr.put(
                JSONObject()
                    .put("ts", ev.ts)
                    .put("reason", ev.reason)
                    .put("photoPath", ev.photoPath)
                    .put("lat", ev.lat ?: JSONObject.NULL)
                    .put("lng", ev.lng ?: JSONObject.NULL)
                    .put("acc", ev.accuracyM.toDouble())
                    .put("bat", ev.batteryPct)
                    .put("sim", ev.similarity.toDouble())
                    .put("sms", ev.smsSent)
            )
            while (arr.length() > MAX_EVENTS) {
                val old = arr.optJSONObject(0)
                val oldPath = old?.optString("photoPath").orEmpty()
                if (oldPath.isNotBlank()) try { File(oldPath).delete() } catch (_: Exception) {}
                arr.remove(0)
            }
            sp.edit().putString(KEY_EVENTS, arr.toString()).apply()
            Tasks.notify(c, "Anti-Theft Alert!", "$reason • Bat $bat% ${if (url.isNotBlank()) "• Map saved" else ""}")
            onComplete(ev)
        }

        if (last != null && System.currentTimeMillis() - last.time < 90_000L) {
            finalizeEvent(last)
        } else {
            var done = false
            val h = android.os.Handler(Looper.getMainLooper())
            h.postDelayed({
                if (!done) { done = true; finalizeEvent(getBestLastLocation(c)) }
            }, 3500L)
            requestFreshLocation(c) { fresh ->
                if (!done) { done = true; finalizeEvent(fresh ?: last) }
            }
        }
    }

    fun listEvents(c: Context): List<IntruderEvent> {
        val arr = try { JSONArray(prefs(c).getString(KEY_EVENTS, "[]")) } catch (_: Exception) { JSONArray() }
        val out = ArrayList<IntruderEvent>()
        for (i in arr.length() - 1 downTo 0) {
            val o = arr.optJSONObject(i) ?: continue
            val lat = if (o.isNull("lat")) null else o.optDouble("lat")
            val lng = if (o.isNull("lng")) null else o.optDouble("lng")
            out.add(
                IntruderEvent(
                    ts = o.optLong("ts", 0L),
                    reason = o.optString("reason", "Unauthorized unlock"),
                    photoPath = o.optString("photoPath", ""),
                    lat = lat,
                    lng = lng,
                    accuracyM = o.optDouble("acc", 0.0).toFloat(),
                    batteryPct = o.optInt("bat", 0),
                    similarity = o.optDouble("sim", 0.0).toFloat(),
                    smsSent = o.optBoolean("sms", false)
                )
            )
        }
        return out
    }

    fun clearEvents(c: Context) {
        try { File(c.filesDir, "intruder_logs").deleteRecursively() } catch (_: Exception) {}
        prefs(c).edit().remove(KEY_EVENTS).apply()
    }
}
