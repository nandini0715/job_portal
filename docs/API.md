> Archived: these endpoints belong to the retained Flask prototype. The current Android app uses local SQLite and makes no HTTP requests. See LOCAL_DESIGN.md and the root README.

# REST API and database design

Base path: `/api`. JSON requests use `Content-Type: application/json`. All routes except authentication and health require `Authorization: Bearer TOKEN`. Errors return `{"error":"message"}` and an HTTP status. Tokens expire after 12 hours; disabled users are rejected on each request.

## Authentication and profile

- `GET /health`: server health.
- `POST /auth/register`: `name`, `email`, `password` (8–128 characters), `role` (`graduate`/`employer`), `company` (required for employers). Returns `token` and `user`.
- `POST /auth/login`: `email`, `password`. Returns `token` and `user`.
- `GET /me`: current `user`.
- `PUT /me`: update `name`, `education`, `skills`, `location`, `company`, employer `company_about`; email/role cannot be changed here.
- `POST /me/resume`: graduate only, multipart `resume` field containing PDF; request limit 5 MB, including multipart overhead.
- `GET /users/<id>/resume`: PDF attachment, accessible only to its owner, admin or an employer who has received an application from that graduate.

## Jobs

- `GET /jobs?q=&location=&skills=&job_type=`: approved vacancies from active employers. `q` matches title or skills. Returns `jobs`.
- `GET /employer/jobs`: employer's own listings, including pending/rejected/closed jobs.
- `POST /employer/jobs`: `title`, `description`, `skills`, `location`, `job_type`, optional `salary`; returns `job`. Automatically pending approval.
- `PUT /jobs/<id>`: same fields; owning employer only. Returns to pending approval.
- `GET /jobs/<id>`: available job, or a record accessible to its employer owner, admin, or graduate who saved/applied to it.
- `POST /jobs/<id>/apply`: graduate only; complete profile, resume and JSON `consent: true` required; returns `application`. One application per graduate per job.

Allowed job types: `Full-time`, `Part-time`, `Internship`, `Contract`. All listings are intended for fresh graduates; there is no experienced-only job category.

## Applications

- `GET /applications?job_id=`: graduate sees own submissions; employer sees applications to their jobs. Returns `applications` with job and candidate details.
- `PATCH /applications/<id>`: owning employer only, `status` follows Applied → Under Review → Shortlisted → Selected. Rejected is allowed from any active stage. Selected, Rejected and Withdrawn are final. Invalid transitions return 409; application responses include `allowed_statuses`.

## Administration

- `GET /admin/overview`: `users`, `jobs`, total `applications`, `graduates`, `employers` and `pending` counts.
- `PATCH /admin/jobs/<id>`: `status` from `pending`, `approved`, `rejected`, `closed`.
- `PATCH /admin/users/<id>`: boolean `active`. Admin accounts cannot be disabled through this route.

## Data relationships

- **User**: primary key `id`, unique `email`, password hash, role, active flag, profile fields, private resume filename.
- **Job**: primary key `id`, foreign key `employer_id → User.id`, vacancy fields, moderation status, timestamp.
- **Application**: primary key `id`, foreign keys `job_id → Job.id` and `graduate_id → User.id`, status, timestamp. Unique constraint on `(job_id, graduate_id)`.

PDF bytes are private files under the configured upload directory, while MySQL stores their generated filenames. Authentication signatures use `SECRET_KEY`; changing it invalidates existing sessions. Database tables are created by `init-db`, not automatically by the web server.

## Saved jobs

Graduate-only routes persist bookmarks per account:

- `GET /saved-jobs`: returns `jobs`, each with an `available` flag. Closed listings and disabled employers remain visible as unavailable so the graduate can remove them.
- `PUT /saved-jobs/<id>`: save an approved job from an active employer; repeated saves do not create duplicates.
- `DELETE /saved-jobs/<id>`: remove only the current graduate's bookmark; repeated removal succeeds.

**SavedJob** has foreign keys to User and Job with a unique `(graduate_id, job_id)` constraint. For existing databases, run `flask --app app init-db` once and restart Flask; this adds the table without deleting existing records.

## Deadlines and lifecycle controls

Job creation/editing accepts optional `deadline` in `YYYY-MM-DD` format. Use an empty string to remove it; omit it on edit to preserve it. New deadlines must be today or later in UTC. Jobs accept applications through the entire deadline day (UTC), then disappear from search; saved jobs show them as unavailable. `JobDeadline` is a separate table keyed by `job_id`, so `init-db` upgrades existing installations without altering or deleting existing job records.

- `PATCH /employer/jobs/<id>/status`: owning employer sends `{"action":"close"}` to stop new applications. Send `{"action":"reopen"}` for a closed vacancy to return it to **pending admin approval**. An expired deadline must be edited first.
- `POST /applications/<id>/withdraw`: the graduate owner may withdraw Applied, Under Review or Shortlisted applications. Returns the record with status **Withdrawn**. This is final: it does not delete the record, permit resubmission or allow employer status changes. Selected and Rejected applications cannot be withdrawn.

Run `flask --app app init-db` and restart Flask before installing this app update. Deadlines are checked on each search/save/apply request; no scheduled task is necessary.

## Short role details and application notes

Job create/edit supports optional `company_about`, `role_highlights` and `eligibility`, each at most 500 characters. These fields are stored per vacancy in the additive `JobDetails` table. Omitted fields are preserved on edit; empty strings clear them. Employers maintain these descriptions; the app does not invent missing company facts.

`POST /jobs/<id>/apply` also accepts optional `introduction` (max 1,000 characters) and `availability` (max 120). Both are stored in `ApplicationNote` and returned with the application to its graduate and authorized employer. Notes are optional, but all clients must send `consent: true`. Profile prerequisites, vacancy availability and duplicate checks remain enforced by the API.

The Android application presents profile review, introduction/availability and final confirmation as three steps. Nothing is sent until Submit. Back preserves notes within the current activity; Cancel asks before discarding. Drafts and session tokens are encrypted on device using Android Keystore, restored after activity recreation, and cleared on logout or expiration. Users can edit their profile and return to the application. The final confirmation shares the current profile and resume, not an immutable document snapshot.

Upgrade: `flask --app app init-db`, restart Flask and install the new APK. Existing records are retained.

## Profile and lifecycle gates

User responses include `profile_complete` and `company_about`. Graduates need name, education, skills and resume; employers need name, company, location and company introduction. Employer posting, editing and reopening require a complete profile (409 otherwise). CompanyProfile is additive and keyed by user ID.

Job responses include computed `lifecycle`: Pending Approval, Active, Closed, Expired, Rejected or Inactive. The stored approval status remains `approved` while an eligible vacancy is Active. Admin approve/reject decisions require a pending vacancy; expired vacancies and disabled employers cannot be approved. Closing never removes applications.

`init-db` is idempotent and normalizes Submitted → Applied, Under review → Under Review and Hired → Selected without deleting existing records.
