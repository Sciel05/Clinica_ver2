package com.clinica.service.audit;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * HMAC-SHA-256 (RFC 2104) with a key that is never in the database, so someone who can rewrite the audit table still
 * cannot produce valid hashes. Whoever also holds the key can: see docs/DECISIONS.md F7.
 */
@Component
public class AuditMac {

    private final SecretKeySpec key;

    public AuditMac(@Value("${clinica.audit.key:}") String base64Key) {
        byte[] raw;
        try {
            raw = Base64.getDecoder().decode(base64Key.trim());
        } catch (IllegalArgumentException e) {
            raw = new byte[0];
        }
        if (raw.length != 32) {
            throw new IllegalStateException(
                    "CLINICA_AUDIT_KEY must be 32 random bytes, base64 encoded (for example: openssl rand -base64 32).");
        }
        this.key = new SecretKeySpec(raw, "HmacSHA256");
    }

    public String hex(String text) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return HexFormat.of().formatHex(mac.doFinal(text.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e); // every JVM ships HmacSHA256
        }
    }
}
