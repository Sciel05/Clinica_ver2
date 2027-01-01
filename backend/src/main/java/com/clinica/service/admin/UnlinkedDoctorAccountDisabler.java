package com.clinica.service.admin;

import com.clinica.model.audit.AuditOutcome;
import com.clinica.model.user.Role;
import com.clinica.repository.user.UserRepository;
import com.clinica.service.audit.Actor;
import com.clinica.service.audit.AuditService;
import java.util.Map;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Switches off enabled DOCTOR accounts that have no doctor record (docs/SECURITY_SPEC.md 9.1): rows from before the
 * database rule existed, or left behind when a doctor was deleted directly in the database. They already had no
 * access; done here rather than in schema.sql so that each change is audited.
 */
@Component
public class UnlinkedDoctorAccountDisabler implements ApplicationRunner {

    private final UserRepository users;
    private final AuditService audit;

    public UnlinkedDoctorAccountDisabler(UserRepository users, AuditService audit) {
        this.users = users;
        this.audit = audit;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        users.findByRoleAndEnabledTrueAndDoctorIdIsNull(Role.DOCTOR).forEach(account -> {
            account.setEnabled(false);
            audit.record("USER_DISABLED", AuditOutcome.SUCCESS, Actor.ANONYMOUS, "USER", account.getId().toString(),
                    Map.of("reason", "no_doctor_link", "source", "startup"));
        });
    }
}
