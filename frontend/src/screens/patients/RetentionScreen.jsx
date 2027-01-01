import { useCallback, useEffect, useState } from "react";
import { adminApi } from "../../api/admin.js";
import { getRetention, placeLegalHold, requestDisposal } from "../../api/patients.js";
import { useAuth } from "../../auth/AuthContext.jsx";
import LoadingSpinner from "../../components/LoadingSpinner.jsx";
import ErrorBanner from "../../components/ErrorBanner.jsx";
import { askReason } from "../../utils/visits.js";

const STATUS_CLASS = {
  PENDING: "status-badge-late",
  APPROVED: "status-badge-available",
  REJECTED: "status-badge-unavailable",
};

const day = new Intl.DateTimeFormat("en-PH", { dateStyle: "medium", timeZone: "Asia/Manila" });
const NO_DETAILS = "Leave out names and medical details.";

/**
 * Records past the retention period. The front desk asks for disposal and places legal holds; an admin decides, sees
 * record numbers only. The server checks who may do what.
 */
export default function RetentionScreen() {
  const isAdmin = useAuth().user.role === "ADMIN";
  const [data, setData] = useState(null);
  const [error, setError] = useState(null);
  const [busy, setBusy] = useState(false);

  const load = useCallback(() => (isAdmin ? adminApi.retention() : getRetention()).then(setData), [isAdmin]);

  useEffect(() => {
    load().catch((err) => setError(err.message));
  }, [load]);

  async function run(action) {
    setBusy(true);
    setError(null);
    try {
      await action();
    } catch (err) {
      setError(err.message);
    }
    await load().catch((err) => setError(err.message)); // also after a refusal: someone else may have acted
    setBusy(false);
  }

  function withReason(question, action) {
    const reason = askReason(`${question} ${NO_DETAILS}`);
    if (reason) run(() => action(reason));
  }

  function approve(request) {
    if (
      window.confirm(
        `Erase record #${request.patientId}? Its name, contact, visit reasons and medical history will be deleted for good. This cannot be undone.`,
      )
    ) {
      run(() => adminApi.decideDisposal(request.id, "approve"));
    }
  }

  if (!data) return error ? <ErrorBanner message={error} /> : <LoadingSpinner />;

  const record = (r) => (isAdmin ? `#${r.patientId}` : `${r.patientName} (#${r.patientId})`);
  const requested = new Set(data.requests.filter((r) => r.status === "PENDING").map((r) => r.patientId));

  return (
    <>
      {error && <ErrorBanner message={error} />}

      {isAdmin && (
        <div className={data.reviewDue ? "login-error checkpoint-reminder" : "audit-ok checkpoint-reminder"}>
          <span>
            {data.lastReviewedAt ? `This list was last reviewed on ${day.format(new Date(data.lastReviewedAt))}.` : "This list has not been reviewed yet."}{" "}
            Review it once a year: nothing is erased automatically.
          </span>
          <button type="button" className="secondary-btn-sm" disabled={busy} onClick={() => run(adminApi.recordRetentionReview)}>
            Mark as reviewed
          </button>
        </div>
      )}

      <div className="dash-card">
        <div className="dash-card-header">
          <div className="dash-card-header-left">
            <h3 className="dash-card-title">Records past {data.years} years</h3>
            <span className="section-subtext">
              The last consultation was more than {data.years} years ago. {isAdmin ? "The front desk requests disposal, you decide below." : "An administrator must approve before anything is erased."}{" "}
              Patients with no visit and no dated note are not listed.
            </span>
          </div>
        </div>
        {data.due.length === 0 ? (
          <p className="empty-notice">No records are past the limit.</p>
        ) : (
          <div className="table-responsive">
            <table className="dash-table">
              <thead>
                <tr>
                  <th>Record</th>
                  <th>Last Consultation</th>
                  {!isAdmin && <th>Action</th>}
                </tr>
              </thead>
              <tbody>
                {data.due.map((r) => (
                  <tr key={r.patientId}>
                    <td>{record(r)}</td>
                    <td>{day.format(new Date(r.lastConsultation))}</td>
                    {!isAdmin && (
                      <td>
                        {requested.has(r.patientId) ? (
                          <small>Waiting for approval</small>
                        ) : (
                          <button
                            type="button"
                            className="secondary-btn-sm"
                            disabled={busy}
                            onClick={() => withReason("Why should this record be erased?", (reason) => requestDisposal(r.patientId, reason))}
                          >
                            Request disposal
                          </button>
                        )}{" "}
                        <button
                          type="button"
                          className="secondary-btn-sm"
                          disabled={busy}
                          onClick={() => withReason("Why must this record be kept?", (reason) => placeLegalHold(r.patientId, reason))}
                        >
                          Legal hold
                        </button>
                      </td>
                    )}
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </div>

      <div className="dash-card">
        <div className="dash-card-header">
          <div className="dash-card-header-left">
            <h3 className="dash-card-title">Legal holds</h3>
            <span className="section-subtext">
              These records cannot be erased, however old they are. {isAdmin ? "" : "Only an administrator can release a hold. To hold a newer record, open the patient."}
            </span>
          </div>
        </div>
        {data.holds.length === 0 ? (
          <p className="empty-notice">No records are on hold.</p>
        ) : (
          <div className="table-responsive">
            <table className="dash-table">
              <thead>
                <tr>
                  <th>Record</th>
                  <th>Reason</th>
                  <th>Placed By</th>
                  {isAdmin && <th>Action</th>}
                </tr>
              </thead>
              <tbody>
                {data.holds.map((h) => (
                  <tr key={h.id}>
                    <td>{record(h)}</td>
                    <td className="audit-details">{h.reason}</td>
                    <td>
                      {h.placedBy ?? "Unknown"}, {day.format(new Date(h.placedAt))}
                    </td>
                    {isAdmin && (
                      <td>
                        <button
                          type="button"
                          className="secondary-btn-sm"
                          disabled={busy}
                          onClick={() => withReason("Why can this hold be released?", (reason) => adminApi.releaseLegalHold(h.id, reason))}
                        >
                          Release
                        </button>
                      </td>
                    )}
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}
      </div>

      <div className="dash-card">
        <div className="dash-card-header">
          <div className="dash-card-header-left">
            <h3 className="dash-card-title">Disposal requests</h3>
          </div>
        </div>
        {data.requests.length === 0 ? (
          <p className="empty-notice">No disposal requests.</p>
        ) : (
          <div className="table-responsive">
            <table className="dash-table">
              <thead>
                <tr>
                  <th>Record</th>
                  <th>Last Consultation</th>
                  <th>Reason</th>
                  <th>Requested By</th>
                  <th>Status</th>
                  <th>Decision</th>
                </tr>
              </thead>
              <tbody>
                {data.requests.map((r) => (
                  <tr key={r.id}>
                    <td>{record(r)}</td>
                    <td>{day.format(new Date(r.lastConsultation))}</td>
                    <td className="audit-details">{r.reason}</td>
                    <td>
                      {r.requestedBy ?? "Unknown"}, {day.format(new Date(r.requestedAt))}
                    </td>
                    <td>
                      <span className={`status-badge ${STATUS_CLASS[r.status]}`}>{r.status === "APPROVED" ? "erased" : r.status.toLowerCase()}</span>
                    </td>
                    <td>
                      {r.canDecide ? (
                        <>
                          <button type="button" className="secondary-btn-sm" disabled={busy} onClick={() => approve(r)}>
                            Approve
                          </button>{" "}
                          <button type="button" className="secondary-btn-sm" disabled={busy} onClick={() => run(() => adminApi.decideDisposal(r.id, "reject"))}>
                            Reject
                          </button>
                        </>
                      ) : r.decidedAt ? (
                        <small>
                          {r.decidedBy ?? "Unknown"}, {day.format(new Date(r.decidedAt))}
                        </small>
                      ) : (
                        <small>{isAdmin ? "Needs another administrator" : "Waiting for an administrator"}</small>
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
