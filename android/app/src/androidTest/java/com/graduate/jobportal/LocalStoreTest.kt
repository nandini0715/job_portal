package com.graduate.jobportal

import android.content.Context
import android.content.pm.PackageManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class LocalStoreTest {
    private lateinit var context: Context
    private lateinit var store: LocalStore
    private lateinit var databaseName: String
    private fun json(vararg pairs: Pair<String, Any>) = JSONObject().apply { pairs.forEach { put(it.first, it.second) } }
    @Before fun setup() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        databaseName = "test-${UUID.randomUUID()}.db"
        store = LocalStore(context, databaseName)
    }
    @After fun cleanup() { store.close(); context.deleteDatabase(databaseName) }
    private fun login(role: String): JSONObject {
        val r = store.execute("/auth/login", "POST", json("email" to "$role@demo.local", "password" to "DemoPass123!"))
        store.token = r.getString("token"); return r.getJSONObject("user")
    }
    private fun reject(code: Int, block: () -> Unit) {
        try { block(); fail("Expected StoreException $code") } catch (e: StoreException) { assertEquals(e.message, code, e.status) }
    }
    private fun fields() = json("title" to "Graduate Designer", "description" to "Design accessible screens with mentoring.", "skills" to "Design", "location" to "Pune", "category" to "Design", "job_type" to "Full-time", "company" to "Test Company", "employer_id" to 2, "company_about" to "Fictional company", "eligibility" to "Final-year or graduate")
    private fun post(): Int { login("employer"); return store.execute("/employer/jobs", "POST", fields()).getJSONObject("job").getInt("id") }
    private fun approve(id: Int) { login("admin"); store.execute("/admin/jobs/$id", "PATCH", json("status" to "approved")) }
    private fun apply(id: Int): Int {
        login("graduate")
        store.execute("/me", "PUT", json("education" to "BSc", "skills" to "Design"))
        store.execute("/me/resume", "POST", pdf = "%PDF-1.4 Local test".toByteArray())
        return store.execute("/jobs/$id/apply", "POST", json("consent" to true, "introduction" to "Ready to learn", "availability" to "Immediately")).getJSONObject("application").getInt("id")
    }
    @Test fun completeRecruitmentJourneyWithoutNetwork() {
        val id = post()
        login("graduate"); assertEquals(0, store.execute("/jobs?category=Design").getJSONArray("jobs").length())
        approve(id)
        login("graduate")
        assertEquals(id, store.execute("/jobs?category=Design&location=Pune&job_type=Full-time&q=Designer").getJSONArray("jobs").getJSONObject(0).getInt("id"))
        val aid = apply(id)
        assertEquals("Submitted", store.execute("/applications").getJSONArray("applications").getJSONObject(0).getString("status"))
        reject(409) { store.execute("/jobs/$id/apply", "POST", json("consent" to true)) }
        login("employer")
        reject(409) { store.execute("/applications/$aid", "PATCH", json("status" to "Selected")) }
        for (status in listOf("Under Review", "Shortlisted", "Selected")) {
            login("employer"); store.execute("/applications/$aid", "PATCH", json("status" to status))
            login("graduate"); assertEquals(status, store.execute("/applications").getJSONArray("applications").getJSONObject(0).getString("status"))
        }
        reject(409) { store.execute("/applications/$aid/withdraw", "POST") }
        login("employer")
        reject(409) { store.execute("/applications/$aid", "PATCH", json("status" to "Rejected")) }
        store.execute("/employer/jobs/$id/status", "PATCH", json("action" to "close"))
        assertEquals(1, store.execute("/applications?job_id=$id").getJSONArray("applications").length())
        login("graduate"); assertEquals(0, store.execute("/jobs?category=Design").getJSONArray("jobs").length())
        val permissions = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()
        assertFalse(permissions.contains("android.permission.INTERNET"))
    }
    @Test fun adminCreateEditDeleteAndApplicationManagement() {
        login("admin")
        val id = store.execute("/admin/jobs", "POST", fields()).getJSONObject("job").getInt("id")
        store.execute("/jobs/$id", "PUT", fields().put("title", "Updated Designer"))
        approve(id)
        val aid = apply(id)
        store.execute("/saved-jobs/$id", "PUT")
        login("admin")
        assertEquals(1, store.execute("/applications?job_id=$id").getJSONArray("applications").length())
        reject(403) { store.execute("/applications/$aid", "PATCH", json("status" to "Under Review")) }
        store.execute("/applications/$aid", "DELETE")
        assertEquals(0, store.execute("/applications").getJSONArray("applications").length())
        apply(id)
        login("admin"); store.execute("/admin/jobs/$id", "DELETE")
        assertEquals(0, store.execute("/applications").getJSONArray("applications").length())
        login("graduate"); assertEquals(0, store.execute("/saved-jobs").getJSONArray("jobs").length())
        reject(404) { store.execute("/jobs/$id") }
    }
    @Test fun registrationProfilesPermissionsAndPasswords() {
        reject(400) { store.execute("/auth/register", "POST", json("name" to "Invalid", "email" to "new@test.com", "password" to "password123", "role" to "admin")) }
        val result = store.execute("/auth/register", "POST", json("name" to "New employer", "email" to "new@test.com", "password" to "password123", "role" to "employer", "company" to "New Company"))
        store.token = result.getString("token")
        reject(409) { store.execute("/employer/jobs", "POST", fields()) }
        assertTrue(store.execute("/me", "PUT", json("location" to "Mumbai", "company_about" to "We build things")).getJSONObject("user").getBoolean("profile_complete"))
        reject(403) { store.execute("/jobs/1", "PUT", fields()) }
        reject(403) { store.execute("/admin/jobs/1", "DELETE") }
        reject(403) { store.execute("/admin/overview") }
        reject(403) { store.execute("/saved-jobs/1", "PUT") }
        reject(401) { store.execute("/auth/login", "POST", json("email" to "new@test.com", "password" to "wrong")) }
        assertTrue(Passwords.verify("password123", Passwords.hash("password123")))
        assertFalse(Passwords.verify("wrong", Passwords.hash("password123")))
    }
    @Test fun resumeAndConsentGatesAndPrivateDownload() {
        val id = post(); approve(id); login("graduate")
        reject(400) { store.execute("/jobs/$id/apply", "POST", json("consent" to true)) }
        reject(400) { store.execute("/me/resume", "POST", pdf = "not a pdf".toByteArray()) }
        store.execute("/me/resume", "POST", pdf = "%PDF-1.4 Test".toByteArray())
        reject(400) { store.execute("/jobs/$id/apply", "POST") }
        login("employer"); reject(403) { store.download("/users/1/resume") }
        apply(id); login("employer"); assertTrue(String(store.download("/users/1/resume")).startsWith("%PDF-"))
    }
    @Test fun withdrawalAndDisabledEmployer() {
        val id = post(); approve(id); val aid = apply(id)
        store.execute("/saved-jobs/$id", "PUT")
        store.execute("/applications/$aid/withdraw", "POST")
        reject(409) { store.execute("/jobs/$id/apply", "POST", json("consent" to true)) }
        login("employer"); reject(409) { store.execute("/applications/$aid", "PATCH", json("status" to "Under Review")) }
        login("admin"); store.execute("/admin/users/2", "PATCH", json("active" to false))
        login("graduate"); assertEquals(0, store.execute("/jobs").getJSONArray("jobs").length())
        assertFalse(store.execute("/saved-jobs").getJSONArray("jobs").getJSONObject(0).getBoolean("available"))
        reject(401) { login("employer") }
    }
    @Test fun persistenceLogoutAndExpiry() {
        login("graduate"); store.execute("/saved-jobs/1", "PUT"); val token = store.token
        store.close(); store = LocalStore(context, databaseName); store.token = token
        assertEquals(1, store.execute("/saved-jobs").getJSONArray("jobs").length())
        store.execute("/auth/logout", "POST"); reject(401) { store.execute("/me") }
        login("graduate")
        PortalDatabase(context, databaseName).use { it.writableDatabase.execSQL("UPDATE sessions SET expires_at=0") }
        reject(401) { store.execute("/me") }
    }
    @Test fun editReapprovalAndExpiredDeadline() {
        val id = post(); approve(id); login("employer")
        store.execute("/jobs/$id", "PUT", fields().put("title", "Edited"))
        login("graduate"); assertEquals(0, store.execute("/jobs?category=Design").getJSONArray("jobs").length())
        approve(id)
        PortalDatabase(context, databaseName).use { it.writableDatabase.execSQL("UPDATE jobs SET deadline='2000-01-01' WHERE id=?", arrayOf(id)) }
        login("graduate"); assertEquals(0, store.execute("/jobs?category=Design").getJSONArray("jobs").length())
        login("employer"); reject(400) { store.execute("/jobs/$id", "PUT", fields().put("deadline", "2000-01-01")) }
    }
}
