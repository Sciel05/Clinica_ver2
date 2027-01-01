package com.clinica.model.payment;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;

/** A receptionist's request to void or refund a payment. The payment changes only when an admin approves. */
@Entity
@Table(name = "reversal_requests")
public class ReversalRequest {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false)
    @JoinColumn(name = "payment_id", nullable = false, updatable = false)
    private Payment payment;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 10)
    private ReversalType type;

    @Column(nullable = false, updatable = false, length = 255)
    private String reason;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private ReversalStatus status = ReversalStatus.PENDING;

    @Column(name = "requested_by", nullable = false, updatable = false)
    private Long requestedBy;

    @Column(name = "requested_at", nullable = false, updatable = false)
    private Instant requestedAt;

    @Column(name = "decided_by")
    private Long decidedBy;

    @Column(name = "decided_at")
    private Instant decidedAt;

    protected ReversalRequest() {
    }

    public ReversalRequest(Payment payment, ReversalType type, String reason, Long requestedBy, Instant requestedAt) {
        this.payment = payment;
        this.type = type;
        this.reason = reason;
        this.requestedBy = requestedBy;
        this.requestedAt = requestedAt;
    }

    public void decide(ReversalStatus decision, Long byUserId, Instant at) {
        this.status = decision;
        this.decidedBy = byUserId;
        this.decidedAt = at;
    }

    public Long getId() { return id; }
    public Payment getPayment() { return payment; }
    public ReversalType getType() { return type; }
    public String getReason() { return reason; }
    public ReversalStatus getStatus() { return status; }
    public Long getRequestedBy() { return requestedBy; }
    public Instant getRequestedAt() { return requestedAt; }
    public Long getDecidedBy() { return decidedBy; }
    public Instant getDecidedAt() { return decidedAt; }
}
