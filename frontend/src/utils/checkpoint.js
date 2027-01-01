import { adminApi } from "../api/admin.js";

export const CHECKPOINT_SAVED = "clinica:checkpoint-saved";

/** Downloads the newest audit entry's ID and hash as a file. The admin keeps it outside the system. */
export async function saveCheckpoint() {
  const checkpoint = await adminApi.auditCheckpoint();
  const link = document.createElement("a");
  link.href = URL.createObjectURL(new Blob([JSON.stringify(checkpoint, null, 2)], { type: "application/json" }));
  link.download = `clinica-audit-checkpoint-${checkpoint.rowId}.json`;
  link.click();
  URL.revokeObjectURL(link.href);
  window.dispatchEvent(new Event(CHECKPOINT_SAVED));
}
