"""Graduate Launch — Flask REST API. Run `flask --app app init-db` first."""
import os
import re
import uuid
from datetime import date, datetime, timezone
from functools import wraps
from pathlib import Path

import click
from dotenv import load_dotenv
from flask import Flask, g, jsonify, request, send_file
from flask_sqlalchemy import SQLAlchemy
from itsdangerous import BadSignature, SignatureExpired, URLSafeTimedSerializer
from sqlalchemy.exc import IntegrityError
from werkzeug.exceptions import HTTPException
from werkzeug.security import check_password_hash, generate_password_hash

load_dotenv()
db = SQLAlchemy()

STATUS_ALIASES = {'Submitted': 'Applied', 'Under review': 'Under Review', 'Hired': 'Selected'}
STATUS_TRANSITIONS = {
    'Applied': ['Under Review', 'Rejected'],
    'Under Review': ['Shortlisted', 'Rejected'],
    'Shortlisted': ['Selected', 'Rejected'],
    'Selected': [], 'Rejected': [], 'Withdrawn': [],
}


def canonical_status(value):
    return STATUS_ALIASES.get(value, value)



class User(db.Model):
    id = db.Column(db.Integer, primary_key=True)
    name = db.Column(db.String(120), nullable=False)
    email = db.Column(db.String(254), unique=True, nullable=False)
    password_hash = db.Column(db.String(255), nullable=False)
    role = db.Column(db.String(20), nullable=False)
    active = db.Column(db.Boolean, default=True, nullable=False)
    education = db.Column(db.String(500), default='')
    skills = db.Column(db.String(500), default='')
    location = db.Column(db.String(120), default='')
    company = db.Column(db.String(120), default='')
    resume = db.Column(db.String(100), nullable=True)

    company_profile = db.relationship('CompanyProfile', uselist=False, cascade='all, delete-orphan')

    @property
    def profile_complete(self):
        if self.role == 'graduate':
            return bool(self.name and self.education and self.skills and self.resume)
        if self.role == 'employer':
            return bool(self.name and self.company and self.location and self.company_profile and self.company_profile.about)
        return True

    def public(self):
        return {k: getattr(self, k) for k in ('id', 'name' , 'email', 'role', 'active', 'education', 'skills', 'location', 'company')} | {'has_resume': bool(self.resume), 'profile_complete': self.profile_complete, 'company_about': self.company_profile.about if self.company_profile else ''}


class CompanyProfile(db.Model):
    user_id = db.Column(db.Integer, db.ForeignKey('user.id'), primary_key=True)
    about = db.Column(db.String(500), nullable=False, default='')


class Job(db.Model):
    id = db.Column(db.Integer, primary_key=True)
    employer_id = db.Column(db.Integer, db.ForeignKey('user.id'), nullable=False)
    employer = db.relationship(User)
    title = db.Column(db.String(150), nullable=False)
    description = db.Column(db.Text, nullable=False)
    skills = db.Column(db.String(500), nullable=False)
    location = db.Column(db.String(120), nullable=False)
    job_type = db.Column(db.String(30), nullable=False)
    salary = db.Column(db.String(100), default='Not disclosed')
    status = db.Column(db.String(20), default='pending', nullable=False)
    created_at = db.Column(db.DateTime, default=lambda: datetime.now(timezone.utc))

    details = db.relationship('JobDetails', uselist=False, cascade='all, delete-orphan')
    deadline_record = db.relationship('JobDeadline', uselist=False, cascade='all, delete-orphan')

    @property
    def lifecycle(self):
        if self.status == 'approved':
            if self.deadline_record and self.deadline_record.closes_on < datetime.now(timezone.utc).date():
                return 'Expired'
            return 'Active' if self.employer.active else 'Inactive'
        return {'pending': 'Pending Approval', 'rejected': 'Rejected', 'closed': 'Closed'}.get(self.status, self.status)

    @property
    def available(self):
        deadline = self.deadline_record
        return self.status == 'approved' and self.employer.active and (not deadline or deadline.closes_on >= datetime.now(timezone.utc).date())

    def public(self):
        return {k: getattr(self, k) for k in ('id', 'employer_id' , 'title', 'description', 'skills', 'location', 'job_type', 'salary', 'status')} | {'company': self.employer.company or self.employer.name, 'created_at': self.created_at.isoformat(), 'deadline': self.deadline_record.closes_on.isoformat() if self.deadline_record else '', 'available': self.available, 'lifecycle': self.lifecycle, 'company_location': self.employer.location, 'company_about': (self.details.company_about if self.details else '') or (self.employer.company_profile.about if self.employer.company_profile else ''), 'role_highlights': self.details.role_highlights if self.details else '', 'eligibility': self.details.eligibility if self.details else ''}


class JobDetails(db.Model):
    job_id = db.Column(db.Integer, db.ForeignKey('job.id'), primary_key=True)
    company_about = db.Column(db.String(500), default='')
    role_highlights = db.Column(db.String(500), default='')
    eligibility = db.Column(db.String(500), default='')


class JobDeadline(db.Model):
    job_id = db.Column(db.Integer, db.ForeignKey('job.id'), primary_key=True)
    closes_on = db.Column(db.Date, nullable=False)


class Application(db.Model):
    id = db.Column(db.Integer, primary_key=True)
    job_id = db.Column(db.Integer, db.ForeignKey('job.id'), nullable=False)
    graduate_id = db.Column(db.Integer, db.ForeignKey('user.id'), nullable=False)
    job = db.relationship(Job)
    graduate = db.relationship(User)
    status = db.Column(db.String(30), default='Applied', nullable=False)
    created_at = db.Column(db.DateTime, default=lambda: datetime.now(timezone.utc))
    __table_args__ = (db.UniqueConstraint('job_id', 'graduate_id'),)

    note = db.relationship('ApplicationNote', uselist=False, cascade='all, delete-orphan')

    def public(self):
        return {'introduction': self.note.introduction if self.note else '', 'availability': self.note.availability if self.note else '', 'id': self.id, 'status': canonical_status(self.status), 'allowed_statuses': STATUS_TRANSITIONS.get(canonical_status(self.status), []), 'created_at': self.created_at.isoformat(), 'job': self.job.public(), 'graduate': self.graduate.public()}


class ApplicationNote(db.Model):
    application_id = db.Column(db.Integer, db.ForeignKey('application.id'), primary_key=True)
    introduction = db.Column(db.String(1000), default='')
    availability = db.Column(db.String(120), default='')


class SavedJob(db.Model):
    id = db.Column(db.Integer, primary_key=True)
    graduate_id = db.Column(db.Integer, db.ForeignKey('user.id'), nullable=False)
    job_id = db.Column(db.Integer, db.ForeignKey('job.id'), nullable=False)
    job = db.relationship(Job)
    __table_args__ = (db.UniqueConstraint('graduate_id', 'job_id'),)


def create_app(config=None):
    app = Flask(__name__)
    app.config.update(SECRET_KEY=os.getenv('SECRET_KEY'), SQLALCHEMY_DATABASE_URI=os.getenv('DATABASE_URL', 'sqlite:///job_portal.db'), SQLALCHEMY_TRACK_MODIFICATIONS=False, MAX_CONTENT_LENGTH=5 * 1024 * 1024, UPLOAD_FOLDER=str(Path(app.instance_path) / 'resumes'))
    if config:
        app.config.update(config)
    if not app.config['SECRET_KEY']:
        raise RuntimeError('Set SECRET_KEY in backend/.env before starting the server.')
    db.init_app(app)
    signer = URLSafeTimedSerializer(app.config['SECRET_KEY'], salt='job-portal-auth')

    def fail(message, code=400):
        from werkzeug.exceptions import abort
        abort(code, description=message)

    def body():
        data = request.get_json(silent=True)
        if not isinstance(data, dict):
            fail('Expected a JSON object.')
        return data

    def field(data, key, maximum=500, required=True):
        value = data.get(key, '')
        if not isinstance(value, str):
            fail(f'{key} must be text.')
        value = value.strip()
        if required and not value:
            fail(f'{key} is required.')
        if len(value) > maximum:
            fail(f'{key} must be at most {maximum} characters.')
        return value

    def auth(*roles):
        def decorator(fn):
            @wraps(fn)
            def wrapped(*args, **kwargs):
                token = request.headers.get('Authorization', '').removeprefix('Bearer ')
                try:
                    payload = signer.loads(token, max_age=43200)
                    user = db.session.get(User, payload['id'])
                except (BadSignature, SignatureExpired, KeyError, TypeError):
                    fail('Session expired. Please log in again.', 401)
                if not user or not user.active:
                    fail('Account unavailable or disabled.', 401)
                if roles and user.role not in roles:
                    fail('You do not have permission for this action.', 403)
                g.user = user
                return fn(*args, **kwargs)
            return wrapped
        return decorator

    @app.errorhandler(HTTPException)
    def http_error(error):
        return jsonify(error=error.description), error.code

    @app.errorhandler(IntegrityError)
    def conflict(error):
        db.session.rollback()
        return jsonify(error='This email or application already exists.'), 409

    @app.get('/api/health')
    def health():
        return jsonify(status='ok')

    @app.post('/api/auth/register')
    def register():
        data = body()
        role = field(data, 'role', 20)
        if role not in ('graduate', 'employer'):
            fail('Choose graduate or employer.')
        email = field(data, 'email', 254).lower()
        if not re.fullmatch(r'[^\s@]+@[^\s@]+\.[^\s@]+', email):
            fail('Enter a valid email address.')
        password = field(data, 'password', 128)
        if len(password) < 8:
            fail('Password must contain at least 8 characters.')
        user = User(name=field(data, 'name', 120), email=email, password_hash=generate_password_hash(password), role=role, company=field(data, 'company', 120, required=role == 'employer'))
        db.session.add(user)
        db.session.commit()
        return jsonify(token=signer.dumps({'id': user.id}), user=user.public()), 201

    @app.post('/api/auth/login')
    def login():
        data = body()
        user = db.session.scalar(db.select(User).filter_by(email=field(data, 'email', 254).lower()))
        password = field(data, 'password', 128)
        if not user or not check_password_hash(user.password_hash, password) or not user.active:
            fail('Invalid credentials or disabled account.', 401)
        return jsonify(token=signer.dumps({'id': user.id}), user=user.public())

    @app.route('/api/me', methods=['GET', 'PUT'])
    @auth()
    def me():
        if request.method == 'PUT':
            data = body()
            for key, limit in [('name', 120), ('education', 500), ('skills', 500), ('location', 120), ('company', 120)]:
                if key in data:
                    setattr(g.user, key, field(data, key, limit, required=key == 'name' or (key == 'company' and g.user.role == 'employer')))
            if 'company_about' in data:
                if g.user.role != 'employer':
                    fail('Only employers can edit company information.', 403)
                if not g.user.company_profile:
                    g.user.company_profile = CompanyProfile()
                g.user.company_profile.about = field(data, 'company_about', 500, required=False)
            db.session.commit()
        return jsonify(user=g.user.public())

    @app.post('/api/me/resume')
    @auth('graduate')
    def upload_resume():
        file = request.files.get('resume')
        if not file or not file.filename.lower().endswith('.pdf'):
            fail('Upload a PDF resume (maximum 5 MB).')
        if file.stream.read(5) != b'%PDF-':
            fail('The file is not a PDF.')
        file.stream.seek(0)
        folder = Path(app.config['UPLOAD_FOLDER'])
        folder.mkdir(parents=True, exist_ok=True)
        name = f'{uuid.uuid4().hex}.pdf'
        file.save(folder / name)
        old = g.user.resume
        g.user.resume = name
        db.session.commit()
        if old:
            (folder / old).unlink(missing_ok=True)
        return jsonify(user=g.user.public())

    @app.get('/api/users/<int:user_id>/resume')
    @auth()
    def resume(user_id):
        user = db.get_or_404(User, user_id)
        allowed = g.user.id == user_id or g.user.role == 'admin'
        if g.user.role == 'employer':
            allowed = db.session.scalar(db.select(Application).join(Job).where(Application.graduate_id == user_id, Job.employer_id == g.user.id)) is not None
        if not allowed:
            fail('You cannot access this resume.', 403)
        if not user.resume:
            fail('No resume uploaded.', 404)
        return send_file(Path(app.config['UPLOAD_FOLDER']) / user.resume, mimetype='application/pdf', as_attachment=True, download_name='resume.pdf')

    def job_fields(data, job):
        detail_keys = ('company_about', 'role_highlights', 'eligibility')
        if any(key in data for key in detail_keys):
            if job.details is None:
                job.details = JobDetails()
            for key in detail_keys:
                if key in data:
                    setattr(job.details, key, field(data, key, 500, required=False))
        for key, limit in [('title', 150), ('description', 10000), ('skills', 500), ('location', 120), ('job_type', 30), ('salary', 100)]:
            setattr(job, key, field(data, key, limit, required=key != 'salary'))
        if 'deadline' in data:
            value = field(data, 'deadline', 10, required=False)
            if value:
                try:
                    closes_on = date.fromisoformat(value)
                except ValueError:
                    fail('Deadline must be YYYY-MM-DD.')
                if closes_on < datetime.now(timezone.utc).date():
                    fail('Deadline cannot be in the past (UTC).')
                if job.deadline_record:
                    job.deadline_record.closes_on = closes_on
                else:
                    job.deadline_record = JobDeadline(closes_on=closes_on)
            else:
                job.deadline_record = None
        if job.job_type not in ('Full-time' , 'Part-time', 'Internship', 'Contract'):
            fail('Invalid job type.')

    @app.get('/api/jobs')
    @auth()
    def jobs():
        query = db.select(Job).join(User).where(Job.status == 'approved', User.active.is_(True))
        for param, columns in [('q', [Job.title, Job.skills]), ('location', [Job.location]), ('skills', [Job.skills]), ('job_type', [Job.job_type])]:
            value = request.args.get(param, '').strip()[:150]
            if value:
                from sqlalchemy import or_
                query = query.where(or_(*(column.contains(value, autoescape=True) for column in columns)))
        return jsonify(jobs=[j.public() for j in db.session.scalars(query.order_by(Job.id.desc())) if j.available])

    @app.get('/api/jobs/<int:job_id>')
    @auth()
    def job_detail(job_id):
        job = db.get_or_404(Job, job_id)
        owns = g.user.role == 'employer' and job.employer_id == g.user.id
        known = g.user.role == 'graduate' and (
            db.session.scalar(db.select(SavedJob.id).filter_by(job_id=job_id, graduate_id=g.user.id)) is not None or
            db.session.scalar(db.select(Application.id).filter_by(job_id=job_id, graduate_id=g.user.id)) is not None)
        if not (job.available or owns or known or g.user.role == 'admin'):
            fail('This vacancy is no longer available.', 404)
        return jsonify(job=job.public())

    @app.get('/api/saved-jobs')
    @auth('graduate')
    def saved_jobs():
        saved = db.session.scalars(db.select(SavedJob).filter_by(graduate_id=g.user.id).order_by(SavedJob.id.desc()))
        return jsonify(jobs=[item.job.public() for item in saved])

    @app.route('/api/saved-jobs/<int:job_id>', methods=['PUT', 'DELETE'])
    @auth('graduate')
    def save_job(job_id):
        job = db.get_or_404(Job, job_id)
        existing = db.session.scalar(db.select(SavedJob).filter_by(graduate_id=g.user.id, job_id=job_id))
        if request.method == 'DELETE':
            if existing:
                db.session.delete(existing)
        else:
            if not job.available:
                fail('This vacancy is no longer available.', 409)
            if not existing:
                db.session.add(SavedJob(graduate_id=g.user.id, job_id=job_id))
        db.session.commit()
        return jsonify(saved=request.method == 'PUT')

    @app.route('/api/employer/jobs', methods=['GET', 'POST'])
    @auth('employer')
    def employer_jobs():
        if request.method == 'POST':
            if not g.user.profile_complete:
                fail('Complete your company name, location and company introduction first.', 409)
            job = Job(employer_id=g.user.id)
            job_fields(body(), job)
            db.session.add(job)
            db.session.commit()
            return jsonify(job=job.public()), 201
        return jsonify(jobs=[j.public() for j in db.session.scalars(db.select(Job).filter_by(employer_id=g.user.id).order_by(Job.id.desc()))])

    @app.put('/api/jobs/<int:job_id>')
    @auth('employer')
    def update_job(job_id):
        job = db.get_or_404(Job, job_id)
        if job.employer_id != g.user.id:
            fail('This job belongs to another employer.', 403)
        if not g.user.profile_complete:
            fail('Complete your company profile before posting a vacancy.', 409)
        job_fields(body(), job)
        job.status = 'pending'
        db.session.commit()
        return jsonify(job=job.public())

    @app.patch('/api/employer/jobs/<int:job_id>/status')
    @auth('employer')
    def employer_job_status(job_id):
        job = db.get_or_404(Job, job_id)
        if job.employer_id != g.user.id:
            fail('This job belongs to another employer.', 403)
        action = field(body(), 'action', 20)
        if action == 'close':
            job.status = 'closed'
        elif action == 'reopen' and job.status == 'closed':
            if not g.user.profile_complete:
                fail('Complete your company profile before reopening.', 409)
            if job.deadline_record and job.deadline_record.closes_on < datetime.now(timezone.utc).date():
                fail('Edit the expired deadline before reopening this vacancy.', 409)
            job.status = 'pending'
        else:
            fail('Choose close, or reopen a closed vacancy.')
        db.session.commit()
        return jsonify(job=job.public())

    @app.post('/api/applications/<int:application_id>/withdraw')
    @auth('graduate')
    def withdraw_application(application_id):
        application = db.get_or_404(Application, application_id)
        if application.graduate_id != g.user.id:
            fail('This application belongs to another graduate.', 403)
        if canonical_status(application.status) not in ('Applied', 'Under Review', 'Shortlisted'):
            fail('Only active applications can be withdrawn.', 409)
        previous = application.status
        changed = db.session.execute(db.update(Application).where(Application.id == application.id, Application.status == previous).values(status='Withdrawn'))
        if changed.rowcount != 1:
            db.session.rollback()
            fail('Application changed. Refresh and try again.', 409)
        db.session.commit()
        return jsonify(application=application.public())

    @app.post('/api/jobs/<int:job_id>/apply')
    @auth('graduate')
    def apply(job_id):
        job = db.get_or_404(Job, job_id)
        if not job.available:
            fail('This vacancy is not accepting applications.', 409)
        if not g.user.profile_complete:
            fail('Complete education, skills and PDF resume in your profile first.')
        data = body()
        if data.get('consent') is not True:
            fail('Confirm consent to share your profile and resume before applying.')
        introduction = field(data, 'introduction', 1000, required=False)
        availability = field(data, 'availability', 120, required=False)
        application = Application(job_id=job_id, graduate_id=g.user.id)
        application.note = ApplicationNote(introduction=introduction, availability=availability)
        db.session.add(application)
        db.session.commit()
        return jsonify(application=application.public()), 201

    @app.get('/api/applications')
    @auth('graduate', 'employer')
    def applications():
        query = db.select(Application)
        if g.user.role == 'graduate':
            query = query.where(Application.graduate_id == g.user.id)
        else:
            query = query.join(Job).where(Job.employer_id == g.user.id)
        job_id = request.args.get('job_id', type=int)
        if job_id is not None:
            query = query.where(Application.job_id == job_id)
        return jsonify(applications=[a.public() for a in db.session.scalars(query.order_by(Application.id.desc()))])

    @app.patch('/api/applications/<int:application_id>')
    @auth('employer')
    def update_application(application_id):
        application = db.get_or_404(Application, application_id)
        if application.job.employer_id != g.user.id:
            fail('This application belongs to another employer.', 403)
        previous = application.status
        current = canonical_status(previous)
        status = field(body(), 'status', 30)
        if status not in STATUS_TRANSITIONS.get(current, []):
            fail(f'Cannot change {current} to {status}. Refresh to see the available next steps.', 409)
        changed = db.session.execute(db.update(Application).where(Application.id == application.id, Application.status == previous).values(status=status))
        if changed.rowcount != 1:
            db.session.rollback()
            fail('Application changed. Refresh and try again.', 409)
        db.session.commit()
        return jsonify(application=application.public())

    @app.get('/api/admin/overview')
    @auth('admin')
    def overview():
        return jsonify(graduates=db.session.scalar(db.select(db.func.count(User.id)).filter_by(role='graduate')), employers=db.session.scalar(db.select(db.func.count(User.id)).filter_by(role='employer')), pending=db.session.scalar(db.select(db.func.count(Job.id)).filter_by(status='pending')), users=[u.public() for u in db.session.scalars(db.select(User).order_by(User.id.desc()))], jobs=[j.public() for j in db.session.scalars(db.select(Job).order_by(Job.id.desc()))], applications=db.session.scalar(db.select(db.func.count(Application.id))))

    @app.patch('/api/admin/users/<int:user_id>')
    @auth('admin')
    def moderate_user(user_id):
        user = db.get_or_404(User, user_id)
        if user.role == 'admin':
            fail('Administrator accounts cannot be disabled here.', 403)
        active = body().get('active')
        if not isinstance(active, bool):
            fail('active must be true or false.')
        user.active = active
        db.session.commit()
        return jsonify(user=user.public())

    @app.patch('/api/admin/jobs/<int:job_id>')
    @auth('admin')
    def moderate_job(job_id):
        job = db.get_or_404(Job, job_id)
        status = field(body(), 'status', 20)
        if status not in ('approved', 'rejected', 'closed', 'pending'):
            fail('Invalid listing status.')
        if status in ('approved', 'rejected') and job.status != 'pending':
            fail('Only pending vacancies can be approved or rejected.', 409)
        if status == 'approved' and (not job.employer.active or (job.deadline_record and job.deadline_record.closes_on < datetime.now(timezone.utc).date())):
            fail('Cannot approve an expired vacancy or disabled employer.', 409)
        job.status = status
        db.session.commit()
        return jsonify(job=job.public())

    @app.cli.command('init-db')
    def init_db():
        db.create_all()
        for old, new in STATUS_ALIASES.items():
            db.session.execute(db.update(Application).where(Application.status == old).values(status=new))
        db.session.commit()
        click.echo('Database tables ready; legacy application statuses normalized.')

    @app.cli.command('create-admin')
    @click.option('--email', prompt=True)
    @click.option('--password', prompt=True, hide_input=True, confirmation_prompt=True)
    def create_admin(email, password):
        if len(password) < 8:
            raise click.ClickException('Use at least 8 characters.')
        if db.session.scalar(db.select(User).filter_by(email=email.strip().lower())):
            raise click.ClickException('Email already exists.')
        db.session.add(User(name='Administrator', email=email.strip().lower(), password_hash=generate_password_hash(password), role='admin'))
        db.session.commit()
        click.echo('Administrator created.')

    @app.cli.command('seed-demo')
    def seed_demo():
        """Insert fictional demo users and jobs once; never reset existing passwords."""
        db.create_all()
        for role, name, company in [('graduate', 'Jai Petare', ''), ('employer', 'Aarav Shah', 'Demo NovaTech'), ('admin', 'Portal Admin', '')]:
            email = f'{role}@demo.local'
            if not db.session.scalar(db.select(User).filter_by(email=email)):
                db.session.add(User(name=name, email=email, password_hash=generate_password_hash('DemoPass123!'), role=role, company=company, education='B.Sc. Computer Science' if role == 'graduate' else '', skills='Kotlin, Python, SQL' if role == 'graduate' else '', location='Mumbai'))
        db.session.commit()
        employer = db.session.scalar(db.select(User).filter_by(email='employer@demo.local'))
        if not db.session.scalar(db.select(Job).filter_by(employer_id=employer.id)):
            for title, skills, location, kind, salary in [('Junior Android Developer', 'Kotlin, XML, REST APIs', 'Mumbai', 'Full-time', '₹3–5 LPA'), ('Python Developer Intern', 'Python, Flask, SQL', 'Remote', 'Internship', '₹15,000 / month'), ('Graduate QA Engineer', 'Testing, SQL, Communication', 'Pune', 'Full-time', '₹3–4 LPA')]:
                db.session.add(Job(employer_id=employer.id, title=title, skills=skills, location=location, job_type=kind, salary=salary, description='Fictional entry-level vacancy for the college demonstration. Fresh graduates are welcome. Learn with mentors, collaborate on projects, and develop practical skills. No prior professional experience required.', status='approved'))
        db.session.commit()
        click.echo('Demo accounts ready: graduate/employer/admin@demo.local; password: DemoPass123!')

    return app
