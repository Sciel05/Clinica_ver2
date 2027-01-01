package com.clinica.exception;

import org.springframework.http.HttpStatus;

/** A two-person or retention rule refused the action. Services use noRollbackFor so the audit row of the attempt is kept. */
public class ActionBlockedException extends RuntimeException {

    private final HttpStatus status;

    public ActionBlockedException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    public HttpStatus status() { return status; }
}
