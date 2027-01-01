import { useEffect, useRef, useState } from "react";
import { addMedicalHistory, getNoteDraft, saveNoteDraft } from "../../api/patients.js";

const SAVE_AFTER_MS = 2000; // after the last keystroke, so an unattended page sends nothing and the session still ends

const manila = new Intl.DateTimeFormat("en-PH", { dateStyle: "medium", timeStyle: "short", timeZone: "Asia/Manila" });

/** A new clinical note. What is typed is kept on the server for this doctor until the note is added (72 hours at most). */
export default function NoteForm({ patientId, onAdded }) {
  const [text, setText] = useState("");
  const [loaded, setLoaded] = useState(false);
  const [draft, setDraft] = useState(null); // the draft as the server last confirmed it
  const [error, setError] = useState(null);
  const [adding, setAdding] = useState(false);
  const unsaved = useRef(null); // typed but not sent yet
  const timer = useRef(null);
  const saving = useRef(Promise.resolve()); // saves run one after the other, so an older text never wins

  useEffect(() => {
    getNoteDraft(patientId)
      .then((found) => {
        setText(found.text);
        setDraft(found);
        setLoaded(true);
      })
      .catch((err) => setError(`Your saved draft could not be loaded: ${err.message}`));
    return () => void saveNow(); // closing the window within two seconds of typing
  }, [patientId]);

  function saveNow() {
    clearTimeout(timer.current);
    if (unsaved.current !== null) {
      const typed = unsaved.current;
      unsaved.current = null;
      saving.current = saving.current
        .then(() => saveNoteDraft(patientId, typed))
        .then((saved) => {
          setDraft(saved);
          setError(null);
        })
        .catch((err) => setError(`Your draft is not saved: ${err.message}`));
    }
    return saving.current;
  }

  function handleChange(event) {
    setText(event.target.value);
    unsaved.current = event.target.value;
    clearTimeout(timer.current);
    timer.current = setTimeout(saveNow, SAVE_AFTER_MS);
  }

  async function handleSubmit(event) {
    event.preventDefault();
    setAdding(true);
    await saveNow(); // if adding fails, the whole text is still in the draft
    try {
      const updated = await addMedicalHistory(patientId, text.trim());
      setText("");
      setDraft(null);
      setError(null);
      onAdded(updated);
    } catch (err) {
      setError(err.message);
    } finally {
      setAdding(false);
    }
  }

  return (
    <form onSubmit={handleSubmit} className="form-layout">
      <textarea
        rows="2"
        maxLength={2000}
        aria-label="New clinical note"
        placeholder="Add a clinical note"
        value={text}
        disabled={!loaded || adding}
        onChange={handleChange}
      />
      {error && (
        <div className="login-error" role="alert">
          {error}
        </div>
      )}
      <div className="modal-actions">
        {draft?.savedAt && (
          <small className="text-muted">
            Draft saved {manila.format(new Date(draft.savedAt))}. Only you can see it. Deleted when you add the note, or on{" "}
            {manila.format(new Date(draft.expiresAt))}.
          </small>
        )}
        <button type="submit" className="primary-btn" disabled={!loaded || adding || !text.trim()}>
          {adding ? "Saving…" : "Add note"}
        </button>
      </div>
    </form>
  );
}
