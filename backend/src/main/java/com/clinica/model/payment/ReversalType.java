package com.clinica.model.payment;

/** VOID: recorded by mistake. REFUND: the money was given back. */
public enum ReversalType {
    VOID(PaymentStatus.VOID),
    REFUND(PaymentStatus.REFUNDED);

    private final PaymentStatus result;

    ReversalType(PaymentStatus result) {
        this.result = result;
    }

    /** The payment's status once approved. */
    public PaymentStatus result() { return result; }
}
