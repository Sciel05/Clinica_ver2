package com.clinica.service.auth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.clinica.exception.AuthFailedException;
import com.clinica.model.user.Role;
import com.clinica.model.user.User;
import com.clinica.repository.user.UserRepository;
import com.clinica.service.audit.AuditService;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

class LoginLockoutParityTest {

    @Test
    void aMadeUpUsernameGetsTheSameRepliesAsARealOne() {
        UserRepository users = mock(UserRepository.class);
        User real = new User();
        ReflectionTestUtils.setField(real, "id", 1L);
        real.setUsername("real");
        real.setRole(Role.RECEPTIONIST);
        when(users.findByUsernameForUpdate("real")).thenReturn(Optional.of(real));
        when(users.findByUsernameForUpdate("madeup")).thenReturn(Optional.empty());
        AuthService service = new AuthService(users, mock(PasswordEncoder.class), mock(PasswordPolicy.class),
                mock(TotpService.class), mock(MfaCrypto.class), mock(AuditService.class),
                Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));

        List<String> replies = replies(service, "real");

        assertEquals(replies, replies(service, "madeup"));
        assertEquals("Invalid username or password. 4 attempts left. null", replies.get(0));
        assertEquals("Too many failed attempts. Your account is locked. PT15M", replies.get(5));
    }

    private static List<String> replies(AuthService service, String username) {
        List<String> replies = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            try {
                service.checkPassword(username, "wrong");
            } catch (AuthFailedException e) {
                replies.add(e.getMessage() + " " + e.retryAfter());
            }
        }
        return replies;
    }
}
