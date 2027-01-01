package com.clinica.support;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * The input and expected result of a test, written to target/test-evidence.csv (docs/SECURITY_SPEC.md 12). Keep them
 * in step with the test's assertions. Parameterized tests call {@link EvidenceExtension#describe} instead.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface Evidence {

    String input();

    String expected();
}
