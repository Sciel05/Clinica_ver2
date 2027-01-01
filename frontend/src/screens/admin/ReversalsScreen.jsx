import { useCallback, useEffect, useState } from "react";
import { adminApi } from "../../api/admin.js";
import LoadingSpinner from "../../components/LoadingSpinner.jsx";
import ErrorBanner from "../../components/ErrorBanner.jsx";

const STATUS_CLASS = {
  PENDING: "status-badge-late",
  APPROVED: "status-badge-available",
  REJECTED: "status-badge-unavailable",
};

const manila = new Intl.DateTimeFormat("en-PH", { dateStyle: "medium", timeStyle: "short", timeZone: "Asia/Manila" });
const peso = new Intl.NumberFormat("en-PH", { style: "currency", currency: "PHP" });

/** The second person of a void or refund. The server checks who may decide; canDecide only hides the buttons. */
export default function ReversalsScreen() {
  const [requests, setRequests] = useState(null);
  const [error, setError] = useState(null);
  const [busy, setBusy] = useState(false);

  const load = useCallback(() => adminApi.listReversalRequests().then(setRequests), []);

  useEffect(() => {
    load().catch((err) => setError(err.message));
  }, [load]);

  async function decide(request, decision) {
    const question =
      decision === "approve"
        ? `Approve the ${request.type.toLowerCase()} of ${peso.format(request.amount)}? The payment will be marked as ${
            request.type === "VOID" ? "void" : "refunded"
          }.`
        : `Reject this ${request.type.toLowerCase()} request? The payment stays paid.`;
    if (!window.confirm(`${question} This decision is final.`)) return;
    setBusy(true);
    setError(null);
    try {
      await adminApi.decideReversal(request.id, decision);
    } catch (err) {
      setError(err.message);
    }
    await load().catch((err) => setError(err.message)); // also after a refusal: someone else may have decided
    setBusy(false);
  }

  if (!requests) return error ? <ErrorBanner message={error} /> : <LoadingSpinner />;

  return (
    <>
      {error && <ErrorBanner message={error} />}

      <div className="dash-card">
        <div className="dash-card-header">
          <div className="dash-card-header-left">
            <h3 className="dash-card-title">Void and refund requests</h3>
            <span className="section-subtext">
              Void: recorded by mistake. Refund: money given back. You cannot decide one you requested, or one for a payment you recorded.
            </span>
          </div>
        </div>

        {requests.length === 0 ? (
          <p className="empty-notice">No void or refund requests.</p>
        ) : (
          <div className="table-responsive">
            <table className="dash-table" style={{ minWidth: 900 }}>
              <thead>
                <tr>
                  <th>Visit</th>
                  <th>Request</th>
                  <th>Amount</th>
                  <th>Method</th>
                  <th>Recorded By</th>
                  <th>Requested By</th>
                  <th>Reason</th>
                  <th>Status</th>
                  <th>Decision</th>
                </tr>
              </thead>
              <tbody>
                {requests.map((r) => (
                  <tr key={r.id}>
                    <td>#{r.appointmentId}</td>
                    <td>{r.type === "VOID" ? "Void" : "Refund"}</td>
                    <td>{peso.format(r.amount)}</td>
                    <td>{r.method}</td>
                    <td>{r.recordedBy ?? "Unknown"}</td>
                    <td>
                      {r.requestedBy}
                      <div className="text-muted audit-sub">{manila.format(new Date(r.requestedAt))}</div>
                    </td>
                    <td className="audit-details">{r.reason}</td>
                    <td>
                      <span className={`status-badge ${STATUS_CLASS[r.status]}`}>{r.status.toLowerCase()}</span>
                    </td>
                    <td>
                      {r.canDecide ? (
                        <>
                          <button type="button" className="secondary-btn-sm" disabled={busy} onClick={() => decide(r, "approve")}>
                            Approve
                          </button>{" "}
                          <button type="button" className="secondary-btn-sm" disabled={busy} onClick={() => decide(r, "reject")}>
                            Reject
                          </button>
                        </>
                      ) : r.decidedAt ? (
                        <small>
                          {r.decidedBy}, {manila.format(new Date(r.decidedAt))}
                        </small>
                      ) : (
                        <small>Needs another administrator</small>
                      )}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </div>
    </>
  );
}
