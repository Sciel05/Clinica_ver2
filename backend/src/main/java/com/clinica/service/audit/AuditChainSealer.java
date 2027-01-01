package com.clinica.service.audit;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** At startup, closes a log that was written before hashes were keyed (see AuditService.sealUnkeyedRows). */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class AuditChainSealer implements ApplicationRunner {

    private final AuditService audit;

    public AuditChainSealer(AuditService audit) {
        this.audit = audit;
    }

    @Override
    public void run(ApplicationArguments args) {
        audit.sealUnkeyedRows();
    }
}
