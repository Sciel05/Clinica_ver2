/** Asks for the reason a record is cancelled or reversed. Returns null when the user backs out or leaves it blank. */
export function askReason(question) {
  const reason = window.prompt(`${question}\n\nReason (required, kept on record):`);
  return reason?.trim().slice(0, 255) || null;
}

/** The server refuses to complete a visit that has not started; this only greys out the choice. */
export const hasStarted = (appt) => new Date(`${appt.appointmentDate}T${appt.startTime}`) <= new Date();

export const isActive = (appt) => appt.status !== "CANCELLED";

/** A doctor gets no visit reason (null) once the visit no longer opens the patient's record, or does not yet. */
export const visitReason = (appt) => appt.ailment ?? "Not available";
