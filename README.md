# Graduate Launch — Local SQLite Edition

T.Y.B.Sc. Computer Science Mini Project II · Jai Satyavan Petare · KCS19

The Android app now runs entirely on the device using Kotlin, XML, AndroidX Core and Android SQLite APIs. No Flask process, API address, internet connection or separate SQLite installation is needed. The existing green theme and guided application flow are retained.

## Run

1. Open the `android` folder in Android Studio and let Gradle sync.
2. Select an emulator or Android phone (Android 8.0 / API 26 or later).
3. Run the `app` configuration.
4. The app opens on Home. Browse and search active jobs without signing in; use Login or Register / Sign Up for saved jobs, applications and your profile.

Demo emails: `graduate@demo.local`, `employer@demo.local`, `admin@demo.local`. All use `DemoPass123!`. Public registration cannot create administrators. Demo users and 15 fictional jobs across all six categories are created when the local database is first opened; no applications or bookmarks are seeded. The graduate must attach a PDF resume before applying. Database version 2 adds 12 detailed sample roles once to existing installations while preserving accounts, jobs, bookmarks and applications. Sample salaries are illustrative; deleted sample roles are not recreated on every launch.

## Local data and existing installations

`graduate_portal.db` is created inside the Android app’s private database directory. It contains `users`, `student_profile`, `jobs`, `applications`, `saved_jobs` and `sessions`. PDF resumes are stored as BLOBs in `student_profile`. Passwords use salted PBKDF2 hashes; session tokens and form drafts use Android Keystore encryption. Session verification is local and expires after 12 hours.

All accounts on one installation share its local job listings. Different phones and emulators do not synchronize. To demonstrate recruitment, switch between employer, admin and graduate accounts on the same device. Clearing app storage or uninstalling deletes its local data. Backups are disabled.

The unused server code and setup files have been removed. Previous server data is retained privately under `.local-backup/legacy-backend/`, excluded from Git. It is not imported or synchronized by the Android app. Sign in to the local accounts on your device.

## Features

- Graduate: profile/resume, title/skills/location/category/type search, saved jobs, detailed roles, three-step application with consent, status tracking and withdrawal.
- Employer: company profile, vacancy preview, submit/edit/reopen for approval, applicants, private resume export, recruitment status updates and closing jobs.
- Admin: create/edit/approve/reject/close/delete vacancies, review/delete application records, enable/disable accounts and summary counts. Deletion asks for confirmation and removes associated application/bookmark records when a job is deleted.
- Applications: Submitted → Under Review → Shortlisted → Selected. Rejected and Withdrawn are also final. Duplicate applications are blocked unless an admin explicitly deletes the application record.
- Only approved, active and non-expired vacancies accept applications. Editing/reopening requires approval again.

## Inspect SQLite in Android Studio

Run the app, then open **View → Tool Windows → App Inspection → Database Inspector**. Select the running `com.graduate.jobportal` process and expand `graduate_portal.db`. A debug build on API 26+ is required. Inspect user-facing fields rather than password hashes or session records.

## Build and validation

From `android/`, with a JDK compatible with the project and an Android SDK installed:

```sh
./gradlew assembleDebug lintDebug
./gradlew connectedDebugAndroidTest
```

Windows: use `gradlew.bat`. Instrumentation tests need a running emulator/device. Tests create isolated temporary databases and do not modify the app’s actual database. They cover recruitment, admin CRUD, category filters, local persistence, session expiry, roles, consent, private resumes, final statuses, deadlines and cascading deletion.

APK: `android/app/build/outputs/apk/debug/app-debug.apk`.

## Documentation alignment

The user selected a fully local SQLite implementation. The synopsis should therefore describe a three-layer **on-device** architecture: Android presentation → Kotlin business logic → SQLite. Remove Flask, REST APIs, JSON network responses, Retrofit and Postman from the current implementation description. Kotlin is the language; SQLite is the database, not a language. AndroidX Core is used for main-thread dispatch. Native SQLite APIs perform CRUD.

See `docs/LOCAL_DESIGN.md` for the schema, requirements and workflow diagrams. No backend service is required for this version.

Validation completed: `assembleDebug lintDebug connectedDebugAndroidTest` succeeded on the Pixel 9 emulator; all 7 SQLite instrumentation tests passed. Lint reports no errors (SDK/localization warnings remain).
Local admin login, dashboard counts and the employer-assignment field in Add vacancy were also checked on the emulator. The unsaved test form was discarded.

### Public browsing

Home is the launch screen, including for signed-out users. Guests can search active, approved jobs and read their details. Saving, applying and personal or administrative records require authentication. Login and Registration return to Home with the back button; login opens the role dashboard and registration continues to profile setup. Cold starts with a valid session open Home; recreation restores the current signed-in workflow.
