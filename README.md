# 🏥 Clinica — Medical Office Management System

Clinica is a full-stack clinic management system for a single small outpatient clinic. It covers patient and doctor records, doctor availability, appointment booking and payment recording, behind staff sign-in with two-factor authentication, role-based access control and a tamper-evident audit log.

> Use fictitious test data only. Encryption at rest, backups and HTTPS deployment are not part of this prototype.

---

## 🏗️ Project Architecture & Layout

```text
Clinica_ver2/
├── docs/                      # Documentation
│   ├── API_CONTRACT.md        # REST endpoints, DTOs & error codes (clinic data)
│   ├── DATA_MODEL.md          # Database schema and constraints
│   ├── GENERAL_CONTEXT.md     # High-level architecture reference
│   ├── SECURITY_SPEC.md       # Authentication, permissions, sessions, audit (wins over code)
│   └── SITEMAP.md             # Frontend screen hierarchy & navigation flows
├── backend/                   # Java 21 & Spring Boot 4.1 REST API (Spring Security, JPA)
│   ├── .env.example           # Sample environment variables for backend
│   ├── mvnw / mvnw.cmd        # Cross-platform Maven wrapper
│   └── src/                   # Application source, SQL scripts and tests
├── frontend/                  # React 19 & Vite 8 UI
│   ├── .env.example           # Sample environment variables for frontend
│   └── src/                   # Screens, components, auth context, API clients
├── docker/mysql-init/         # Creates the two database accounts on first start
├── .env.example               # Database passwords for Docker Compose
├── docker-compose.yml         # MySQL 8.4 service
└── README.md
```

---

## 📋 Prerequisites

1. **JDK 21** (`java -version`)
2. **Node.js 20.19+ or 22.12+** (required by Vite 8) and **npm** (`node -v`, `npm -v`)
3. **Docker Desktop** to run MySQL 8.4 through Docker Compose
4. **An authenticator app** (Google Authenticator, Microsoft Authenticator, etc.). Every account must use one.

---

## ⚡ Quick Start

On Linux/macOS use `cp`; on Windows use `copy`.

### Step 1: Start the database

From the project root:

```bash
cp .env.example .env
```

Fill in `MYSQL_ROOT_PASSWORD`, `CLINICA_OWNER_PASSWORD` and `CLINICA_APP_PASSWORD` with long random values (**letters and digits only**), then:

```bash
docker compose up -d
```

This creates the `clinica` and `clinica_test` databases and two accounts:

| Account | Used for | Rights |
|---|---|---|
| `clinica_owner` | `schema.sql` and `grants.sql` at startup | Creates tables and triggers, grants privileges |
| `clinica_app` | The running application | Reads and writes application tables; can only add to the audit log |

> The accounts are created **only when the data volume is empty**. To move an older database to them, export what you need, then run `docker compose down -v`. **This deletes all data in the volume.**

Tables are created by the backend at startup. No manual SQL import is needed.

### Step 2: Configure and start the backend

```bash
cd backend
cp .env.example .env
```

Set these in `backend/.env`:

| Variable | What to put |
|---|---|
| `DB_PASSWORD` | Same as `CLINICA_APP_PASSWORD` |
| `DB_OWNER_PASSWORD` | Same as `CLINICA_OWNER_PASSWORD` |
| `CLINICA_MFA_KEY` | 32 random bytes in base64 (see below) |
| `CLINICA_ADMIN_INITIAL_PASSWORD` | First admin password; must meet the password policy |

Generate the MFA key:

```bash
openssl rand -base64 32
```

```powershell
# Windows PowerShell, if openssl is not installed
$b = New-Object byte[] 32; [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); [Convert]::ToBase64String($b)
```

> Keep this key. Stored authenticator secrets are encrypted with it, so changing it breaks existing enrollments.

Start the server:

```bash
./mvnw spring-boot:run        # Windows: .\mvnw.cmd spring-boot:run
```

The API runs at **`http://localhost:8080/api`**.

### Step 3: Start the frontend

In a new terminal:

```bash
cd frontend
npm install
npm run dev
```

Open **`http://localhost:5173`**. No frontend `.env` is needed in development: Vite forwards `/api` to the backend, so the browser sees one origin and session cookies work.

### Step 4: First sign-in

1. Sign in as `clinicadmin` (or your `CLINICA_ADMIN_USERNAME`) with the initial password.
2. Change the password.
3. Scan the QR code with your authenticator app and enter the 6-digit code.
4. In **Users**, create receptionist and doctor accounts. A doctor account must be linked to a doctor record, so a receptionist has to register the doctor first.

---

## 🔐 Security

### Roles

| Role | Screens | Can do |
|---|---|---|
| **Admin** | Users, Audit log | Manage accounts, reset passwords and authenticators, unlock accounts, view and verify the audit log. **No patient data.** |
| **Receptionist** | Dashboard, Appointments, Patients, Doctors, Payments | Run clinic operations. **No medical history.** |
| **Doctor** | Dashboard, Appointments, Patients, Doctors (read-only) | Own appointments; records and medical history of **linked patients** only (those with an appointment with that doctor) |

The server enforces permissions and denies any endpoint that is not explicitly allowed.

### Sign-in and sessions
- Password (BCrypt) plus a TOTP code for every account.
- Passwords: 12–64 characters, at least one letter and one digit, not containing the username, not a common password.
- 5 failed password or code attempts lock the account for 15 minutes.
- Sessions end after 15 minutes idle (with a warning 2 minutes before) or 8 hours in total. One active session per user. CSRF protection is on.

### Audit log
Sign-ins, access denials, account changes and patient-data reads and writes are recorded. If an audit record cannot be written, the action fails. Entries are hash-chained and protected by database triggers and privileges, so tampering can be detected.

Full details: [`docs/SECURITY_SPEC.md`](docs/SECURITY_SPEC.md).

---

## 🌟 Features

- **Dashboard:** appointment overview with calendar, today's metrics and daily doctor availability.
- **Patients:** registration, search, editing, archive and restore (patients are not deleted). Doctors add medical background and history.
- **Doctors:** registry with a weekly shift schedule builder and on-duty status.
- **Appointments:** 30-minute slots with double-booking prevention. Statuses: `SCHEDULED` ➔ `COMPLETED` ➔ `PAID`. Cancelling **permanently deletes** the appointment and its payment.
- **Payments:** recorded for completed appointments.
  - `CASH`: receiving staff member's name
  - `CARD`: last 4 digits and approval code; 3, 6 or 12-month installments for ₱10,000 and up
  - `GCASH`: 13-digit reference number
  - `INSURANCE`: LOA / approval code
- **Online payment (PayMongo): disabled.** The code remains, but its endpoints are not registered.

---

## ⚙️ Environment Variables

### Root (`.env`, used by Docker Compose)

| Variable | Default | Description |
|---|---|---|
| `MYSQL_ROOT_PASSWORD` | *(required)* | MySQL root password |
| `CLINICA_OWNER_PASSWORD` | *(required)* | Password of `clinica_owner` |
| `CLINICA_APP_PASSWORD` | *(required)* | Password of `clinica_app` |
| `MYSQL_PORT` | `3306` | Host port for MySQL |

### Backend (`backend/.env`)

| Variable | Value in `.env.example` | Description |
|---|---|---|
| `DB_URL` | `jdbc:mysql://localhost:3306/clinica` | JDBC connection URL |
| `DB_USERNAME` / `DB_PASSWORD` | `clinica_app` / *(empty)* | Runtime database account |
| `DB_OWNER_USERNAME` / `DB_OWNER_PASSWORD` | `clinica_owner` / *(empty)* | Schema owner, used at startup |
| `CLINICA_GRANTS` | *(commented out)* | Set to `grants-none` only for an old single-account database (weaker audit protection) |
| `SERVER_PORT` | `8080` | HTTP port |
| `CORS_ALLOWED_ORIGINS` | `http://localhost:5173` | Allowed frontend origins |
| `CLINICA_MFA_KEY` | *(empty, required)* | Encrypts authenticator secrets |
| `CLINICA_ADMIN_USERNAME` | `clinicadmin` | First admin, created only if no admin exists |
| `CLINICA_ADMIN_INITIAL_PASSWORD` | *(empty, required on first run)* | Changed at first sign-in |
| `SESSION_COOKIE_SECURE` | `false` | Set `true` when served over HTTPS |
| `PAYMONGO_*` | placeholders | Unused while PayMongo is disabled |

### Frontend (`frontend/.env`, optional)

| Variable | Default | Description |
|---|---|---|
| `VITE_API_BASE_URL` | `/api` | Leave unset in development |

---

## 🧪 Testing & Building

Backend integration tests run against the Docker MySQL and **wipe the tables of their database**, so never point them at real data. Add to `backend/.env`:

```properties
CLINICA_TEST_DB_URL=jdbc:mysql://localhost:3306/clinica_test
CLINICA_TEST_APP_PASSWORD=<password of clinica_app>
CLINICA_TEST_OWNER_PASSWORD=<password of clinica_owner>
```

```bash
cd backend
./mvnw test                   # Windows: .\mvnw.cmd test
```

Results are appended to `backend/target/test-evidence.csv`.

```bash
cd frontend
npm run build
```

---

## 📦 Sharing a Clean Zip

From the project root:

```bash
git archive --format=zip -o ClinicaSystem.zip HEAD
```

This packs only committed files, so `.env` secrets, `node_modules/`, `target/` and `dist/` are left out. Commit your changes first.

---

## ❓ Troubleshooting

1. **`docker compose up` says to set a password:** fill in all three passwords in the root `.env`.
2. **Port 3306 is already in use:** change `MYSQL_PORT` in the root `.env` and the port in `DB_URL` (and `CLINICA_TEST_DB_URL`).
3. **Backend gets "Access denied" from MySQL:** check that the passwords in `backend/.env` match the root `.env`. If the volume existed before these accounts, see the note in Step 1.
4. **Backend fails at startup over the admin account:** set `CLINICA_ADMIN_INITIAL_PASSWORD` to a password that meets the policy.
5. **Authenticator codes are rejected:** check that the clocks on your phone and computer are correct.
6. **Account is locked:** wait 15 minutes, or have an admin unlock it.

---

## 📚 Documentation

- [Security Spec](docs/SECURITY_SPEC.md)
- [API Contract](docs/API_CONTRACT.md)
- [Data Model](docs/DATA_MODEL.md)
- [Architecture & Context](docs/GENERAL_CONTEXT.md)
- [UI Sitemap](docs/SITEMAP.md)
