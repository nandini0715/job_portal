# Archived Flask version — not used by the current Android app

These are the previous setup notes. The current app uses device-local SQLite; do not start Flask to run it. Existing backend data is preserved separately.

# ad

T.Y.B.Sc. Computer Science · Mini Project II · Academic year 2026–2027  
Student: **Jai Satyavan Petare (KCS19)** · Guide: **Ms. Sanika S. Gharat**

A native **Kotlin + XML Android application**, **Python Flask REST API**, and **MySQL database** implementing the supplied project synopsis. All three account roles use the Android application.

## Implemented features

- Graduate: registration/login, education and skills profile, PDF resume upload, search by title/skills/location/job type, applications and status tracking.
- Employer: registration/login, company profile, create/edit vacancies, view applicants, save their resumes, update application status.
- Administrator: overview counts, approve/reject/close listings, enable/disable graduate and employer accounts. Admin accounts are created through the server CLI, never public registration.
- Hashed passwords, signed 12-hour sessions, server-side role and ownership checks, private resume downloads, upload size checks and duplicate application prevention.
- New and edited jobs await approval. Disabled employers' vacancies disappear from search. Only approved jobs accept applications.

## Project layout

- `android/`: open this folder in Android Studio. The Gradle wrapper supports macOS/Linux and Windows.
- `backend/app.py`: application factory, database models, validation, REST routes and management commands.
- `backend/tests/test_api.py`: workflow and authorization integration tests.
- `compose.yaml`: optional local MySQL 8.4 container with persistent storage.
- `docs/API.md`: API contract and data relationships.

## 1. Start the backend

Use Python **3.11 or newer** (3.12/3.13 recommended). Run from the repository root:

```sh
python3 -m venv backend/.venv
source backend/.venv/bin/activate
pip install -r backend/requirements.txt
cd backend
cp .env.example .env
```

On Windows PowerShell:

```powershell
py -m venv backend/.venv
backend\.venv\Scripts\Activate.ps1
pip install -r backend/requirements.txt
cd backend
Copy-Item .env.example .env
```

Edit `backend/.env`: replace `SECRET_KEY` with a long random value. Generate one with `python -c "import secrets; print(secrets.token_hex(32))"`.

### MySQL (synopsis configuration)

Install MySQL locally or, with Docker Desktop running, execute `docker compose up -d mysql` from the repository root. The container creates the `job_portal` database and the development `portal` user automatically. Wait for MySQL to become healthy before initialization.

Keep this value in `backend/.env` for the default local container:

```ini
DATABASE_URL=mysql+pymysql://portal:portal_password@localhost:3306/job_portal
```

For an existing MySQL server, create the database/user and grant that user privileges on `job_portal`, then update the connection URL. URL-encode special characters in passwords. The Compose passwords are local demonstration defaults.

### Quick demonstration without MySQL

Set `DATABASE_URL=sqlite:///job_portal.db` in `backend/.env`. This creates a local SQLite database under `backend/instance`. The same API and app work with either database. Switching database URLs does not transfer existing data.

From `backend/`, with the virtual environment active:

```sh
flask --app app init-db
flask --app app seed-demo
flask --app app run --host 0.0.0.0 --port 5001
```

`seed-demo` is optional and creates fictional vacancies and these demonstration accounts, all with password **DemoPass123!**:

- Graduate: `graduate@demo.local`
- Employer: `employer@demo.local`
- Administrator: `admin@demo.local`

The demo graduate still needs a real PDF resume uploaded before applying. The seeder is repeatable and does not overwrite existing accounts. For a clean installation without demo users, run `flask --app app create-admin` after `init-db` instead.

## 2. Run the Android application

1. Open the **android** folder in Android Studio and let Gradle sync.
2. Use Android Studio's embedded JDK **17 or 21**, SDK Platform **35**, and an emulator/device running Android 8.0 (API 26) or newer.
3. Run the **app** configuration on an emulator or USB-connected device.
4. On the login screen, tap **Server** to set the API address:
   - Standard Android emulator: `http://10.0.2.2:5001/api` (default).
   - Physical phone: `http://YOUR_COMPUTER_LAN_IP:5001/api`. Connect both devices to the same network and allow inbound port 5001 in the computer firewall.
   - Port 5001 avoids the macOS AirTunes service that can occupy port 5000.
5. Sign in with a demo account or register as a graduate/employer.

Only debug builds permit HTTP for local testing. Release builds require an HTTPS backend address. Sessions and workflow drafts are encrypted using Android Keystore and restored after app recreation until logout or the 12-hour session expiry. The prototype uses native Android widgets and XML layouts, with no browser or WebView frontend.

Build a debug APK from `android/`:

```sh
./gradlew assembleDebug
```

Windows: `gradlew.bat assembleDebug`. Output: `android/app/build/outputs/apk/debug/app-debug.apk`.

## Demonstration walkthrough

1. Log in as employer, complete company name/location/introduction, preview and submit an entry-level vacancy; it appears as `pending`.
2. Log out, sign in as administrator and approve the vacancy.
3. Sign in as graduate, save education/skills and upload a PDF resume.
4. Search the vacancy, open it and apply. A second submission is rejected.
5. Sign in as employer, open Applicants, save the candidate's resume and progress from `Applied` to `Under Review`, then `Shortlisted` and `Selected`.
6. Sign in as graduate and confirm the updated status under Applications.

## Verification

From `backend/` with the virtual environment active:

```sh
python -m pytest -q
```

Tests use an isolated SQLite database and temporary resume files. They cover approval, filtering, profile prerequisites, duplicate applications, private resume access, employer ownership, account disabling, input validation and prevention of public admin registration. Run against MySQL separately before presenting the MySQL deployment.

From `android/`: `./gradlew assembleDebug lintDebug`.

## Prototype boundaries

This is a college demonstration, not an employment guarantee. PDF files are checked for extension, signature and size; they are not malware-scanned. Candidate profiles/resumes reflect the latest uploaded values rather than immutable application-time snapshots. Search lists are unpaginated. Password reset, email verification, push notifications, migration management, rate limiting, production hosting, backups and anti-abuse operations are future work. Use fictional/sample data for demonstrations. Do not expose the Flask development server or seeded credentials to the public internet.

## Verification performed in this workspace

- `python -m pytest -q`: **10 integration tests passed**.
- `./gradlew assembleDebug lintDebug`: **BUILD SUCCESSFUL**; lint has no errors; warnings remain for SDK targeting, backup compatibility and text localization.
- Installed and launched the debug APK on the Android API 36.1 emulator, signed in with the graduate demo account, and verified that **3 opportunities** loaded from the live Flask API.
- MySQL runtime was not tested because MySQL/Docker is not installed on this machine; automated tests and the running demo use SQLite.

The local demonstration has already been initialized in `backend/.env` with SQLite and a generated secret. The Flask development server was started on **port 5001**, and the emulator Server setting is `http://10.0.2.2:5001/api`. To restart it, run `flask --app app run --host 0.0.0.0 --port 5001` from `backend/` with the virtual environment activated. New installations default to port 5001. The old standard emulator address on port 5000 is migrated to 5001 automatically.


## UI and feature update

- Rounded cards, outlined accessible form fields, highlighted navigation, status badges and empty-state guidance.
- Saved jobs stored per graduate account, with remove actions and unavailable-vacancy labels.
- Application summary, status filters, and explanations of each application status.
- Profile readiness checklist for education, skills and PDF resume.
- Job sharing through the Android share chooser; the app does not send anything until the user chooses a destination.
- Compact, collapsible search filters; previous search values are retained while browsing.
- Already-applied indicators and direct access to application tracking.

For an existing installation, run `flask --app app init-db` from `backend/` and restart the backend to load the new routes. Then run **app** again in Android Studio to install the updated APK. This workspace's local database has already been updated.

The updated emulator smoke test confirmed login, job loading, existing application indicators, saving a job, viewing it in Saved, and removing it. Tests use SQLite; MySQL remains unverified locally.

## December 5 feature update

- Employers can choose/remove an application deadline using the Android date picker. Deadlines are inclusive UTC dates, checked by the API.
- Employers can close vacancies; reopening requires admin approval. Existing applicants remain available.
- Graduates can withdraw active applications after confirmation. Withdrawn applications stay in history and cannot be resubmitted or modified by the employer.
- Compact statistics tiles for graduates, employers and admins; shorter headings, less spacing, flatter buttons, and paired job-card actions.
- Server settings are available from Account. Changing the server signs the user out. Connection failures now explain how to start/check the backend.

Existing installations: run `flask --app app init-db`, restart Flask on port 5001, then install the updated Android app. The new `JobDeadline` table is additive and preserves current users/jobs/applications. This workspace has already been upgraded.

Verification: **5 backend integration tests passed**, Android debug build and lint passed, and the updated employer dashboard was visually checked on the Pixel emulator. The tests cover deadline boundaries/expiry, close/reopen ownership and approval, withdrawal permissions, finality and prevention of resubmission. MySQL runtime remains untested locally.

## Guided job applications

**View role** now shows a short role summary, skills/eligibility, salary/type/deadline, and an About company card. Employers add the new short descriptions from **My jobs → Edit vacancy**. Saving an edit requires admin approval again. Older listings without company text show an honest missing-information message.

**Start application** opens three steps:
1. Review profile, education, skills and attached resume. Edit missing details and return.
2. Add an optional introduction and choose when you can start.
3. Review, confirm sharing details with the employer, and submit.

A success screen links to tracking. Introductions and availability appear in the employer's Applicants view. Drafts are encrypted on device and restored within the active session. The database upgrade adds `JobDetails` and `ApplicationNote` without replacing existing data; run `flask --app app init-db` and restart the backend on other installations.

Validation for this update: **6 backend tests passed**, debug build and lint passed, and the updated View role screen was inspected on the emulator. No new application was submitted against the user's existing job records during the UI check.

## Connected recruitment workflow

- Each role has four dedicated tabs. Newly registered users complete their profile first; existing users return to their dashboard.
- Employers complete company name, location and introduction before creating/editing/reopening vacancies. Preview comes before submission, and edits/reopening require approval again. Vacancy details link to the applicants for that job.
- Graduates complete their profile and resume before applying, return to the same application after editing, and explicitly consent before submission. Search filters and drafts survive app recreation within the session.
- Application stages are Applied → Under Review → Shortlisted → Selected. Employers can reject at any active stage; graduates can withdraw. Selected, Rejected and Withdrawn are final.
- Admins review complete vacancy details, manage users and see pending approval counts; they cannot select candidates.

Upgrade with `flask --app app init-db`, restart the backend and install the updated APK. This adds CompanyProfile and normalizes legacy status labels without deleting users, jobs or applications. The local database upgrade preserved all 3 users, 3 jobs and 3 applications.

Validation: 10 backend integration tests pass, including the complete recruitment journey and final-status restrictions. Android debug build and lint pass. Employer login restoration and vacancy preview were verified on the emulator; the temporary draft and test account were removed. MySQL runtime remains unverified locally.
