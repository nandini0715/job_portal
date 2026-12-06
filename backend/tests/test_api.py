import io
import pytest
from app import create_app, db, User
from werkzeug.security import generate_password_hash


@pytest.fixture()
def client(tmp_path):
    app = create_app({'TESTING': True, 'SECRET_KEY': 'test-secret', 'SQLALCHEMY_DATABASE_URI': 'sqlite://', 'UPLOAD_FOLDER': str(tmp_path)})
    with app.app_context():
        db.create_all()
        db.session.add(User(name='Admin', email='admin@test.com', password_hash=generate_password_hash('password123'), role='admin'))
        db.session.commit()
    yield app.test_client()


def register(client, role, email):
    response = client.post('/api/auth/register', json={'name': role, 'email': email, 'password': 'password123', 'role': role, 'company': 'Demo Co'})
    assert response.status_code == 201
    headers = {'Authorization': 'Bearer ' + response.json['token']}
    if role == 'employer':
        client.put('/api/me', headers=headers, json={'location': 'Mumbai', 'company_about': 'A sample graduate employer.'})
    return headers, response.json['user']['id']


def admin(client):
    response = client.post('/api/auth/login', json={'email': 'admin@test.com', 'password': 'password123'})
    return {'Authorization': 'Bearer ' + response.json['token']}


def vacancy(client, headers):
    response = client.post('/api/employer/jobs', headers=headers, json={'title': 'Android Fresher', 'description': 'Entry level', 'skills': 'Kotlin', 'location': 'Mumbai', 'job_type': 'Full-time', 'salary': '3 LPA'})
    assert response.status_code == 201
    return response.json['job']['id']


def test_full_recruitment_flow_and_permissions(client):
    graduate, uid = register(client, 'graduate', 'grad@test.com')
    employer, _ = register(client, 'employer', 'emp@test.com')
    stranger, _ = register(client, 'employer', 'other@test.com')
    administrator = admin(client)
    jid = vacancy(client, employer)
    assert client.get('/api/jobs', headers=graduate).json['jobs'] == []
    assert client.post(f'/api/jobs/{jid}/apply', headers=graduate, json={'consent': True}).status_code == 409
    assert client.patch(f'/api/admin/jobs/{jid}', headers=employer, json={'status': 'approved'}).status_code == 403
    assert client.patch(f'/api/admin/jobs/{jid}', headers=administrator, json={'status': 'approved'}).status_code == 200
    assert len(client.get('/api/jobs?q=Kotlin&location=Mumbai&job_type=Full-time', headers=graduate).json['jobs']) == 1
    assert client.get('/api/jobs?location=Delhi', headers=graduate).json['jobs'] == []
    assert client.post(f'/api/jobs/{jid}/apply', headers=graduate, json={'consent': True}).status_code == 400
    client.put('/api/me', headers=graduate, json={'education': 'BSc CS', 'skills': 'Kotlin, SQL'})
    response = client.post('/api/me/resume', headers=graduate, data={'resume': (io.BytesIO(b'%PDF-1.4\nTest'), 'resume.pdf')})
    assert response.status_code == 200
    assert client.get(f'/api/users/{uid}/resume', headers=employer).status_code == 403
    applied = client.post(f'/api/jobs/{jid}/apply', headers=graduate, json={'consent': True})
    assert applied.status_code == 201
    aid = applied.json['application']['id']
    assert client.post(f'/api/jobs/{jid}/apply', headers=graduate, json={'consent': True}).status_code == 409
    assert client.get(f'/api/users/{uid}/resume', headers=employer).status_code == 200
    assert client.get(f'/api/users/{uid}/resume', headers=stranger).status_code == 403
    assert client.get('/api/applications', headers=stranger).json['applications'] == []
    assert client.patch(f'/api/applications/{aid}', headers=stranger, json={'status': 'Hired'}).status_code == 403
    assert client.patch(f'/api/applications/{aid}', headers=employer, json={'status': 'Under Review'}).status_code == 200
    assert client.patch(f'/api/applications/{aid}', headers=employer, json={'status': 'Shortlisted'}).status_code == 200
    assert client.get('/api/applications', headers=graduate).json['applications'][0]['status'] == 'Shortlisted'
    assert client.patch(f'/api/admin/users/{uid}', headers=administrator, json={'active': False}).status_code == 200
    assert client.get('/api/me', headers=graduate).status_code == 401


def test_validation_and_role_escalation(client):
    assert client.get('/api/jobs').status_code == 401
    assert client.post('/api/auth/register', json={'role': 'admin'}).status_code == 400
    assert client.post('/api/auth/login', json=[]).status_code == 400
    grad, _ = register(client, 'graduate', 'grad@test.com')
    assert client.post('/api/auth/register', json={'name': 'X', 'email': 'grad@test.com', 'password': 'password123', 'role': 'graduate'}).status_code == 409
    assert client.get('/api/admin/overview', headers=grad).status_code == 403
    assert client.post('/api/employer/jobs', headers=grad, json={}).status_code == 403
    assert client.put('/api/me', headers=grad, json={'role': 'admin'}).json['user']['role'] == 'graduate'
    assert client.put('/api/me', headers=grad, json={'skills': 123}).status_code == 400
    assert client.post('/api/me/resume', headers=grad, data={'resume': (io.BytesIO(b'not a PDF'), 'file.pdf')}).status_code == 400
    assert client.post('/api/me/resume', headers=grad, data={'resume': (io.BytesIO(b'%PDF-' + b'x' * (5 * 1024 * 1024)), 'file.pdf')}).status_code == 413


def test_edit_requires_reapproval_and_employer_ownership(client):
    owner, owner_id = register(client, 'employer', 'owner@test.com')
    other, _ = register(client, 'employer', 'other@test.com')
    grad, _ = register(client, 'graduate', 'grad@test.com')
    administrator = admin(client)
    jid = vacancy(client, owner)
    data = {'title': 'Updated', 'description': 'Entry level', 'skills': 'SQL', 'location': 'Pune', 'job_type': 'Internship'}
    assert client.put(f'/api/jobs/{jid}', headers=other, json=data).status_code == 403
    client.patch(f'/api/admin/jobs/{jid}', headers=administrator, json={'status': 'approved'})
    assert client.put(f'/api/jobs/{jid}', headers=owner, json=data).json['job']['status'] == 'pending'
    assert client.get('/api/jobs', headers=grad).json['jobs'] == []
    client.patch(f'/api/admin/jobs/{jid}', headers=administrator, json={'status': 'approved'})
    client.patch(f'/api/admin/users/{owner_id}', headers=administrator, json={'active': False})
    assert client.get('/api/jobs', headers=grad).json['jobs'] == []
    assert client.post(f'/api/jobs/{jid}/apply', headers=grad, json={'consent': True}).status_code == 409


def test_saved_jobs_are_private_persistent_and_removable_when_closed(client):
    graduate, _ = register(client, 'graduate', 'saved@test.com')
    other, _ = register(client, 'graduate', 'other@test.com')
    employer, eid = register(client, 'employer', 'employer@test.com')
    administrator = admin(client)
    jid = vacancy(client, employer)
    assert client.put(f'/api/saved-jobs/{jid}', headers=graduate).status_code == 409
    client.patch(f'/api/admin/jobs/{jid}', headers=administrator, json={'status': 'approved'})
    assert client.put(f'/api/saved-jobs/{jid}', headers=employer).status_code == 403
    assert client.put(f'/api/saved-jobs/{jid}', headers=graduate).json == {'saved': True}
    assert client.put(f'/api/saved-jobs/{jid}', headers=graduate).status_code == 200
    assert len(client.get('/api/saved-jobs', headers=graduate).json['jobs']) == 1
    assert client.get('/api/saved-jobs', headers=other).json['jobs'] == []
    login = client.post('/api/auth/login', json={'email': 'saved@test.com', 'password': 'password123'})
    renewed = {'Authorization': 'Bearer ' + login.json['token']}
    assert client.get('/api/saved-jobs', headers=renewed).json['jobs'][0]['available'] is True
    client.patch(f'/api/admin/users/{eid}', headers=administrator, json={'active': False})
    assert client.get('/api/saved-jobs', headers=renewed).json['jobs'][0]['available'] is False
    client.patch(f'/api/admin/jobs/{jid}', headers=administrator, json={'status': 'closed'})
    assert client.put(f'/api/saved-jobs/{jid}', headers=renewed).status_code == 409
    assert client.delete(f'/api/saved-jobs/{jid}', headers=other).status_code == 200
    assert len(client.get('/api/saved-jobs', headers=renewed).json['jobs']) == 1
    assert client.delete(f'/api/saved-jobs/{jid}', headers=renewed).json == {'saved': False}
    assert client.delete(f'/api/saved-jobs/{jid}', headers=renewed).status_code == 200
    assert client.get('/api/saved-jobs', headers=renewed).json['jobs'] == []


def test_deadlines_closing_reopening_and_withdrawal(client):
    from datetime import datetime, timezone, timedelta
    from app import Job
    graduate, _ = register(client, 'graduate', 'workflow@test.com')
    other, _ = register(client, 'graduate', 'different@test.com')
    employer, _ = register(client, 'employer', 'hiring@test.com')
    stranger, _ = register(client, 'employer', 'stranger@test.com')
    administrator = admin(client)
    today = datetime.now(timezone.utc).date()
    data = {'title': 'Junior developer', 'description': 'Fresher role', 'skills': 'SQL', 'location': 'Pune', 'job_type': 'Full-time', 'deadline': str(today)}
    for invalid in ['not-a-date', str(today - timedelta(days=1))]:
        assert client.post('/api/employer/jobs', headers=employer, json=data | {'deadline': invalid}).status_code == 400
    response = client.post('/api/employer/jobs', headers=employer, json=data)
    assert response.status_code == 201
    jid = response.json['job']['id']
    assert response.json['job']['deadline'] == str(today)
    client.patch(f'/api/admin/jobs/{jid}', headers=administrator, json={'status': 'approved'})
    assert len(client.get('/api/jobs', headers=graduate).json['jobs']) == 1
    assert client.patch(f'/api/employer/jobs/{jid}/status', headers=stranger, json={'action': 'close'}).status_code == 403
    client.put('/api/me', headers=graduate, json={'education': 'BSc', 'skills': 'SQL'})
    client.post('/api/me/resume', headers=graduate, data={'resume': (io.BytesIO(b'%PDF-1.4 Test'), 'cv.pdf')})
    aid = client.post(f'/api/jobs/{jid}/apply', headers=graduate, json={'consent': True}).json['application']['id']
    assert client.post(f'/api/applications/{aid}/withdraw', headers=other).status_code == 403
    assert client.post(f'/api/applications/{aid}/withdraw', headers=employer).status_code == 403
    assert client.post(f'/api/applications/{aid}/withdraw', headers=graduate).json['application']['status'] == 'Withdrawn'
    assert client.post(f'/api/applications/{aid}/withdraw', headers=graduate).status_code == 409
    assert client.patch(f'/api/applications/{aid}', headers=employer, json={'status': 'Hired'}).status_code == 409
    assert client.post(f'/api/jobs/{jid}/apply', headers=graduate, json={'consent': True}).status_code == 409
    assert client.patch(f'/api/employer/jobs/{jid}/status', headers=employer, json={'action': 'close'}).json['job']['status'] == 'closed'
    assert client.get('/api/jobs', headers=graduate).json['jobs'] == []
    reopened = client.patch(f'/api/employer/jobs/{jid}/status', headers=employer, json={'action': 'reopen'})
    assert reopened.json['job']['status'] == 'pending'
    assert client.get('/api/jobs', headers=graduate).json['jobs'] == []
    client.patch(f'/api/admin/jobs/{jid}', headers=administrator, json={'status': 'approved'})
    client.put(f'/api/saved-jobs/{jid}', headers=graduate)
    with client.application.app_context():
        db.session.get(Job, jid).deadline_record.closes_on = today - timedelta(days=1)
        db.session.commit()
    assert client.get('/api/jobs', headers=graduate).json['jobs'] == []
    assert client.get('/api/saved-jobs', headers=graduate).json['jobs'][0]['available'] is False
    assert client.post(f'/api/jobs/{jid}/apply', headers=graduate, json={'consent': True}).status_code == 409
    assert client.put(f'/api/saved-jobs/{jid}', headers=graduate).status_code == 409
    client.patch(f'/api/employer/jobs/{jid}/status', headers=employer, json={'action': 'close'})
    assert client.patch(f'/api/employer/jobs/{jid}/status', headers=employer, json={'action': 'reopen'}).status_code == 409
    updated = client.put(f'/api/jobs/{jid}', headers=employer, json=data | {'deadline': ''})
    assert updated.json['job']['deadline'] == ''
    assert updated.json['job']['status'] == 'pending'


def test_company_details_and_application_introduction(client):
    grad, _ = register(client, 'graduate', 'intro@test.com')
    employer, _ = register(client, 'employer', 'company@test.com')
    stranger, _ = register(client, 'employer', 'unrelated@test.com')
    data = {'title': 'Junior developer', 'description': 'Long description', 'skills': 'Python', 'location': 'Pune', 'job_type': 'Full-time', 'company_about': 'We build education software.', 'role_highlights': 'Build and test APIs.', 'eligibility': 'BSc CS graduates.'}
    assert client.post('/api/employer/jobs', headers=employer, json=data | {'company_about': 'x' * 501}).status_code == 400
    job = client.post('/api/employer/jobs', headers=employer, json=data).json['job']
    jid = job['id']
    assert job['company_about'] == data['company_about']
    assert job['role_highlights'] == data['role_highlights']
    client.patch(f'/api/admin/jobs/{jid}', headers=admin(client), json={'status': 'approved'})
    assert client.get('/api/jobs', headers=grad).json['jobs'][0]['eligibility'] == data['eligibility']
    client.put('/api/me', headers=grad, json={'education': 'BSc CS', 'skills': 'Python'})
    client.post('/api/me/resume', headers=grad, data={'resume': (io.BytesIO(b'%PDF-1.4 Test'), 'resume.pdf')})
    assert client.post(f'/api/jobs/{jid}/apply', headers=grad, json={'consent': True, 'introduction': 'x' * 1001}).status_code == 400
    assert client.get('/api/applications', headers=grad).json['applications'] == []
    note = {'consent': True, 'introduction': 'I enjoy building Python APIs.', 'availability': 'Within 2 weeks'}
    result = client.post(f'/api/jobs/{jid}/apply', headers=grad, json=note)
    assert result.status_code == 201
    assert result.json['application']['introduction'] == note['introduction']
    assert client.get('/api/applications', headers=employer).json['applications'][0]['availability'] == note['availability']
    assert client.get('/api/applications', headers=stranger).json['applications'] == []
    assert client.post(f'/api/jobs/{jid}/apply', headers=grad, json=note).status_code == 409


def test_complete_recruitment_journey_and_final_statuses(client):
    employer, _ = register(client, 'employer', 'journey-employer@test.com')
    graduate, _ = register(client, 'graduate', 'journey-grad@test.com')
    administrator = admin(client)
    jid = vacancy(client, employer)
    assert client.get('/api/jobs', headers=graduate).json['jobs'] == []
    assert client.get(f'/api/jobs/{jid}', headers=graduate).status_code == 404
    assert client.get(f'/api/jobs/{jid}', headers=employer).json['job']['lifecycle'] == 'Pending Approval'
    assert client.patch(f'/api/admin/jobs/{jid}', headers=administrator, json={'status': 'approved'}).status_code == 200
    assert client.get('/api/jobs', headers=graduate).json['jobs'][0]['lifecycle'] == 'Active'
    client.put('/api/me', headers=graduate, json={'education': 'BSc', 'skills': 'Kotlin'})
    client.post('/api/me/resume', headers=graduate, data={'resume': (io.BytesIO(b'%PDF-1.4 Test'), 'cv.pdf')})
    assert client.post(f'/api/jobs/{jid}/apply', headers=graduate, json={}).status_code == 400
    response = client.post(f'/api/jobs/{jid}/apply', headers=graduate, json={'consent': True, 'introduction': 'Ready to learn', 'availability': 'Immediately'})
    aid = response.json['application']['id']
    assert response.json['application']['status'] == 'Applied'
    assert client.patch(f'/api/applications/{aid}', headers=employer, json={'status': 'Selected'}).status_code == 409
    assert client.patch(f'/api/applications/{aid}', headers=administrator, json={'status': 'Under Review'}).status_code == 403
    for status in ['Under Review', 'Shortlisted', 'Selected']:
        assert client.patch(f'/api/applications/{aid}', headers=employer, json={'status': status}).status_code == 200
        tracked = client.get('/api/applications', headers=graduate).json['applications'][0]
        assert tracked['status'] == status
    assert tracked['allowed_statuses'] == []
    for status in ['Applied', 'Under Review', 'Shortlisted', 'Rejected', 'Selected']:
        assert client.patch(f'/api/applications/{aid}', headers=employer, json={'status': status}).status_code == 409
    assert client.post(f'/api/applications/{aid}/withdraw', headers=graduate).status_code == 409
    assert client.patch(f'/api/employer/jobs/{jid}/status', headers=employer, json={'action': 'close'}).status_code == 200
    assert client.get('/api/jobs', headers=graduate).json['jobs'] == []
    assert client.get(f'/api/jobs/{jid}', headers=graduate).json['job']['lifecycle'] == 'Closed'
    assert len(client.get(f'/api/applications?job_id={jid}', headers=employer).json['applications']) == 1
    assert client.get('/api/applications?job_id=99999', headers=employer).json['applications'] == []
    overview = client.get('/api/admin/overview', headers=administrator).json
    assert overview['graduates'] == 1 and overview['employers'] == 1 and overview['applications'] == 1


def test_incomplete_company_profile_and_rejection(client):
    result = client.post('/api/auth/register', json={'name': 'Owner', 'company': 'Startup', 'email': 'incomplete@test.com', 'password': 'password123', 'role': 'employer'})
    headers = {'Authorization': 'Bearer ' + result.json['token']}
    assert result.json['user']['profile_complete'] is False
    data = {'title': 'Junior developer', 'description': 'Entry level', 'skills': 'SQL', 'location': 'Pune', 'job_type': 'Full-time'}
    assert client.post('/api/employer/jobs', headers=headers, json=data).status_code == 409
    profile = client.put('/api/me', headers=headers, json={'location': 'Pune', 'company_about': 'Education software company.'})
    assert profile.json['user']['profile_complete'] is True
    jid = client.post('/api/employer/jobs', headers=headers, json=data).json['job']['id']
    administrator = admin(client)
    assert client.patch(f'/api/admin/jobs/{jid}', headers=administrator, json={'status': 'rejected'}).status_code == 200
    assert client.patch(f'/api/admin/jobs/{jid}', headers=administrator, json={'status': 'approved'}).status_code == 409
    assert client.put(f'/api/jobs/{jid}', headers=headers, json=data).json['job']['status'] == 'pending'
    assert client.patch(f'/api/admin/jobs/{jid}', headers=administrator, json={'status': 'approved'}).status_code == 200


def test_rejected_application_is_final(client):
    employer, _ = register(client, 'employer', 'reject-employer@test.com')
    graduate, _ = register(client, 'graduate', 'reject-grad@test.com')
    jid = vacancy(client, employer)
    client.patch(f'/api/admin/jobs/{jid}', headers=admin(client), json={'status': 'approved'})
    client.put('/api/me', headers=graduate, json={'education': 'BSc', 'skills': 'Kotlin'})
    client.post('/api/me/resume', headers=graduate, data={'resume': (io.BytesIO(b'%PDF-1.4 Test'), 'cv.pdf')})
    aid = client.post(f'/api/jobs/{jid}/apply', headers=graduate, json={'consent': True}).json['application']['id']
    assert client.patch(f'/api/applications/{aid}', headers=employer, json={'status': 'Rejected'}).status_code == 200
    assert client.patch(f'/api/applications/{aid}', headers=employer, json={'status': 'Under Review'}).status_code == 409
    assert client.post(f'/api/applications/{aid}/withdraw', headers=graduate).status_code == 409


def test_legacy_status_upgrade_preserves_records_and_sessions_expire(client, monkeypatch):
    from app import Application
    from itsdangerous import TimestampSigner, URLSafeTimedSerializer
    employer, _ = register(client, 'employer', 'legacy@test.com')
    graduate, uid = register(client, 'graduate', 'legacy-grad@test.com')
    jid = vacancy(client, employer)
    with client.application.app_context():
        item = Application(job_id=jid, graduate_id=uid, status='Hired')
        db.session.add(item)
        db.session.commit()
        aid = item.id
    runner = client.application.test_cli_runner()
    assert runner.invoke(args=['init-db']).exit_code == 0
    assert runner.invoke(args=['init-db']).exit_code == 0
    with client.application.app_context():
        assert db.session.get(Application, aid).status == 'Selected'
        assert db.session.scalar(db.select(db.func.count(Application.id))) == 1
    monkeypatch.setattr(TimestampSigner, 'get_timestamp', lambda self: 1)
    expired = URLSafeTimedSerializer('test-secret', salt='job-portal-auth').dumps({'id': uid})
    monkeypatch.undo()
    assert client.get('/api/me', headers={'Authorization': 'Bearer ' + expired}).status_code == 401
    assert client.get('/api/me', headers=graduate).status_code == 200
