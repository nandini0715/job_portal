package com.graduate.jobportal

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import java.time.Instant

/** Fictional content, inserted once at database creation or version 2 upgrade. */
internal object DemoJobs {
    private data class Role(val title: String, val category: String, val location: String,
        val type: String, val salary: String, val skills: String, val summary: String,
        val responsibilities: String, val eligibility: String)
    private val roles = listOf(
        Role("Junior Web Developer", "Information Technology", "Mumbai", "Full-time", "3–4.5 lakh / year", "HTML, CSS, JavaScript, Git", "Build accessible websites with a development mentor.", "Turn designs into responsive pages; fix bugs; review code; document and test changes.", "CS graduate or equivalent with basic JavaScript and a small web project."),
        Role("Data Analyst Intern", "Information Technology", "Remote", "Internship", "12,000–18,000 / month", "SQL, Excel, Data analysis", "Turn sample business data into clear reports.", "Clean spreadsheets; write SQL queries; check data quality; prepare weekly dashboards.", "Final-year student or graduate with spreadsheet skills and basic SQL."),
        Role("Junior Accounts Assistant", "Finance", "Mumbai", "Full-time", "2.4–3.2 lakh / year", "Accounting, Excel, Bookkeeping", "Support accurate records and everyday accounting.", "Record invoices; reconcile statements; maintain expense sheets; prepare reports under supervision.", "B.Com, BBA Finance or equivalent graduate with basic accounting skills."),
        Role("Finance Operations Intern", "Finance", "Pune", "Internship", "10,000–15,000 / month", "Excel, Reconciliation, Attention to detail", "Learn how finance teams check transactions.", "Check invoice details; maintain payment trackers; flag discrepancies; organize supporting documents.", "Final-year commerce or finance student comfortable with spreadsheets."),
        Role("Digital Marketing Associate", "Marketing", "Mumbai", "Full-time", "2.8–4 lakh / year", "SEO, Content writing, Analytics", "Plan digital campaigns and understand their performance.", "Research keywords; draft copy; maintain a content calendar; summarize campaign metrics.", "Graduate from any discipline with strong writing skills and an interest in marketing."),
        Role("Social Media Intern", "Marketing", "Remote", "Part-time", "8,000–12,000 / month", "Copywriting, Canva, Social media", "Create engaging content and learn brand communication.", "Draft posts; prepare visuals; organize content; report engagement trends to a mentor.", "Student or fresh graduate with clear writing and two sample posts or designs."),
        Role("Junior UI Designer", "Design", "Pune", "Full-time", "3–4.2 lakh / year", "Figma, Wireframing, Accessibility", "Design accessible screens for mobile and web products.", "Create wireframes; build components; prepare prototypes; refine layouts after developer feedback.", "Fresh graduate with a small portfolio and familiarity with Figma, typography and spacing."),
        Role("Graphic Design Intern", "Design", "Mumbai", "Internship", "10,000–16,000 / month", "Canva, Typography, Visual design", "Develop visual assets for campaigns and communications.", "Design graphics; resize artwork; maintain consistent colors and typography; organize source files.", "Student or graduate with three sample designs and basic design-tool knowledge."),
        Role("Customer Support Associate", "Customer Support", "Mumbai", "Full-time", "2.4–3.4 lakh / year", "Communication, Email support, Problem solving", "Help customers understand a product and resolve questions.", "Respond to sample tickets; document issues; follow support guides; escalate complex cases.", "Graduate with clear English or Hindi communication and basic computer skills."),
        Role("Customer Success Intern", "Customer Support", "Pune", "Internship", "10,000–15,000 / month", "Listening, Documentation, Spreadsheets", "Support customer onboarding and helpful follow-ups.", "Prepare checklists; update help articles; summarize feedback; maintain follow-up trackers.", "Student or fresh graduate with patience, organization and an interest in helping people."),
        Role("HR Operations Assistant", "Other", "Mumbai", "Full-time", "2.5–3.5 lakh / year", "Organization, Excel, Communication", "Support recruitment administration and employee onboarding.", "Maintain candidate trackers; coordinate interview schedules; prepare checklists; organize records.", "Graduate from any discipline with professional communication and spreadsheet skills."),
        Role("Business Operations Intern", "Other", "Remote", "Internship", "12,000–18,000 / month", "Research, Documentation, Excel", "Learn how teams plan tasks and improve processes.", "Research vendors; update trackers; write process notes; prepare weekly progress summaries.", "Student or graduate who enjoys organizing work and solving practical problems.")
    )

    fun insert(db: SQLiteDatabase) {
        // Never replace an account or reactivate a disabled employer.
        val employerId = db.rawQuery("SELECT id FROM users WHERE email=? AND role='employer'",
            arrayOf("employer@demo.local")).use { if (it.moveToFirst()) it.getLong(0) else return }
        for (role in roles) {
            val exists = db.rawQuery("SELECT 1 FROM jobs WHERE employer_id=? AND title=?",
                arrayOf(employerId.toString(), role.title)).use { it.moveToFirst() }
            if (exists) continue
            db.insertOrThrow("jobs", null, ContentValues().apply {
                put("employer_id", employerId)
                put("title", role.title); put("category", role.category)
                put("location", role.location); put("job_type", role.type)
                put("salary", "Sample: ₹" + role.salary); put("skills", role.skills)
                put("company", "Demo NovaTech")
                put("company_about", "Demo NovaTech is a fictional company used for this college project. Its sample departments cover technology, finance, marketing, design, support and operations. These are not real vacancies or salary offers.")
                put("role_highlights", role.summary)
                put("description", "SAMPLE VACANCY — college demonstration only.\n\n" + role.summary +
                    "\n\nWhat you will do\n" + role.responsibilities +
                    "\n\nWhat you will learn\nWork with a mentor, receive feedback and practise teamwork. Salary figures are illustrative." +
                    "\n\nUse this listing to practise saving jobs and submitting an application within the app.")
                put("eligibility", role.eligibility)
                put("deadline", ""); put("status", "approved")
                put("created_at", Instant.now().toString())
            })
        }
    }
}
