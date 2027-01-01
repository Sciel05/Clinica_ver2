package com.clinica.exception;

import org.springframework.http.HttpStatus;

/** A void or refund rule refused the action. Services use noRollbackFor so the audit row of the attempt is kept. */
public class ReversalBlockedException extends RuntimeException {

    private final HttpStatus status;

    public ReversalBlockedException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public HttpStatus status() { return status; }
}
