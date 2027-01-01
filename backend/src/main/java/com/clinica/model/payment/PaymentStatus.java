package com.clinica.model.payment;

public enum PaymentStatus {
    UNPAID, PAID,
    /** Recorded by mistake: no money changed hands for it. */
    VOID,
    /** The money was given back. */
    REFUNDED
}
