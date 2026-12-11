package com.graduate.jobportal

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

class StoreException(val status: Int, message: String) : Exception(message)

/** Local command dispatcher lets existing screens reuse their data shapes. Paths are NOT HTTP requests. */
class LocalStore(context: Context, databaseName: String = "graduate_portal.db") : AutoCloseable {
    private val helper = PortalDatabase(context.applicationContext, databaseName)
    @Volatile var token = ""
    private val db: SQLiteDatabase get() = helper.writableDatabase
    companion object {
        val CATEGORIES = arrayOf("Information Technology", "Finance", "Marketing", "Design", "Customer Support", "Other")
        private val next = mapOf("Submitted" to listOf("Under Review", "Rejected"), "Under Review" to listOf("Shortlisted", "Rejected"), "Shortlisted" to listOf("Selected", "Rejected"))
    }
    private fun fail(message: String, code: Int = 400): Nothing = throw StoreException(code, message)
    private fun field(data: JSONObject, key: String, limit: Int = 500, required: Boolean = true): String {
        val raw = data.opt(key)
        if (raw != null && raw !is String) fail("$key must be text.")
        val value = (raw as? String ?: "").trim()
        if (required && value.isBlank()) fail("$key is required.")
        if (value.length > limit) fail("$key must be at most $limit characters.")
        return value
    }
    private fun rows(sql: String, vararg args: Any): List<JSONObject> = db.rawQuery(sql, args.map { it.toString() }.toTypedArray()).use { cursor ->
        buildList {
            while (cursor.moveToNext()) add(JSONObject().apply {
                for (i in 0 until cursor.columnCount) put(cursor.getColumnName(i), when (cursor.getType(i)) {
                    Cursor.FIELD_TYPE_NULL -> JSONObject.NULL
                    Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(i)
                    else -> cursor.getString(i)
                })
            })
        }
    }
    private fun row(sql: String, vararg args: Any) = rows(sql, *args).firstOrNull() ?: fail("Record not found.", 404)
    private fun values(data: JSONObject) = ContentValues().apply {
        data.keys().forEach { key -> when (val value = data.get(key)) {
            is Boolean -> put(key, if (value) 1 else 0)
            is Int -> put(key, value)
            is Long -> put(key, value)
            else -> put(key, value.toString())
        } }
    }
    private fun hashToken(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }
    private fun user(id: Int): JSONObject {
        val u = row("""SELECT u.id,u.name,u.email,u.role,u.active,u.location,u.company,u.company_about,
            COALESCE(p.education,'') education,COALESCE(p.skills,'') skills,
            CASE WHEN p.resume IS NULL THEN 0 ELSE 1 END has_resume
            FROM users u LEFT JOIN student_profile p ON p.user_id=u.id WHERE u.id=?""", id)
        u.put("active", u.getInt("active") == 1).put("has_resume", u.getInt("has_resume") == 1)
        val complete = when (u.getString("role")) {
            "graduate" -> u.getString("education").isNotBlank() && u.getString("skills").isNotBlank() && u.getBoolean("has_resume")
            "employer" -> listOf("company", "location", "company_about").all { u.getString(it).isNotBlank() }
            else -> true
        }
        return u.put("profile_complete", complete)
    }
    private fun authenticated(): JSONObject {
        val s = rows("SELECT user_id FROM sessions WHERE token_hash=? AND expires_at>?", hashToken(token), System.currentTimeMillis()).firstOrNull() ?: fail("Session expired. Please sign in again.", 401)
        val u = user(s.getInt("user_id"))
        if (!u.getBoolean("active")) fail("Account disabled.", 401)
        return u
    }
    private fun requireRole(u: JSONObject, vararg roles: String) { if (u.getString("role") !in roles) fail("You do not have permission for this action.", 403) }
    private fun job(id: Int): JSONObject {
        val j = row("SELECT * FROM jobs WHERE id=?", id)
        val owner = user(j.getInt("employer_id"))
        val expired = j.getString("deadline").let { it.isNotBlank() && LocalDate.parse(it).isBefore(LocalDate.now(ZoneOffset.UTC)) }
        val lifecycle = when (j.getString("status")) {
            "pending" -> "Pending Approval"
            "approved" -> if (expired) "Expired" else if (!owner.getBoolean("active")) "Inactive" else "Active"
            "closed" -> "Closed"
            else -> "Rejected"
        }
        return j.put("lifecycle", lifecycle).put("available", lifecycle == "Active").put("company_location", owner.getString("location"))
    }
    private fun application(id: Int): JSONObject {
        val a = row("SELECT * FROM applications WHERE id=?", id)
        return a.put("job", job(a.getInt("job_id"))).put("graduate", user(a.getInt("graduate_id"))).put("allowed_statuses", JSONArray(next[a.getString("status")] ?: emptyList<String>()))
    }
    private fun owned(u: JSONObject, j: JSONObject) {
        requireRole(u, "employer", "admin")
        if (u.getString("role") != "admin" && j.getInt("employer_id") != u.getInt("id")) fail("This vacancy belongs to another employer.", 403)
    }
    private fun jobValues(data: JSONObject, u: JSONObject): JSONObject {
        val j = JSONObject()
        for ((key, limit) in listOf("title" to 150, "description" to 10000, "skills" to 500, "location" to 120, "job_type" to 30)) j.put(key, field(data, key, limit))
        for ((key, limit) in listOf("salary" to 100, "company_about" to 500, "role_highlights" to 500, "eligibility" to 500, "deadline" to 10)) j.put(key, field(data, key, limit, false))
        val category = field(data, "category", 80, false).ifBlank { "Other" }
        if (category !in CATEGORIES) fail("Choose a valid category.")
        j.put("category", category)
        if (j.getString("job_type") !in listOf("Full-time", "Part-time", "Internship", "Contract")) fail("Choose a valid job type.")
        val deadline = j.getString("deadline")
        if (deadline.isNotBlank()) {
            val date = runCatching { LocalDate.parse(deadline) }.getOrElse { fail("Deadline must be YYYY-MM-DD.") }
            if (date.isBefore(LocalDate.now(ZoneOffset.UTC))) fail("Deadline cannot be in the past.")
        }
        j.put("company", if (u.getString("role") == "admin") field(data, "company", 120) else u.getString("company"))
        return j.put("status", "pending")
    }
    @Synchronized fun execute(path: String, method: String = "GET", data: JSONObject = JSONObject(), pdf: ByteArray? = null): JSONObject {
        val database = db
        database.beginTransaction()
        try {
            val result = dispatch(path, method, data, pdf)
            database.setTransactionSuccessful()
            return result
        } catch (error: SQLiteConstraintException) {
            fail("This email, saved job or application already exists, or the record is still in use.", 409)
        } finally { database.endTransaction() }
    }
    private fun dispatch(path: String, method: String, data: JSONObject, pdf: ByteArray?): JSONObject {
        val uri = Uri.parse("local://portal$path")
        val parts = uri.pathSegments
        val route = uri.path ?: ""
        if (route in listOf("/auth/login", "/auth/register") && method == "POST") {
            val email = field(data, "email", 254).lowercase()
            val password = field(data, "password", 128)
            if (route.endsWith("register")) {
                if (!android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches()) fail("Enter a valid email.")
                if (password.length < 8) fail("Password must contain at least 8 characters.")
                val role = field(data, "role", 20)
                if (role !in listOf("graduate", "employer")) fail("Choose graduate or employer.")
                val id = db.insertOrThrow("users", null, values(JSONObject().put("name", field(data, "name", 120)).put("email", email).put("password_hash", Passwords.hash(password)).put("role", role).put("company", field(data, "company", 120, role == "employer"))))
                if (role == "graduate") db.execSQL("INSERT INTO student_profile(user_id) VALUES(?)", arrayOf(id))
            }
            val record = rows("SELECT id,password_hash,active FROM users WHERE email=?", email).firstOrNull()
            if (record == null || record.getInt("active") != 1 || !Passwords.verify(password, record.getString("password_hash"))) fail("Invalid credentials or disabled account.", 401)
            val fresh = UUID.randomUUID().toString() + UUID.randomUUID().toString()
            db.delete("sessions", "expires_at<=?", arrayOf(System.currentTimeMillis().toString()))
            db.execSQL("INSERT INTO sessions(token_hash,user_id,expires_at) VALUES(?,?,?)", arrayOf(hashToken(fresh), record.getInt("id"), System.currentTimeMillis() + 43200000L))
            return JSONObject().put("token", fresh).put("user", user(record.getInt("id")))
        }
        if (route == "/jobs" && method == "GET") {
            val list = rows("SELECT id FROM jobs ORDER BY id DESC").map { job(it.getInt("id")) }.filter { j ->
                j.getBoolean("available") && listOf("location", "skills", "job_type", "category").all { key ->
                    val value = uri.getQueryParameter(key).orEmpty()
                    value.isBlank() || if (key in listOf("category", "job_type")) j.getString(key).equals(value, true) else j.getString(key).contains(value, true)
                } && uri.getQueryParameter("q").orEmpty().let { it.isBlank() || j.getString("title").contains(it, true) || j.getString("skills").contains(it, true) }
            }
            return JSONObject().put("jobs", JSONArray(list))
        }
        // Public detail reads expose only active, approved vacancies.
        if (parts.size == 2 && parts[0] == "jobs" && method == "GET") {
            val jid = parts[1].toIntOrNull() ?: fail("Invalid record ID.")
            val listing = job(jid)
            if (listing.getBoolean("available")) return JSONObject().put("job", listing)
            if (token.isBlank()) fail("Vacancy unavailable.", 404)
            // Signed-in owners / applicants retain access through the checks below.
        }
        val u = authenticated(); val uid = u.getInt("id"); val role = u.getString("role")
        fun id(index: Int = 1) = parts.getOrNull(index)?.toIntOrNull() ?: fail("Invalid record ID.")
        fun resultJob(jid: Int) = JSONObject().put("job", job(jid))
        if (route == "/auth/logout" && method == "POST") {
            db.delete("sessions", "token_hash=?", arrayOf(hashToken(token))); return JSONObject().put("ok", true)
        }
        if (route == "/me") {
            if (method == "PUT") {
                val edit = JSONObject()
                for ((key, limit) in listOf("name" to 120, "location" to 120, "company" to 120, "company_about" to 500)) if (data.has(key)) {
                    if (key.startsWith("company") && role != "employer") fail("Only employers can edit company details.", 403)
                    edit.put(key, field(data, key, limit, key == "name" || key == "company"))
                }
                if (edit.length() > 0) db.update("users", values(edit), "id=?", arrayOf(uid.toString()))
                val profile = JSONObject()
                for (key in listOf("education", "skills")) if (data.has(key)) { requireRole(u, "graduate"); profile.put(key, field(data, key, 500, false)) }
                if (profile.length() > 0) db.update("student_profile", values(profile), "user_id=?", arrayOf(uid.toString()))
            } else if (method != "GET") fail("Unsupported action.")
            return JSONObject().put("user", user(uid))
        }
        if (route == "/me/resume" && method == "POST") {
            requireRole(u, "graduate")
            if (pdf == null || pdf.size > 5 * 1024 * 1024 || !pdf.take(5).toByteArray().contentEquals("%PDF-".toByteArray())) fail("Choose a PDF smaller than 5 MB.")
            db.update("student_profile", ContentValues().apply { put("resume", pdf) }, "user_id=?", arrayOf(uid.toString()))
            return JSONObject().put("user", user(uid))
        }
        if (parts.size == 2 && parts[0] == "jobs" && method == "GET") {
            val j = job(id())
            val known = rows("SELECT id FROM applications WHERE job_id=? AND graduate_id=?", id(), uid).isNotEmpty() || rows("SELECT job_id FROM saved_jobs WHERE job_id=? AND graduate_id=?", id(), uid).isNotEmpty()
            if (!j.getBoolean("available") && role != "admin" && j.getInt("employer_id") != uid && !known) fail("Vacancy unavailable.", 404)
            return JSONObject().put("job", j)
        }
        if (route == "/saved-jobs" && method == "GET") {
            requireRole(u, "graduate")
            return JSONObject().put("jobs", JSONArray(rows("SELECT job_id FROM saved_jobs WHERE graduate_id=? ORDER BY job_id DESC", uid).map { job(it.getInt("job_id")) }))
        }
        if (parts.size == 2 && parts[0] == "saved-jobs" && method in listOf("PUT", "DELETE")) {
            requireRole(u, "graduate"); val j = job(id())
            if (method == "DELETE") db.delete("saved_jobs", "graduate_id=? AND job_id=?", arrayOf(uid.toString(), id().toString()))
            else {
                if (!j.getBoolean("available")) fail("Vacancy unavailable.", 409)
                db.execSQL("INSERT OR IGNORE INTO saved_jobs(graduate_id,job_id) VALUES(?,?)", arrayOf(uid, id()))
            }
            return JSONObject().put("saved", method == "PUT")
        }
        if (route in listOf("/employer/jobs", "/admin/jobs") && method == "POST") {
            if (route.startsWith("/admin")) requireRole(u, "admin") else requireRole(u, "employer")
            if (!u.getBoolean("profile_complete")) fail("Complete your company profile first.", 409)
            val ownerId = if (role == "admin") data.optInt("employer_id", -1) else uid
            val owner = user(ownerId)
            if (owner.getString("role") != "employer" || !owner.getBoolean("active")) fail("Choose an active employer to receive applications.")
            val j = jobValues(data, u).put("employer_id", ownerId).put("created_at", Instant.now().toString())
            return resultJob(db.insertOrThrow("jobs", null, values(j)).toInt())
        }
        if (route == "/employer/jobs" && method == "GET") {
            requireRole(u, "employer")
            return JSONObject().put("jobs", JSONArray(rows("SELECT id FROM jobs WHERE employer_id=? ORDER BY id DESC", uid).map { job(it.getInt("id")) }))
        }
        if (parts.size == 2 && parts[0] == "jobs" && method == "PUT") {
            val j = job(id()); owned(u, j)
            if (!u.getBoolean("profile_complete")) fail("Complete your company profile first.", 409)
            db.update("jobs", values(jobValues(data, u)), "id=?", arrayOf(id().toString()))
            return resultJob(id())
        }
        if (parts.size == 4 && parts.take(2) == listOf("employer", "jobs") && parts[3] == "status" && method == "PATCH") {
            requireRole(u, "employer"); val j = job(id(2)); owned(u, j)
            val action = field(data, "action", 20)
            val state = if (action == "close") "closed" else if (action == "reopen" && j.getString("status") == "closed") {
                if (!u.getBoolean("profile_complete")) fail("Complete your company profile first.", 409)
                if (j.getString("deadline").let { it.isNotBlank() && LocalDate.parse(it).isBefore(LocalDate.now(ZoneOffset.UTC)) }) fail("Edit the expired deadline first.", 409)
                "pending"
            } else fail("Choose close or reopen a closed vacancy.")
            db.execSQL("UPDATE jobs SET status=? WHERE id=?", arrayOf(state, id(2))); return resultJob(id(2))
        }
        if (parts.size == 3 && parts[0] == "jobs" && parts[2] == "apply" && method == "POST") {
            requireRole(u, "graduate")
            if (!job(id()).getBoolean("available")) fail("Vacancy is not accepting applications.", 409)
            if (!u.getBoolean("profile_complete")) fail("Complete education, skills and PDF resume first.")
            if (data.opt("consent") != true) fail("Confirm consent before applying.")
            val a = JSONObject().put("job_id", id()).put("graduate_id", uid).put("introduction", field(data, "introduction", 1000, false)).put("availability", field(data, "availability", 120, false)).put("created_at", Instant.now().toString())
            return JSONObject().put("application", application(db.insertOrThrow("applications", null, values(a)).toInt()))
        }
        if (route == "/applications" && method == "GET") {
            val list = rows("SELECT a.id,a.graduate_id,j.employer_id,a.job_id FROM applications a JOIN jobs j ON j.id=a.job_id ORDER BY a.id DESC")
                .filter { (role == "admin" || (role == "graduate" && it.getInt("graduate_id") == uid) || (role == "employer" && it.getInt("employer_id") == uid)) && (uri.getQueryParameter("job_id") == null || it.getInt("job_id").toString() == uri.getQueryParameter("job_id")) }
            return JSONObject().put("applications", JSONArray(list.map { application(it.getInt("id")) }))
        }
        if (parts.firstOrNull() == "applications" && parts.size in 2..3) {
            val a = application(id())
            if (parts.size == 3 && parts[2] == "withdraw" && method == "POST") {
                requireRole(u, "graduate")
                if (a.getInt("graduate_id") != uid) fail("This application belongs to another graduate.", 403)
                if (!next.containsKey(a.getString("status"))) fail("Only active applications can be withdrawn.", 409)
                db.execSQL("UPDATE applications SET status='Withdrawn' WHERE id=?", arrayOf(id()))
            } else if (parts.size == 2 && method == "PATCH") {
                requireRole(u, "employer"); owned(u, a.getJSONObject("job"))
                val state = field(data, "status", 30)
                if (state !in (next[a.getString("status")] ?: emptyList())) fail("Invalid status transition. Final statuses cannot change.", 409)
                db.execSQL("UPDATE applications SET status=? WHERE id=?", arrayOf(state, id()))
            } else if (parts.size == 2 && method == "DELETE") {
                requireRole(u, "admin"); db.delete("applications", "id=?", arrayOf(id().toString())); return JSONObject().put("deleted", true)
            } else fail("Unsupported action.")
            return JSONObject().put("application", application(id()))
        }
        if (parts.firstOrNull() == "admin") {
            requireRole(u, "admin")
            if (route == "/admin/overview" && method == "GET") {
                val users = rows("SELECT id FROM users ORDER BY id").map { user(it.getInt("id")) }
                val jobs = rows("SELECT id FROM jobs ORDER BY id DESC").map { job(it.getInt("id")) }
                return JSONObject().put("users", JSONArray(users)).put("jobs", JSONArray(jobs)).put("graduates", users.count { it.getString("role") == "graduate" }).put("employers", users.count { it.getString("role") == "employer" }).put("pending", jobs.count { it.getString("status") == "pending" }).put("applications", row("SELECT COUNT(*) count FROM applications").getInt("count"))
            }
            if (parts.size == 3 && parts[1] == "users" && method == "PATCH") {
                if (user(id(2)).getString("role") == "admin") fail("Administrator accounts cannot be disabled.", 403)
                if (data.opt("active") !is Boolean) fail("Choose active or disabled.")
                db.execSQL("UPDATE users SET active=? WHERE id=?", arrayOf(if (data.getBoolean("active")) 1 else 0, id(2)))
                if (!data.getBoolean("active")) db.delete("sessions", "user_id=?", arrayOf(id(2).toString()))
                return JSONObject().put("user", user(id(2)))
            }
            if (parts.size == 3 && parts[1] == "jobs") {
                val j = job(id(2))
                if (method == "DELETE") { db.delete("jobs", "id=?", arrayOf(id(2).toString())); return JSONObject().put("deleted", true) }
                if (method == "PATCH") {
                    val state = field(data, "status", 20)
                    if (state !in listOf("pending", "approved", "rejected", "closed")) fail("Invalid listing status.")
                    if (state in listOf("approved", "rejected") && j.getString("status") != "pending") fail("Only pending listings can be approved or rejected.", 409)
                    if (state == "approved" && (!user(j.getInt("employer_id")).getBoolean("active") || j.getString("deadline").let { it.isNotBlank() && LocalDate.parse(it).isBefore(LocalDate.now(ZoneOffset.UTC)) })) fail("Cannot approve an expired listing or disabled employer.", 409)
                    db.execSQL("UPDATE jobs SET status=? WHERE id=?", arrayOf(state, id(2))); return resultJob(id(2))
                }
            }
        }
        fail("Unsupported action.", 404)
    }
    @Synchronized fun download(path: String): ByteArray {
        val match = Regex("/users/(\\d+)/resume").matchEntire(path) ?: fail("Invalid resume.")
        val id = match.groupValues[1].toInt(); val u = authenticated()
        val allowed = u.getInt("id") == id || u.getString("role") == "admin" || (u.getString("role") == "employer" && rows("SELECT a.id FROM applications a JOIN jobs j ON j.id=a.job_id WHERE a.graduate_id=? AND j.employer_id=?", id, u.getInt("id")).isNotEmpty())
        if (!allowed) fail("You cannot access this resume.", 403)
        return db.rawQuery("SELECT resume FROM student_profile WHERE user_id=?", arrayOf(id.toString())).use { c ->
            if (!c.moveToFirst() || c.isNull(0)) fail("No resume uploaded.", 404)
            c.getBlob(0)
        }
    }
    @Synchronized override fun close() { helper.close() }
}
