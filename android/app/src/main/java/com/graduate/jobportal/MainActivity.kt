package com.graduate.jobportal

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.WindowInsets
import android.widget.*
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private val store by lazy { LocalStore(this) }
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var content: LinearLayout
    private lateinit var navigation: LinearLayout
    private lateinit var progress: ProgressBar
    private lateinit var account: Button
    private var user: JSONObject? = null
    private var busy = false
    private var page = ""
    private var pendingResumeUser = 0
    private val savedIds = mutableSetOf<Int>()
    private val appliedIds = mutableSetOf<Int>()
    private var lastQuery = ""
    private var lastLocation = ""
    private var lastKind = "All types"
    private var lastCategory = "All categories"
    private var applicationFilter = "All statuses"
    private var draftJob: JSONObject? = null
    private var draftIntroduction = ""
    private var draftAvailability = "Immediately"
    private var applyStep = 0
    private val ink = Color.rgb(25, 30, 49)
    private val blue = Color.rgb(24, 53, 112)
    private val session by lazy { SessionStore(this) }
    private var onboarding = false
    private var selectedJob: JSONObject? = null
    private var detailOrigin = "jobs"
    private var jobDraft: JSONObject? = null
    private var jobEditingId = 0
    private var profileDraft: JSONObject? = null
    private var captureForm: (() -> Unit)? = null
    private var applicantJobId = 0
    private var adminFilter = "all"
    private var employerPosting = false
    private var resumeWorkflow = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        findViewById<View>(R.id.root).setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.systemWindowInsetTop
            view.setPadding(0, bars, 0, insets.systemWindowInsetBottom)
            insets
        }
        content = findViewById(R.id.content)
        navigation = findViewById(R.id.navigation)
        progress = findViewById(R.id.progress)
        account = findViewById(R.id.account)
        account.isAllCaps = false
        account.stateListAnimator = null
        account.background = rounded(Color.WHITE, 12, Color.rgb(219, 230, 245))
        account.setTextColor(blue)
        // Restore an encrypted session for this device’s SQLite database.
        account.setOnClickListener {
            if (busy) return@setOnClickListener
            if (page == "apply") { cancelApplication(); return@setOnClickListener }
            if (page in listOf("edit", "preview")) { cancelJobDraft(); return@setOnClickListener }
            if (user == null) storageInfo() else settings()
        }
        pendingResumeUser = savedInstanceState?.getInt("resumeUser") ?: 0
        resumeWorkflow = savedInstanceState != null
        restoreSession()
    }

    private fun clearSession() {
        captureForm = null; session.clear(); store.token = ""; user = null
        savedIds.clear(); appliedIds.clear(); draftJob = null; applyStep = 0
        selectedJob = null; jobDraft = null; profileDraft = null; onboarding = false
        lastQuery = ""; lastLocation = ""; lastKind = "All types"; lastCategory = "All categories"; applicationFilter = "All statuses"
        employerPosting = false; applicantJobId = 0
    }
    private fun saveWorkflow() {
        captureForm?.invoke()
        if (user == null || store.token.isBlank()) return
        val state = JSONObject().put("page", page).put("onboarding", onboarding).put("q", lastQuery)
            .put("location", lastLocation).put("kind", lastKind).put("category", lastCategory).put("applicationFilter", applicationFilter)
            .put("draftJob", draftJob).put("introduction", draftIntroduction).put("availability", draftAvailability)
            .put("applyStep", applyStep).put("selectedJob", selectedJob).put("detailOrigin", detailOrigin)
            .put("jobDraft", jobDraft).put("editingId", jobEditingId).put("profileDraft", profileDraft)
            .put("applicantJobId", applicantJobId).put("employerPosting", employerPosting).put("adminFilter", adminFilter)
        session.put("state", state.toString())
    }
    override fun onPause() { saveWorkflow(); super.onPause() }
    private fun restoreSession() {
        store.token = session.get("token") ?: ""
        if (store.token.isBlank()) { jobs(); return }
        jobs(loadJobs = false)
        task({
            val response = store.execute("/me")
            if (response.getJSONObject("user").getString("role") == "graduate") {
                response.put("saved", store.execute("/saved-jobs").getJSONArray("jobs"))
                response.put("applications", store.execute("/applications").getJSONArray("applications"))
            }
            response
        }) { response ->
            user = response.getJSONObject("user")
            savedIds.clear(); appliedIds.clear()
            each(response.optJSONArray("saved") ?: JSONArray()) { savedIds.add(it.getInt("id")) }
            each(response.optJSONArray("applications") ?: JSONArray()) { appliedIds.add(it.getJSONObject("job").getInt("id")) }
            val state = runCatching { JSONObject(session.get("state") ?: "{}") }.getOrDefault(JSONObject())
            onboarding = state.optBoolean("onboarding")
            lastQuery = state.optString("q"); lastLocation = state.optString("location"); lastKind = state.optString("kind", "All types"); lastCategory = state.optString("category", "All categories")
            applicationFilter = state.optString("applicationFilter", "All statuses")
            draftJob = state.optJSONObject("draftJob"); draftIntroduction = state.optString("introduction")
            draftAvailability = state.optString("availability", "Immediately"); applyStep = state.optInt("applyStep", 1)
            selectedJob = state.optJSONObject("selectedJob"); detailOrigin = state.optString("detailOrigin", "jobs")
            jobDraft = state.optJSONObject("jobDraft"); jobEditingId = state.optInt("editingId")
            profileDraft = state.optJSONObject("profileDraft"); applicantJobId = state.optInt("applicantJobId")
            employerPosting = state.optBoolean("employerPosting"); adminFilter = state.optString("adminFilter", "all")
            if (!resumeWorkflow) jobs()
            else if (onboarding && !user!!.optBoolean("profile_complete")) profile()
            else when (state.optString("page")) {
                "jobs" -> jobs(lastQuery, lastLocation, lastKind)
                "apply" -> if (draftJob != null) applicationStep(applyStep.coerceIn(1, 3)) else home()
                "profile" -> profile()
                "settings" -> settings()
                "messages" -> messages()
                "saved" -> savedJobs()
                "applications" -> applications()
                "detail" -> selectedJob?.let { jobDetails(it) } ?: home()
                "employer_detail" -> selectedJob?.let { employerDetails(it) } ?: home()
                "employer" -> employerJobs()
                "edit", "preview" -> jobForm(jobDraft)
                "admin_jobs" -> adminJobs(adminFilter)
                "admin_users" -> adminUsers()
                "admin_review" -> selectedJob?.let { adminReview(it) } ?: adminJobs()
                else -> home()
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("resumeUser", pendingResumeUser)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() { worker.shutdownNow(); super.onDestroy() }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun text(parent: LinearLayout, value: String, size: Float = 15f, bold: Boolean = false): TextView {
        return TextView(this).also {
            it.text = value; it.textSize = size; it.setTextColor(if (bold) ink else Color.rgb(103, 110, 130)); it.setLineSpacing(dp(2).toFloat(), 1f)
            if (bold) it.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            it.setPadding(0, dp(2), 0, dp(7)); parent.addView(it)
        }
    }
    private fun button(parent: LinearLayout, label: String, primary: Boolean = false, action: () -> Unit): Button {
        return Button(this).also {
            it.text = label; it.isAllCaps = false; it.textSize = 14f
            it.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            it.stateListAnimator = null
            it.minHeight = dp(52)
            if (primary) it.elevation = dp(2).toFloat()
            it.setPadding(dp(12), dp(8), dp(12), dp(8))
            it.background = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(Color.argb(32, 23, 100, 219)),
                if (primary) gradient("#183570", "#244B8F") else rounded(Color.WHITE, 16, Color.rgb(219, 230, 245)), null)
            it.setTextColor(if (primary) Color.WHITE else blue)
            parent.addView(it, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4); bottomMargin = dp(4) })
            it.setOnClickListener { if (!busy) action() }
        }
    }
    private fun input(parent: LinearLayout, label: String, value: String = "", multiline: Boolean = false, password: Boolean = false): EditText {
        val caption = text(parent, label, 12f, true)
        return EditText(this).also {
            it.id = View.generateViewId(); caption.labelFor = it.id
            it.setText(value); it.textSize = 16f; it.setTextColor(ink)
            it.minHeight = dp(52)
            it.background = android.graphics.drawable.StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), rounded(Color.WHITE, 12, blue))
                addState(intArrayOf(), rounded(Color.rgb(249, 250, 254), 12, Color.rgb(225, 229, 239)))
            }
            it.setPadding(dp(14), dp(12), dp(14), dp(12))
            it.setSingleLine(!multiline)
            it.inputType = when {
                password -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                multiline -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                label.contains("Email") -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            }
            if (multiline) it.minLines = 3
            parent.addView(it, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        }
    }
    private fun select(parent: LinearLayout, label: String, values: Array<String>, selected: String = ""): Spinner {
        text(parent, label, 12f, true)
        return Spinner(this).also {
            it.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, values)
            it.setSelection(values.indexOf(selected).coerceAtLeast(0))
            it.setPadding(dp(12), 0, dp(12), 0)
            it.background = rounded(Color.rgb(237, 245, 255), 12)
            parent.addView(it, LinearLayout.LayoutParams(-1, dp(52)).apply { bottomMargin = dp(10) })
        }
    }
    private fun card(): LinearLayout {
        val view = layoutInflater.inflate(R.layout.item_card, content, false) as LinearLayout
        view.elevation = dp(2).toFloat()
        view.background = rounded(Color.WHITE, 22, Color.rgb(235, 237, 246))
        content.addView(view)
        return view
    }
    private fun tintedIcon(resource: Int, color: Int) =
        ContextCompat.getDrawable(this, resource)!!.mutate().apply { setTint(color) }

    private fun iconButton(parent: LinearLayout, icon: Int, label: String, primary: Boolean = false, action: () -> Unit): ImageButton {
        return ImageButton(this).also {
            it.contentDescription = label
            it.setImageDrawable(tintedIcon(icon, if (primary) Color.WHITE else blue))
            it.setPadding(dp(13), dp(13), dp(13), dp(13))
            it.background = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(Color.argb(30, 23, 100, 219)),
                rounded(if (primary) blue else Color.WHITE, 18), null)
            parent.addView(it, LinearLayout.LayoutParams(dp(48), dp(48)))
            it.setOnClickListener { if (!busy) action() }
        }
    }

    private fun rounded(color: Int, radius: Int, stroke: Int? = null) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat()
        if (stroke != null) setStroke(dp(1), stroke)
    }
    private fun badge(parent: LinearLayout, label: String, negative: Boolean = false) {
        text(parent, label, 12f, true).apply {
            setTextColor(if (negative) Color.rgb(151, 61, 61) else blue)
            background = rounded(if (negative) Color.rgb(255, 237, 234) else Color.rgb(233, 243, 255), 8)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(12) }
        }
    }
    private fun metrics(parent: LinearLayout, vararg values: Pair<String, String>) {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        parent.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14); topMargin = dp(8) })
        values.forEachIndexed { index, (value, label) ->
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(14), dp(10), dp(10))
                background = rounded(if (index == 0) Color.rgb(229, 240, 255) else Color.WHITE, 16, Color.rgb(219, 230, 245))
            }
            row.addView(tile, LinearLayout.LayoutParams(0, -1, 1f).apply { if (index > 0) marginStart = dp(8) })
            text(tile, value, 24f, true).setTextColor(blue)
            text(tile, label, 12f).setTextColor(Color.rgb(103, 110, 130))
        }
    }
    private fun emptyState(title: String, message: String) {
        val box = card(); text(box, title, 21f, true); text(box, message)
    }
    private fun screen(title: String, subtitle: String, key: String) {
        captureForm?.invoke(); captureForm = null
        page = key; content.removeAllViews(); navigation.removeAllViews()
        (account.parent as View).visibility = if (key == "jobs") View.GONE else View.VISIBLE
        content.background = if (key == "jobs") ContextCompat.getDrawable(this, R.drawable.home_surface) else null
        findViewById<ScrollView>(R.id.scroll).scrollTo(0, 0)
        account.text = if (user == null) "About" else "Settings"
        navigation.visibility = if (user == null) View.GONE else View.VISIBLE
        if (key != "jobs") {
        text(content, if (user == null) "YOUR CAREER STARTS HERE" else "${user!!.getString("role").uppercase()} SPACE", 11f, true).setTextColor(blue)
        text(content, title, 25f, true); text(content, subtitle, 14f).setPadding(0, dp(2), 0, dp(16))
        }
        if (user != null) {
            val items = when (user!!.getString("role")) {
                "graduate" -> listOf(Triple("Home", "jobs", { jobs(lastQuery, lastLocation, lastKind) }), Triple("Saved", "saved", { savedJobs() }), Triple("Applied", "applications", { applicantJobId = 0; applications() }), Triple("Profile", "profile", { profile() }))
                "employer" -> listOf(Triple("Home", "employer_home", { employerHome() }), Triple("My jobs", "employer", { employerJobs() }), Triple("Applicants", "applications", { applicantJobId = 0; applications() }), Triple("Profile", "profile", { profile() }))
                else -> listOf(Triple("Dashboard", "admin", { admin() }), Triple("Jobs", "admin_jobs", { adminJobs() }), Triple("Users", "admin_users", { adminUsers() }), Triple("Account", "profile", { profile() }))
            }
            for ((label, destination, action) in items) {
                button(navigation, label, destination == key, action).apply {
                    text = label
                    contentDescription = label
                    textSize = 11f
                    setPadding(dp(2), dp(9), dp(2), dp(5))
                    val icon = when (destination) {
                        "jobs", "employer_home", "admin" -> R.drawable.ic_home
                        "saved" -> R.drawable.ic_saved
                        "applications" -> R.drawable.ic_applications
                        "profile" -> R.drawable.ic_profile
                        "admin_users" -> R.drawable.ic_users
                        else -> R.drawable.ic_jobs
                    }
                    val tint = if (destination == key) blue else Color.rgb(101, 116, 139)
                    setCompoundDrawablesWithIntrinsicBounds(null, tintedIcon(icon, tint), null, null)
                    compoundDrawablePadding = dp(4)
                    elevation = 0f
                    background = android.graphics.drawable.RippleDrawable(
                        android.content.res.ColorStateList.valueOf(Color.argb(30, 23, 100, 219)),
                        rounded(if (destination == key) Color.rgb(229, 240, 255) else Color.WHITE, 18), null)
                    setTextColor(tint)
                    isSelected = destination == key
                    layoutParams = LinearLayout.LayoutParams(0, dp(68), 1f).apply { marginStart = dp(3); marginEnd = dp(3) }
                }
            }
        }
        if (onboarding || draftJob != null && key == "profile" || key in listOf("edit", "preview")) navigation.visibility = View.GONE
    }
    private fun <T> task(work: () -> T, done: (T) -> Unit) {
        if (busy) return
        busy = true; progress.visibility = View.VISIBLE
        worker.execute {
            val result = runCatching(work)
            ContextCompat.getMainExecutor(this).execute {
                if (isDestroyed || isFinishing) return@execute
                busy = false; progress.visibility = View.INVISIBLE
                result.fold(done) { error ->
                    if (error is StoreException && error.status == 401) {
                        if (page !in listOf("login", "register")) {
                            clearSession(); jobs()
                            notice("Your session ended. You can browse jobs or sign in again.")
                            return@fold
                        }
                    }
                    AlertDialog.Builder(this).setTitle("Couldn't complete request")
                        .setMessage(error.message ?: "Unable to read or save local data. Please try again.")
                        .setPositiveButton("OK", null).show()
                }
            }
        }
    }
    private fun json(vararg pairs: Pair<String, String>) = JSONObject().apply { pairs.forEach { put(it.first, it.second) } }
    private fun each(array: JSONArray, action: (JSONObject) -> Unit) { for (i in 0 until array.length()) action(array.getJSONObject(i)) }
    private fun notice(message: String) { Toast.makeText(this, message, Toast.LENGTH_LONG).show() }
    private fun requireSignIn(): Boolean {
        if (user != null) return true
        login()
        notice("Please sign in to use this feature.")
        return false
    }
    private fun home() { if (user == null) { jobs(); return }; when (user!!.getString("role")) { "graduate" -> jobs(lastQuery, lastLocation, lastKind); "employer" -> employerHome(); else -> admin() } }


    private fun gradient(start: String, end: String) = GradientDrawable(
        GradientDrawable.Orientation.TL_BR, intArrayOf(Color.parseColor(start), Color.parseColor(end))
    ).apply { cornerRadius = dp(22).toFloat() }

    private fun welcome() {
        screen("Find the right job.\nBuild your future.", "Your next chapter starts with GraduateLaunch.", "welcome")
        val art = ImageView(this).apply { setImageResource(R.drawable.career_art); adjustViewBounds = true }
        content.addView(art, LinearLayout.LayoutParams(-1, dp(270)))
        text(content, "Discover. Apply. Grow.", 25f, true)
        text(content, "Explore graduate opportunities, create a profile that stands out, and follow every step of your application.", 17f)
        button(content, "Get started →", true) {
            getPreferences(0).edit().putBoolean("introduced", true).apply(); login()
        }
    }

    private fun settings() {
        if (!requireSignIn()) return
        screen("Settings", "Your account, your preferences.", "settings")
        val box = card()
        text(box, user!!.getString("name"), 22f, true)
        text(box, user!!.getString("email"))
        button(box, "Edit profile →") { profile() }
        button(box, "Application updates →") { messages() }
        button(box, "About local storage") { storageInfo() }
        val preferences = getPreferences(0)
        val updates = Switch(this).apply {
            text = "Show application updates"
            isChecked = preferences.getBoolean("updates", true)
            setPadding(dp(8), dp(12), dp(8), dp(12))
            setOnCheckedChangeListener { _, checked -> preferences.edit().putBoolean("updates", checked).apply() }
        }
        box.addView(updates)
        button(content, "Log out") {
            task({ store.execute("/auth/logout", "POST") }) { clearSession(); jobs() }
        }
        button(content, "Back to home") { home() }
    }

    private fun messages() {
        if (!requireSignIn()) return
        screen("Application updates", "The current status of your application records.", "messages")
        if (!getPreferences(0).getBoolean("updates", true)) {
            emptyState("Updates are paused", "Enable application updates in Settings.")
            button(content, "Open settings") { settings() }
            return
        }
        task({ store.execute("/applications").getJSONArray("applications") }) { list ->
            if (list.length() == 0) emptyState("Your next chapter is waiting", "Application updates will appear here after an application is submitted.")
            each(list) { application ->
                val job = application.getJSONObject("job")
                val box = card()
                badge(box, application.getString("status"))
                text(box, job.getString("company"), 18f, true)
                text(box, job.getString("title"), 15f)
                text(box, "Application submitted " + application.getString("created_at").take(10), 12f)
                button(box, "View applications →") { applicantJobId = 0; applications() }
            }
        }
    }

    private fun storageInfo() {
        AlertDialog.Builder(this).setTitle("Stored on this device")
            .setMessage("Accounts, jobs, applications and PDF resumes are saved in this app’s SQLite database. No server or internet connection is required. Other devices do not share these records. Uninstalling the app or clearing its storage deletes local data.")
            .setPositiveButton("OK", null).show()
    }

    private fun login(register: Boolean = false) {
        screen(if (register) "Your first step." else "Your career, one step closer.", "Entry-level opportunities. Real possibilities.", if (register) "register" else "login")
        button(content, "← Back to home") { jobs(lastQuery, lastLocation, lastKind) }
        val mark = ImageView(this).apply { setImageResource(R.drawable.career_art); adjustViewBounds = true }
        content.addView(mark, LinearLayout.LayoutParams(-1, dp(120)))
        val box = card()
        text(box, if (register) "Create an account" else "Welcome back", 22f, true)
        val name = if (register) input(box, "Full name") else null
        val email = input(box, "Email address")
        val password = input(box, "Password · at least 8 characters", password = true)
        val role = if (register) select(box, "I am a", arrayOf("graduate", "employer")) else null
        val company = if (register) input(box, "Company name · employers only") else null
        button(box, if (register) "Create account" else "Sign in", true) {
            val data = json("email" to email.text.toString(), "password" to password.text.toString())
            if (register) { data.put("name", name!!.text.toString()); data.put("role", role!!.selectedItem.toString()); data.put("company", company!!.text.toString()) }
            task({ store.execute(if (register) "/auth/register" else "/auth/login", "POST", data) }) {
                store.token = it.getString("token"); session.put("token", store.token); user = it.getJSONObject("user"); onboarding = register; if (register) profile() else home(); saveWorkflow()
            }
        }
        button(box, if (register) "Already registered? Sign in" else "New here? Create an account") { login(!register) }
        text(content, "Built for fresh graduates\nSearch by skills, find your fit, and follow every application in one place.", 16f)
        text(content, "Offline college demo • Data stays on this device", 12f)
    }

    private fun jobs(q: String = "", location: String = "", kind: String = "All types", category: String = lastCategory, loadJobs: Boolean = true) {
        screen("Find Your Dream Job", "Explore opportunities and start your career.", "jobs")
        lastQuery = q; lastLocation = location; lastKind = kind; lastCategory = category
        val brand = LinearLayout(this).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
        content.addView(brand)
        val logo = ImageView(this).apply {
            setImageResource(R.drawable.ic_launcher); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        brand.addView(logo, LinearLayout.LayoutParams(dp(38), dp(38)).apply { marginEnd = dp(10) })
        text(brand, "GraduateLaunch", 20f, true).layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        if (user != null) iconButton(brand, R.drawable.ic_settings, "Settings") { settings() }
        val banner = layoutInflater.inflate(R.layout.home_welcome, content, false)
        content.addView(banner)
        if (user == null) {
            button(content, "Get Started", true) { login() }
        } else {
            text(content, "Welcome, " + user!!.getString("name").substringBefore(" "), 14f, true)
            if (user!!.getString("role") != "graduate") button(content, "Open my dashboard →", true) { home() }
        }
        val searchRow = LinearLayout(this).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
        content.addView(searchRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8); bottomMargin = dp(12) })
        val search = EditText(this).apply {
            hint = "Search for a job or skill"; setText(q); textSize = 14f; isSingleLine = true
            setPadding(dp(14), dp(12), dp(12), dp(12)); background = rounded(Color.WHITE, 18, Color.parseColor("#DCE7F5"))
            setTextColor(ink); setHintTextColor(Color.parseColor("#65748B"))
            setCompoundDrawablesWithIntrinsicBounds(tintedIcon(R.drawable.ic_search, blue), null, null, null)
            compoundDrawablePadding = dp(8)
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            contentDescription = "Search jobs"
        }
        searchRow.addView(search, LinearLayout.LayoutParams(0, dp(50), 1f))
        val filters = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        val filterButton = iconButton(searchRow, R.drawable.ic_filters, "Show search filters", true) {
            filters.visibility = if (filters.visibility == View.GONE) View.VISIBLE else View.GONE
        }
        filterButton.layoutParams = LinearLayout.LayoutParams(dp(50), dp(50)).apply { marginStart = dp(8) }
        content.addView(filters)
        val place = input(filters, "Location", location)
        val type = select(filters, "Job type", arrayOf("All types", "Full-time", "Part-time", "Internship", "Contract"), kind)
        val categoryChoice = select(filters, "Category", arrayOf("All categories") + LocalStore.CATEGORIES, category)
        captureForm = { lastQuery = search.text.toString(); lastLocation = place.text.toString(); lastKind = type.selectedItem.toString(); lastCategory = categoryChoice.selectedItem.toString() }
        val searchAction = {
            (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(search.windowToken, 0)
            jobs(search.text.toString(), place.text.toString(), type.selectedItem.toString(), categoryChoice.selectedItem.toString())
        }
        search.setOnEditorActionListener { _, action, _ ->
            if (action == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH && !busy) { searchAction(); true } else false
        }
        button(filters, "Apply filters", true) { searchAction() }
        button(filters, "Clear filters") { jobs(category = "All categories") }
        val strip = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val chips = LinearLayout(this)
        strip.addView(chips); content.addView(strip)
        (arrayOf("All categories") + LocalStore.CATEGORIES).forEach { name ->
            button(chips, if (name == "All categories") "All jobs" else name) {
                jobs(search.text.toString(), place.text.toString(), type.selectedItem.toString(), name)
            }.apply {
                textSize = 12f
                background = rounded(if (category == name) blue else Color.WHITE, 24)
                setTextColor(if (category == name) Color.WHITE else ink)
                isSelected = category == name
                layoutParams = LinearLayout.LayoutParams(-2, dp(48)).apply { marginEnd = dp(8); bottomMargin = dp(16) }
            }
        }
        if (!loadJobs) return
        val path = "/jobs?q=${Uri.encode(q)}&location=${Uri.encode(location)}&job_type=${Uri.encode(if (kind == "All types") "" else kind)}&category=${Uri.encode(if (category == "All categories") "" else category)}"
        task({
            val graduate = user?.optString("role") == "graduate"
            val saved = if (graduate) store.execute("/saved-jobs").getJSONArray("jobs") else JSONArray()
            val applied = if (graduate) store.execute("/applications").getJSONArray("applications") else JSONArray()
            Triple(store.execute(path).getJSONArray("jobs"), saved, applied)
        }) { (list, saved, applied) ->
            savedIds.clear(); each(saved) { savedIds.add(it.getInt("id")) }
            appliedIds.clear(); each(applied) { appliedIds.add(it.getJSONObject("job").getInt("id")) }
            if (list.length() > 0) {
                text(content, "Featured opportunity", 18f, true)
                homeJobCard(list.getJSONObject(0), true)
            }
            text(content, "Recommended jobs · ${list.length()}", 18f, true)
            if (list.length() == 0) {
                emptyState("A fresh search?", "No opportunities match these filters. Try another skill or location.")
                button(content, "Clear all filters") { jobs(category = "All categories") }
            }
            each(list) { job -> homeJobCard(job, false) }
        }
    }
    private fun homeJobCard(job: JSONObject, featured: Boolean) {
        val box = card()
        box.background = if (featured) gradient("#132B59", "#244B8F") else rounded(Color.WHITE, 20, Color.parseColor("#EDF0F5"))
        val heading = LinearLayout(this).apply { gravity = android.view.Gravity.CENTER_VERTICAL }
        box.addView(heading)
        text(heading, job.getString("company").take(1).uppercase(), 22f, true).apply {
            gravity = android.view.Gravity.CENTER; setTextColor(Color.WHITE)
            background = rounded(if (featured) Color.parseColor("#0E2147") else blue, 16)
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
        }
        val names = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        heading.addView(names, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
        text(names, job.getString("company"), 12f).setTextColor(if (featured) Color.WHITE else Color.parseColor("#6D7585"))
        text(names, job.getString("title"), 17f, true).setTextColor(if (featured) Color.WHITE else ink)
        text(box, job.getString("location") + " · " + job.getString("job_type"), 12f).apply {
            setPadding(0, dp(12), 0, dp(8)); if (featured) setTextColor(Color.WHITE)
        }
        val skillStrip = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val skills = LinearLayout(this); skillStrip.addView(skills); box.addView(skillStrip)
        job.getString("skills").split(",").take(3).forEach { skill ->
            text(skills, skill.trim(), 11f).apply {
                setTextColor(if (featured) Color.WHITE else blue)
                background = rounded(if (featured) Color.parseColor("#284A80") else Color.parseColor("#EBF3FF"), 9)
                setPadding(dp(9), dp(6), dp(9), dp(6))
                layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6); bottomMargin = dp(10) }
            }
        }
        text(box, job.optString("salary").ifBlank { "Salary not disclosed" }, 16f, true).apply { if (featured) setTextColor(Color.WHITE) }
        if (job.getInt("id") in appliedIds) badge(box, "Applied ✓")
        val actions = LinearLayout(this); box.addView(actions)
        button(actions, "View job ↗", !featured) { detailOrigin = "jobs"; jobDetails(job) }
        if (job.optBoolean("available", true) || job.getInt("id") in savedIds) saveButton(actions, job)
        if (!job.optBoolean("available", true)) badge(box, "Applications closed", true)
        for (i in 0 until actions.childCount) actions.getChildAt(i).layoutParams =
            LinearLayout.LayoutParams(0, -2, 1f).apply { if (i > 0) marginStart = dp(8) }
    }

    private fun savedJobs() {
        if (!requireSignIn()) return
        screen("Your shortlist.", "A little inspiration for your next move. Saved jobs stay with your account.", "saved")
        task({ store.execute("/saved-jobs").getJSONArray("jobs") }) { list ->
            savedIds.clear(); each(list) { savedIds.add(it.getInt("id")) }
            if (list.length() == 0) {
                emptyState("Make room for possibility.", "Tap Save job on any opportunity to find it here later.")
                button(content, "Explore opportunities", true) { jobs() }
            }
            each(list) { jobCard(it, false) }
        }
    }
    private fun saveButton(parent: LinearLayout, job: JSONObject) {
        if (user != null && user!!.optString("role") != "graduate") return
        val id = job.getInt("id")
        val saved = id in savedIds
        button(parent, if (saved) "Unsave job" else "Save job") {
            if (!requireSignIn()) return@button
            task({ store.execute("/saved-jobs/$id", if (saved) "DELETE" else "PUT") }) {
                if (saved) savedIds.remove(id) else savedIds.add(id)
                notice(if (saved) "Job removed from saved list" else "Job saved to your shortlist")
                when (page) {
                    "saved" -> savedJobs()
                    "detail" -> jobDetails(job)
                    else -> jobs(lastQuery, lastLocation, lastKind)
                }
            }
        }
    }
    private fun jobCard(job: JSONObject, employer: Boolean) {
        val box = card()
        if (!employer) {
            box.background = gradient("#132B59", "#244B8F")
            text(box, job.getString("company").take(1).uppercase(), 26f, true).apply {
                setTextColor(Color.WHITE); background = rounded(Color.argb(40, 255, 255, 255), 12)
                setPadding(dp(12), dp(8), dp(12), dp(8))
            }
        }
        val available = job.optBoolean("available", true)
        badge(box, if (employer) job.optString("lifecycle", job.getString("status")).uppercase() else if (!available) "Applications closed" else job.getString("job_type"), !available && !employer)
        text(box, job.getString("title"), 20f, true)
        text(box, "${job.getString("company")}  ·  ${job.getString("location")}", 14f)
        text(box, job.optString("salary").ifBlank { "Salary not disclosed" }, 18f, true)
        text(box, job.getString("skills"), 13f)
        if (job.optString("deadline").isNotBlank()) text(box, "Apply by ${job.getString("deadline")} · UTC", 12f, true)
        if (!employer && job.getInt("id") in appliedIds) badge(box, "Application on record ✓")
        if (!employer) for (i in 0 until box.childCount) {
            val child = box.getChildAt(i)
            if (child is TextView && child.background == null) child.setTextColor(Color.WHITE)
        }
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        box.addView(actions)
        button(actions, if (employer) "View vacancy →" else "View role →", true) {
            if (employer) employerDetails(job) else { detailOrigin = page; jobDetails(job) }
        }
        if (!employer && (available || job.getInt("id") in savedIds)) saveButton(actions, job)
        for (index in 0 until actions.childCount) actions.getChildAt(index).layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { if (index > 0) marginStart = dp(8); topMargin = dp(4); bottomMargin = dp(4) }
        if (employer) button(box, if (job.getString("status") == "closed") "Reopen for approval" else "Close applications") {
            val action = if (job.getString("status") == "closed") "reopen" else "close"
            AlertDialog.Builder(this).setTitle(if (action == "close") "Close this vacancy?" else "Reopen this vacancy?")
                .setMessage(if (action == "close") "New applications will stop. Existing applicants stay available." else "The vacancy will need administrator approval again.")
                .setNegativeButton("Cancel", null).setPositiveButton("Confirm") { _, _ ->
                    task({ store.execute("/employer/jobs/${job.getInt("id")}/status", "PATCH", json("action" to action)) }) { employerJobs() }
                }.show()
        }
    }
    private fun jobDetails(job: JSONObject, refreshed: Boolean = false) {
        if (!refreshed) { task({ store.execute("/jobs/${job.getInt("id")}") }) { jobDetails(it.getJSONObject("job"), true) }; return }
        selectedJob = job
        screen(job.getString("title"), "${job.getString("company")} · ${job.getString("location")}", "detail")
        val hero = card().apply { background = gradient("#132B59", "#244B8F") }
        text(hero, job.getString("company"), 16f).setTextColor(Color.WHITE)
        text(hero, job.getString("title"), 25f, true).setTextColor(Color.WHITE)
        text(hero, "⌖ " + job.getString("location"), 14f).setTextColor(Color.WHITE)
        badge(hero, job.getString("job_type"))
        val box = card(); badge(box, "JOB DESCRIPTION")
        text(box, job.optString("salary").ifBlank { "Salary not disclosed" }, 24f, true)
        if (job.optString("deadline").isNotBlank()) badge(box, "Apply by ${job.getString("deadline")} (UTC)")
        text(box, job.optString("category", "Other"), 14f, true)
        text(box, "Role in brief", 20f, true)
        val description = job.getString("description")
        text(box, job.optString("role_highlights").ifBlank { description.take(280) + if (description.length > 280) "…" else "" })
        if (job.optString("role_highlights").isNotBlank() || description.length > 280) button(box, "Read full description") {
            AlertDialog.Builder(this).setTitle("About this role").setMessage(description).setPositiveButton("Done", null).show()
        }
        text(box, "Skills & eligibility", 18f, true)
        text(box, job.getString("skills"))
        if (job.optString("eligibility").isNotBlank()) text(box, job.getString("eligibility"), 14f)
        val company = card()
        text(company, "About ${job.getString("company")}", 18f, true)
        text(company, job.optString("company_about").ifBlank { "The employer has not added a company introduction yet." }, 14f)
        text(company, "Role location: ${job.getString("location")} · ${job.getString("job_type")}", 13f)
        val available = job.optBoolean("available", true)
        if (user != null && user!!.optString("role") != "graduate") {
            badge(content, "Applications are available to graduate accounts")
        } else if (job.getInt("id") in appliedIds) {
            badge(content, "You've already applied")
            button(content, "View application record", true) { applications() }
        } else if (available) button(content, "Apply Now →", true) {
            if (!requireSignIn()) return@button
            draftJob = job; draftIntroduction = ""; draftAvailability = "Immediately"
            task({ store.execute("/me") }) { user = it.getJSONObject("user"); if (user!!.optBoolean("profile_complete")) applicationStep(1) else profile() }
        } else badge(content, "This vacancy is no longer available", true)
        if (available || job.getInt("id") in savedIds) saveButton(content, job)
        button(content, "Share opportunity") {
            val message = "${job.getString("title")} at ${job.getString("company")}\n${job.getString("location")} · ${job.getString("job_type")}\n${job.getString("skills")}\n${job.getString("description")}\nShared from Graduate Launch (college demo)."
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, message) }, "Share opportunity"))
        }
        button(content, "Back") { if (detailOrigin == "saved") savedJobs() else jobs(lastQuery, lastLocation, lastKind) }
    }
    private fun cancelApplication() {
        AlertDialog.Builder(this).setTitle("Leave application?").setMessage("Your draft has not been submitted.")
            .setNegativeButton("Keep editing", null).setPositiveButton("Leave") { _, _ ->
                val job = draftJob; draftJob = null; applyStep = 0
                if (job != null) jobDetails(job) else jobs()
            }.show()
    }
    private fun applicationStep(step: Int) {
        val job = draftJob ?: return
        applyStep = step
        screen("Apply with confidence.", "${job.getString("title")} · ${job.getString("company")}", "apply")
        navigation.visibility = View.GONE
        badge(content, "STEP $step OF 3 · ${listOf("Review profile", "Introduce yourself", "Confirm & submit")[step - 1]}")
        val u = user!!
        when (step) {
            1 -> {
                val box = card(); text(box, "Your application profile", 20f, true)
                text(box, "${u.getString("name")}\n${u.getString("email")}")
                text(box, "Education", 13f, true); text(box, u.optString("education").ifBlank { "Not added" })
                text(box, "Skills", 13f, true); text(box, u.optString("skills").ifBlank { "Not added" })
                badge(box, if (u.optBoolean("has_resume")) "PDF resume attached ✓" else "Resume required", !u.optBoolean("has_resume"))
                val ready = u.optString("education").isNotBlank() && u.optString("skills").isNotBlank() && u.optBoolean("has_resume")
                text(box, "The employer will see your profile and current resume. Your uploaded details remain up to date when your profile changes.", 13f)
                if (ready) button(content, "Continue →", true) { applicationStep(2) }
                button(content, "Edit profile / resume") { profile() }
                if (!ready) text(content, "Add education, skills and a PDF resume to continue.", 14f)
            }
            2 -> {
                val box = card(); text(box, "A quick introduction", 20f, true)
                val intro = input(box, "Why are you interested? · optional, max 1,000 characters", draftIntroduction, true)
                intro.filters = arrayOf(android.text.InputFilter.LengthFilter(1000))
                val availability = select(box, "When can you start?", arrayOf("Immediately", "Within 2 weeks", "Within 1 month", "More than 1 month", "To be discussed"), draftAvailability)
                intro.addTextChangedListener(object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { draftIntroduction = s.toString() }
                    override fun afterTextChanged(s: android.text.Editable?) {}
                })
                availability.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                    override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) { draftAvailability = availability.selectedItem.toString() }
                    override fun onNothingSelected(parent: AdapterView<*>?) {}
                }
                button(content, "Review application →", true) { applicationStep(3) }
                button(content, "Back") { applicationStep(1) }
            }
            3 -> {
                val box = card(); text(box, "Ready to send?", 20f, true)
                text(box, "${u.getString("name")} · ${u.getString("email")}")
                text(box, "Education: ${u.optString("education")}\nSkills: ${u.optString("skills")}\nResume: attached PDF\nAvailability: $draftAvailability", 14f)
                text(box, "Your introduction", 14f, true)
                text(box, draftIntroduction.ifBlank { "No introduction added." }, 14f)
                val confirmation = CheckBox(this).apply { text = "I confirm my details are accurate and agree to share this application with this employer."; textSize = 14f; setTextColor(ink); minHeight = dp(48) }
                box.addView(confirmation)
                button(content, "Submit application", true) {
                    if (!confirmation.isChecked) notice("Please confirm your details before submitting.")
                    else task({ store.execute("/jobs/${job.getInt("id")}/apply", "POST", json("introduction" to draftIntroduction, "availability" to draftAvailability).put("consent", true)) }) {
                        appliedIds.add(job.getInt("id")); draftJob = null; applyStep = 0
                        screen("Application sent!", "${job.getString("company")} can now review your application.", "applications")
                        val success = card(); badge(success, "SUBMITTED ✓")
                        text(success, job.getString("title"), 20f, true)
                        text(success, "You can follow status updates in Applications. The employer may contact you using your profile details.")
                        button(content, "Track application", true) { applicantJobId = job.getInt("id"); applicationFilter = "All statuses"; applications() }
                        button(content, "Explore more jobs") { jobs() }
                    }
                }
                button(content, "Back to introduction") { applicationStep(2) }
            }
        }
        button(content, "Cancel application") { cancelApplication() }
    }
    private fun profile() {
        if (!requireSignIn()) return
        screen(if (onboarding) "Complete your profile." else "Your profile.", "Save your details to continue your recruitment journey.", "profile")
        task({ store.execute("/me") }) { response ->
            user = response.getJSONObject("user")
            val u = user!!; val draft = profileDraft ?: u
            val identity = card()
            text(identity, u.getString("name").take(1).uppercase(), 36f, true).apply {
                gravity = android.view.Gravity.CENTER; setTextColor(blue)
            }
            text(identity, u.getString("name"), 23f, true).gravity = android.view.Gravity.CENTER
            text(identity, u.getString("email"), 14f).gravity = android.view.Gravity.CENTER
            badge(identity, if (u.getString("role") == "graduate") "Graduate profile" else u.getString("role").uppercase())
            val graduate = u.getString("role") == "graduate"
            val employer = u.getString("role") == "employer"
            if (graduate) {
                val complete = listOf(u.optString("education").isNotBlank(), u.optString("skills").isNotBlank(), u.optBoolean("has_resume"))
                val box = card(); badge(box, "APPLICATION READINESS")
                text(box, "${complete.count { it }} of 3 essentials complete", 21f, true)
                listOf("Education", "Skills", "PDF resume").forEachIndexed { index, label -> text(box, "${if (complete[index]) "✓" else "○"}  $label", 14f) }
            }
            val fields = linkedMapOf<String, EditText>()
            fields["name"] = input(content, "Full name", draft.optString("name"))
            text(content, u.getString("email"), 14f)
            fields["location"] = input(content, if (employer) "Company location · required" else "Location", draft.optString("location"))
            if (graduate) {
                fields["education"] = input(content, "Education", draft.optString("education"))
                fields["skills"] = input(content, "Skills · comma separated", draft.optString("skills"), true)
            }
            if (employer) {
                fields["company"] = input(content, "Company name · required", draft.optString("company"))
                fields["company_about"] = input(content, "Company introduction · required", draft.optString("company_about"), true).apply { filters = arrayOf(android.text.InputFilter.LengthFilter(500)) }
            }
            captureForm = { profileDraft = JSONObject().apply { fields.forEach { (key, value) -> put(key, value.text.toString()) } } }
            button(content, "Save profile", true) {
                captureForm?.invoke(); val data = profileDraft!!
                task({ store.execute("/me", "PUT", data) }) {
                    user = it.getJSONObject("user"); captureForm = null; profileDraft = null; notice("Profile saved")
                    if (user!!.optBoolean("profile_complete")) {
                        onboarding = false
                        if (draftJob != null) applicationStep(1)
                        else if (employerPosting) { employerPosting = false; jobForm(jobDraft) }
                        else home()
                    } else profile()
                }
            }
            if (graduate) {
                text(content, if (u.getBoolean("has_resume")) "Resume uploaded ✓" else "Add a PDF resume before applying", 16f, true)
                button(content, "Upload / replace PDF resume") {
                    captureForm?.invoke()
                    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply { type = "application/pdf"; addCategory(Intent.CATEGORY_OPENABLE) }, 10)
                }
            }
            if (draftJob != null) button(content, "Return to application", true) {
                if (u.optBoolean("profile_complete")) { captureForm?.invoke(); applicationStep(1) }
                else notice("Save education, skills and a PDF resume first.")
            }
            if (onboarding && u.optBoolean("profile_complete")) button(content, "Continue to dashboard") { onboarding = false; home() }
        }
    }

    private fun employerHome() {
        screen("Your hiring desk.", "Your vacancies and candidate pipeline in one place.", "employer_home")
        task({ Pair(store.execute("/employer/jobs").getJSONArray("jobs"), store.execute("/applications").getJSONArray("applications")) }) { (jobs, applications) ->
            var live = 0; var pending = 0
            each(jobs) { if (it.optBoolean("available")) live++; if (it.getString("status") == "pending") pending++ }
            metrics(content, live.toString() to "Active jobs", pending.toString() to "Pending", applications.length().toString() to "Applications")
            if (!user!!.optBoolean("profile_complete")) {
                emptyState("Complete your company profile", "Add your company name, location and introduction before posting vacancies.")
                button(content, "Complete company profile", true) { profile() }
            }
            button(content, "Create a vacancy", true) { startJob() }
            button(content, "Manage my jobs") { employerJobs() }
            button(content, "Review applicants") { applicantJobId = 0; applications() }
        }
    }
    private fun startJob() {
        jobDraft = null; jobEditingId = 0
        if (!user!!.optBoolean("profile_complete")) { employerPosting = true; profile() } else jobForm(null)
    }
    private fun fullJob(parent: LinearLayout, job: JSONObject) {
        badge(parent, job.optString("lifecycle", "Draft"))
        text(parent, job.optString("title"), 22f, true)
        text(parent, "${job.optString("company", user?.optString("company") ?: "")} · ${job.optString("location")} · ${job.optString("job_type")}")
        text(parent, "Salary: ${job.optString("salary").ifBlank { "Not disclosed" }}", 15f, true)
        text(parent, "Category: ${job.optString("category", "Other")}", 14f)
        text(parent, "Deadline: ${job.optString("deadline").ifBlank { "None" }} (UTC)", 14f)
        if (job.optString("company_location").isNotBlank()) text(parent, "Company location: ${job.getString("company_location")}", 14f)
        for ((key, title) in listOf("company_about" to "About the company", "description" to "Description", "role_highlights" to "Role highlights", "skills" to "Required skills", "eligibility" to "Eligibility")) {
            text(parent, title, 15f, true); text(parent, job.optString(key).ifBlank { "Not provided" }, 14f)
        }
    }
    private fun employerDetails(job: JSONObject, refreshed: Boolean = false) {
        if (!refreshed) { task({ store.execute("/jobs/${job.getInt("id")}") }) { employerDetails(it.getJSONObject("job"), true) }; return }
        selectedJob = job
        screen("Vacancy details.", "Review the role and its applications.", "employer_detail")
        fullJob(card(), job)
        button(content, "View applicants", true) { applicantJobId = job.getInt("id"); applicationFilter = "All statuses"; applications() }
        button(content, "Edit & resubmit") {
            jobEditingId = job.getInt("id"); jobDraft = JSONObject(job.toString())
            if (!user!!.optBoolean("profile_complete")) { employerPosting = true; profile() } else jobForm(jobDraft)
        }
        button(content, "Back to my jobs") { employerJobs() }
    }
    private fun employerJobs() {
        screen("Your hiring desk.", "Manage your entry-level vacancies.", "employer")
        button(content, "+ Post a vacancy", true) { startJob() }
        task({ store.execute("/employer/jobs") }) {
            val jobs = it.getJSONArray("jobs")
            var live = 0; var pending = 0
            each(jobs) { job -> if (job.optBoolean("available")) live++; if (job.getString("status") == "pending") pending++ }
            metrics(content, jobs.length().toString() to "Vacancies", live.toString() to "Live", pending.toString() to "Pending")
            if (jobs.length() == 0) emptyState("Your first hire starts here.", "Post an entry-level vacancy to reach fresh graduates.")
            each(jobs) { job -> jobCard(job, true) }
        }
    }
    private fun jobForm(job: JSONObject?, employers: JSONArray? = null) {
        captureForm?.invoke(); captureForm = null
        if (user!!.getString("role") == "admin" && employers == null) {
            task({ store.execute("/admin/overview").getJSONArray("users") }) { all ->
                val eligible = JSONArray()
                each(all) { if (it.getString("role") == "employer" && it.getBoolean("active")) eligible.put(it) }
                if (eligible.length() == 0 && jobEditingId == 0) notice("Register or enable an employer first so someone can review applications.")
                else jobForm(job, eligible)
            }
            return
        }
        if (jobDraft == null) jobDraft = job?.let { JSONObject(it.toString()) } ?: JSONObject().put("company_about", user!!.optString("company_about"))
        val form = jobDraft!!
        screen(if (jobEditingId == 0) "A new opportunity." else "Edit opportunity.", "New and edited vacancies require administrator approval.", "edit")
        val ownerChoice = if (employers != null && jobEditingId == 0) select(content, "Employer receiving applications", Array(employers.length()) { "${employers.getJSONObject(it).getString("company")} · ${employers.getJSONObject(it).getString("email")}" },
            (0 until employers.length()).firstOrNull { employers.getJSONObject(it).getInt("id") == form.optInt("employer_id") }?.let { "${employers.getJSONObject(it).getString("company")} · ${employers.getJSONObject(it).getString("email")}" } ?: "") else null
        val fields = linkedMapOf<String, EditText>()
        if (user!!.getString("role") == "admin") fields["company"] = input(content, "Company name", form.optString("company"))
        for ((key, label) in listOf("title" to "Job title", "location" to "Location", "skills" to "Required skills", "salary" to "Salary / stipend", "description" to "Description · suitable for fresh graduates")) {
            fields[key] = input(content, label, form.optString(key), key == "description")
        }
        text(content, "Short details for candidates", 20f, true)
        for ((key, label) in listOf("company_about" to "About your company", "role_highlights" to "Role highlights · main tasks", "eligibility" to "Eligibility · education / experience")) {
            fields[key] = input(content, "$label · optional, max 500 characters", form.optString(key), true).apply {
                filters = arrayOf(android.text.InputFilter.LengthFilter(500))
            }
        }
        val type = select(content, "Job type", arrayOf("Full-time", "Part-time", "Internship", "Contract"), form.optString("job_type", "Full-time"))
        val category = select(content, "Category", LocalStore.CATEGORIES, form.optString("category", "Other"))
        var deadline = form.optString("deadline")
        val dateLabel = text(content, if (deadline.isBlank()) "No application deadline" else "Deadline: $deadline (UTC)", 14f, true)
        button(content, "Choose application deadline") {
            val now = java.time.LocalDate.now(java.time.ZoneOffset.UTC)
            val initial = runCatching { java.time.LocalDate.parse(deadline) }.getOrDefault(now)
            android.app.DatePickerDialog(this, { _, year, month, day ->
                deadline = java.time.LocalDate.of(year, month + 1, day).toString()
                dateLabel.text = "Deadline: $deadline (UTC)"
            }, initial.year, initial.monthValue - 1, initial.dayOfMonth).show()
        }
        button(content, "Remove deadline") { deadline = ""; dateLabel.text = "No application deadline" }
        captureForm = {
            jobDraft = JSONObject().apply {
                fields.forEach { (key, value) -> put(key, value.text.toString()) }
                put("job_type", type.selectedItem.toString()); put("deadline", deadline); put("category", category.selectedItem.toString())
                if (user!!.getString("role") != "admin") put("company", user!!.optString("company"))
                if (ownerChoice != null) put("employer_id", employers!!.getJSONObject(ownerChoice.selectedItemPosition).getInt("id"))
            }
        }
        button(content, "Preview vacancy", true) {
            captureForm?.invoke()
            if (listOf("title", "description", "skills", "location").any { jobDraft!!.optString(it).isBlank() }) notice("Add a title, description, skills and location first.")
            else jobPreview()
        }
        button(content, "Cancel") { cancelJobDraft() }
    }
    private fun cancelJobDraft() {
        AlertDialog.Builder(this).setTitle("Discard vacancy draft?").setMessage("Unsaved changes will be lost.")
            .setNegativeButton("Keep editing", null).setPositiveButton("Discard") { _, _ -> captureForm = null; jobDraft = null; jobEditingId = 0; if (user!!.getString("role") == "admin") adminJobs() else employerJobs() }.show()
    }
    private fun jobPreview() {
        captureForm?.invoke(); captureForm = null
        val data = jobDraft ?: return
        screen("Preview vacancy.", "Review every detail before sending it for approval.", "preview")
        fullJob(card(), data)
        button(content, "Submit for approval", true) {
            task({ store.execute(if (jobEditingId == 0) { if (user!!.getString("role") == "admin") "/admin/jobs" else "/employer/jobs" } else "/jobs/$jobEditingId", if (jobEditingId == 0) "POST" else "PUT", data) }) {
                jobDraft = null; jobEditingId = 0; notice("Submitted for administrator approval"); if (user!!.getString("role") == "admin") adminJobs() else employerJobs()
            }
        }
        button(content, "Back to edit") { jobForm(jobDraft) }
        button(content, "Cancel") { cancelJobDraft() }
    }
    private fun applications(filter: String = applicationFilter) {
        if (!requireSignIn()) return
        applicationFilter = filter
        val employer = user!!.getString("role") == "employer"
        val administrator = user!!.getString("role") == "admin"
        screen(if (administrator) "Application records." else if (employer) "Meet your applicants." else "Every step forward.", if (administrator) "Review and remove application records on this device." else if (employer) "Review candidates and update their application status." else "Track the progress of your applications.", "applications")
        if (applicantJobId != 0) button(content, "Show all applications") { applicantJobId = 0; applications() }
        task({ store.execute("/applications" + if (applicantJobId != 0) "?job_id=$applicantJobId" else "") }) {
            val list = it.getJSONArray("applications")
            var active = 0; var shortlisted = 0
            each(list) { a ->
                if (a.getString("status") in listOf("Submitted", "Under Review", "Shortlisted")) active++
                if (a.getString("status") == "Shortlisted") shortlisted++
            }
            metrics(content, list.length().toString() to "Total", active.toString() to "Active", shortlisted.toString() to "Shortlisted")
            val selected = select(content, "Filter applications", arrayOf("All statuses", "Submitted", "Under Review", "Shortlisted", "Rejected", "Selected", "Withdrawn"), filter)
            button(content, "Update view") { applications(selected.selectedItem.toString()) }
            var matches = 0
            each(list) { application ->
                if (filter != "All statuses" && application.getString("status") != filter) return@each
                matches++
                val box = card(); val job = application.getJSONObject("job"); val graduate = application.getJSONObject("graduate")
                badge(box, application.getString("status").uppercase(), application.getString("status") == "Rejected")
                text(box, job.getString("title"), 21f, true)
                text(box, "${job.getString("company")} • ${application.getString("created_at").take(10)}")
                if (!employer && !administrator) {
                    val guidance = when (application.getString("status")) {
                        "Submitted" -> "Your application has been sent. The employer can now review your profile."
                        "Under Review" -> "The employer is reviewing your application. Keep your profile up to date."
                        "Shortlisted" -> "You're on the shortlist. Check your email for next steps from the employer."
                        "Withdrawn" -> "You withdrew this application. It remains in your history and cannot be resubmitted. The employer can no longer change its status."
                        "Selected" -> "The employer marked this application as selected. Confirm details with them directly."
                        else -> "This application was not selected. Your next opportunity is still ahead."
                    }
                    text(box, guidance, 14f)
                    if (application.getString("status") in listOf("Submitted", "Under Review", "Shortlisted")) {
                        button(box, "Withdraw application") {
                            AlertDialog.Builder(this).setTitle("Withdraw application?")
                                .setMessage("This cannot be undone. You will not be able to apply to this same vacancy again.")
                                .setNegativeButton("Keep application", null).setPositiveButton("Withdraw") { _, _ ->
                                    task({ store.execute("/applications/${application.getInt("id")}/withdraw", "POST", JSONObject()) }) { notice("Application withdrawn"); applications() }
                                }.show()
                        }
                    }
                }
                if (administrator) button(box, "Delete application record") {
                    AlertDialog.Builder(this).setTitle("Delete application?")
                        .setMessage("This permanently removes the application and its history. The graduate will be able to apply again if the vacancy is active.")
                        .setNegativeButton("Cancel", null).setPositiveButton("Delete") { _, _ ->
                            task({ store.execute("/applications/${application.getInt("id")}", "DELETE") }) { applications() }
                        }.show()
                }
                if (application.optString("availability").isNotBlank()) text(box, "Available: ${application.getString("availability")}", 14f)
                if (application.optString("introduction").isNotBlank()) {
                    text(box, "Candidate introduction", 14f, true); text(box, application.getString("introduction"), 14f)
                }
                if (employer || administrator) {
                    text(box, graduate.getString("name"), 18f, true)
                    text(box, "${graduate.getString("email")}\n${graduate.optString("education")}\n${graduate.optString("skills")}")
                    if (graduate.getBoolean("has_resume")) button(box, "Save candidate resume") {
                        pendingResumeUser = graduate.getInt("id")
                        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply { type = "application/pdf"; addCategory(Intent.CATEGORY_OPENABLE); putExtra(Intent.EXTRA_TITLE, "candidate-resume.pdf") }, 11)
                    }
                    val next = application.optJSONArray("allowed_statuses") ?: JSONArray()
                    if (employer && next.length() > 0) {
                    val status = select(box, "Next recruitment step", Array(next.length()) { next.getString(it) })
                    button(box, "Update status", true) {
                        val data = json("status" to status.selectedItem.toString())
                        AlertDialog.Builder(this).setTitle("Update application?").setMessage("Move ${graduate.getString("name")} to ${status.selectedItem}? Selected and Rejected are final.")
                            .setNegativeButton("Cancel", null).setPositiveButton("Update") { _, _ ->
                                task({ store.execute("/applications/${application.getInt("id")}", "PATCH", data) }) { notice("Status updated"); applications() }
                            }.show()
                    }
                    }
                }
            }
            if (matches == 0) emptyState("Nothing here yet.", if (list.length() == 0) "Your applications will appear here once submitted." else "No applications have this status. Try another filter.")
        }
    }
    private fun admin() {
        screen("Portal overview.", "Review approvals and manage platform access.", "admin")
        button(content, "Manage application records") { applicantJobId = 0; applications() }
        task({ store.execute("/admin/overview") }) {
            val jobs = it.getJSONArray("jobs")
            metrics(content, it.getInt("graduates").toString() to "Graduates", it.getInt("employers").toString() to "Employers", jobs.length().toString() to "Vacancies")
            metrics(content, it.getInt("applications").toString() to "Applications", it.getInt("pending").toString() to "Pending")
            text(content, "Pending approval", 22f, true)
            var count = 0
            each(jobs) { job -> if (job.getString("status") == "pending") { count++; adminJobCard(job) } }
            if (count == 0) emptyState("All caught up.", "New and edited vacancies awaiting approval appear here.")
        }
    }
    private fun adminJobCard(job: JSONObject) {
        val box = card(); text(box, job.getString("title"), 19f, true)
        text(box, job.getString("company")); badge(box, job.optString("lifecycle", job.getString("status")))
        button(box, "Review full vacancy", true) { selectedJob = job; adminReview(job) }
    }
    private fun adminJobs(filter: String = "all") {
        adminFilter = filter
        screen("Manage vacancies.", "Review active, pending, rejected, closed and expired roles.", "admin_jobs")
        button(content, "+ Add vacancy", true) { jobDraft = null; jobEditingId = 0; jobForm(null) }
        val choice = select(content, "Listing status", arrayOf("all", "pending", "approved", "rejected", "closed", "expired"), filter)
        button(content, "Filter") { adminJobs(choice.selectedItem.toString()) }
        task({ store.execute("/admin/overview") }) { response ->
            var count = 0
            each(response.getJSONArray("jobs")) { job ->
                if (filter == "all" || (filter == "expired" && job.optString("lifecycle") == "Expired") || (filter != "expired" && job.getString("status") == filter)) { count++; adminJobCard(job) }
            }
            if (count == 0) emptyState("No vacancies here.", "Try another status filter.")
        }
    }
    private fun adminReview(job: JSONObject, refreshed: Boolean = false) {
        if (!refreshed) { task({ store.execute("/jobs/${job.getInt("id")}") }) { selectedJob = it.getJSONObject("job"); adminReview(selectedJob!!, true) }; return }
        screen("Review vacancy.", "Check company information and role requirements before deciding.", "admin_review")
        fullJob(card(), job)
        val statuses = if (job.getString("status") == "pending") listOf("approved", "rejected", "closed") else listOf("pending", "closed")
        for (status in statuses) button(content, when (status) { "approved" -> "Approve vacancy"; "rejected" -> "Reject vacancy"; "pending" -> "Return for review"; else -> "Close vacancy" }, status == "approved") {
            AlertDialog.Builder(this).setTitle("Confirm listing change").setMessage("Set this vacancy to $status?")
                .setNegativeButton("Cancel", null).setPositiveButton("Confirm") { _, _ ->
                    task({ store.execute("/admin/jobs/${job.getInt("id")}", "PATCH", json("status" to status)) }) { adminJobs(adminFilter) }
                }.show()
        }
        button(content, "Edit vacancy") { jobEditingId = job.getInt("id"); jobDraft = JSONObject(job.toString()); jobForm(jobDraft) }
        button(content, "View applications") { applicantJobId = job.getInt("id"); applicationFilter = "All statuses"; applications() }
        button(content, "Delete vacancy") {
            AlertDialog.Builder(this).setTitle("Permanently delete vacancy?")
                .setMessage("This also deletes all applications and bookmarks for this vacancy. Close it instead if you want to keep those records.")
                .setNegativeButton("Cancel", null).setPositiveButton("Delete") { _, _ ->
                    task({ store.execute("/admin/jobs/${job.getInt("id")}", "DELETE") }) { selectedJob = null; adminJobs(adminFilter) }
                }.show()
        }
        button(content, "Back to jobs") { adminJobs(adminFilter) }
    }
    private fun adminUsers() {
        screen("Manage accounts.", "Enable or disable graduate and employer access.", "admin_users")
        task({ store.execute("/admin/overview") }) { response ->
            each(response.getJSONArray("users")) { u ->
                val box = card(); text(box, u.getString("name"), 18f, true)
                text(box, "${u.getString("email")}\n${u.getString("role")} · ${if (u.getBoolean("active")) "Active" else "Disabled"}")
                if (u.getString("role") != "admin") button(box, if (u.getBoolean("active")) "Disable account" else "Enable account") {
                    AlertDialog.Builder(this).setTitle("Change account access?").setMessage(u.getString("email")).setNegativeButton("Cancel", null).setPositiveButton("Confirm") { _, _ ->
                        task({ store.execute("/admin/users/${u.getInt("id")}", "PATCH", JSONObject().put("active", !u.getBoolean("active"))) }) { adminUsers() }
                    }.show()
                }
            }
        }
    }
    @Deprecated("Activity result API compatible with the native Android prototype")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (resultCode != RESULT_OK || user == null) return
        if (requestCode == 10) {
            task({
                val bytes = contentResolver.openInputStream(uri)?.use { stream ->
                    val buffer = java.io.ByteArrayOutputStream()
                    val chunk = ByteArray(8192)
                    while (true) {
                        val count = stream.read(chunk); if (count == -1) break
                        if (buffer.size() + count > 5 * 1024 * 1024 - 1024) throw IllegalArgumentException("PDF must be smaller than 5 MB.")
                        buffer.write(chunk, 0, count)
                    }
                    buffer.toByteArray()
                } ?: throw IllegalArgumentException("Cannot open PDF.")
                store.execute("/me/resume", "POST", pdf = bytes)
            }) { user = it.getJSONObject("user"); notice("Resume uploaded"); profile() }
        } else if (requestCode == 11) {
            val id = pendingResumeUser
            task({
                val bytes = store.download("/users/$id/resume")
                contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: throw IllegalArgumentException("Cannot save PDF.")
            }) { notice("Resume saved") }
        }
    }
    @Deprecated("Uses Activity navigation for this prototype")
    override fun onBackPressed() {
        if (busy) return
        when {
            page in listOf("login", "register", "welcome") -> jobs(lastQuery, lastLocation, lastKind)
            page == "apply" -> if (applyStep > 1) applicationStep(applyStep - 1) else cancelApplication()
            page == "profile" && draftJob != null -> if (user!!.optBoolean("profile_complete")) applicationStep(1) else cancelApplication()
            page == "preview" -> jobForm(jobDraft)
            page == "edit" -> cancelJobDraft()
            page == "detail" -> if (detailOrigin == "saved") savedJobs() else jobs(lastQuery, lastLocation, lastKind)
            page == "employer_detail" -> employerJobs()
            page == "admin_review" -> adminJobs(adminFilter)
            page == "applications" && applicantJobId != 0 -> { applicantJobId = 0; if (user!!.getString("role") == "employer" && selectedJob != null) employerDetails(selectedJob!!) else applications() }
            onboarding && page != "jobs" -> AlertDialog.Builder(this).setTitle("Finish profile setup").setMessage("Complete your profile to continue, or log out from Account.").setPositiveButton("OK", null).show()
            user != null && page !in listOf("jobs", "employer_home", "admin") -> home()
            else -> super.onBackPressed()
        }
    }
}
