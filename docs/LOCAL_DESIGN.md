# Local SQLite project specification

This document describes the implemented local edition selected by the project owner. The unused server implementation has been removed; this repository contains the local Android implementation.

## Scope and SRS

The system supports fresh graduates, final-year students, employers and an administrator on one Android installation. It organizes entry-level job information and application records. It does not guarantee employment, send notifications or synchronize multiple devices.

Functional requirements:

1. Register graduates and employers, validate credentials, prohibit public admin registration and maintain an expiring local session.
2. Store personal details and separate student profiles with education, skills and a PDF resume. Require a complete profile before applying.
3. Let employers maintain company details, preview vacancies, submit for approval and manage applicants belonging to their vacancies.
4. Search active approved vacancies by title/skills, location, category and employment type. Display salary, eligibility, descriptions, company and deadline.
5. Apply through profile review, optional introduction/availability and consent. Prevent duplicate submissions. Preserve drafts while navigating.
6. Track Submitted, Under Review, Shortlisted, Selected, Rejected and Withdrawn states. The last three are final. Allow withdrawal only from active stages.
7. Let admins create, edit, approve, reject, close and delete listings; enable/disable non-admin users; inspect/delete application records. Require explicit UI confirmation for permanent deletion.
8. Store all recruitment data locally. Require no server connection. Provide loading, validation, empty and expired-session states.

Non-functional requirements:

- Android 8.0+ (minSdk 26), Kotlin/XML frontend, AndroidX Core and native SQLite APIs.
- SQLite operations run on the activity worker thread. UI results are dispatched through AndroidX Core to the main thread.
- Parameterized queries, transactional writes, unique constraints and foreign keys protect consistency.
- Passwords are salted PBKDF2-HMAC-SHA256 hashes. Session lookup uses token hashes; the client token and drafts are encrypted using Android Keystore.
- Private resume access is checked against the signed-in role and application ownership.
- App data is private to the installation. No INTERNET permission is declared. Clearing app storage/uninstalling loses data; backups are disabled.
- There is no offline synchronization queue: SQLite is the source of truth, not a cache.

## Architecture

```mermaid
flowchart LR
    U[Graduate / Employer / Admin] --> A[MainActivity: Kotlin + XML]
    A --> L[LocalStore: validation and role checks]
    L --> D[(PortalDatabase: SQLite)]
    A --> S[SessionStore: encrypted token and drafts]
```

LocalStore preserves internal command names and JSON data objects to reuse the existing screens. These are in-process function calls, not HTTP or REST APIs. No Retrofit or Postman is needed for this edition.

## Database schema and class relationships

- `users`: id, name, unique case-insensitive email, password_hash, role, active, location, company, company_about.
- `student_profile`: user_id primary/foreign key, education, skills, resume PDF BLOB.
- `jobs`: id, employer_id (employer responsible for reviewing applicants; admins choose this account when creating a vacancy), title, description, skills, location, category, job_type, salary, company, company_about, role_highlights, eligibility, deadline, status, created_at.
- `applications`: id, job_id, graduate_id, status, introduction, availability, created_at. Unique job/graduate pair.
- `saved_jobs`: graduate_id and job_id composite primary key.
- `sessions`: token_hash, user_id, expires_at.

Deleting a vacancy cascades to its applications and bookmarks. Deleting an application is an explicit administrative reset: the graduate can submit again if the role remains active. Closing a vacancy preserves its records. Only the app's local data is affected; previous server data is retained in a private, Git-ignored local backup.

```mermaid
classDiagram
    class User {
        id
        name
        email
        role
        active
    }
    class StudentProfile {
        user_id
        education
        skills
        resume
    }
    class Job {
        id
        employer_id
        category
        status
        deadline
    }
    class Application {
        id
        graduate_id
        job_id
        status
    }
    class SavedJob {
        graduate_id
        job_id
    }
    class Session {
        token_hash
        user_id
        expires_at
    }
    User "1" --> "0..1" StudentProfile
    User "1" --> "0..*" Job : creates
    User "1" --> "0..*" Application : submits
    Job "1" --> "0..*" Application
    User "1" --> "0..*" SavedJob
    Job "1" --> "0..*" SavedJob
    User "1" --> "0..*" Session
```

## Use cases

```mermaid
flowchart LR
    G[Graduate] --> GP[Complete profile and attach resume]
    G --> S[Search and save vacancies]
    G --> AP[Review and submit application]
    G --> T[Track or withdraw application]
    E[Employer] --> CP[Complete company profile]
    E --> J[Create / edit / preview / close vacancy]
    E --> R[Review applicants and progress status]
    AD[Administrator] --> M[Create / edit / approve / close / delete jobs]
    AD --> AU[Enable or disable users]
    AD --> AR[Review or delete application records]
```

## Application submission sequence

```mermaid
sequenceDiagram
    actor Graduate
    participant UI as Android screens
    participant Store as LocalStore
    participant DB as SQLite
    Graduate->>UI: Apply Now
    UI->>Store: Read current profile
    Store->>DB: Select user and student profile
    DB-->>UI: Profile readiness
    UI-->>Graduate: Profile, information and review steps
    Graduate->>UI: Confirm consent and submit
    UI->>Store: Submit application
    Store->>DB: Transaction: validate session, vacancy, profile and uniqueness
    Store->>DB: Insert application with Submitted status
    DB-->>Store: Commit
    Store-->>UI: Application record
    UI-->>Graduate: Confirmation and tracking action
```

## Work breakdown and planning

The work breakdown is: (1) requirements and schema, (2) local persistence/authentication, (3) graduate flow, (4) employer/admin management, (5) integration and validation, and (6) documentation/demo. Git tracks source changes; generated databases and build outputs are ignored.

Suggested college reporting schedule (planning template, not a claim about actual development dates):

```mermaid
gantt
    title Suggested mini-project schedule
    dateFormat YYYY-MM-DD
    axisFormat %d %b
    section Design
    Requirements and schema :a, 2026-12-07, 2d
    section Implementation
    Local authentication and profiles :b, after a, 2d
    Job search and applications :c, after b, 3d
    Employer and admin controls :d, after c, 3d
    section Validation
    Integration tests and corrections :e, after d, 2d
    Documentation and demonstration :f, after e, 2d
```

## Demonstration procedure

1. On one device, sign in as employer; complete the company profile if necessary.
2. Create a vacancy with a category, preview it and submit for approval.
3. Log out, sign in as admin, review the pending vacancy and approve it.
4. Sign in as graduate, complete education/skills, attach a PDF and find the vacancy by category/location.
5. Save it, open role details, finish the three application steps and submit with consent.
6. Sign in as employer and advance Submitted → Under Review → Shortlisted → Selected.
7. Sign in as graduate and verify tracking, then as employer to close the vacancy.
8. Use admin review/delete on a separate disposable vacancy to demonstrate permanent deletion with its confirmation dialog.

No network connectivity is needed for any of these steps. Do not claim cross-device recruitment or server/API testing for the local edition.
