package com.clinica.service.auth;

import com.clinica.exception.AuthFailedException;
import com.clinica.exception.InvalidRecordDataException;
import com.clinica.model.audit.AuditOutcome;
import com.clinica.model.user.User;
import com.clinica.repository.user.UserRepository;
import com.clinica.service.audit.Actor;
import com.clinica.service.audit.AuditService;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalLong;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Password and TOTP checks, the failed-attempt counter and lockout (docs/SECURITY_SPEC.md 5). Methods that can
 * reject a sign-in use noRollbackFor so the counter and the audit row survive the 401.
 */
@Service
public class AuthService {

    public enum Step { CHANGE_PASSWORD, ENROLL_MFA, VERIFY_MFA }

    public record MfaSetup(String secret, String otpauthUri) {}

    public record Verified(User user, Instant previousLoginAt) {}

    static final int MAX_FAILED_ATTEMPTS = 5;
    static final Duration LOCK_DURATION = Duration.ofMinutes(15);
    private static final String SESSION_GONE = "Your sign-in session has expired. Please sign in again.";

    private final UserRepository users;
    private final PasswordEncoder encoder;
    private final PasswordPolicy policy;
    private final TotpService totp;
    private final MfaCrypto crypto;
    private final AuditService audit;
    private final Clock clock;
    private final String dummyHash;
    // Stand-in counters for unknown and disabled usernames, so their replies match a real account's.
    // shortcut: in memory, forgotten on restart and limited to 10,000 names; store them if that matters.
    private final Map<String, Shadow> shadows = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Shadow> eldest) {
            return size() > 10_000;
        }
    };

    private static final class Shadow {
        int attempts;
        Instant lockedUntil;
    }

    public AuthService(UserRepository users, PasswordEncoder encoder, PasswordPolicy policy, TotpService totp,
                       MfaCrypto crypto, AuditService audit, Clock clock) {
        this.users = users;
        this.encoder = encoder;
        this.policy = policy;
        this.totp = totp;
        this.crypto = crypto;
        this.audit = audit;
        this.clock = clock;
        this.dummyHash = encoder.encode("not-a-real-password-0"); // equalizes timing for unknown usernames
    }

    public static Step nextStep(User user) {
        if (user.isMustChangePassword()) return Step.CHANGE_PASSWORD;
        if (!user.isMfaEnabled()) return Step.ENROLL_MFA;
        return Step.VERIFY_MFA;
    }

    /** Step 1 of sign-in. Returns the user on a correct password; every other outcome is the same generic 401. */
    @Transactional(noRollbackFor = AuthFailedException.class)
    public User checkPassword(String username, String password) {
        User user = users.findByUsernameForUpdate(username).orElse(null);
        if (user == null) {
            matches(password, dummyHash);
            audit.record("AUTH_LOGIN_FAILED", AuditOutcome.FAILURE, Actor.ANONYMOUS, null, null,
                    Map.of("reason", "unknown_user"));
            throw shadowRejected(username);
        }

        Instant now = Instant.now(clock);
        boolean passwordOk = matches(password, user.getPasswordHash());

        if (user.getLockedUntil() != null) {
            if (now.isBefore(user.getLockedUntil())) {
                audit.record("AUTH_LOGIN_FAILED", AuditOutcome.FAILURE, Actor.of(user), "USER",
                        user.getId().toString(), Map.of("reason", "locked")); // a locked account is not extended
                throw AuthFailedException.locked(Duration.between(now, user.getLockedUntil()));
            }
            user.setLockedUntil(null);
            user.setFailedAttempts(0);
            audit.record("ACCOUNT_UNLOCKED", AuditOutcome.SUCCESS, Actor.of(user), "USER", user.getId().toString(),
                    Map.of("reason", "timeout"));
        }
        if (!user.isEnabled()) {
            audit.record("AUTH_LOGIN_FAILED", AuditOutcome.FAILURE, Actor.of(user), "USER", user.getId().toString(),
                    Map.of("reason", "disabled"));
            throw shadowRejected(username);
        }
        if (!passwordOk) {
            boolean locked = registerFailure(user, "AUTH_LOGIN_FAILED", "wrong_password");
            throw rejected(AuthFailedException.BAD_CREDENTIALS, user.getFailedAttempts(), locked);
        }
        audit.record("AUTH_LOGIN_PASSWORD_OK", AuditOutcome.SUCCESS, Actor.of(user), "USER", user.getId().toString(),
                Map.of("nextStep", nextStep(user).name()));
        return user;
    }

    /** First-login change (and later changes). The new password must pass the policy and differ from the old. */
    @Transactional(noRollbackFor = AuthFailedException.class)
    public Step changePassword(Long userId, String currentPassword, String newPassword) {
        User user = activeUser(userId);
        if (!matches(currentPassword, user.getPasswordHash())) {
            boolean locked = registerFailure(user, "AUTH_LOGIN_FAILED", "wrong_current_password");
            throw rejected("Current password is incorrect.", user.getFailedAttempts(), locked);
        }
        policy.validate(newPassword, user.getUsername());
        if (newPassword.equals(currentPassword)) {
            throw new InvalidRecordDataException("Choose a password different from the current one.");
        }
        user.setPasswordHash(encoder.encode(newPassword));
        user.setMustChangePassword(false);
        audit.record("PASSWORD_CHANGED", AuditOutcome.SUCCESS, Actor.of(user), "USER", user.getId().toString(), null);
        return nextStep(user);
    }

    /** Creates the TOTP secret on first call and returns the same one until enrollment is confirmed. */
    @Transactional
    public MfaSetup beginMfaEnrollment(Long userId) {
        User user = activeUser(userId);
        requireStep(user, Step.ENROLL_MFA);
        byte[] secret;
        if (user.getMfaSecretEnc() == null) {
            secret = totp.newSecret();
            user.setMfaSecretEnc(crypto.encrypt(secret));
        } else {
            secret = crypto.decrypt(user.getMfaSecretEnc());
        }
        return new MfaSetup(TotpService.base32(secret), TotpService.otpauthUri(user.getUsername(), secret));
    }

    @Transactional(noRollbackFor = AuthFailedException.class)
    public Step enableMfa(Long userId, String code) {
        User user = activeUser(userId);
        requireStep(user, Step.ENROLL_MFA);
        long step = acceptedStep(user, code);
        user.setMfaEnabled(true);
        user.setMfaLastStep(step);
        audit.record("MFA_ENROLLED", AuditOutcome.SUCCESS, Actor.of(user), "USER", user.getId().toString(), null);
        return nextStep(user); // VERIFY_MFA: a fresh code is needed to finish signing in
    }

    @Transactional(noRollbackFor = AuthFailedException.class)
    public Verified verifyMfa(Long userId, String code) {
        User user = activeUser(userId);
        requireStep(user, Step.VERIFY_MFA);
        user.setMfaLastStep(acceptedStep(user, code));
        Instant previous = user.getLastLoginAt();
        user.setFailedAttempts(0);
        user.setLockedUntil(null);
        user.setLastLoginAt(Instant.now(clock).truncatedTo(ChronoUnit.MILLIS));
        audit.record("AUTH_MFA_OK", AuditOutcome.SUCCESS, Actor.of(user), "USER", user.getId().toString(), null);
        return new Verified(user, previous);
    }

    private long acceptedStep(User user, String code) {
        OptionalLong step = totp.verify(crypto.decrypt(user.getMfaSecretEnc()), code, user.getMfaLastStep());
        if (step.isEmpty()) {
            boolean locked = registerFailure(user, "AUTH_MFA_FAILED", "wrong_code");
            throw rejected(AuthFailedException.BAD_CODE, user.getFailedAttempts(), locked);
        }
        return step.getAsLong();
    }

    /** Wrong passwords and wrong codes share one counter; the fifth consecutive failure locks for 15 minutes. */
    private boolean registerFailure(User user, String action, String reason) {
        int attempts = user.getFailedAttempts() + 1;
        user.setFailedAttempts(attempts);
        audit.record(action, AuditOutcome.FAILURE, Actor.of(user), "USER", user.getId().toString(),
                Map.of("reason", reason, "attempt", attempts));
        if (attempts < MAX_FAILED_ATTEMPTS) {
            return false;
        }
        user.setLockedUntil(Instant.now(clock).plus(LOCK_DURATION).truncatedTo(ChronoUnit.MILLIS));
        audit.record("ACCOUNT_LOCKED", AuditOutcome.SUCCESS, Actor.of(user), "USER", user.getId().toString(),
                Map.of("minutes", LOCK_DURATION.toMinutes()));
        return true;
    }

    private synchronized AuthFailedException shadowRejected(String username) {
        Instant now = Instant.now(clock);
        Shadow shadow = shadows.computeIfAbsent(username.toLowerCase(Locale.ROOT), key -> new Shadow());
        if (shadow.lockedUntil != null) {
            if (now.isBefore(shadow.lockedUntil)) {
                return AuthFailedException.locked(Duration.between(now, shadow.lockedUntil));
            }
            shadow.lockedUntil = null;
            shadow.attempts = 0;
        }
        boolean locked = ++shadow.attempts >= MAX_FAILED_ATTEMPTS;
        if (locked) {
            shadow.lockedUntil = now.plus(LOCK_DURATION).truncatedTo(ChronoUnit.MILLIS); // same precision as a real account
        }
        return rejected(AuthFailedException.BAD_CREDENTIALS, shadow.attempts, locked);
    }

    private static AuthFailedException rejected(String message, int attempts, boolean locked) {
        if (locked) {
            return AuthFailedException.locked(LOCK_DURATION);
        }
        int left = MAX_FAILED_ATTEMPTS - attempts;
        return new AuthFailedException(message + " " + left + (left == 1 ? " attempt" : " attempts") + " left.");
    }

    /** A half-finished sign-in is dropped if the account was locked or disabled in the meantime. */
    private User activeUser(Long userId) {
        User user = users.findByIdForUpdate(userId).orElseThrow(() -> new AuthFailedException(SESSION_GONE, true));
        boolean locked = user.getLockedUntil() != null && Instant.now(clock).isBefore(user.getLockedUntil());
        if (!user.isEnabled() || locked) {
            throw new AuthFailedException(SESSION_GONE, true);
        }
        return user;
    }

    private static void requireStep(User user, Step expected) {
        if (nextStep(user) != expected) {
            throw new InvalidRecordDataException("This step is not available.");
        }
    }

    /** BCrypt only sees 72 bytes; a longer input cannot be the stored password, so it never matches. */
    private boolean matches(String raw, String hash) {
        if (raw == null || raw.getBytes(StandardCharsets.UTF_8).length > PasswordPolicy.MAX_BYTES) {
            encoder.matches("x", hash);
            return false;
        }
        return encoder.matches(raw, hash);
    }
}
