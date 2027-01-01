package com.clinica.service.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.clinica.support.Evidence;
import com.clinica.support.EvidenceExtension;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

@ExtendWith(EvidenceExtension.class)
class TotpServiceTest {

    // RFC 6238 appendix B secret ("12345678901234567890"); 6-digit codes are the last six of its 8-digit values.
    private static final byte[] SECRET = "12345678901234567890".getBytes(StandardCharsets.US_ASCII);

    private static TotpService at(long epochSecond) {
        return new TotpService(Clock.fixed(Instant.ofEpochSecond(epochSecond), ZoneOffset.UTC));
    }

    @Test
    @Evidence(input = "RFC 6238 appendix B secret at times 59, 1111111109 and 1111111111",
            expected = "287082, 081804 and 050471")
    void matchesRfc6238Vectors() {
        assertEquals("287082", TotpService.codeFor(SECRET, 59 / 30));
        assertEquals("081804", TotpService.codeFor(SECRET, 1111111109L / 30));
        assertEquals("050471", TotpService.codeFor(SECRET, 1111111111L / 30));
    }

    @Test
    @Evidence(input = "The code for time 59 checked at 59, 30 s later and 60 s later",
            expected = "Accepted, accepted, rejected")
    void acceptsOneStepOfDriftAndRejectsTwo() {
        long step = 59 / 30; // the code below belongs to step 1
        assertEquals(step, at(59).verify(SECRET, "287082", null).getAsLong());
        assertEquals(step, at(59 + 30).verify(SECRET, "287082", null).getAsLong()); // one step late
        assertEquals(step, at(59 - 30 + 30).verify(SECRET, "287082", null).getAsLong());
        assertTrue(at(59 + 60).verify(SECRET, "287082", null).isEmpty()); // two steps late
    }

    @Test
    @Evidence(input = "A code whose time step was already used, or is earlier than the last one used",
            expected = "Both rejected")
    void rejectsReplayOfTheSameOrAnEarlierStep() {
        TotpService totp = at(59);
        long step = totp.verify(SECRET, "287082", null).getAsLong();
        assertTrue(totp.verify(SECRET, "287082", step).isEmpty());
        assertTrue(totp.verify(SECRET, "287082", step + 1).isEmpty());
    }

    @Test
    @Evidence(input = "A 5-digit code, a 7-digit code, a code with a letter, and no code",
            expected = "All rejected")
    void rejectsMalformedCodes() {
        TotpService totp = at(59);
        assertTrue(totp.verify(SECRET, "28708", null).isEmpty());
        assertTrue(totp.verify(SECRET, "2870822", null).isEmpty());
        assertTrue(totp.verify(SECRET, "28708a", null).isEmpty());
        assertTrue(totp.verify(SECRET, null, null).isEmpty());
    }

    @Test
    @Evidence(input = "The 20-byte RFC 6238 secret",
            expected = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ")
    void base32EncodesTwentyBytesAsThirtyTwoCharacters() {
        assertEquals("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", TotpService.base32(SECRET));
    }
}
