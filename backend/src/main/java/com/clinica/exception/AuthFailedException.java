package com.clinica.exception;

import java.time.Duration;

/**
 * Sign-in failed (HTTP 401). {@code endsFlow} is true when the account just got locked, so the half-finished
 * sign-in session must be dropped. {@code retryAfter} is set only for that case, so the screen can count down.
 */
public class AuthFailedException extends RuntimeException {

    public static final String BAD_CREDENTIALS = "Invalid username or password.";
    public static final String BAD_CODE = "Invalid verification code.";

    private final boolean endsFlow;
    private Duration retryAfter;

    public AuthFailedException(String message, boolean endsFlow) {
        super(message);
        this.endsFlow = endsFlow;
    }

    public AuthFailedException(String message) {
        this(message, false);
    }

    /** The failure that locked the account. Only for callers who already proved the password. */
    public static AuthFailedException locked(Duration retryAfter) {
        AuthFailedException e = new AuthFailedException("Too many failed attempts. Your account is locked.", true);
        e.retryAfter = retryAfter;
        return e;
    }

    public Duration retryAfter() {
        return retryAfter;
    }

    public boolean endsFlow() {
        return endsFlow;
    }
}
