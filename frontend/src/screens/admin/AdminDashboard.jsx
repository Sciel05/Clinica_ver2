import { useCallback, useEffect, useState } from "react";
import { adminApi } from "../../api/admin.js";
import { accountStatus, isLocked } from "../../utils/accounts.js";
import LoadingSpinner from "../../components/LoadingSpinner.jsx";
import ErrorBanner from "../../components/ErrorBanner.jsx";

const LOG_ENTRIES = 100; // the most one request returns
const SHOWN = 10;

const EVENTS = {
  AUTH_LOGIN_FAILED: "Failed sign-in",
  AUTH_MFA_FAILED: "Wrong authenticator code",
  ACCOUNT_LOCKED: "Account locked",
  ACCOUNT_UNLOCKED: "Account unlocked",
  ACCESS_DENIED: "Blocked access",
  UNAUTHENTICATED_REQUEST: "Request without signing in",
  PASSWORD_CHANGED: "Password changed",
  PASSWORD_RESET_BY_ADMIN: "Password reset",
  MFA_ENROLLED: "Authenticator set up",
  MFA_RESET_BY_ADMIN: "Authenticator reset",
  USER_CREATED: "Account created",
  USER_UPDATED: "Account edited",
  USER_DISABLED: "Account disabled",
  USER_ENABLED: "Account enabled",
  ROLE_CHANGED: "Role changed",
  DOCTOR_LINK_CHANGED: "Linked doctor changed",
  VOID_BLOCKED: "Void blocked",
  REFUND_BLOCKED: "Refund blocked",
  DISPOSAL_BLOCKED: "Disposal blocked",
};

const manila = new Intl.DateTimeFormat("en-PH", { dateStyle: "medium", timeStyle: "short", timeZone: "Asia/Manila" });

/**
 * The admin's landing page: accounts, lockouts and recent security events. No patient data: an event's details and
 * patient numbers stay in the audit log. Loads once and on Refresh only, because reading the log is itself logged.
 */
export default function AdminDashboard() {
  const [data, setData] = useState(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState(null);

  const load = useCallback(async () => {
    setLoading(true);
    try {
      const [users, log] = await Promise.all([adminApi.listUsers(), adminApi.listAuditLogs(`size=${LOG_ENTRIES}`)]);
      setData({ users, log: log.content });
      setError(null);
    } catch (err) {
      setError(err.message);
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    load();
  }, [load]);

  if (!data) return loading ? <LoadingSpinner /> : <ErrorBanner message={error} />;

  const { users, log } = data;
  const withRole = (role) => users.filter((u) => u.role === role).length;
  const withStatus = (label) => users.filter((u) => accountStatus(u).label === label).length;
  const locked = users.filter(isLocked);
  const usernames = new Map(users.map((u) => [String(u.id), u.username]));
  const events = log.filter((row) => EVENTS[row.action]).slice(0, SHOWN);

  const cards = [
    { label: "Accounts", value: users.length, text: `Admins: ${withRole("ADMIN")}, receptionists: ${withRole("RECEPTIONIST")}, doctors: ${withRole("DOCTOR")}` },
    { label: "Locked now", value: locked.length, text: "Too many wrong passwords or codes" },
    { label: "Setup pending", value: withStatus("Setup pending"), text: "No own password or authenticator yet" },
    { label: "Disabled", value: withStatus("Disabled"), text: "Cannot sign in" },
  ];

  return (
    <div className="dashboard-view">
      {error && <ErrorBanner message={error} />}

      <section className="dash-section">
        <div className="section-header-row">
          <h2 className="dash-section-title">Staff accounts</h2>
          <button type="button" className="secondary-btn-sm" disabled={loading} onClick={load}>
            {loading ? "Loading…" : "Refresh"}
          </button>
        </div>
        <div className="metrics-grid metrics-grid-4">
          {cards.map((card) => (
            <div className="metric-card" key={card.label}>
              <span className="metric-label">{card.label}</span>
              <div className="metric-value">{card.value}</div>
              <span className="metric-desc">{card.text}</span>
            </div>
          ))}
        </div>
      </section>

      <section className="dash-card">
        <h2 className="dash-card-title">Locked accounts</h2>
        {locked.length === 0 ? (
          <p className="empty-notice">No account is locked.</p>
        ) : (
          <div className="table-responsive">
            <table className="dash-table">
              <thead>
                <tr>
                  <th>Name</th>
                  <th>Username</th>
                  <th>Locked Until</th>
                </tr>
              </thead>
              <tbody>
                {locked.map((u) => (
                  <tr key={u.id}>
                    <td>{u.fullName}</td>
                    <td>{u.username}</td>
                    <td>{manila.format(new Date(u.lockedUntil))}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
        <p className="section-subtext">You can unlock an account under Users.</p>
      </section>

      <section className="dash-card">
        <h2 className="dash-card-title">Recent security events</h2>
        <p className="section-subtext">
          At most {SHOWN}, from the newest {LOG_ENTRIES} log entries. Older ones, and details, are in the audit log.
        </p>
        {events.length === 0 ? (
          <p className="empty-notice">No security events among the newest {LOG_ENTRIES} log entries.</p>
        ) : (
          <div className="table-responsive">
            <table className="dash-table">
              <thead>
                <tr>
                  <th>Time (Manila)</th>
                  <th>Event</th>
                  <th>By</th>
                  <th>Account</th>
                </tr>
              </thead>
              <tbody>
                {events.map((row) => (
                  <tr key={row.id}>
                    <td>{manila.format(new Date(row.occurredAt))}</td>
                    <td>{EVENTS[row.action]}</td>
                    <td>{row.actorUsername ?? "Not signed in"}</td>
                    <td>{row.targetType === "USER" ? (usernames.get(row.targetId) ?? `#${row.targetId}`) : ""}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </section>
    </div>
  );
}
