package com.dati.auth.domain.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Self-service password change against MySQL under its default REPEATABLE READ isolation. The tables use
 * the column types of the production migrations because the schema is created here instead of by Hibernate.
 */
@EnabledIfEnvironmentVariable(named = "DATI_TEST_MYSQL_URL", matches = "jdbc:mysql:.*")
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@ActiveProfiles("test")
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({UserAccountService.class, LoginAttemptService.class,
        UserAccountPasswordChangeIsolationSupport.TestBeans.class})
@DisplayName("Self-service password change under MySQL default REPEATABLE READ")
class UserAccountPasswordChangeIsolationMysqlTest extends UserAccountPasswordChangeIsolationSupport {

    private static final String CREATE_USERS = """
            create table users (
                created_at datetime(6) not null,
                updated_at datetime(6) not null,
                id varchar(36) not null,
                created_by varchar(64),
                display_name varchar(64),
                name varchar(64) not null,
                updated_by varchar(64),
                password varchar(256) not null,
                role varchar(16) not null,
                status varchar(16) not null,
                credential_version integer not null,
                must_change_password bit not null,
                failed_login_count integer not null,
                locked_until datetime(6),
                last_login_at datetime(6),
                primary key (id),
                unique key uk_users_name (name)
            ) engine=InnoDB
            """;

    private static final String CREATE_LOGIN_LOG = """
            create table login_log (
                id varchar(36) not null,
                created_at datetime(6) not null,
                updated_at datetime(6) not null,
                created_by varchar(64),
                updated_by varchar(64),
                login_name varchar(64) not null,
                user_id varchar(36),
                result varchar(16) not null,
                client_ip varchar(45),
                peer_ip varchar(45),
                user_agent varchar(512),
                primary key (id)
            ) engine=InnoDB
            """;

    @DynamicPropertySource
    static void mysqlProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> env("DATI_TEST_MYSQL_URL", ""));
        registry.add("spring.datasource.username", () -> env("DATI_TEST_MYSQL_USERNAME", "root"));
        registry.add("spring.datasource.password", () -> env("DATI_TEST_MYSQL_PASSWORD", ""));
        registry.add("spring.datasource.driver-class-name", () -> "com.mysql.cj.jdbc.Driver");
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "none");
    }

    @BeforeEach
    void resetSchema() {
        jdbc.execute("drop table if exists login_log");
        jdbc.execute("drop table if exists users");
        jdbc.execute(CREATE_USERS);
        jdbc.execute(CREATE_LOGIN_LOG);
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null ? fallback : value;
    }
}
