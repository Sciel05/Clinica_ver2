import { useEffect, useState } from "react";
import { adminApi } from "../api/admin.js";
import { CHECKPOINT_SAVED, saveCheckpoint } from "../utils/checkpoint.js";

const manila = new Intl.DateTimeFormat("en-PH", { dateStyle: "long", timeStyle: "short", timeZone: "Asia/Manila" });

/** Shown to the admin on every screen: when the last audit checkpoint was saved, and a warning until a due one is. */
export default function CheckpointReminder() {
  const [status, setStatus] = useState(null);
  const [error, setError] = useState(null);

  useEffect(() => {
    const load = () =>
      adminApi
        .checkpointStatus()
        .then((found) => {
          setStatus(found);
          setError(null);
        })
        .catch((err) => setError(err.message));
    load();
    window.addEventListener(CHECKPOINT_SAVED, load);
    return () => window.removeEventListener(CHECKPOINT_SAVED, load);
  }, []);

  if (error) {
    return (
      <div className="login-error checkpoint-reminder" role="alert">
        <span>Checkpoint reminder: {error}</span>
      </div>
    );
  }
  if (!status) return null;

  const last = status.lastSavedAt ? `The last one was saved on ${manila.format(new Date(status.lastSavedAt))}.` : "None has been saved yet.";
  if (!status.due) return <p className="section-subtext checkpoint-note">Audit log checkpoint: {last}</p>;

  return (
    <div className="login-error checkpoint-reminder" role="alert">
      <span>
        <strong>Save an audit log checkpoint.</strong> {last} Save one every {status.everyDays} days and keep the file outside this
        computer, such as on a USB drive. Otherwise someone could change both the log and its proof.
      </span>
      <button type="button" className="primary-btn" onClick={() => saveCheckpoint().catch((err) => setError(err.message))}>
        Save checkpoint
      </button>
    </div>
  );
}
