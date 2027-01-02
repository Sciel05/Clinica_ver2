export const isLocked = (u) => u.lockedUntil && Date.parse(u.lockedUntil) > Date.now();

export function accountStatus(u) {
  if (!u.enabled) return { label: "Disabled", cls: "status-badge-unavailable" };
  if (isLocked(u)) return { label: "Locked", cls: "status-badge-late" };
  if (u.mustChangePassword || !u.mfaEnabled) return { label: "Setup pending", cls: "status-badge-unselected" };
  return { label: "Active", cls: "status-badge-available" };
}
