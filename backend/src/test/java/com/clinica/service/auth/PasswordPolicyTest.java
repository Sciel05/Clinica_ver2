package com.clinica.service.auth;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.clinica.exception.InvalidRecordDataException;
import com.clinica.support.Evidence;
import com.clinica.support.EvidenceExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

@ExtendWith(EvidenceExtension.class)
class PasswordPolicyTest {

    private final PasswordPolicy policy = new PasswordPolicy();

    private void rejects(String password) {
        assertThrows(InvalidRecordDataException.class, () -> policy.validate(password, "maria"));
    }

    @Test
    @Evidence(input = "'blue sky over the harbour 7'",
            expected = "Accepted")
    void acceptsAPassphraseWithoutSpecialCharactersOrUppercase() {
        assertDoesNotThrow(() -> policy.validate("blue sky over the harbour 7", "maria"));
    }

    @Test
    @Evidence(input = "An 11-character password",
            expected = "Rejected")
    void rejectsTooShort() {
        rejects("abcdefghij1"); // 11 characters
    }

    @Test
    @Evidence(input = "A 12-character and a 64-character password",
            expected = "Both accepted")
    void acceptsExactlyTwelveAndSixtyFourCharacters() {
        assertDoesNotThrow(() -> policy.validate("abcdefghijk1", "maria"));
        assertDoesNotThrow(() -> policy.validate("a".repeat(63) + "1", "maria"));
    }

    @Test
    @Evidence(input = "A 65-character password",
            expected = "Rejected")
    void rejectsTooLong() {
        rejects("a".repeat(64) + "1"); // 65 characters
    }

    @Test
    @Evidence(input = "Two passwords under 64 characters but 73 bytes long",
            expected = "Both rejected")
    void rejectsMoreThanSeventyTwoBytesEvenWhenShortEnough() {
        rejects("é".repeat(36) + "1"); // 37 characters, 73 bytes
        rejects("€".repeat(24) + "1"); // 25 characters, 73 bytes
    }

    @Test
    @Evidence(input = "12 digits with no letter, and 14 letters with no digit",
            expected = "Both rejected")
    void rejectsMissingLetterOrDigit() {
        rejects("123456789012");
        rejects("abcdefghijklmn");
    }

    @Test
    @Evidence(input = "'MARIA-clinic-2026-x' for the user maria",
            expected = "Rejected")
    void rejectsPasswordsContainingTheUsernameInAnyCase() {
        rejects("MARIA-clinic-2026-x");
    }

    @Test
    @Evidence(input = "'Password12345'",
            expected = "Rejected")
    void rejectsCommonPasswordsCaseInsensitively() {
        rejects("Password12345");
    }
}
