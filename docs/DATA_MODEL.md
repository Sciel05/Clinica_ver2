# Data Model

Mirrors `schema.sql`. Keep field names identical here, in the entity
classes, and in the API contract — this is what keeps both sides in sync.

## doctors
| Column | Type | Notes |
|---|---|---|
| id | BIGINT | PK |
| name | VARCHAR(100) | required |
| age | INT | 0–150 |
| contact | VARCHAR(30) | required |

## doctor_schedules
| Column | Type | Notes |
|---|---|---|
| id | BIGINT | PK |
| doctor_id | BIGINT | FK -> doctors(id) |
| day_of_week | VARCHAR(9) | MONDAY..SUNDAY |
| start_time | TIME | on the hour/half hour |
| end_time | TIME | later than start_time |

## patients
| Column | Type | Notes |
|---|---|---|
| id | BIGINT | PK |
| name | VARCHAR(100) | required |
| age | INT | 0–150 |
| contact | VARCHAR(30) | required |
| ailment | VARCHAR(255) | required |
| insurance_provider | VARCHAR(100) | optional |
| archived | BOOLEAN | default FALSE; patients are archived; old ones can be erased, the row stays |
| archived_at | DATETIME(3) | optional |
| archived_by | BIGINT | optional; id of the user who archived |
| erased_at | DATETIME(3) | UTC; set when the personal details were erased (DECISIONS.md F12) |

## patient_medical_history
| Column | Type | Notes |
|---|---|---|
| patient_id | BIGINT | PK part 1, FK -> patients(id) |
| entry_order | INT | PK part 2 |
| entry | TEXT | required; a background starts with `Medical Background:` and the newest one is current |
| author_user_id, author_doctor_id | BIGINT | who wrote it; null on entries from before this was recorded |
| author_name | VARCHAR(100) | name at the time of writing |
| recorded_at | DATETIME(3) | UTC |

Append-only: the application account may only SELECT and INSERT.

## note_drafts
A note a doctor is still typing. Not part of the record.

| Column | Type | Notes |
|---|---|---|
| user_id | BIGINT, FK → users | with `patient_id` the primary key: one draft per account and patient |
| patient_id | BIGINT, FK → patients | |
| text | TEXT | up to 2000 characters, like a note |
| saved_at | DATETIME(3) | UTC; deleted 72 hours after this |

## appointments
| Column | Type | Notes |
|---|---|---|
| id | BIGINT | PK |
| patient_id | BIGINT | FK -> patients(id) |
| doctor_id | BIGINT | FK -> doctors(id) |
| appointment_date | DATE | required |
| start_time | TIME | 30-minute slots |
| status | VARCHAR(20) | SCHEDULED, COMPLETED, PAID, CANCELLED |
| payment_method | VARCHAR(20) | optional (CASH, CARD, GCASH, INSURANCE) |
| ailment | VARCHAR(255) | optional |
| created_at | DATETIME(3) | UTC; null if booked before it was recorded |
| cancelled_at, cancelled_by, cancel_reason | DATETIME(3), BIGINT, VARCHAR(255) | set only when CANCELLED (time and reason checked by `chk_appointments_cancelled`) |
| active_slot | TINYINT | generated: 1, or null when CANCELLED |

Unique per doctor+date+start_time+active_slot, and per patient+date+start_time+active_slot: cancelled visits do not block a slot. Never deleted.

## payments
| Column | Type | Notes |
|---|---|---|
| id | BIGINT | PK |
| appointment_id | BIGINT | FK -> appointments(id); one active payment each |
| amount | DECIMAL(10,2) | not negative (API requires greater than 0) |
| method | VARCHAR(20) | CASH, CARD, GCASH, INSURANCE |
| status | VARCHAR(10) | UNPAID, PAID, VOID, REFUNDED |
| paid_at | DATETIME | null only while UNPAID |
| received_by | VARCHAR(100) | CASH only: staff who received the cash |
| card_last4 | CHAR(4) | CARD only: last 4 digits of the card, never the full number |
| approval_code | VARCHAR(100) | CARD: 1–12 letters/digits POS terminal receipt or gateway payment ID; INSURANCE: LOA reference |
| gcash_reference | CHAR(13) | GCASH only: 13-digit GCash reference number (or gateway payment ID) |
| installment_months | TINYINT | CARD with amount >= 10,000.00 only: 3, 6 or 12; NULL = straight payment. The bank pays the clinic in full, so the row is still one full PAID payment |
| gateway_name | VARCHAR(30) | Online gateway identifier (e.g., 'PAYMONGO_SANDBOX'); NULL for manual payments |
| gateway_reference | VARCHAR(100) | Online gateway reference identifier (e.g. PayMongo `pay_xxx` / `cs_xxx`) |
| recorded_by | BIGINT | signed-in user who recorded it; null for the gateway or before it was recorded |
| reversed_at, reversed_by, reversal_reason | DATETIME(3), BIGINT, VARCHAR(255) | set exactly when VOID or REFUNDED |
| active_payment | TINYINT | generated: 1, or null when VOID or REFUNDED |

Named CHECK constraints (the database copy of the Java validation):
- `chk_payments_method`: method is CASH, CARD, GCASH, or INSURANCE.
- `chk_payments_status`: status is UNPAID, PAID, VOID or REFUNDED.
- `chk_payments_paid_at`: UNPAID rows have no paid_at; all others do.
- `chk_payments_reversal`: VOID and REFUNDED rows have who, when and why; others don't.
- `chk_payments_method_details`: each payment method and payment mode (manual vs gateway) has exactly its required detail columns filled in; the others are null.
- `chk_payments_installment`: installment_months is NULL, or 3/6/12 on a CARD payment of at least 10,000.00.

## disposal_requests
Asking for and deciding the erasure of an old record. `uq_disposal_requests_active`: one pending request per patient. `chk_disposal_requests_second_person`: the requester cannot decide. Columns: id, patient_id, last_consultation (when requested), reason, status (PENDING, APPROVED, REJECTED), requested_by, requested_at, decided_by, decided_at.

## legal_holds
A record on hold cannot be erased. `uq_legal_holds_active`: one active hold per patient. Columns: id, patient_id, reason, placed_by, placed_at, released_by, released_at, release_reason.

## last_consultations (view)
patient_id and last_on: the latest visit not cancelled, or the latest dated note if later. The procedure `erase_patient` (`routines.sql`) uses it too.

## reversal_requests
| Column | Type | Notes |
|---|---|---|
| id | BIGINT | PK |
| payment_id | BIGINT | FK -> payments(id) |
| type | VARCHAR(10) | VOID, REFUND |
| reason | VARCHAR(255) | required |
| status | VARCHAR(10) | PENDING, APPROVED, REJECTED |
| requested_by, requested_at | BIGINT, DATETIME(3) | signed-in receptionist |
| decided_by, decided_at | BIGINT, DATETIME(3) | set exactly when no longer PENDING; never the requester |
| active_request | TINYINT | generated: 1 while PENDING, else null. Unique with payment_id: one pending request per payment |

Never deleted.

Databases created before these columns and constraints existed are
upgraded in place by guarded `ALTER` statements at the end of `schema.sql`
(each checks `information_schema` first, so the scripts can run again at any time).
The `update-database` command runs them and records a SHA-256 of both scripts in `schema_version` (one row:
`id`, `fingerprint`, `updated_at`), which the application compares at startup.

