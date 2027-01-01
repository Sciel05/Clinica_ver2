import { api } from "./client.js";

export function registerPatient(patient) {
  return api.post("/patients", patient);
}

export function getPatients(archived = false) {
  return api.get(archived ? "/patients?archived=true" : "/patients");
}

export function addMedicalHistory(patientId, entry) {
  return api.post(`/patients/${patientId}/history`, { entry });
}

// The signed-in doctor's own unsent note; text is "" when there is none. Saving "" deletes it.
export function getNoteDraft(patientId) {
  return api.get(`/patients/${patientId}/note-draft`);
}

export function saveNoteDraft(patientId, text) {
  return api.put(`/patients/${patientId}/note-draft`, { text });
}

// Records past the retention period, legal holds and disposal requests
export function getRetention() {
  return api.get("/retention");
}

// An admin must approve before anything is erased
export function requestDisposal(patientId, reason) {
  return api.post(`/patients/${patientId}/disposal-requests`, { reason });
}

export function placeLegalHold(patientId, reason) {
  return api.post(`/patients/${patientId}/legal-hold`, { reason });
}

export function updatePatient(patientId, patient) {
  return api.put(`/patients/${patientId}`, patient);
}

// Patients are archived, never deleted (docs/SECURITY_SPEC.md 8.2).
export function archivePatient(patientId) {
  return api.patch(`/patients/${patientId}/archive`);
}

export function restorePatient(patientId) {
  return api.patch(`/patients/${patientId}/restore`);
}

export function setMedicalBackground(patientId, background) {
  return api.put(`/patients/${patientId}/medical-background`, { background });
}

