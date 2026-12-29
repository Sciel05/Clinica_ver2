import { useEffect, useState } from "react";

/** Counts down locally: the lock already ended the sign-in session, so there is nothing to ask the server. */
export default function LockoutTimer({ seconds, backButton = true }) {
  const [until] = useState(() => Date.now() + seconds * 1000);
  const [now, setNow] = useState(Date.now);

  useEffect(() => {
    const id = setInterval(() => setNow(Date.now()), 1000);
    return () => clearInterval(id);
  }, []);

  const left = Math.max(0, Math.ceil((until - now) / 1000));
  return (
    <>
      <p className="login-help">
        {left > 0
          ? `Try again in ${Math.floor(left / 60)}:${String(left % 60).padStart(2, "0")}`
          : "You can sign in again now."}
      </p>
      {backButton && (
        <button type="button" className="login-link" onClick={() => window.location.reload()}>
          Back to sign in
        </button>
      )}
    </>
  );
}
