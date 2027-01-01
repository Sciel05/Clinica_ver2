import { api } from "./client.js";

export function recordPayment(appointmentId, payment) {
  return api.post(`/appointments/${appointmentId}/payment`, payment);
}

/** type: "VOID" (recorded by mistake) or "REFUND" (money given back). The payment stays on record. */
export function reversePayment(paymentId, type, reason) {
  return api.post(`/payments/${paymentId}/reverse`, { type, reason });
}

export function getPayments() {
  return api.get("/payments");
}

/** Creates a PayMongo Checkout Session for the given appointment.
 *  Resolves to { checkoutUrl: "https://test-checkout.paymongo.com/..." } */
export function createOnlineCheckout(appointmentId) {
  return api.post(`/appointments/${appointmentId}/paymongo-checkout`);
}
