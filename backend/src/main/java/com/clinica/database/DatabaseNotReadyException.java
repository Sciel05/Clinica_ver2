package com.clinica.database;

import org.springframework.boot.diagnostics.AbstractFailureAnalyzer;
import org.springframework.boot.diagnostics.FailureAnalysis;

/** The application refuses to start, and says what to do about it. */
public class DatabaseNotReadyException extends RuntimeException {

    private final String action;

    public DatabaseNotReadyException(String problem, String action) {
        super(problem);
        this.action = action;
    }

    /** Prints the problem and the action in place of a stack trace (registered in META-INF/spring.factories). */
    static class Analyzer extends AbstractFailureAnalyzer<DatabaseNotReadyException> {
        @Override
        protected FailureAnalysis analyze(Throwable rootFailure, DatabaseNotReadyException cause) {
            return new FailureAnalysis(cause.getMessage(), cause.action, cause);
        }
    }
}
