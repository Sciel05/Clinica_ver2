import { api } from "./client.js";

export const adminApi = {
  listUsers: () => api.get("/admin/users"),
  createUser: (user) => api.post("/admin/users", user),
  updateUser: (id, user) => api.put(`/admin/users/${id}`, user),
  listAuditLogs: (query) => api.get(`/admin/audit-logs?${query}`),
  // checkpoint: a file saved earlier with auditCheckpoint, or null
  verifyAuditChain: (checkpoint) =>
    checkpoint ? api.post("/admin/audit-logs/verify", checkpoint) : api.get("/admin/audit-logs/verify"),
  auditCheckpoint: () => api.post("/admin/audit-logs/checkpoint"),
  listRefundRequests: () => api.get("/admin/refund-requests"),
  // decision: "approve" | "reject"
  decideRefund: (id, decision) => api.post(`/admin/refund-requests/${id}/${decision}`),
  doctorOptions: () => api.get("/admin/doctor-options"),
  // action: "disable" | "enable" | "unlock" | "reset-password" | "reset-mfa"
  userAction: (id, action) => api.post(`/admin/users/${id}/${action}`),
};
