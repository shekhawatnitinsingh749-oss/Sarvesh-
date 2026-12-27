package com.nitin.jarvis

import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.pow
import kotlin.math.sqrt

// Safe offline calculator aur unit converter (bina internet, bina script eval ke)
object OfflineMath {
    private val fmt = DecimalFormat("#.######", DecimalFormatSymbols(Locale.US))

    private fun nice(v: Double): String {
        if (v.isNaN() || v.isInfinite()) return ""
        return if (v == kotlin.math.floor(v) && kotlin.math.abs(v) < 1e15) v.toLong().toString() else fmt.format(v)
    }

    fun tryEvaluate(raw: String, lang: String): Pair<String, String>? {
        val t = raw.lowercase(Locale.ROOT).trim()
        if (t.isEmpty()) return null
        val hi = lang == "hi"

        // Unit conversion first
        convert(t, hi)?.let { return it }

        // Percentage: "2000 ka 15 percent", "15% of 2000", "15 percent of 2000"
        val pctHi = Regex("([0-9]+(?:\\.[0-9]+)?)\\s*(?:ka|का)\\s*([0-9]+(?:\\.[0-9]+)?)\\s*(?:%|percent|pratishat|प्रतिशत)")
            .find(t)
        if (pctHi != null) {
            val base = pctHi.groupValues[1].toDoubleOrNull() ?: return null
            val pct = pctHi.groupValues[2].toDoubleOrNull() ?: return null
            val ans = base * pct / 100.0
            val s = nice(ans)
            return (if (hi) "${nice(base)} का ${nice(pct)}% = $s" else "${nice(base)} ka ${nice(pct)}% = $s") to ""
        }
        val pctEn = Regex("([0-9]+(?:\\.[0-9]+)?)\\s*(?:%|percent|pratishat|प्रतिशत)\\s*(?:of|ka|का)\\s*([0-9]+(?:\\.[0-9]+)?)")
            .find(t)
        if (pctEn != null) {
            val pct = pctEn.groupValues[1].toDoubleOrNull() ?: return null
            val base = pctEn.groupValues[2].toDoubleOrNull() ?: return null
            val ans = base * pct / 100.0
            val s = nice(ans)
            return (if (hi) "${nice(pct)}% का मान $s है" else "${nice(pct)}% of ${nice(base)} = $s") to ""
        }

        // Square root phrase
        val sqM = Regex("(?:sqrt|square root of|vargmul|वर्गमूल)\\s*([0-9]+(?:\\.[0-9]+)?)").find(t)
        if (sqM != null) {
            val n = sqM.groupValues[1].toDoubleOrNull() ?: return null
            if (n < 0) return (if (hi) "ऋणात्मक संख्या का वर्गमूल वास्तविक नहीं होता।" else "Negative number ka real square root nahi hota.") to ""
            val s = nice(sqrt(n))
            return (if (hi) "${nice(n)} का वर्गमूल $s है" else "${nice(n)} ka square root = $s") to ""
        }

        // Hinglish two-number phrases
        val numPair = Regex("([0-9]+(?:\\.[0-9]+)?)\\s+(?:aur|or|and|में से|me se|mein se|ko|को|से|se)?\\s*([0-9]+(?:\\.[0-9]+)?)").find(t)
        if (numPair != null && !t.contains("alarm") && !t.contains("timer") && !t.contains("baje") && !t.contains("बजे")) {
            val a = numPair.groupValues[1].toDoubleOrNull()
            val b = numPair.groupValues[2].toDoubleOrNull()
            if (a != null && b != null) {
                val res: Double? = when {
                    Regex("\\b(jodo|jodna|plus|sum|add|जोड़ो|जोड़)\\b").containsMatchIn(t) -> a + b
                    Regex("\\b(ghatao|minus|subtract|kam|घटाओ|घटा)\\b").containsMatchIn(t) -> a - b
                    Regex("\\b(guna|into|multiply|times|गुणा)\\b").containsMatchIn(t) -> a * b
                    Regex("\\b(bhag|divide|divided|भाग)\\b").containsMatchIn(t) -> if (b != 0.0) a / b else Double.NaN
                    else -> null
                }
                if (res != null) {
                    if (res.isNaN()) return (if (hi) "शून्य से भाग नहीं दिया जा सकता।" else "Zero se divide nahi kar sakte.") to ""
                    val s = nice(res)
                    return (if (hi) "जवाब $s है" else "Jawab: $s") to ""
                }
            }
        }

        // Direct arithmetic expression (strip filler words)
        var expr = t
            .replace("×", "*")
            .replace("÷", "/")
            .replace("x", "*")
            .replace("calculate", "")
            .replace("calc", "")
            .replace("kitna", "")
            .replace("hota", "")
            .replace("hai", "")
            .replace("?", "")
            .replace("=", "")
            .replace("कितना", "")
            .replace("होता", "")
            .replace("है", "")
            .replace("plus", "+")
            .replace("minus", "-")
            .replace("into", "*")
            .replace("divided by", "/")
            .replace("divide by", "/")
            .trim()

        if (!expr.matches(Regex("[0-9.+\\-*/%^()\\s]+"))) return null
        if (!expr.any { it in "+-*/%^" }) return null
        if (!expr.any { it.isDigit() }) return null
        // Avoid treating phone numbers or hyphenated dates as math blindly
        if (Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(expr.replace(" ", ""))) return null

        return try {
            val valOut = Parser(expr).parse()
            if (valOut.isInfinite() || valOut.isNaN()) {
                (if (hi) "यह गणना संभव नहीं है (शायद शून्य से भाग)।" else "Ye calculation possible nahi hai (shayad zero se divide).") to ""
            } else {
                val s = nice(valOut)
                (if (hi) "$expr = $s" else "$expr = $s") to ""
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun convert(t: String, hi: Boolean): Pair<String, String>? {
        val units = "(kilometers|kilometer|किमी|miles|mile|km|mi|pounds|pound|lbs|lb|kilo|kg|grams|gram|gm|celsius|सेल्सियस|fahrenheit|फारेनहाइट|centimeter|सेमी|cm|meters|meter|मीटर|feet|foot|फीट|ft|milliliter|ml|litre|liter|लीटर|जीबी|gb|एमबी|mb|केबी|kb|किलो|ग्राम|g|c|f|m|l)"
        val m = Regex("([0-9]+(?:\\.[0-9]+)?)\\s*$units\\s+(?:to|in|into|me|mein|में|ko|को)\\s*$units(?:\\b|$)").find(t)
            ?: return null
        val v = m.groupValues[1].toDoubleOrNull() ?: return null
        fun norm(u: String): String = when (u) {
            "km", "kilometer", "kilometers", "किमी" -> "km"
            "mile", "miles", "mi" -> "mi"
            "kg", "kilo", "किलो" -> "kg"
            "g", "gm", "gram", "grams", "ग्राम" -> "g"
            "lb", "lbs", "pound", "pounds" -> "lb"
            "c", "celsius", "सेल्सियस" -> "c"
            "f", "fahrenheit", "फारेनहाइट" -> "f"
            "m", "meter", "meters", "मीटर" -> "m"
            "ft", "feet", "foot", "फीट" -> "ft"
            "cm", "centimeter", "सेमी" -> "cm"
            "l", "liter", "litre", "लीटर" -> "l"
            "ml", "milliliter" -> "ml"
            "gb", "जीबी" -> "gb"
            "mb", "एमबी" -> "mb"
            "kb", "केबी" -> "kb"
            else -> u
        }
        val from = norm(m.groupValues[2])
        val to = norm(m.groupValues[3])
        if (from == to) return "${nice(v)} $from = ${nice(v)} $to" to ""
        val out: Double = when ("$from->$to") {
            "km->mi" -> v * 0.621371
            "mi->km" -> v * 1.60934
            "m->ft" -> v * 3.28084
            "ft->m" -> v / 3.28084
            "m->cm" -> v * 100.0
            "cm->m" -> v / 100.0
            "ft->cm" -> v * 30.48
            "cm->ft" -> v / 30.48
            "kg->g" -> v * 1000.0
            "g->kg" -> v / 1000.0
            "kg->lb" -> v * 2.20462
            "lb->kg" -> v / 2.20462
            "c->f" -> (v * 9.0 / 5.0) + 32.0
            "f->c" -> (v - 32.0) * 5.0 / 9.0
            "l->ml" -> v * 1000.0
            "ml->l" -> v / 1000.0
            "gb->mb" -> v * 1024.0
            "mb->gb" -> v / 1024.0
            "mb->kb" -> v * 1024.0
            "kb->mb" -> v / 1024.0
            "gb->kb" -> v * 1024.0 * 1024.0
            "kb->gb" -> v / (1024.0 * 1024.0)
            else -> return null
        }
        val txt = if (hi) "${nice(v)} $from बराबर ${nice(out)} $to" else "${nice(v)} $from = ${nice(out)} $to"
        return txt to ""
    }

    // Minimal recursive-descent arithmetic parser
    private class Parser(private val s: String) {
        private var pos = -1
        private var ch = 0

        private fun nextChar() { ch = if (++pos < s.length) s[pos].code else -1 }
        private fun eat(target: Int): Boolean {
            while (ch == ' '.code) nextChar()
            if (ch == target) { nextChar(); return true }
            return false
        }

        fun parse(): Double {
            nextChar()
            val x = parseExpr()
            if (pos < s.length) throw IllegalArgumentException("Unexpected char")
            return x
        }

        private fun parseExpr(): Double {
            var x = parseTerm()
            while (true) {
                x = when {
                    eat('+'.code) -> x + parseTerm()
                    eat('-'.code) -> x - parseTerm()
                    else -> return x
                }
            }
        }

        private fun parseTerm(): Double {
            var x = parseFactor()
            while (true) {
                x = when {
                    eat('*'.code) -> x * parseFactor()
                    eat('/'.code) -> x / parseFactor()
                    eat('%'.code) -> x % parseFactor()
                    else -> return x
                }
            }
        }

        private fun parseFactor(): Double {
            if (eat('+'.code)) return parseFactor()
            if (eat('-'.code)) return -parseFactor()
            val start = pos
            var x: Double
            if (eat('('.code)) {
                x = parseExpr()
                if (!eat(')'.code)) throw IllegalArgumentException("Missing ')'")
            } else if ((ch in '0'.code..'9'.code) || ch == '.'.code) {
                while ((ch in '0'.code..'9'.code) || ch == '.'.code) nextChar()
                x = s.substring(start, pos).toDouble()
            } else {
                throw IllegalArgumentException("Unexpected char")
            }
            if (eat('^'.code)) x = x.pow(parseFactor())
            return x
        }
    }
}
