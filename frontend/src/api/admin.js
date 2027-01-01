import { api } from "./client.js";

export const adminApi = {
  listUsers: () => api.get("/admin/users"),
  createUser: (user) => api.post("/admin/users", user),
  updateUser: (id, user) => api.put(`/admin/users/${id}`, user),
  listAuditLogs: (query) => api.get(`/admin/audit-logs?${query}`),
  // checkpoint: a file saved earlier with auditCheckpoint, or null
  verifyAuditChain: (checkpoint) =>
    checkpoint ? api.post("/admin/audit-logs/verify", checkpoint) : api.get("/admin/audit-logs/verify"),
  checkpointStatus: () => api.get("/admin/audit-logs/checkpoint-status"),
  auditCheckpoint: () => api.post("/admin/audit-logs/checkpoint"),
  listReversalRequests: () => api.get("/admin/reversal-requests"),
  // decision: "approve" | "reject"
  decideReversal: (id, decision) => api.post(`/admin/reversal-requests/${id}/${decision}`),
  retention: () => api.get("/admin/retention"),
  recordRetentionReview: () => api.post("/admin/retention/review"),
  decideDisposal: (id, decision) => api.post(`/admin/disposal-requests/${id}/${decision}`),
  releaseLegalHold: (id, reason) => api.post(`/admin/legal-holds/${id}/release`, { reason }),
  doctorOptions: () => api.get("/admin/doctor-options"),
  // action: "disable" | "enable" | "unlock" | "reset-password" | "reset-mfa"
  userAction: (id, action) => api.post(`/admin/users/${id}/${action}`),
};
