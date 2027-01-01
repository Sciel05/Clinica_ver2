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
| F8 | One receptionist could void or refund a payment alone | A receptionist requests, a different person (admin) approves |
| F9 | The application changed its own tables at startup and held the owner password | A separate command does it; the application refuses to start with that password |
| F10 | A note being typed was lost when the session ended | A draft is kept on the server for its author, for 72 hours |
| F11 | Nothing reminded the admin to save an audit checkpoint | A reminder every 7 days, until it is done |
| F12 | Patient records were kept forever | Listed 7 years after the last consultation, erased only when two people agree, never under a legal hold |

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
- **The numbers are ours, not from a source.** 90 days is the group's decision. **7 days before a visit is also the group's decision (confirmed 1 January 2027):** we found no universal standard, 7 days is enough to prepare, and a shorter window follows least privilege. For comparison, athenahealth's user guide describes 15 days before and after an appointment for restricted records; that is one vendor's setting, not a standard. Both are settings (`clinica.access.days-after`, `clinica.access.days-before`).
- **Compared with 7 and 30 days** in a [simulation with made-up visits](ACCESS_WINDOW_SIMULATION.md), as the playbook asks. 90 days opens 77 to 87% fewer records than no limit. 7 and 30 days open fewer still, but block most follow-ups that nobody booked. 90 days falls right at a three-month follow-up, so a patient a few days late is blocked unless the visit is booked. A booked follow-up is never blocked.
- **Limits:** a receptionist can still open access by booking a visit. It is recorded, not prevented. There is no emergency access: a doctor outside the window needs a new booking. A doctor cannot write a late note after 90 days.
- **Tests:** `CareWindowTest` (both edges, for all three statuses, and with the clock moving).

## F5. A visit cannot be completed before it starts (phase 5)
- **Problem:** a visit next month could be marked completed today, and then paid.
- **Change:** refused until the start time, in clinic time (Asia/Manila). Cancelled visits cannot be completed.
- **Why:** "completed" states a fact, and both payment and the doctor's access rely on it.
- **Test:** `aVisitCannotBeCompletedBeforeItStarts` (one minute before, and at the start).

## F6. Payments are reversed, not deleted (phase 6)
- **Problem:** a mistaken payment could only disappear together with its visit. "Received by" was a typed name that could be anyone's.
- **Change:** *void* (recorded by mistake) or *refund* (money returned), since F8 only with approval, each with who, when and why. The original row keeps its amount and references. Every new payment also stores the signed-in user. Sending the same payment or refund twice counts once.
- **Why:** a payment record is only useful as evidence if changes to it can be traced to a person.
- **Limit:** voids and refunds now need two people (F8). Only full refunds are supported, and the system only records a refund, it moves no money.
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

- **Still possible:** whoever has both the database and the key can forge everything after the last checkpoint. A false event the system itself records is not detected. Rows removed after the last checkpoint are not found. Nothing forces the admin to save checkpoints; since F11 there is a reminder.
- **The key must not change or be lost:** the existing log would no longer verify. Changing it is not supported.
- **Tests:** `AuditChainKeyTest`, and `AuditIntegrityTest` on a real database. A failed audit write still cancels the action (`AuditFailClosedTest`).

## F8. A void or refund needs two people
- **Problem:** the receptionist who took a payment could also void or refund it, so one person could take the money and make the record look correct.
- **Change:** a receptionist can only *request* a void or refund, with a reason. An admin approves or rejects. The payment stays `PAID` until approval. The old one-person endpoint is gone.
- **Why both:** refunds were changed first. With voids left open, someone could keep the cash and void the payment instead, so the control on refunds alone could be walked around.
- **Who cannot decide:** the person who made the request, and the person who recorded the payment. This covers rejecting as well as approving; applying it to rejecting is our addition.
- **Decided once, one at a time:** the payment's rows are locked while a request or decision is handled, so simultaneous calls run one after the other. The database also refuses a second pending request and a decision by the requester. A payment has one pending request, void or refund. After a rejection a new one is allowed.
- **Why:** NIST SP 800-53 AC-5 (separation of duties) describes dividing duties so that abuse needs more than one person.
- **Cost:** a wrongly typed payment can no longer be corrected by the front desk alone. Until an admin approves the void, the visit cannot get a correct payment or be cancelled.
- **Admin sees** the amount, method, staff names and the reason, and no patient name. The reason is typed freely, so staff must keep medical details out of it. It is not copied to the audit log.
- **Audit:** `VOID_` or `REFUND_` followed by `REQUESTED`, `APPROVED`, `REJECTED` (the last two name both people) or `BLOCKED`. Someone without the role is stopped earlier and logged as `ACCESS_DENIED`. Voids and refunds from before this change appear as `PAYMENT_VOIDED` and `PAYMENT_REFUNDED`.
- **Limits:**
  - Two people who cooperate can get around it, and so can one person with two accounts. An admin can create accounts.
  - It cannot catch cash that was taken and never recorded.
  - Payments with no recorded user (older ones, or from the online gateway) can only be checked against the requester.
  - A clinic whose only admin recorded the payment needs a second admin.
  - The system records the refund; it does not move money.
- **Tests:** `ReversalApprovalTest`, `AccessMatrixTest`, `AuditCompletenessTest`.

## F9. Changing the tables is a separate step
- **Problem:** the application ran the table scripts at every start, with the owner account. So the owner password sat in the running application's settings. Whoever broke into the application could read it and, with it, erase the audit log and records that the application's own account cannot touch.
- **Change:** the command `update-database` runs the scripts and stops. It reads the owner password from the project's main `.env`. The application no longer runs any script.
- **Two checks at startup:** the application refuses to start if it finds the owner password in its settings, and if the tables come from other scripts than its own. The second compares a SHA-256 of the scripts, so nobody has to remember to raise a version number.
- **Why:** the playbook asks for it, and it follows least privilege.
- **Cost:** one more command on first setup and after each change to the tables.
- **Limits:**
  - On a developer's computer both `.env` files are on the same disk. Someone who can read all files there still finds the password. In real use the command should run from another machine or account.
  - The check compares scripts, not tables. Someone who changes a table by hand as the owner is not noticed.
  - If a script fails halfway, earlier statements stay, because MySQL cannot undo table changes. The command says so and can be run again.
- **Tests:** `DatabaseUpdateTest`. Also tried with the real program: an old database is refused, updated by the command, then accepted.

## F10. An unsent note is kept for 72 hours
- **Problem:** a session ends after 15 minutes without activity, and a half-written note was lost with it.
- **Change:** the text is saved on the server two seconds after the doctor stops typing. Opening the patient again brings it back. It is deleted when the note is added, when the box is emptied, or 72 hours after the last change.
- **Who sees it:** only the account that typed it, and only while that doctor may open the record. A draft does not extend access.
- **Why on the server:** a draft is health information. In the browser it would stay on a computer that others may use.
- **Why 72 hours:** the group's decision. We found no standard for how long a draft may be kept. For comparison, WCAG 2.2 criterion 2.2.6 (level AAA) expects a warning about data loss unless data is kept for more than 20 hours, and the University of Toledo Medical Center requires outpatient documentation to be complete within three calendar days. 72 hours lets a draft survive a weekend without keeping patient data indefinitely. Neither source recommends 72 hours for drafts.
- **Not a record:** a draft has no place in the history and is not shown to other doctors. This is the one clinical text the application's database account may change and delete.
- **Audit:** starting, opening and deleting a draft are logged without the text. Later autosaves of the same draft are not, because there would be one every few seconds.
- **Limits:**
  - What was typed in the last two seconds, or while the connection is down, can still be lost. The screen says when a draft is not saved.
  - Expired drafts are never shown, but are removed from the database once an hour, and only while the application runs. Backups may hold them longer.
  - It covers clinical notes, not the medical background form.
  - The text is stored unencrypted, like the notes themselves.
- **Tests:** `NoteDraftTest`.

## F11. A reminder to save an audit checkpoint every 7 days
- **Problem:** the checkpoint (F7) is what shows that the end of the log was removed, but only if someone saves it, and nothing reminded the admin.
- **Change:** every admin screen shows when a checkpoint was last saved. After 7 days it becomes a warning with a button, and it stays until a new one is saved. Viewing or verifying the log does not clear it.
- **Where the file goes:** outside the system, such as on a USB drive. Otherwise an attacker could change the log and its proof together. The reminder says so.
- **Why 7 days:** the group's decision. The closest comparison we found is the US Defense Department's Application Security and Development STIG, rule V-222506. It asks for audit records to be backed up at least every seven days onto a different system. It is about backing up the records themselves, and only for applications with a built-in backup, so it is a **comparable benchmark and not a rule about checkpoints**. We do not meet it: a checkpoint holds one hash, not the records.
- **What it means:** rows removed since the last checkpoint are not noticed, so up to 7 days of events, or more if the reminder is ignored. An automatic daily checkpoint would be stronger.
- **Limit:** the system knows that the file was downloaded, not where it was put or whether it still exists.
- **Tests:** `CheckpointReminderTest`.

## F12. Old records: 7 years, two people, and a legal hold
- **Problem:** nothing was ever deleted. RA 10173 Sec. 11(e) says personal data is kept only as long as necessary.
- **The period:** we keep outpatient records for **7 years after the last consultation**, following DOH Department Circular 2021-0226 (item 16: 3 years active, 4 in storage), which is addressed to government and private health facilities. NPC Advisory Opinion 2020-009 accepts that a health facility bases its period on the DOH's schedule; it cites the older one from 1996.
- **Counted from the last consultation**, not from when the record was made: the latest visit that was not cancelled, or the latest clinical note if that is later. A visit nobody marked as cancelled counts, even if the patient did not come. That errs towards keeping.
- **Nothing is erased by itself.** Records past the limit are only listed, for the receptionist and the admin. A receptionist requests disposal with a reason, and an admin who is a different person approves or rejects.
- **Yearly review:** the admin marks the list as reviewed, and the screen asks for it again after a year. Without that, "nothing is deleted automatically" can quietly become "forever". Yearly is our choice, not from the circular.
- **Legal hold:** a receptionist can put any record on hold, at any age, with a reason. It leaves the list and cannot be erased until an admin releases it, also with a reason. This is for possible court cases.
  - The circular gives a medico-legal period of 25 years from the date of record and/or 7 years after the case is resolved, but it lists that under **Emergency Room records** (item 6), not for all records. We found no such period for outpatient records, so the hold has no end date and a person decides.
- **What "erase" means here:** the medical history and drafts are deleted. Name, contact, age, complaint, insurance, visit reasons, cancellation reasons and hold reasons are overwritten. The patient row stays as "Erased record". It cannot be undone or edited, restored or booked.
- **What stays:** the dates of visits, the doctor, and the payments. The circular's schedule showed us no rule for payment records, and deleting them would break the clinic's accounts. How long those must be kept (tax rules) is **not decided**. Insurance references, payment references and void or refund reasons stay with the payment and could still point to a person. The disposal request and the audit log stay too, with the record number.
- **The application still cannot delete records.** It can only call one database procedure, `erase_patient`, which runs with the owner's rights and checks again: approved, by someone else, no hold, more than 7 years.
- **Admin sees** the record number, dates and the reasons, and no patient name. So the admin checks the dates and the reason, not who the patient is.
- **Audit:** `DISPOSAL_REQUESTED`, `_APPROVED`, `_REJECTED`, `_BLOCKED`, `LEGAL_HOLD_PLACED`, `_RELEASED`, `RETENTION_REVIEWED`, `RETENTION_LIST_VIEWED`. Reasons are not copied there. If the log entry cannot be written, nothing is erased.
- **Limits:**
  - Copies in database backups and MySQL's own log files are not erased.
  - A patient with no visit and no dated note is never listed.
  - The system cannot know about a court case by itself. Someone has to place the hold.
  - The circular has longer periods for other records, such as psychiatric ones (25 years). The system does not tell them apart; those need a hold.
  - Two people who cooperate can erase an old record. Someone who controls the application's own database account could change visit dates or requests, and so pass the procedure's checks.
  - The opinion also says patients must be told how long their data is kept. That is for the clinic to do; the system does not do it.
- **Tests:** `RetentionTest`, `AuditFailClosedTest`, `AuditCompletenessTest`, `AccessMatrixTest`.

## Not done
- **Partial refunds.** The system supports **full refunds only**: a refund always covers the whole payment (F6, F8). Giving back part of a payment is left for future work. It would need the amount returned on each refund, a limit so that refunds never exceed the payment, and reports that count both.

## Sources
Cite a source in the paper only after reading it yourselves to the level you cite.

| Source | Read for this work |
|---|---|
| RA 10173 (Data Privacy Act of 2012), Secs. 11, 16, 20 | Text, on [lawphil.net](https://lawphil.net/statutes/repacts/ra2012/ra_10173_2012.html) (the official site refused automated reading) |
| DOH Department Circular 2021-0226, 31 May 2021, with its records disposition schedule | The health record items, in the [official file](https://drive.google.com/file/d/1R4-5TlSrB8Owi_Kp32uurPSohPnA1EbT/view) linked from the [DOH page](https://sites.google.com/view/doh-hfdb/updates/dc-2021-0226) |
| NPC Advisory Opinion 2020-009, 4 February 2020 | The [opinion](https://privacy.gov.ph/wp-content/uploads/2020/10/Redacted-Advisory-Opinion-No.-2020-009.pdf), names removed by the NPC; we read most of it, not every line |
| NIST SP 800-53 Rev. 5, AU-9, AU-9(2), AU-9(3), AC-5 | Control text, on the [csf.tools](https://csf.tools/reference/nist-sp-800-53/r5/au/au-9/) copy, not NIST's own PDF |
| athenahealth, "User Guide: Record Access Restriction" | The [help page](https://help.athenahealth.com/Ohelp/Content/Features/C_Record_Access_Restriction_A.htm), read 1 January 2027; it shows no date or version |
| DISA, Application Security and Development STIG, rule V-222506 | The rule's text on [STIG Viewer](https://www.stigviewer.com/stigs/application_security_and_development/2025-09-09/finding/V-222506), a third-party copy, not DISA's own file |
| WCAG 2.2, criterion 2.2.6 Timeouts (level AAA) | W3C's [explanation page](https://www.w3.org/WAI/WCAG22/Understanding/timeouts.html), updated 6 September 2026 |
| University of Toledo Medical Center, policy 3364-87-42 "Documentation Standards", effective January 2026 | The [policy](https://www.utoledo.edu/policies/utmc/medical_staff/pdfs/3364-87-42.pdf), its ambulatory section. One US hospital's own rule |
| RFC 2104, HMAC (Krawczyk, Bellare, Canetti, 1997) | [Full text](https://www.rfc-editor.org/rfc/rfc2104) |
| Fabbri and LeFevre, "Explanation-Based Auditing", PVLDB 5(1), 2011 | [Abstract](https://arxiv.org/abs/1109.6880) only |
| Schneier and Kelsey, "Secure Audit Logs to Support Computer Forensics", ACM TISSEC, 1999 | [Abstract](https://www.schneier.com/academic/archives/1999/05/secure_audit_logs_to.html) only. Listed in the playbook; not relied on above |
| Crosby and Wallach, "Efficient Data Structures for Tamper-Evident Logging", USENIX Security 2009 | Search summary only. Listed in the playbook; not relied on above |
| RBTBAC (Zhang et al., 2011) | **Not opened** (site unreachable). Listed in the playbook |
| ReBAC in OpenMRS; NPC Circular 2023-06; DOH AO 2020-0030 | **Not opened.** Listed in the playbook; nothing above rests on them |
