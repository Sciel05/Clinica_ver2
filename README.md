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

## ⚡ Quick Start Guide

Follow these steps to get the full application up and running on your machine:

### Step 1: Start the MySQL Database

1. From the root directory of the project, create your `.env` file from `.env.example`:
   - **Linux / macOS**:
     ```bash
     cp .env.example .env
     ```
   - **Windows (PowerShell / Command Prompt)**:
     ```powershell
     copy .env.example .env
     ```

2. Open `.env` and fill in `MYSQL_ROOT_PASSWORD`, `CLINICA_OWNER_PASSWORD` and `CLINICA_APP_PASSWORD` (**letters and digits only**).

3. Start the database:
   ```bash
   docker compose up -d
   ```

This starts a MySQL 8.4 container pre-configured with:
- **Databases**: `clinica` (and `clinica_test` for tests)
- **Accounts**: `clinica_owner` (creates the tables) and `clinica_app` (runs the application)
- **Passwords**: the ones you set in `.env`
- **Port**: `3306`

> **Note**: The tables are created by one command in Step 2. No manual SQL import is required.

> **Used an older version of Clinica?** The accounts are created only on an empty data volume. Run `docker compose down -v` first. **This deletes all data in the database.**

---

### Step 2: Configure and Start the Backend

1. Navigate to the `backend/` directory:
   ```bash
   cd backend
   ```

2. Create your `.env` file from `.env.example`:
   - **Linux / macOS**:
     ```bash
     cp .env.example .env
     ```
   - **Windows (PowerShell / Command Prompt)**:
     ```powershell
     copy .env.example .env
     ```

3. Open `backend/.env` and fill in:
   - `DB_PASSWORD`: same as `CLINICA_APP_PASSWORD`
   - `CLINICA_ADMIN_INITIAL_PASSWORD`: your first admin password (at least 12 characters, with a letter and a digit)
   - `CLINICA_MFA_KEY` and `CLINICA_AUDIT_KEY`: two different random keys, each generated with:
     - **Linux / macOS**:
       ```bash
       openssl rand -base64 32
       ```
     - **Windows (PowerShell)**:
       ```powershell
       $b = New-Object byte[] 32; [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); [Convert]::ToBase64String($b)
       ```

   > Keep this key. Changing it breaks existing authenticator enrollments.

   > Do **not** put the owner password here. The application refuses to start if it finds `DB_OWNER_PASSWORD` in `backend/.env`. If you have that line from an older version, delete it.

4. Create or update the database tables. Do this **the first time, and again whenever the application says the tables do not match** (for example after a `git pull`):
   - **Linux / macOS**:
     ```bash
     ./mvnw spring-boot:run "-Dspring-boot.run.arguments=update-database"
     ```
   - **Windows**:
     ```powershell
     .\mvnw.cmd spring-boot:run "-Dspring-boot.run.arguments=update-database"
     ```

   It reads `CLINICA_OWNER_PASSWORD` from the `.env` in the project's main folder, so run it from `backend/`. Running it again keeps your data. With real data, make a backup first.

5. Start the Spring Boot backend server:
   - **Linux / macOS**:
     ```bash
     ./mvnw spring-boot:run
     ```
   - **Windows**:
     ```powershell
     .\mvnw.cmd spring-boot:run
     ```

The backend server will start at **`http://localhost:8080`** (REST API base at **`http://localhost:8080/api`**).

---

### Step 3: Configure and Start the Frontend

1. Open a new terminal and navigate to the `frontend/` directory:
   ```bash
   cd frontend
   ```

2. Install dependencies and start the Vite development server:
   ```bash
   npm install
   npm run dev
   ```

3. Open your browser and navigate to **`http://localhost:5173`**.

> No frontend `.env` file is needed for development.

---

### Step 4: First Sign-In

1. Sign in as `clinicadmin` with your initial admin password.
2. Change the password when asked.
3. Scan the QR code with an authenticator app (e.g. Google Authenticator) and enter the 6-digit code.
4. Go to **Users** to create receptionist and doctor accounts. Register a doctor (as a receptionist) before creating that doctor's account.

---

## 🔐 Security

### Roles

| Role | Screens | Can do |
|---|---|---|
| **Admin** | Users, Audit log | Manage accounts, reset passwords and authenticators, unlock accounts, view and verify the audit log. **No patient data.** |
| **Receptionist** | Dashboard, Appointments, Patients, Doctors, Payments | Run clinic operations. **No medical history.** |
| **Doctor** | Dashboard, Appointments, Patients, Doctors (read-only) | Own appointments; records and medical history of **linked patients** only (from 7 days before a visit with that doctor until 90 days after it) |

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
- **Appointments:** 30-minute slots with double-booking prevention. Statuses: `SCHEDULED` ➔ `COMPLETED` ➔ `PAID`. Cancelling keeps the visit on record (`CANCELLED`, with a reason); a payment is voided or refunded first. Why: [docs/DECISIONS.md](docs/DECISIONS.md).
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
| `DB_OWNER_USERNAME` | `clinica_owner` | Account used by `update-database`. Its password is `CLINICA_OWNER_PASSWORD` in the root `.env`, never here |
| `CLINICA_GRANTS` | *(commented out)* | Set to `grants-none` only for an old single-account database (weaker audit protection) |
| `SERVER_PORT` | `8080` | HTTP port |
| `CORS_ALLOWED_ORIGINS` | `http://localhost:5173` | Allowed frontend origins |
| `CLINICA_MFA_KEY` | *(empty, required)* | Encrypts authenticator secrets |
| `CLINICA_AUDIT_KEY` | *(empty, required)* | Signs the audit log. Keep a safe copy and never change it |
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
4. **"The database tables do not match this version":** run the `update-database` command from Step 2.
5. **"The running application must not have the database owner's password":** delete the `DB_OWNER_PASSWORD` line from `backend/.env`.
6. **Backend fails at startup over the admin account:** set `CLINICA_ADMIN_INITIAL_PASSWORD` to a password that meets the policy.
7. **Authenticator codes are rejected:** check that the clocks on your phone and computer are correct.
8. **Account is locked:** wait 15 minutes, or have an admin unlock it.

---

## 📚 Documentation

- [Security Spec](docs/SECURITY_SPEC.md)
- [API Contract](docs/API_CONTRACT.md)
- [Data Model](docs/DATA_MODEL.md)
- [Architecture & Context](docs/GENERAL_CONTEXT.md)
- [UI Sitemap](docs/SITEMAP.md)
