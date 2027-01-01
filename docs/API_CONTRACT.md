# API Contract

Base URL (local dev): `http://localhost:8080/api`

This is the single source of truth for every endpoint. If backend and
frontend disagree with each other, this file is right and the code is
wrong — fix the code, not this file (unless the group agrees to change the
contract, in which case update this file first).

All request/response bodies are JSON. Dates are `YYYY-MM-DD`, times are
`HH:mm` (24-hour), datetimes are ISO-8601 (`YYYY-MM-DDTHH:mm:ss`).

## Patients

| Method | Endpoint | Body | Success | Notes |
|---|---|---|---|---|
| POST | `/patients` | `{name, age, contact, [ailment], [insuranceProvider]}` | 201 + Patient | ailment is optional on initial registration |
| GET | `/patients` | — | 200 + Patient[] | front desk: non-archived patients (`?archived=true` for archived), no medical history; doctor: linked patients only, with history |
| GET | `/patients/{id}` | — | 200 + Patient | front desk: no medical history; doctor: linked patients only (403 otherwise), with history |
| PUT | `/patients/{id}` | `{name, age, contact, [ailment], [insuranceProvider]}` | 200 + Patient | update patient details |
| POST | `/patients/{id}/history` | `{entry}` | 201 + Patient | doctor only, linked patient; `entry` 1-2000 characters |
| PUT | `/patients/{id}/medical-background` | `{background}` | 200 + Patient | doctor only, linked patient; 1-2000 characters. Adds an entry, earlier ones stay; 400 if it is already the current text |
| GET | `/patients/{id}/note-draft` | — | 200 + `{text, savedAt, expiresAt}` | doctor only, linked patient; the caller's own unsent note, `text` is `""` when there is none |
| PUT | `/patients/{id}/note-draft` | `{text}` | 200 + `{text, savedAt, expiresAt}` | doctor only, linked patient; up to 2000 characters; blank text deletes the draft |
| GET | `/retention` | — | 200 + Retention | receptionist; `{years, due[], holds[], requests[], lastReviewedAt, reviewDue}` |
| POST | `/patients/{id}/disposal-requests` | `{reason}` | 204 | receptionist; 409 if kept less than 7 years, on hold, or already requested |
| POST | `/patients/{id}/legal-hold` | `{reason}` | 204 | receptionist; 409 if already on hold |
| GET | `/admin/retention` | — | 200 + Retention | admin; the same with every `patientName` null |
| POST | `/admin/disposal-requests/{id}/approve`, `/reject` | — | 204 | admin; approving erases the record for good; 403 for the requester; 409 if decided, on hold or too recent |
| POST | `/admin/legal-holds/{id}/release` | `{reason}` | 204 | admin; 409 if already released |
| POST | `/admin/retention/review` | — | 204 | admin; records the yearly review |
| PATCH | `/patients/{id}/archive` | — | 200 + Patient | front desk; replaces delete |
| PATCH | `/patients/{id}/restore` | — | 200 + Patient | front desk |

**Patient** shape:
```json
{ "id": 1, "name": "Jane Cruz", "age": 34, "contact": "0917...",
  "ailment": "Recurring migraines", "insuranceProvider": "Maxicare",
  "medicalHistory": [ { "text": "Migraines started 2 weeks ago", "background": false, "current": true,
    "author": "Dr. Reyes", "recordedAt": "2026-10-02T02:15:00.000Z" } ] }
```
`medicalHistory` is sent to doctors only. `author` is `"Unknown"` and `recordedAt` is `null` for entries from before they were
recorded. A `background` entry with `current: false` was corrected by a later one.

## Doctors

| Method | Endpoint | Body | Success | Notes |
|---|---|---|---|---|
| POST | `/doctors` | `{name, age, contact, schedules}` | 201 + Doctor | |
| GET | `/doctors` | — | 200 + Doctor[] | |
| PUT | `/doctors/{id}` | `{name, age, contact, schedules}` | 200 + Doctor | updates doctor details or schedules |
| DELETE | `/doctors/{id}` | — | 204 | 409 if the doctor still has appointments |

**Doctor** shape:
```json
{ "id": 1, "name": "Dr. Reyes", "age": 41, "contact": "0917...",
  "schedules": [ { "id": 1, "dayOfWeek": "MONDAY", "startTime": "09:00", "endTime": "12:00" } ] }
```

## Appointments

| Method | Endpoint | Body | Success | Notes |
|---|---|---|---|---|
| GET | `/appointments/availability?date={yyyy-mm-dd}` | — | 200 + DoctorAvailability[] | |
| POST | `/appointments` | `{patientId, doctorId, appointmentDate, startTime, [ailment], [paymentMethod]}` | 201 + Appointment | 400 invalid, 409 slot taken |
| GET | `/appointments` | — | 200 + Appointment[] | |
| PATCH | `/appointments/{id}/complete` | — | 200 + Appointment | marks status as COMPLETED; 400 before the visit starts, or if completed, paid or cancelled |
| PATCH | `/appointments/{id}/cancel` | `{reason}` | 200 + Appointment | front desk; the visit stays as CANCELLED; 409 while it is paid, 400 if already cancelled |

**DoctorAvailability** shape (response of the availability endpoint):
```json
{ "doctorId": 1, "doctorName": "Dr. Reyes", "freeSlots": ["09:00", "09:30", "10:00"] }
```

**Appointment** shape:
```json
{ "id": 1, "patient": { "id": 1, "name": "Jane Cruz" },
  "doctor": { "id": 1, "name": "Dr. Reyes" },
  "appointmentDate": "2026-10-02", "startTime": "09:00",
  "ailment": "Recurring migraines", "paymentMethod": "CASH",
  "status": "SCHEDULED", "cancelReason": null, "cancelledAt": null }
```
`status` is one of `SCHEDULED`, `COMPLETED`, `PAID`, `CANCELLED`. For a doctor, `ailment` is `null` while the visit is outside the
access window (90 days after to 7 days before).

## Payments

| Method | Endpoint | Body | Success | Notes |
|---|---|---|---|---|
| POST | `/appointments/{id}/payment` | `{amount, method, [receivedBy], [cardLast4], [approvalCode], [gcashReference], [installmentMonths]}` | 201 + Payment | manual payment recording; 404 no such appointment, 409 already paid, 400 invalid |
| POST | `/payments/{id}/reversal-requests` | `{type, reason}` | 201 + ReversalRequest | receptionist; `type` is `VOID` (mistake) or `REFUND` (money returned); `PENDING`, the payment does not change; 409 if not `PAID` or a request is already pending |
| GET | `/admin/reversal-requests` | — | 200 + ReversalRequest[] | admin; newest first |
| POST | `/admin/reversal-requests/{id}/approve`, `/reject` | — | 200 + ReversalRequest | admin; 403 for the requester or whoever recorded the payment; 409 if already decided. Approving sets the payment to `VOID` or `REFUNDED` and the appointment to COMPLETED |
| GET | `/payments` | — | 200 + Payment[] | list all payments, reversed ones included |
| POST | `/appointments/{id}/paymongo-checkout` | — | 200 + `{checkoutUrl}` | creates hosted PayMongo Checkout Session |
| POST | `/webhooks/paymongo` | PayMongo Event JSON | 200 | receives PayMongo webhook event (async/idempotent) |

**Payment** shape:
```json
{ "id": 1, "appointmentId": 1, "amount": 800.00, "method": "CASH",
  "status": "PAID", "paidAt": "2026-10-02T10:15:00",
  "receivedBy": "Ana", "cardLast4": null, "approvalCode": null, "gcashReference": null,
  "installmentMonths": null, "gatewayName": null, "gatewayReference": null,
  "recordedBy": "Ana Lim", "reversedAt": null, "reversedBy": null, "reversalReason": null, "requestType": null, "requestStatus": null }
```
`requestType` (`VOID`, `REFUND`) and `requestStatus` (`PENDING`, `APPROVED`, `REJECTED`) describe the latest void or refund request, or are `null`.

**ReversalRequest** shape (`canDecide`: whether the caller may decide it):
```json
{ "id": 1, "paymentId": 1, "appointmentId": 1, "amount": 800.00, "method": "CASH",
  "type": "REFUND", "reason": "Charged twice", "status": "PENDING", "recordedBy": "Ana Lim",
  "requestedBy": "Ana Lim", "requestedAt": "2026-10-02T02:20:00Z",
  "decidedBy": null, "decidedAt": null, "canDecide": true }
```

`method` is one of `CASH`, `CARD`, `GCASH`, `INSURANCE`. `status` is one of `UNPAID`, `PAID`, `VOID`, `REFUNDED`;
recording a payment always sets `PAID` and `paidAt`.

Method-specific fields. Each method requires its own fields; the fields of
the other methods must be omitted or `null`. Values are trimmed, and blank
strings count as omitted.

| method | Required fields | Format |
|---|---|---|
| `CASH` | `receivedBy` | staff name, up to 100 characters |
| `CARD` | `cardLast4`, `approvalCode` | `cardLast4`: exactly 4 digits (never the full card number); `approvalCode`: 1–12 letters or digits from POS receipt (or gateway payment ID) |
| `GCASH` | `gcashReference` | exactly 13 digits (or gateway payment ID for online checkout) |
| `INSURANCE` | `approvalCode` | LOA / Approval Reference Number |

Card installments: `installmentMonths` is optional and may be `3`, `6` or
`12`, only when `method` is `CARD` and `amount` is at least `10000.00`;
omit it or send `null` for a straight payment. The bank pays the clinic in
full, so an installment payment is still one `PAID` payment for the full
amount; only the term is recorded.

Online Payments (PayMongo):
- `POST /appointments/{id}/paymongo-checkout` initializes a checkout session and returns a hosted URL (`checkoutUrl`).
- When paid, the PayMongo webhook (`POST /api/webhooks/paymongo`) records the payment with `gatewayName: "PAYMONGO_SANDBOX"`, `gatewayReference`, and automatically marks the appointment and payment as `PAID`.

Recording a payment fails with:
- **404** if the appointment doesn't exist.
- **409** if the appointment already has an active payment.
- **400** if `amount` is missing, not greater than 0, or has more than 8
  integer digits or 2 decimal places; if `method` is missing or not one of
  `CASH`, `CARD`, `GCASH`, `INSURANCE` (case-sensitive); if a method-specific field is
  missing, badly formatted, or belongs to another method; if
  `installmentMonths` is not a whole 3, 6 or 12, or is set for a non-CARD
  payment or an amount under 10000.00; or if the body is malformed JSON.

## Audit log (admin)

| Method | Endpoint | Body | Success | Notes |
|---|---|---|---|---|
| GET | `/admin/audit-logs/verify` | — | 200 + result | checks the whole chain |
| POST | `/admin/audit-logs/checkpoint` | — | 200 + Checkpoint | newest row, to keep outside the system |
| GET | `/admin/audit-logs/checkpoint-status` | — | 200 + `{lastSavedAt, everyDays, due}` | `lastSavedAt` is null if none was ever saved |
| POST | `/admin/audit-logs/verify` | Checkpoint | 200 + result | also checks that the checkpoint's row is still there |

**Checkpoint:** `{rowId, rowHash, takenAt, seal}`, sent back unchanged.
**Result:** `{valid, checked, unkeyed, checkpointRowId, firstBrokenId, reason}`; `unkeyed` counts rows from before the audit key.

## Errors

Every non-2xx response has this shape:
```json
{ "status": 400, "message": "age must not be negative" }
```

| HTTP status | Thrown by | Meaning |
|---|---|---|
| 400 | `InvalidRecordDataException` | validation failed |
| 404 | `ResourceNotFoundException` | id doesn't exist |
| 409 | `SlotUnavailableException` | double-booked slot |
| 409 | `ResourceInUseException` | delete blocked (e.g. doctor has appointments) |
