import { api } from "./client.js";

export function recordPayment(appointmentId, payment) {
  return api.post(`/appointments/${appointmentId}/payment`, payment);
}

/** Voids a payment recorded by mistake. It stays on record. */
export function voidPayment(paymentId, reason) {
  return api.post(`/payments/${paymentId}/reverse`, { type: "VOID", reason });
}

/** Asks an administrator to approve a refund. The payment does not change until they do. */
export function requestRefund(paymentId, reason) {
  return api.post(`/payments/${paymentId}/refund-requests`, { reason });
}

export function getPayments() {
  return api.get("/payments");
}

/** Creates a PayMongo Checkout Session for the given appointment.
 *  Resolves to { checkoutUrl: "https://test-checkout.paymongo.com/..." } */
export function createOnlineCheckout(appointmentId) {
  return api.post(`/appointments/${appointmentId}/paymongo-checkout`);
}
