import { useState } from "react";
import { authApi } from "../../api/auth.js";
import AuthLayout from "../../components/AuthLayout.jsx";
import LockoutTimer from "../../components/LockoutTimer.jsx";

export default function LoginScreen({ onLogin, notice }) {
  const [username, setUsername] = useState("");
  const [password, setPassword] = useState("");
  const [showPassword, setShowPassword] = useState(false);
  const [error, setError] = useState(null);
  const [submitting, setSubmitting] = useState(false);
  const [lock, setLock] = useState(null); // { name, seconds, at } for the username that is locked

  async function handleSubmit(event) {
    event.preventDefault();
    setError(null);
    setSubmitting(true);
    setLock(null);
    const name = username.trim();
    try {
      await authApi.csrf();
      onLogin(await authApi.login(name, password), name);
    } catch (err) {
      setError(err.message);
      if (err.retryAfter) setLock({ name, seconds: err.retryAfter, at: Date.now() });
      setPassword("");
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <AuthLayout
      heading="Sign in"
      sub="Use your staff account. Administrators, receptionists and doctors sign in here."
    >
      <form className="login-form" onSubmit={handleSubmit} noValidate>
          {notice && !error && (
            <div className="login-error" role="alert">
              {notice}
            </div>
          )}
          {error && (
            <div className="login-error" role="alert">
              {error}
            </div>
          )}

          {lock && lock.name === username.trim() && (
            <LockoutTimer key={lock.at} seconds={lock.seconds} backButton={false} />
          )}

          <div className="form-group">
            <label htmlFor="login-username">Username</label>
            <input
              id="login-username"
              type="text"
              autoComplete="username"
              autoFocus
              required
              maxLength={50}
              value={username}
              onChange={(e) => setUsername(e.target.value)}
            />
          </div>

          <div className="form-group">
            <label htmlFor="login-password">Password</label>
            <div className="login-password-wrap">
              <input
                id="login-password"
                type={showPassword ? "text" : "password"}
                autoComplete="current-password"
                required
                maxLength={128}
                value={password}
                onChange={(e) => setPassword(e.target.value)}
              />
              <button
                type="button"
                className="login-toggle"
                aria-pressed={showPassword}
                onClick={() => setShowPassword((v) => !v)}
              >
                {showPassword ? "Hide" : "Show"}
              </button>
            </div>
          </div>

          <button type="submit" className="login-submit" disabled={submitting || !username.trim() || !password}>
            {submitting ? "Signing in…" : "Sign in"}
          </button>

          <p className="login-help">Forgot your password or lost your authenticator? Ask the clinic administrator.</p>
      </form>
    </AuthLayout>
  );
}
