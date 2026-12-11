package com.graduate.jobportal

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Base64
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** The device is the source of truth. No server or network connection is used. */
class PortalDatabase(context: Context, name: String = "graduate_portal.db") : SQLiteOpenHelper(context, name, null, 2) {
    override fun onConfigure(db: SQLiteDatabase) { db.setForeignKeyConstraintsEnabled(true) }
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("""CREATE TABLE users (
            id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, email TEXT NOT NULL UNIQUE COLLATE NOCASE,
            password_hash TEXT NOT NULL, role TEXT NOT NULL CHECK(role IN ('graduate','employer','admin')),
            active INTEGER NOT NULL DEFAULT 1, location TEXT NOT NULL DEFAULT '',
            company TEXT NOT NULL DEFAULT '', company_about TEXT NOT NULL DEFAULT '')""")
        db.execSQL("""CREATE TABLE student_profile (
            user_id INTEGER PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
            education TEXT NOT NULL DEFAULT '', skills TEXT NOT NULL DEFAULT '', resume BLOB)""")
        db.execSQL("""CREATE TABLE jobs (
            id INTEGER PRIMARY KEY AUTOINCREMENT, employer_id INTEGER NOT NULL REFERENCES users(id),
            title TEXT NOT NULL, description TEXT NOT NULL, skills TEXT NOT NULL, location TEXT NOT NULL,
            category TEXT NOT NULL DEFAULT 'Other', job_type TEXT NOT NULL, salary TEXT NOT NULL DEFAULT '',
            company TEXT NOT NULL, company_about TEXT NOT NULL DEFAULT '', role_highlights TEXT NOT NULL DEFAULT '',
            eligibility TEXT NOT NULL DEFAULT '', deadline TEXT NOT NULL DEFAULT '', status TEXT NOT NULL DEFAULT 'pending',
            created_at TEXT NOT NULL)""")
        db.execSQL("""CREATE TABLE applications (
            id INTEGER PRIMARY KEY AUTOINCREMENT, job_id INTEGER NOT NULL REFERENCES jobs(id) ON DELETE CASCADE,
            graduate_id INTEGER NOT NULL REFERENCES users(id), status TEXT NOT NULL DEFAULT 'Submitted',
            introduction TEXT NOT NULL DEFAULT '', availability TEXT NOT NULL DEFAULT '', created_at TEXT NOT NULL,
            UNIQUE(job_id, graduate_id))""")
        db.execSQL("""CREATE TABLE saved_jobs (
            graduate_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
            job_id INTEGER NOT NULL REFERENCES jobs(id) ON DELETE CASCADE, PRIMARY KEY(graduate_id, job_id))""")
        db.execSQL("""CREATE TABLE sessions (
            token_hash TEXT PRIMARY KEY, user_id INTEGER NOT NULL REFERENCES users(id) ON DELETE CASCADE,
            expires_at INTEGER NOT NULL)""")
        db.execSQL("CREATE INDEX applications_graduate ON applications(graduate_id)")
        db.execSQL("CREATE INDEX jobs_employer ON jobs(employer_id)")
        val hash = Passwords.hash("DemoPass123!")
        for ((role, name) in listOf("graduate" to "Jai Petare", "employer" to "Demo Recruiter", "admin" to "Portal Admin")) {
            db.execSQL("INSERT INTO users(name,email,password_hash,role,location,company,company_about) VALUES(?,?,?,?,?,?,?)",
                arrayOf(name, "$role@demo.local", hash, role, "Mumbai", if (role == "employer") "Demo NovaTech" else "", if (role == "employer") "Fictional technology company for the college demonstration." else ""))
        }
        db.execSQL("INSERT INTO student_profile(user_id,education,skills) VALUES(1,?,?)", arrayOf("B.Sc. Computer Science", "Kotlin, Python, SQL"))
        for ((title, skills, location) in listOf(Triple("Junior Android Developer", "Kotlin, XML", "Mumbai"), Triple("Python Developer Intern", "Python, SQL", "Remote"), Triple("Graduate QA Engineer", "Testing, SQL", "Pune"))) {
            db.execSQL("""INSERT INTO jobs(employer_id,title,description,skills,location,category,job_type,company,company_about,eligibility,status,created_at)
                VALUES(2,?,?,?,?,?,?,?,?,?,'approved',?)""", arrayOf(title, "Fictional entry-level vacancy. Learn with mentors and build practical skills. Fresh graduates are welcome.", skills, location, "Information Technology", if (title.contains("Intern")) "Internship" else "Full-time", "Demo NovaTech", "Fictional technology company for the college demonstration.", "Graduate or final-year student with relevant skills.", java.time.Instant.now().toString()))
        }
        DemoJobs.insert(db)
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Runs once in the SQLiteOpenHelper upgrade transaction, preserving existing data.
        if (oldVersion < 2) DemoJobs.insert(db)
    }
}

internal object Passwords {
    private const val ITERATIONS = 120000
    fun hash(password: String): String {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        return "$ITERATIONS:${Base64.encodeToString(salt, Base64.NO_WRAP)}:${Base64.encodeToString(derive(password, salt, ITERATIONS), Base64.NO_WRAP)}"
    }
    fun verify(password: String, encoded: String): Boolean = runCatching {
        val parts = encoded.split(':')
        java.security.MessageDigest.isEqual(Base64.decode(parts[2], Base64.NO_WRAP), derive(password, Base64.decode(parts[1], Base64.NO_WRAP), parts[0].toInt()))
    }.getOrDefault(false)
    private fun derive(password: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, 256)
        return try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded } finally { spec.clearPassword() }
    }
}
