# Why the record-keeping and audit fixes were made

Decided from the group's build playbook ("Playbook wins" where documents disagree), built on 1 January 2027.
Each entry says what was wrong, what changed, why, which tests show it, and what it still does not do.

Sources are marked by what was actually read, see [Sources](#sources). None of this is a claim of compliance with a law
or standard, and none of these ideas is new by itself.

| # | Before | Now |
|---|---|---|
| F1 | Medical notes had no author or time | Every new entry has both |
| F2 | Editing the medical background erased the old text | A correction is a new entry; earlier versions stay |
| F3 | Cancelling deleted the visit and its payment | Cancelling is a status, with a reason |
| F4 | One visit gave a doctor access forever | Access runs from 7 days before a visit to 90 days after it |
| F5 | A future visit could be marked completed | Only a visit that has started can be |
| F6 | A wrong payment could only be deleted | It is voided or refunded, and stays on record |
| F7 | Someone controlling the database could rebuild the audit log unnoticed | Hashes need a key kept outside the database, and a checkpoint can be kept elsewhere |

## F1. Who wrote a medical note, and when (playbook phase 1)
- **Problem:** `patient_medical_history` held only text, so nobody could tell who wrote an entry or when.
- **Change:** each entry stores the user id, doctor id, the doctor's name at that time, and the server's UTC time. The browser never supplies them.
- **Why:** an entry can only be questioned or corrected properly if its author and date are known. RA 10173 Sec. 11(c) asks for accurate personal data, and Sec. 16(d) gives patients the right to dispute errors.
- **Old entries** show "Unknown" author and date. Nothing was invented for them.
- **Tests:** `PermanentRecordsTest` (`aNoteRecordsWhoWroteItAndWhen`, `anOldEntryShowsAnUnknownAuthorAndNoTime`).

## F2. Medical background is added to, never overwritten (phase 4)
- **Problem:** saving a new background removed the old one. A wrong edit, or a hidden one, left no trace of the earlier text.
- **Change:** every save adds an entry. The newest is current; the earlier ones are shown as earlier versions. The application's database account has no right to update or delete history, so a bug in the code cannot erase it either.
- **Why:** Sec. 16(d) asks for errors to be corrected. It does not ask for the earlier text to be kept: that is our choice, so that it stays visible what a doctor relied on at the time.
- **Consequence:** a background can no longer be cleared. To withdraw one, the doctor writes what is true now.
- **Tests:** `correctingTheBackgroundKeepsEveryEarlierVersion`, `theApplicationAccountCannotEraseRecords`.

## F3. Cancelling keeps the visit (phases 1 and 5, open decision D1)
- **Problem:** cancelling deleted the visit and, with it, the payment. A financial record disappeared, and so did the visit that explained why a doctor had opened a record.
- **Change:** status `CANCELLED` with a required reason, time and user. The slot can be booked again. A paid visit must be voided or refunded first. No endpoint deletes an appointment.
- **Why:** the audit log explains a doctor's access by naming a visit (F4). That only works if visits are never deleted. Fabbri and LeFevre use appointments in the same way, to explain accesses.
- **Flag:** the audit entry says if a visit was cancelled within 60 minutes of booking. A visit could be booked only to open a record, then cancelled. The 60 minutes is our choice, not from a source.
- **The reason** is free text and may hold clinical details, so it is stored on the visit and not in the audit log.
- **Double booking:** the database still refuses two active visits in one slot, also when two requests arrive together.
- **Tests:** `cancellingKeepsTheVisitAndRecordsWhy`, `aCancelledSlotCanBeBookedAgain`, `twoBookingsForOneSlotAtTheSameMomentGiveOneVisit`, `aVisitCancelledSoonAfterBookingIsFlagged`.

## F4. Doctor access ends 90 days after the visit (phase 5)
- **Problem:** one visit, even a cancelled one, opened a patient's record to that doctor for good.
- **Change:** access needs a `SCHEDULED`, `COMPLETED` or `PAID` visit dated from 90 days ago to 7 days ahead. Every clinical audit entry names the visit that justified it. Outside the window the visit reason is hidden from the doctor too.
- **Why:** RA 10173 Sec. 11(d) asks that processing be adequate and not excessive. Access with no end is hard to defend as either.
- **The numbers are ours, not from a source.** 90 days is the group's decision. **7 days before a visit is a default chosen while building, and the group still has to confirm it.** Both are settings (`clinica.access.days-after`, `clinica.access.days-before`). The playbook asks the evaluation to compare 7, 30 and 90 days; that has not been done.
- **Limits:** a receptionist can still open access by booking a visit. It is recorded, not prevented. There is no emergency access: a doctor outside the window needs a new booking. A doctor cannot write a late note after 90 days.
- **Tests:** `CareWindowTest` (both edges, for all three statuses, and with the clock moving).

## F5. A visit cannot be completed before it starts (phase 5)
- **Problem:** a visit next month could be marked completed today, and then paid.
- **Change:** refused until the start time, in clinic time (Asia/Manila). Cancelled visits cannot be completed.
- **Why:** "completed" states a fact, and both payment and the doctor's access rely on it.
- **Test:** `aVisitCannotBeCompletedBeforeItStarts` (one minute before, and at the start).

## F6. Payments are reversed, not deleted (phase 6)
- **Problem:** a mistaken payment could only disappear together with its visit. "Received by" was a typed name that could be anyone's.
- **Change:** *void* (recorded by mistake) or *refund* (money returned), each with who, when and why. The original row keeps its amount and references. Every new payment also stores the signed-in user. Sending the same payment or refund twice counts once.
- **Why:** a payment record is only useful as evidence if changes to it can be traced to a person.
- **Limit:** the same receptionist can record and refund a payment. NIST SP 800-53 AC-5 (separation of duties) describes dividing such duties. We did not: the system has one front-desk role. Partial refunds are not supported, and the system only records a refund, it moves no money.
- **Tests:** `aPaymentIsReversedNotDeleted`, `repeatedSubmissionsCountOnce`, `aPaymentStoresTheSignedInReceptionist`.

## F7. The audit log needs a key to forge (phase 7)
- **Problem:** each audit row was linked to the one before with plain SHA-256. That needs no secret, so someone controlling the database could change a row, recompute every later hash, and pass the check.
- **Change 1, the key:** hashes are now HMAC-SHA-256 (RFC 2104) with `CLINICA_AUDIT_KEY`, kept in the server's environment and never in the database. It is 32 bytes, the minimum RFC 2104 recommends for a 32-byte hash.
- **Change 2, the checkpoint:** the admin can download the newest row's id and hash and keep the file elsewhere. Checking against it finds rows removed from the end, which a key alone cannot.
- **Why:** NIST SP 800-53 AU-9(3) calls for cryptographic protection of audit information. Its guidance mentions asymmetric signatures; we use a shared key, which is simpler but lets whoever holds it forge. AU-9(2) calls for storing audit records on a separate system: our checkpoint keeps only one hash elsewhere, not the records.
- **Old rows** keep their old hashes and are counted separately. At the first start with a key, a keyed row (`AUDIT_KEY_STARTED`) closes them off. This does not prove they were untouched before that day.

| Attack by someone who controls the database but not the key | Check alone | Check with an earlier checkpoint |
|---|---|---|
| Edit or remove a row in the middle | Found | Found |
| Edit a row and recompute all later hashes | Found | Found |
| Remove the newest rows and move the recorded end back | **Not found** | Found, for rows up to the checkpoint |
| Rebuild the whole log without the key | Found | Found |
| The same, then a restart of the system, which closes it off as "old" | **Not found** (every old row is then counted as written before the key) | Found |

- **Still possible:** whoever has both the database and the key can forge everything after the last checkpoint. A false event the system itself records is not detected. Rows removed after the last checkpoint are not found. Nothing forces the admin to save checkpoints.
- **The key must not change or be lost:** the existing log would no longer verify. Changing it is not supported.
- **Tests:** `AuditChainKeyTest`, and `AuditIntegrityTest` on a real database. A failed audit write still cancels the action (`AuditFailClosedTest`).

## Not done
- **Separate migration step.** The playbook asks for schema changes to be separate from application startup. They still run at startup, as the owner account. The running application uses an account that cannot change tables, but the owner password is still in the application's environment.
- **Unsent notes.** A note being typed is lost if the session ends. The playbook asks for a proposal first.
- **Retention.** Nothing is deleted, and there is no retention period yet. RA 10173 Sec. 11(e) says data is kept only as long as necessary, so "keep everything" needs a limit decided by the clinic.
- **Checkpoint reminders**, partial refunds, and the comparison of 7, 30 and 90 days.

## Sources
Cite a source in the paper only after reading it yourselves to the level you cite.

| Source | Read for this work |
|---|---|
| RA 10173 (Data Privacy Act of 2012), Secs. 11, 16, 20 | Text, on [lawphil.net](https://lawphil.net/statutes/repacts/ra2012/ra_10173_2012.html) (the official site refused automated reading) |
| NIST SP 800-53 Rev. 5, AU-9, AU-9(2), AU-9(3), AC-5 | Control text, on the [csf.tools](https://csf.tools/reference/nist-sp-800-53/r5/au/au-9/) copy, not NIST's own PDF |
| RFC 2104, HMAC (Krawczyk, Bellare, Canetti, 1997) | [Full text](https://www.rfc-editor.org/rfc/rfc2104) |
| Fabbri and LeFevre, "Explanation-Based Auditing", PVLDB 5(1), 2011 | [Abstract](https://arxiv.org/abs/1109.6880) only |
| Schneier and Kelsey, "Secure Audit Logs to Support Computer Forensics", ACM TISSEC, 1999 | [Abstract](https://www.schneier.com/academic/archives/1999/05/secure_audit_logs_to.html) only. Listed in the playbook; not relied on above |
| Crosby and Wallach, "Efficient Data Structures for Tamper-Evident Logging", USENIX Security 2009 | Search summary only. Listed in the playbook; not relied on above |
| RBTBAC (Zhang et al., 2011) | **Not opened** (site unreachable). Listed in the playbook |
| ReBAC in OpenMRS; NPC Circular 2023-06; DOH AO 2020-0030; DOH DC 2021-0226 | **Not opened.** Listed in the playbook; nothing above rests on them |
