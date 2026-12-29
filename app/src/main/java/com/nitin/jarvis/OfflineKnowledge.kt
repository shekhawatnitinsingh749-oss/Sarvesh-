package com.nitin.jarvis

import java.util.Calendar
import java.util.Locale

// Bina API key aur bina internet ke turant chalne wala offline knowledge base aur chat helper
object OfflineKnowledge {
    private val jokes = listOf(
        "Programmer ne chai wale se kaha: Bhai, ek cup Java de do. Chai wala bola: Yahan sirf Python... matlab kadak chai milti hai!" to
            "प्रोग्रामर ने चाय वाले से कहा: भाई एक कप जावा दे दो। चाय वाला बोला: यहाँ सिर्फ कड़क चाय मिलती है!",
        "Bug fixing ka asli niyam: ek bug theek karo, do naye welcome bolne aa jate hain." to
            "बग फिक्स करने का असली नियम: एक बग ठीक करो, दो नए स्वागत के लिए आ जाते हैं।",
        "Computer thanda kyun rehta hai? Kyunki uske paas Windows khuli hoti hain." to
            "कंप्यूटर ठंडा क्यों रहता है? क्योंकि उसके पास विंडोज़ खुली होती हैं।"
    )

    private val quotes = listOf(
        "Roz thoda seekho — chhote kadam hi badi kamyabi banate hain." to
            "रोज़ थोड़ा सीखो — छोटे कदम ही बड़ी कामयाबी बनाते हैं।",
        "Galti darne ki cheez nahi, debugging ka pehla step hai." to
            "गलती डरने की चीज़ नहीं, डीबगिंग का पहला कदम है।",
        "Focus aur consistency se koi bhi skill maaster ki ja sakti hai." to
            "फोकस और निरंतरता से कोई भी कौशल हासिल किया जा सकता है।"
    )

    private fun pick(pair: Pair<String, String>, hi: Boolean) = if (hi) pair.second else pair.first

    private fun containsAnyWord(t: String, vararg ws: String): Boolean {
        val tokens = t.replace(Regex("[^\\p{L}\\p{N}_#+]+"), " ").trim().split(' ').toSet()
        return ws.any { w -> if (w.contains(' ')) t.contains(w) else w in tokens }
    }

    // Returns (say, detail) or null if not matched
    fun answer(raw: String, lang: String, userName: String = ""): Pair<String, String>? {
        val t = raw.lowercase(Locale.ROOT).trim()
        if (t.isEmpty()) return null
        val hi = lang == "hi"
        val en = lang == "en"
        val nm = if (userName.isNotBlank()) " $userName" else ""

        // Safety refusal for unauthorized attacks / malware
        if (containsAnyWord(t, "hack wifi", "hack account", "hack instagram", "hack whatsapp", "hack phone",
                "password crack", "ransomware", "keylogger", "malware", "phishing link", "ddos", "bina permission") ||
            (t.contains("hack") && containsAnyWord(t, "kisi ka", "dusre ka", "friend ka", "girlfriend", "gf", "bf", "wifi password", "insta", "fb"))) {
            return if (hi) {
                "मैं किसी के अकाउंट, फोन या वाई-फाई को बिना अनुमति हैक करने या मालवेयर बनाने में मदद नहीं कर सकता।" to
                    "कानूनी और सुरक्षित तरीके से सीखें:\n- अपना खुद का लोकल लैब (VirtualBox + Kali Linux + DVWA)\n- TryHackMe (tryhackme.com)\n- HackTheBox (hackthebox.com)\n- OWASP Top 10 वेब सिक्योरिटी गाइड\nचाहें तो पूछें: 'ethical hacking basics', 'nmap basics' या 'owasp top 10'।"
            } else if (en) {
                "I cannot help hack someone else's account, phone, or Wi-Fi without permission, or create malware." to
                    "Safe, legal ways to learn cybersecurity:\n- Your own local lab (VirtualBox + Kali Linux + DVWA)\n- TryHackMe\n- HackTheBox\n- OWASP Top 10 guide\nAsk: 'ethical hacking basics', 'nmap basics', or 'owasp top 10'."
            } else {
                "Main kisi ke account, phone ya WiFi ko bina ijazat hack karne ya malware banane mein madad nahi kar sakta." to
                    "Legal aur safe tareeke se seekho:\n- Apna khud ka local lab (VirtualBox + Kali Linux + DVWA)\n- TryHackMe\n- HackTheBox\n- OWASP Top 10 web security guide\nPooch sakte ho: 'ethical hacking basics', 'nmap basics' ya 'owasp top 10'."
            }
        }

        // Identity
        if (containsAnyWord(t, "tum kaun ho", "who are you", "apna naam", "tumhara naam", "your name", "kaun ho", "what are you", "version kya", "konsa version")) {
            return if (hi) {
                "मैं सर्वेश V2.9.9 (Antigravity Edition) हूँ, आपका पर्सनल AI एजेंट और ऑफलाइन असिस्टेंट।" to
                    "मेरे पास सभी असली टूल्स हैं: StreakPilot गेम ऑटो-प्लेयर (Duolingo, Matiks या कोई भी गेम), Agent Console (Web Search, URL Reader, File Workspace, Grep, Terminal, Planner), Creator Studio (Voice WAV, Video MP4, Image), Plugins, Bluetooth Mic, VIP लॉकस्क्रीन अलर्ट और Anti-Theft Guard!"
            } else if (en) {
                "I am Sarvesh V2.9.9 (Antigravity Edition), your offline-first Android AI agent." to
                    "I come with real agent tools: StreakPilot game auto-player (Duolingo, Matiks, or any open game), Agent Console (Web Search, URL Reader, File Workspace, Grep, Safe Terminal, Goal Planner), Creator Studio (Voice WAV, Video MP4, Image), Plugins, Bluetooth Mic routing, VIP lockscreen alerts, and Anti-Theft Guard."
            } else {
                "Main Sarvesh V2.9.9 (Antigravity Edition) hoon, tumhara personal AI agent!" to
                    "Mere paas saare real tools hain: StreakPilot Game Auto-Player (Duolingo, Matiks ya koi bhi game), Agent Console (Web Search, URL Reader, Files, Code Grep, Safe Terminal, Goal Planner), Creator Studio (Voice WAV, Video MP4, Image), Plugins, Bluetooth Mic, VIP Lockscreen Alerts aur Anti-Theft Guard!"
            }
        }

        // Help / Commands list
        if (containsAnyWord(t, "help", "commands", "command list", "kya kar sakte", "madad", "features", "offline mode", "मदद", "कमांड")) {
            val say = if (hi) "मैं सर्वेश V2.9.9 हूँ — गेम ऑटो-प्ले, एजेंट टूल्स, वॉइस/वीडियो/इमेज, प्लगइन और सब ऑफलाइन टूल्स तैयार हैं!"
                else if (en) "I am Sarvesh V2.9.9 — Game Auto-Play, Agent Tools, Creator Studio, Plugins & full offline controls are ready!"
                else "Main Sarvesh V2.9.9 (Antigravity Edition) hoon — saare tools aur game auto-play ready hain!"
            val detail = """
Sarvesh V2.9.9 (Antigravity Edition) — All Real Tools:
• Game Auto-Play: "Duolingo khelo", "Matiks khelo", "ye game khelo", "<GameName> khelo", "game band karo", "taskbox kholo"
• Agent Console: "agent console kholo", "web research <topic>", "url padho https://...", "files dikhao", "file banao test.html", "code search <word>", "terminal ls/battery/mem/calc", "plan banao <goal>"
• Creator & Plugins: "creator studio kholo", "voice banao ...", "video banao ...", "poster banao ...", "plugin store kholo"
• Voice & BT Mic: "voice studio kholo", "deep male voice karo", "awaaz bhari karo", "bluetooth mic on/off"
• Messaging & VIP: "Ravi ko message bhejo hello" (ek baar poochkar mic kholega!), "Mummy ko VIP mein add karo", "VIP list dikhao"
• Daily PA & Security: "daily brief", "mail mein upwork search karo", "screen par sawal ka jawab do", "anti theft guard kholo", "siren bajao", "meri location batao"
• Core Phone: "torch on/off", "volume 60", "7 baje ka alarm", "5 min timer", "note likho ...", "python sikhao", "owasp top 10"
• Full Chat AI (offline): Settings > Offline AI Model (Qwen2.5 1.5B GGUF) download/import karke load karo!
            """.trimIndent()
            return say to detail
        }

        // Greetings
        if (containsAnyWord(t, "hello", "hi", "hey", "namaste", "namaskar", "pranam", "नमस्ते", "हेलो", "हाय", "hlo")) {
            val hr = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            val greet = when {
                hr < 12 -> if (hi) "सुप्रभात$nm!" else if (en) "Good morning$nm!" else "Good morning$nm!"
                hr < 17 -> if (hi) "नमस्ते$nm!" else if (en) "Good afternoon$nm!" else "Namaste$nm!"
                else -> if (hi) "शुभ संध्या$nm!" else if (en) "Good evening$nm!" else "Good evening$nm!"
            }
            return (if (hi) "$greet मैं सर्वेश V2.9 हूँ। बताइए, क्या करूँ?"
                else if (en) "$greet I am Sarvesh V2.9. How can I help?"
                else "$greet Main Sarvesh V2.9 hoon. Batao, kya karun?") to ""
        }

        // How are you
        if (containsAnyWord(t, "kaise ho", "kaisa hai", "kya haal", "how are you", "कैसे हो", "क्या हाल")) {
            return (if (hi) "मैं बिल्कुल ठीक हूँ और ऑफलाइन मोड में भी तैयार हूँ! आप कैसे हैं?"
                else if (en) "I'm doing great and ready in offline mode! How are you?"
                else "Main bilkul theek hoon aur offline mode mein bhi ready hoon! Tum kaise ho?") to ""
        }

        // Thanks
        if (containsAnyWord(t, "thanks", "thank you", "shukriya", "dhanyavad", "dhanyawad", "थैंक", "धन्यवाद", "शुक्रिया")) {
            return (if (hi) "आपका स्वागत है! कोई और काम हो तो बताइए।"
                else if (en) "You're welcome! Let me know if you need anything else."
                else "Welcome$nm! Koi aur kaam ho to batao.") to ""
        }

        // Joke
        if (containsAnyWord(t, "joke", "chutkula", "hasao", "mazak", "जोक", "चुटकुला")) {
            val idx = (System.currentTimeMillis() / 1000L).toInt().let { kotlin.math.abs(it) % jokes.size }
            return pick(jokes[idx], hi) to ""
        }

        // Quote / Motivation
        if (containsAnyWord(t, "quote", "motivation", "motivate", "vichar", "suvichar", "मोटिवेशन", "विचार")) {
            val idx = (System.currentTimeMillis() / 1000L).toInt().let { kotlin.math.abs(it) % quotes.size }
            return pick(quotes[idx], hi) to ""
        }

        // Coding & Ethical Hacking offline lessons
        if (containsAnyWord(t, "python", "पायथन")) {
            val say = if (hi) "पायथन की मुख्य बातें और उदाहरण स्क्रीन पर हैं।" else "Python basics aur example screen par hain."
            val det = """
Python Basics (Offline Guide):
1. Variables & Types:
   name = "Nitin"
   age = 20
   score = 9.5
   is_ready = True

2. Conditions:
   if age >= 18:
       print("Adult")
   else:
       print("Minor")

3. Loop & Function:
   def greet(user):
       for i in range(3):
           print(f"Hello {user} #{i+1}")
   greet(name)

4. List & Dict:
   nums = [1, 2, 3, 4]
   info = {"app": "Sarvesh", "ver": 2.9}
   print(info["app"], sum(nums))

Next topic pooch sakte ho: 'git commands', 'linux commands', 'sql basics'.
            """.trimIndent()
            return say to det
        }

        if (containsAnyWord(t, "kotlin", "कोटलिन")) {
            val say = if (hi) "कोटलिन की मुख्य बातें और उदाहरण स्क्रीन पर हैं।" else "Kotlin basics aur example screen par hain."
            val det = """
Kotlin Basics (Android Dev):
1. val (immutable) vs var (mutable):
   val app = "Sarvesh"
   var count = 0
   count += 1

2. Null Safety:
   val name: String? = null
   val length = name?.length ?: 0

3. Function & When:
   fun status(code: Int): String = when (code) {
       200 -> "OK"
       404 -> "Not Found"
       else -> "Other"
   }

4. Data Class & List:
   data class Note(val id: Int, val text: String)
   val notes = listOf(Note(1, "Learn Kotlin"))
            """.trimIndent()
            return say to det
        }

        if (containsAnyWord(t, "java", "जावा")) {
            val say = if (hi) "जावा की मुख्य बातें और उदाहरण स्क्रीन पर हैं।" else "Java basics aur example screen par hain."
            val det = """
Java Basics:
public class Hello {
    public static void main(String[] args) {
        String name = "Sarvesh";
        int version = 2;
        System.out.println("Hello " + name + " v" + version);

        for (int i = 1; i <= 3; i++) {
            System.out.println("Step " + i);
        }
    }
}
Key concepts: Class & Object, Inheritance, Interface, ArrayList, HashMap, try-catch Exception handling.
            """.trimIndent()
            return say to det
        }

        if (containsAnyWord(t, "javascript", "js", "html", "css", "web dev")) {
            val say = if (hi) "JavaScript और Web की बेसिक गाइड स्क्रीन पर है।" else "JavaScript aur Web basics screen par hain."
            val det = """
Web Dev Basics (HTML + JS):
// Variables & Arrow Function
const name = "Sarvesh";
const greet = (u) => `Hello ${'$'}{u}!`;

// Array map/filter
const nums = [1, 2, 3, 4, 5];
const evens = nums.filter(n => n % 2 === 0);

// DOM click
document.querySelector("#btn")?.addEventListener("click", () => {
  console.log(greet(name), evens);
});
            """.trimIndent()
            return say to det
        }

        if (containsAnyWord(t, "c++", "cpp", "c language", "pointers")) {
            val say = if (hi) "C/C++ की मुख्य बातें और उदाहरण स्क्रीन पर हैं।" else "C/C++ basics aur example screen par hain."
            val det = """
C++ Basics:
#include <iostream>
#include <vector>
using namespace std;

int main() {
    vector<int> a = {10, 20, 30};
    int* p = &a[0]; // pointer to first element
    cout << "First: " << *p << endl;
    return 0;
}
Tip: pointers mein hamesha null check aur bounds check rakho.
            """.trimIndent()
            return say to det
        }

        if (containsAnyWord(t, "git", "github", "गिट")) {
            val say = if (hi) "Git के ज़रूरी कमांड स्क्रीन पर हैं।" else "Git ke zaroori commands screen par hain."
            val det = """
Git Essential Commands:
• git status              -> kya badla hai dekho
• git checkout -b feat    -> nayi branch banao
• git add .               -> changes stage karo
• git commit -m "msg"     -> commit save karo
• git push -u origin feat -> GitHub par bhejo
• git pull                -> latest code lao
• git log --oneline -10   -> last 10 commits
• git diff                -> line-by-line antar
            """.trimIndent()
            return say to det
        }

        if (containsAnyWord(t, "linux", "termux", "bash", "terminal", "लिनक्स", "टर्मक्स")) {
            val say = if (hi) "Linux और Termux के ज़रूरी कमांड स्क्रीन पर हैं।" else "Linux / Termux commands screen par hain."
            val det = """
Linux & Termux Basics:
• pwd / ls -la        -> current folder & files
• cd folder / cd ..   -> folder badlo
• mkdir test          -> naya folder
• cp a b / mv a b     -> copy / move
• cat file / grep txt -> padho / khojo
• chmod +x script.sh  -> execute permission
• ps aux              -> running processes
• ip a / ping -c 3    -> network check
• pkg update          -> Termux packages update
            """.trimIndent()
            return say to det
        }

        if (containsAnyWord(t, "sql", "database", "db")) {
            val say = if (hi) "SQL के ज़रूरी कमांड स्क्रीन पर हैं।" else "SQL ke zaroori commands screen par hain."
            val det = """
SQL Basics:
• CREATE TABLE notes (id INT PRIMARY KEY, body TEXT);
• INSERT INTO notes VALUES (1, 'Offline ready');
• SELECT * FROM notes WHERE id = 1;
• UPDATE notes SET body = 'Updated' WHERE id = 1;
• DELETE FROM notes WHERE id = 1;
Security tip: hamesha Prepared Statements / parameterized queries use karo (SQL Injection se bachne ke liye).
            """.trimIndent()
            return say to det
        }

        if (containsAnyWord(t, "owasp", "web security", "sql injection", "xss", "csrf")) {
            val say = if (hi) "OWASP Top 10 वेब सिक्योरिटी गाइड स्क्रीन पर है।" else "OWASP Top 10 web security guide screen par hai."
            val det = """
OWASP Top 10 (Defensive Overview):
1. Broken Access Control -> har request par server-side role check karo.
2. Cryptographic Failures -> passwords bcrypt/Argon2 se hash karo, HTTPS use karo.
3. Injection (SQLi/XSS/Cmd) -> parameterized queries & output escaping.
4. Insecure Design -> threat modeling pehle karo.
5. Security Misconfiguration -> default passwords & debug flags off rakho.
6. Vulnerable Components -> libraries update rakho.
7. Auth Failures -> strong auth + rate limiting + MFA.
Practice legally on: DVWA, OWASP Juice Shop, PortSwigger Academy.
            """.trimIndent()
            return say to det
        }

        if (containsAnyWord(t, "nmap", "wireshark", "burp", "burp suite", "metasploit")) {
            val say = if (hi) "सिक्योरिटी टूल्स का कानूनी लैब उपयोग स्क्रीन पर है।" else "Security tools ka legal lab usage screen par hai."
            val det = """
Security Tools (Sirf apne authorized lab mein):
• nmap: network discovery & port check
  - nmap -sV 127.0.0.1     (localhost services)
  - nmap -sn 192.168.1.0/24 (apne ghar ke devices)
• Wireshark: packet capture & TCP/DNS/HTTP analysis.
• Burp Suite: web proxy (local Juice Shop / DVWA requests inspect karne ke liye).
• Metasploit: controlled lab testing (e.g., Metasploitable VM).
Rule: bina written permission kisi aur ke network ya server ko scan/test mat karo.
            """.trimIndent()
            return say to det
        }

        if (containsAnyWord(t, "networking", "tcp", "udp", "dns", "http", "ip address")) {
            val say = if (hi) "नेटवर्किंग के बेसिक कॉन्सेप्ट स्क्रीन पर हैं।" else "Networking basics screen par hain."
            val det = """
Networking Basics:
• IP Address: device ka pata (IPv4 jaise 192.168.1.5).
• DNS: domain naam (google.com) ko IP mein badalta hai (port 53).
• TCP: reliable connection (3-way handshake: SYN, SYN-ACK, ACK).
• UDP: fast, connectionless (gaming, video, DNS).
• Common Ports: 22 SSH, 53 DNS, 80 HTTP, 443 HTTPS, 3306 MySQL.
• HTTP Methods: GET (read), POST (create), PUT (update), DELETE (remove).
            """.trimIndent()
            return say to det
        }

        if (containsAnyWord(t, "ethical hacking", "cyber security", "cybersecurity", "bug bounty", "ctf", "हैकिंग")) {
            val say = if (hi) "एथिकल हैकिंग सीखने का कानूनी रोडमैप स्क्रीन पर है।" else "Ethical hacking seekhne ka legal roadmap screen par hai."
            val det = """
Ethical Hacking Roadmap (Legal & Safe):
Step 1: Linux basics + Terminal + Bash scripting
Step 2: Networking (IP, Subnet, DNS, TCP/UDP, HTTP/S)
Step 3: Programming (Python + JavaScript + SQL)
Step 4: Web Security (OWASP Top 10, PortSwigger Academy)
Step 5: Tools in own lab (nmap, Wireshark, Burp Suite)
Step 6: Legal Practice (TryHackMe, HackTheBox, DVWA, PicoCTF)
Golden rule: hamesha written permission ke saath hi testing karo.
            """.trimIndent()
            return say to det
        }

        return null
    }
}
