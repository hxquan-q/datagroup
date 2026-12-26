package com.dati.auth.domain.service;

import org.junit.jupiter.api.DisplayName;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Self-service password change against H2, whose default READ COMMITTED isolation has no snapshot re-read. */
@DataJpaTest(properties =
        "spring.datasource.url=jdbc:h2:mem:user-password-isolation;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({UserAccountService.class, LoginAttemptService.class,
        UserAccountPasswordChangeIsolationSupport.TestBeans.class})
@DisplayName("Self-service password change under H2 READ COMMITTED")
class UserAccountPasswordChangeIsolationTest extends UserAccountPasswordChangeIsolationSupport {
}
