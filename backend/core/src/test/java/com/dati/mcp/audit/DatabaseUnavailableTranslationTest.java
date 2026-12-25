package com.dati.mcp.audit;

import com.mysql.cj.jdbc.exceptions.CommunicationsException;
import com.mysql.cj.jdbc.exceptions.MySQLTimeoutException;
import com.mysql.cj.jdbc.exceptions.MySQLTransactionRollbackException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;
import org.postgresql.util.PSQLState;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.CannotSerializeTransactionException;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessResourceException;
import org.springframework.jdbc.support.SQLErrorCodeSQLExceptionTranslator;
import org.springframework.jdbc.support.SQLExceptionTranslator;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;

import java.net.ConnectException;
import java.sql.SQLDataException;
import java.sql.SQLException;
import java.sql.SQLIntegrityConstraintViolationException;
import java.sql.SQLTransientConnectionException;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Database unavailability translation tests")
class DatabaseUnavailableTranslationTest {

    private static DataAccessException translate(String product, SQLException driver) {
        SQLExceptionTranslator translator = new SQLErrorCodeSQLExceptionTranslator(product);
        return translator.translate("insert", "insert into mcp_invocation_log (id) values (?)", driver);
    }

    private static void assertUnavailable(String product, SQLException driver) {
        DataAccessException translated = translate(product, driver);
        assertThat(LogSpool.databaseUnavailable(translated))
            .as("%s %s (%s) translated to %s", product, driver.getClass().getSimpleName(), driver.getSQLState(),
                translated.getClass().getName())
            .isTrue();
    }

    private static void assertRowProblem(String product, SQLException driver) {
        DataAccessException translated = translate(product, driver);
        assertThat(LogSpool.databaseUnavailable(translated))
            .as("%s %s (%s) translated to %s", product, driver.getClass().getSimpleName(), driver.getSQLState(),
                translated.getClass().getName())
            .isFalse();
    }

    @Test
    @DisplayName("MySQL connection refused is unavailable")
    void mysqlConnectionRefusedIsUnavailable() {
        SQLException driver = new CommunicationsException("Connection refused", new ConnectException("Connection refused"));
        DataAccessException translated = translate("MySQL", driver);

        assertThat(translated).isInstanceOf(RecoverableDataAccessException.class);
        assertUnavailable("MySQL", driver);
    }

    @Test
    @DisplayName("MySQL connection lost while inserting is unavailable")
    void mysqlInsertConnectionLostIsUnavailable() {
        SQLException driver = new CommunicationsException("Communications link failure", null);

        assertThat(driver.getSQLState()).isEqualTo("08S01");
        assertUnavailable("MySQL", driver);
    }

    @Test
    @DisplayName("PostgreSQL connection refused is unavailable")
    void postgresConnectionRefusedIsUnavailable() {
        SQLException driver = new PSQLException("Connection to 127.0.0.1:5432 refused",
            PSQLState.CONNECTION_UNABLE_TO_CONNECT);
        DataAccessException translated = translate("PostgreSQL", driver);

        assertThat(translated).isInstanceOf(DataAccessResourceFailureException.class);
        assertUnavailable("PostgreSQL", driver);
    }

    @Test
    @DisplayName("PostgreSQL connection closed while inserting is unavailable")
    void postgresInsertConnectionClosedIsUnavailable() {
        SQLException driver = new PSQLException("This connection has been closed.",
            PSQLState.CONNECTION_DOES_NOT_EXIST);
        DataAccessException translated = translate("PostgreSQL", driver);

        assertThat(translated).isInstanceOf(DataAccessResourceFailureException.class);
        assertUnavailable("PostgreSQL", driver);
    }

    @Test
    @DisplayName("PostgreSQL connection failure while inserting is unavailable")
    void postgresInsertConnectionFailureIsUnavailable() {
        SQLException driver = new PSQLException("An I/O error occurred while sending to the backend.",
            PSQLState.CONNECTION_FAILURE);
        DataAccessException translated = translate("PostgreSQL", driver);

        assertThat(translated).isInstanceOf(DataAccessResourceFailureException.class);
        assertUnavailable("PostgreSQL", driver);
    }

    @Test
    @DisplayName("Pool connection timeout is unavailable for both databases")
    void poolConnectionTimeoutIsUnavailable() {
        SQLException driver = new SQLTransientConnectionException(
            "Connection is not available, request timed out after 3000ms.", "08001");

        assertThat(translate("MySQL", driver)).isInstanceOf(TransientDataAccessResourceException.class);
        assertUnavailable("MySQL", driver);
        assertUnavailable("PostgreSQL", driver);
    }

    @Test
    @DisplayName("Starting a transaction fails as unavailable for both databases")
    void transactionBeginFailureIsUnavailable() {
        for (String product : new String[]{"MySQL", "PostgreSQL"}) {
            SQLException driver = new SQLTransientConnectionException("Connection is not available", "08001");
            var failure = new CannotCreateTransactionException("Could not open JPA EntityManager for transaction",
                translate(product, driver));

            assertThat(LogSpool.databaseUnavailable(failure)).as(product).isTrue();
        }
    }

    @Test
    @DisplayName("MySQL statement timeout is unavailable")
    void mysqlStatementTimeoutIsUnavailable() {
        SQLException driver = new MySQLTimeoutException("Statement cancelled due to timeout or client request");
        DataAccessException translated = translate("MySQL", driver);

        assertThat(translated).isInstanceOf(QueryTimeoutException.class);
        assertUnavailable("MySQL", driver);
    }

    @Test
    @DisplayName("PostgreSQL statement timeout is unavailable")
    void postgresStatementTimeoutIsUnavailable() {
        SQLException driver = new PSQLException("canceling statement due to statement timeout",
            PSQLState.QUERY_CANCELED);
        DataAccessException translated = translate("PostgreSQL", driver);

        assertThat(translated).isInstanceOf(QueryTimeoutException.class);
        assertUnavailable("PostgreSQL", driver);
    }

    @Test
    @DisplayName("MySQL lock wait timeout is unavailable")
    void mysqlLockWaitTimeoutIsUnavailable() {
        SQLException driver = new SQLException("Lock wait timeout exceeded; try restarting transaction", "HY000", 1205);
        DataAccessException translated = translate("MySQL", driver);

        assertThat(translated).isInstanceOf(CannotAcquireLockException.class);
        assertUnavailable("MySQL", driver);
    }

    @Test
    @DisplayName("MySQL deadlock is unavailable")
    void mysqlDeadlockIsUnavailable() {
        SQLException driver = new MySQLTransactionRollbackException(
            "Deadlock found when trying to get lock; try restarting transaction", "40001", 1213);
        DataAccessException translated = translate("MySQL", driver);

        assertThat(translated).isInstanceOf(DeadlockLoserDataAccessException.class);
        assertUnavailable("MySQL", driver);
    }

    @Test
    @DisplayName("PostgreSQL deadlock and serialization failure are unavailable")
    void postgresDeadlockAndSerializationFailureAreUnavailable() {
        DataAccessException deadlock = translate("PostgreSQL",
            new PSQLException("deadlock detected", PSQLState.DEADLOCK_DETECTED));
        DataAccessException serialization = translate("PostgreSQL",
            new PSQLException("could not serialize access due to concurrent update", PSQLState.SERIALIZATION_FAILURE));

        assertThat(deadlock).isInstanceOf(DeadlockLoserDataAccessException.class);
        assertThat(serialization).isInstanceOf(CannotSerializeTransactionException.class);
        assertUnavailable("PostgreSQL", new PSQLException("deadlock detected", PSQLState.DEADLOCK_DETECTED));
        assertUnavailable("PostgreSQL",
            new PSQLException("could not serialize access due to concurrent update", PSQLState.SERIALIZATION_FAILURE));
    }

    @Test
    @DisplayName("Connection loss during commit is unavailable for both databases")
    void commitPhaseConnectionLossIsUnavailable() {
        SQLException mysqlDriver = new CommunicationsException("Communications link failure", null);
        SQLException postgresDriver = new PSQLException("An I/O error occurred while sending to the backend.",
            PSQLState.CONNECTION_FAILURE);

        var mysqlFailure = new TransactionSystemException("Could not commit JPA transaction",
            translate("MySQL", mysqlDriver));
        var postgresFailure = new TransactionSystemException("Could not commit JPA transaction",
            translate("PostgreSQL", postgresDriver));

        assertThat(LogSpool.databaseUnavailable(mysqlFailure)).isTrue();
        assertThat(LogSpool.databaseUnavailable(postgresFailure)).isTrue();
    }

    @Test
    @DisplayName("MySQL row problems are not unavailable")
    void mysqlRowProblemsAreNotUnavailable() {
        SQLException tooLong = new SQLDataException("Data too long for column 'tool_name'", "22001", 1406);
        SQLException duplicate = new SQLIntegrityConstraintViolationException(
            "Duplicate entry 'id' for key 'PRIMARY'", "23000", 1062);
        SQLException notNull = new SQLIntegrityConstraintViolationException(
            "Column 'service_id' cannot be null", "23000", 1048);

        assertThat(translate("MySQL", tooLong)).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(translate("MySQL", duplicate)).isInstanceOf(DuplicateKeyException.class);
        assertThat(translate("MySQL", notNull)).isInstanceOf(DataIntegrityViolationException.class);
        assertRowProblem("MySQL", tooLong);
        assertRowProblem("MySQL", duplicate);
        assertRowProblem("MySQL", notNull);
    }

    @Test
    @DisplayName("PostgreSQL row problems are not unavailable")
    void postgresRowProblemsAreNotUnavailable() {
        SQLException tooLong = new PSQLException("value too long for type character varying(128)",
            PSQLState.STRING_DATA_RIGHT_TRUNCATION);
        SQLException duplicate = new PSQLException("duplicate key value violates unique constraint",
            PSQLState.UNIQUE_VIOLATION);
        SQLException notNull = new PSQLException("null value in column violates not-null constraint",
            PSQLState.NOT_NULL_VIOLATION);

        assertThat(translate("PostgreSQL", tooLong)).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(translate("PostgreSQL", duplicate)).isInstanceOf(DuplicateKeyException.class);
        assertThat(translate("PostgreSQL", notNull)).isInstanceOf(DataIntegrityViolationException.class);
        assertRowProblem("PostgreSQL", tooLong);
        assertRowProblem("PostgreSQL", duplicate);
        assertRowProblem("PostgreSQL", notNull);
    }
}
