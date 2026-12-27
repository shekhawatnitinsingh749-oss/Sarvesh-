package com.nitin.jarvis

import android.content.Context
import org.json.JSONObject

// Offline Job Profile & Career Helper: Resume, Cover Letter, HR Cold Message/Email, Interview Prep
object JobHelper {
    private const val PREF = "sarvesh_job"

    fun saveProfile(
        c: Context,
        name: String,
        role: String,
        skills: String,
        exp: String,
        city: String,
        phone: String,
        email: String
    ) {
        c.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putString("name", name.trim())
            .putString("role", role.trim())
            .putString("skills", skills.trim())
            .putString("exp", exp.trim())
            .putString("city", city.trim())
            .putString("phone", phone.trim())
            .putString("email", email.trim())
            .apply()
    }

    fun getProfile(c: Context): JSONObject {
        val sp = c.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val fallbackName = MemoryStore.getUserName(c).ifBlank { "Your Name" }
        return JSONObject()
            .put("name", sp.getString("name", "")?.ifBlank { fallbackName } ?: fallbackName)
            .put("role", sp.getString("role", "")?.ifBlank { "Android / Software Developer" } ?: "Android / Software Developer")
            .put("skills", sp.getString("skills", "")?.ifBlank { "Kotlin, Python, Git, SQL, Problem Solving" } ?: "Kotlin, Python, Git, SQL, Problem Solving")
            .put("exp", sp.getString("exp", "")?.ifBlank { "Fresher" } ?: "Fresher")
            .put("city", sp.getString("city", "")?.ifBlank { "India" } ?: "India")
            .put("phone", sp.getString("phone", "") ?: "")
            .put("email", sp.getString("email", "") ?: "")
    }

    fun resumeTemplate(p: JSONObject): String {
        val nm = p.optString("name", "Your Name")
        val role = p.optString("role", "Developer")
        val skills = p.optString("skills", "Kotlin, Python, Git")
        val exp = p.optString("exp", "Fresher")
        val city = p.optString("city", "India")
        val phone = p.optString("phone").ifBlank { "+91-XXXXXXXXXX" }
        val email = p.optString("email").ifBlank { "your.email@example.com" }
        return """
$nm
$role | $city
Phone: $phone | Email: $email

SUMMARY
Motivated $role ($exp) skilled in $skills. Passionate about building reliable, user-friendly applications and solving real problems quickly.

KEY SKILLS
• $skills
• Debugging, Version Control (Git/GitHub), Team Collaboration

EXPERIENCE / PROJECTS
• Project 1: Sarvesh — Offline-First Android AI Assistant
  - Built voice commands, scheduled repeating tasks, smart notifications, and local on-device AI integration in Kotlin.
• Project 2: [Apna dusra project + measurable result likho]

EDUCATION
• [Degree / Branch] — [College Name] ([Year])

ACHIEVEMENTS
• [Hackathon / Certification / GitHub link]
        """.trimIndent()
    }

    fun coverLetter(p: JSONObject, targetCompany: String = "[Company Name]"): String {
        val nm = p.optString("name", "Your Name")
        val role = p.optString("role", "Developer")
        val skills = p.optString("skills", "Kotlin, Python, Git")
        val exp = p.optString("exp", "Fresher")
        val email = p.optString("email").ifBlank { "your.email@example.com" }
        val phone = p.optString("phone").ifBlank { "+91-XXXXXXXXXX" }
        return """
Subject: Application for $role — $nm

Dear Hiring Manager,

I am excited to apply for the $role position at $targetCompany. With experience level ($exp) and hands-on skills in $skills, I enjoy turning ideas into dependable working products.

Recently, I built Sarvesh, an offline-first Android assistant featuring voice automation, local task scheduling, smart messaging, and on-device AI support. I am confident I can bring strong ownership, fast learning, and practical problem-solving to your team.

I have attached my resume and would welcome the chance to discuss how I can contribute to $targetCompany.

Best regards,
$nm
$phone | $email
        """.trimIndent()
    }

    fun hrColdMessage(p: JSONObject): String {
        val nm = p.optString("name", "Your Name")
        val role = p.optString("role", "Developer")
        val skills = p.optString("skills", "Kotlin, Python")
        val exp = p.optString("exp", "Fresher")
        val city = p.optString("city", "India")
        return "Hello Sir/Ma'am, I'm $nm ($exp, $city). I'm looking for a $role opportunity. My core skills are $skills. I've built practical projects (including an offline Android AI assistant). Could you please share if there are any open roles? Happy to send my resume. Thank you!"
    }

    fun interviewPrep(role: String): String = """
Interview Prep — $role (Offline Guide):

1. Tell me about yourself:
   Formula: Present role/study → 1 best project (Sarvesh) → Key skills → Why this role.

2. Explain your best project:
   - Problem: Internet/API ke bina phone assistant chalana.
   - Solution: Offline parser, scheduler, Android Accessibility, local LLM (`llama.cpp`).
   - Result: Works reliably in airplane mode with privacy & fast responses.

3. Common HR questions:
   • Why should we hire you? (Focus on ownership, fast learning, real working code.)
   • Biggest weakness? (Share a real habit + how you're actively fixing it.)
   • Expected salary? (Research market range; stay polite & flexible for growth.)

4. Common Tech rounds:
   • OOP (Encapsulation, Inheritance, Polymorphism, Abstraction)
   • Git workflow (branch, commit, PR, merge conflict)
   • SQL basics (JOIN, GROUP BY, Prepared Statements)
   • Core DSA (Arrays, HashMap, Two Pointers, Recursion)
    """.trimIndent()
}
