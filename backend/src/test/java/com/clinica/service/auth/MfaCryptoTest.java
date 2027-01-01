package com.clinica.service.auth;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.clinica.support.Evidence;
import com.clinica.support.EvidenceExtension;
import java.util.Arrays;
import java.util.Base64;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

@ExtendWith(EvidenceExtension.class)
class MfaCryptoTest {

    private static final String KEY = Base64.getEncoder().encodeToString(new byte[32]);

    @Test
    @Evidence(input = "Encrypt then decrypt a 20-byte authenticator secret",
            expected = "The original comes back and the stored bytes differ from it")
    void roundTripsAndNeverStoresThePlainSecret() {
        MfaCrypto crypto = new MfaCrypto(KEY);
        byte[] secret = "12345678901234567890".getBytes();
        byte[] stored = crypto.encrypt(secret);
        assertFalse(Arrays.equals(secret, Arrays.copyOfRange(stored, 12, 12 + secret.length)));
        assertArrayEquals(secret, crypto.decrypt(stored));
    }

    @Test
    @Evidence(input = "An empty key and a 16-byte key",
            expected = "Both refused")
    void refusesAMissingOrShortKey() {
        assertThrows(IllegalStateException.class, () -> new MfaCrypto(""));
        assertThrows(IllegalStateException.class, () -> new MfaCrypto(Base64.getEncoder().encodeToString(new byte[16])));
    }

    @Test
    @Evidence(input = "Encrypted secret with its last byte changed",
            expected = "Decryption is refused")
    void detectsTampering() {
        MfaCrypto crypto = new MfaCrypto(KEY);
        byte[] stored = crypto.encrypt("12345678901234567890".getBytes());
        stored[stored.length - 1] ^= 1;
        assertThrows(IllegalStateException.class, () -> crypto.decrypt(stored));
    }
}
