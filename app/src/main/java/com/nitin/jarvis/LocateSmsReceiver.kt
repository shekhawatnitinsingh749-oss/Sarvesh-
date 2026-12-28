package com.nitin.jarvis

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony

// Opt-in remote lost-phone SMS handler (OFF by default!).
// Responds ONLY to the user's saved Trusted Emergency Contact when the secret keyword matches:
//   "<KEYWORD> LOCATE" -> replies with live GPS Maps link + battery %
//   "<KEYWORD> SIREN"  -> rings loud alarm siren
//   "<KEYWORD> STOP"   -> stops siren
class LocateSmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        if (!AntiTheftGuard.isRemoteSmsEnabled(context)) return
        val trusted = AntiTheftGuard.getTrustedContact(context)
        if (trusted.isBlank()) return
        val kw = AntiTheftGuard.getSecretKeyword(context)

        val msgs = try { Telephony.Sms.Intents.getMessagesFromIntent(intent) } catch (_: Exception) { return }
        if (msgs.isEmpty()) return
        val sender = msgs[0].originatingAddress ?: return
        val body = msgs.joinToString("") { it.messageBody ?: "" }
        val cmd = AntiTheftGuard.parseRemoteSmsCommand(sender, trusted, body, kw) ?: return

        when (cmd) {
            "siren" -> {
                AntiTheftGuard.startSiren(context.applicationContext)
                AntiTheftGuard.sendSmsText(context, trusted, "Sarvesh: Siren ALARM started on your phone!")
            }
            "stop" -> {
                AntiTheftGuard.stopSiren()
                AntiTheftGuard.sendSmsText(context, trusted, "Sarvesh: Siren stopped.")
            }
            "locate" -> {
                val pending = goAsync()
                val appCtx = context.applicationContext
                AntiTheftGuard.requestFreshLocation(appCtx) { loc ->
                    val report = "Sarvesh Lost-Phone Report:\n" + AntiTheftGuard.formatLocationText(appCtx, loc)
                    AntiTheftGuard.sendSmsText(appCtx, trusted, report)
                    pending.finish()
                }
            }
        }
    }
}
