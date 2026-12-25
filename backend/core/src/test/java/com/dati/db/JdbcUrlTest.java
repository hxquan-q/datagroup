package com.dati.db;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("JdbcUrl parsing and validation")
class JdbcUrlTest {

    @Test
    @DisplayName("parses host, port and database from a PostgreSQL URL")
    void shouldParsePostgresqlUrl() {
        JdbcUrl url = JdbcUrl.parse("jdbc:postgresql://db.internal:5433/app", DbType.POSTGRESQL);

        assertThat(url.host()).isEqualTo("db.internal");
        assertThat(url.port()).isEqualTo(5433);
        assertThat(url.database()).isEqualTo("app");
        assertThat(url.endpoint()).isEqualTo("db.internal:5433");
    }

    @Test
    @DisplayName("falls back to the default port when the URL omits it")
    void shouldUseDefaultPortWhenMissing() {
        JdbcUrl url = JdbcUrl.parse("jdbc:mysql://localhost/shop", DbType.MYSQL);

        assertThat(url.port()).isEqualTo(3306);
        assertThat(url.database()).isEqualTo("shop");
    }

    @Test
    @DisplayName("ignores connection parameters after the database name")
    void shouldIgnoreConnectionParameters() {
        JdbcUrl url = JdbcUrl.parse(
                "jdbc:postgresql://localhost:5432/shop?sslmode=require&currentSchema=public",
                DbType.POSTGRESQL);

        assertThat(url.database()).isEqualTo("shop");
        assertThat(url.host()).isEqualTo("localhost");
    }

    @Test
    @DisplayName("accepts ClickHouse HTTP and jdbc:ch URL forms")
    void shouldAcceptClickhouseUrlForms() {
        assertThat(JdbcUrl.parse("jdbc:clickhouse:http://localhost:8123/default", DbType.CLICKHOUSE).endpoint())
                .isEqualTo("localhost:8123");
        assertThat(JdbcUrl.parse("jdbc:ch://localhost:8123/default", DbType.CLICKHOUSE).database())
                .isEqualTo("default");
        assertThat(JdbcUrl.parse("jdbc:clickhouse:https://ch.example.com/db", DbType.CLICKHOUSE).port())
                .isEqualTo(8123);
    }

    @Test
    @DisplayName("accepts allowed parameters regardless of letter case")
    void shouldAcceptAllowedParametersCaseInsensitively() {
        JdbcUrl url = JdbcUrl.parse(
                "jdbc:mysql://db.internal:3306/shop?USESSL=false&CharacterEncoding=utf8"
                        + "&socketFactory=" + MySqlLoginSocketFactory.class.getName(),
                DbType.MYSQL);

        assertThat(url.host()).isEqualTo("db.internal");
        assertThat(url.database()).isEqualTo("shop");
    }

    @Test
    @DisplayName("accepts allowed parameters for every database type")
    void shouldAcceptAllowedParametersForEachType() {
        assertThat(JdbcUrl.parse(
                "jdbc:mysql://127.0.0.1:3306/dati_metric_test?sslMode=DISABLED&allowPublicKeyRetrieval=true",
                DbType.MYSQL).database()).isEqualTo("dati_metric_test");
        assertThat(JdbcUrl.parse(
                "jdbc:mariadb://localhost:3306/app?sslMode=verify-full&timezone=UTC&allowPublicKeyRetrieval=true",
                DbType.MARIADB).database()).isEqualTo("app");
        assertThat(JdbcUrl.parse(
                "jdbc:postgresql://localhost:5432/app?sslmode=require&ApplicationName=app&reWriteBatchedInserts=true",
                DbType.POSTGRESQL).database()).isEqualTo("app");
        assertThat(JdbcUrl.parse(
                "jdbc:clickhouse:https://ch.example.com:8443/default?connection_timeout=5000&use_time_zone=UTC",
                DbType.CLICKHOUSE).database()).isEqualTo("default");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "jdbc:mysql://db.internal:3306/shop?allowLoadLocalInfile=true",
        "jdbc:mysql://db.internal:3306/shop?autoDeserialize=true",
        "jdbc:mysql://db.internal:3306/shop?sessionVariables=sql_mode=ANSI",
        "jdbc:mysql://db.internal:3306/shop?allowMultiQueries=true",
        "jdbc:mysql://db.internal:3306/shop?allow%4CoadLocalInfile=true",
        "jdbc:mysql://db.internal:3306/shop?socketFactory=com.example.OtherFactory",
        "jdbc:postgresql://db.internal:5432/shop?options=-c%20search_path=public"
    })
    @DisplayName("rejects parameters outside the allow list without echoing their values")
    void shouldRejectDisallowedParameters(String jdbcUrl) {
        assertThatThrownBy(() -> JdbcUrl.parse(jdbcUrl, typeOf(jdbcUrl)))
                .isInstanceOf(DatiException.class)
                .satisfies(e -> {
                    assertThat(((DatiException) e).getCode())
                            .isEqualTo(ErrorCode.DS_CONNECTION_PARAMETER_NOT_ALLOWED);
                    assertThat(e.getMessage())
                            .doesNotContain("true", "sql_mode", "com.example.OtherFactory", "search_path", "ANSI");
                });
    }

    private static DbType typeOf(String jdbcUrl) {
        return jdbcUrl.startsWith("jdbc:postgresql:") ? DbType.POSTGRESQL : DbType.MYSQL;
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "jdbc:mysql://(host=x,allowLoadLocalInfile=true),u@127.0.0.1:3306/db",
        "jdbc:mysql://address=(host=h)(port=3306)(allowLoadLocalInfile=true)/db",
        "jdbc:mysql://h1,h2/db",
        "jdbc:postgresql://localhost:5432/db;options=x"
    })
    @DisplayName("rejects connection attributes written into the host section")
    void shouldRejectAttributesInTheHostSection(String jdbcUrl) {
        DbType type = jdbcUrl.startsWith("jdbc:postgresql:") ? DbType.POSTGRESQL : DbType.MYSQL;
        assertThatThrownBy(() -> JdbcUrl.parse(jdbcUrl, type))
                .isInstanceOf(DatiException.class)
                .satisfies(e -> {
                    assertThat(((DatiException) e).getCode())
                            .isEqualTo(ErrorCode.DS_CONNECTION_PARAMETER_NOT_ALLOWED);
                    assertThat(e.getMessage())
                            .doesNotContain("allowLoadLocalInfile", "127.0.0.1", "h1", "h2", "options=x");
                });
    }

    @Test
    @DisplayName("accepts a URL with allowed parameters after embedded credentials")
    void shouldAcceptAllowedParameterAfterUserInfo() {
        JdbcUrl url = JdbcUrl.parse("jdbc:mysql://root:secret@db.internal:3307/shop?useSSL=false", DbType.MYSQL);

        assertThat(url.host()).isEqualTo("db.internal");
        assertThat(url.database()).isEqualTo("shop");
    }

    @Test
    @DisplayName("accepts a URL with an empty query string")
    void shouldAcceptEmptyQueryString() {
        JdbcUrl url = JdbcUrl.parse("jdbc:mysql://db.internal:3306/shop?", DbType.MYSQL);

        assertThat(url.host()).isEqualTo("db.internal");
        assertThat(url.database()).isEqualTo("shop");
    }

    @Test
    @DisplayName("skips empty parameter segments in the query string")
    void shouldSkipEmptyParameterSegments() {
        JdbcUrl url = JdbcUrl.parse("jdbc:mysql://db.internal:3306/shop?useSSL=false&&", DbType.MYSQL);

        assertThat(url.host()).isEqualTo("db.internal");
        assertThat(url.database()).isEqualTo("shop");
    }

    @Test
    @DisplayName("does not echo userinfo when a query mark precedes the at-sign")
    void shouldNotEchoUserInfoWhenQueryMarkPrecedesAtSign() {
        assertThatThrownBy(() -> JdbcUrl.parse(
                "jdbc:mysql://user:?secret@db.internal:3306/shop?allowLoadLocalInfile=true", DbType.MYSQL))
                .isInstanceOf(DatiException.class)
                .satisfies(e -> {
                    assertThat(((DatiException) e).getCode())
                            .isEqualTo(ErrorCode.DS_CONNECTION_PARAMETER_NOT_ALLOWED);
                    assertThat(e.getMessage())
                            .contains("disallowed connection parameter: ?")
                            .doesNotContain("user", "secret", "db.internal");
                });
    }

    @Test
    @DisplayName("rejects a disallowed parameter when the query mark precedes the path")
    void shouldRejectDisallowedParameterWhenQueryPrecedesPath() {
        assertThatThrownBy(() -> JdbcUrl.parse(
                "jdbc:mysql://127.0.0.1:1?allowLoadLocalInfile=true&x=@/db", DbType.MYSQL))
                .isInstanceOf(DatiException.class)
                .satisfies(e -> {
                    assertThat(((DatiException) e).getCode())
                            .isEqualTo(ErrorCode.DS_CONNECTION_PARAMETER_NOT_ALLOWED);
                    assertThat(e.getMessage())
                            .contains("allowLoadLocalInfile")
                            .doesNotContain("true", "x=@", "/db", "127.0.0.1");
                });
    }

    @Test
    @DisplayName("DbType.fromUrl trims surrounding whitespace before matching")
    void fromUrlShouldTrimInput() {
        assertThat(DbType.fromUrl("  jdbc:mysql://db.internal:3306/shop  ")).isEqualTo(DbType.MYSQL);
        assertThat(DbType.fromUrl("  jdbc:h2:mem:test  ")).isNull();
    }

    @Test
    @DisplayName("strips credentials embedded in the URL and keeps the host")
    void shouldStripUserInfo() {
        JdbcUrl url = JdbcUrl.parse("jdbc:mysql://root:secret@db.internal:3307/shop", DbType.MYSQL);

        assertThat(url.host()).isEqualTo("db.internal");
        assertThat(url.port()).isEqualTo(3307);
        assertThat(url.display()).doesNotContain("secret");
        assertThat(url.toString()).doesNotContain("secret").contains("db.internal:3307");
    }

    @Test
    @DisplayName("parses IPv6 hosts without brackets")
    void shouldParseIpv6Host() {
        JdbcUrl url = JdbcUrl.parse("jdbc:postgresql://[::1]:5432/app", DbType.POSTGRESQL);

        assertThat(url.host()).isEqualTo("::1");
        assertThat(url.port()).isEqualTo(5432);
    }

    @Test
    @DisplayName("rejects a URL whose prefix does not match the selected database type")
    void shouldRejectTypeMismatch() {
        assertThatThrownBy(() -> JdbcUrl.parse("jdbc:postgresql://localhost:5432/app", DbType.MYSQL))
                .isInstanceOf(DatiException.class)
                .satisfies(e -> assertThat(((DatiException) e).getCode())
                        .isEqualTo(ErrorCode.DS_JDBC_TYPE_MISMATCH));
    }

    @Test
    @DisplayName("rejects a URL without a host")
    void shouldRejectMissingHost() {
        assertThatThrownBy(() -> JdbcUrl.parse("jdbc:postgresql://", DbType.POSTGRESQL))
                .isInstanceOf(DatiException.class)
                .satisfies(e -> assertThat(((DatiException) e).getCode())
                        .isEqualTo(ErrorCode.DS_INVALID_JDBC_URL));
        assertThatThrownBy(() -> JdbcUrl.parse("jdbc:postgresql:///app", DbType.POSTGRESQL))
                .isInstanceOf(DatiException.class)
                .satisfies(e -> assertThat(((DatiException) e).getCode())
                        .isEqualTo(ErrorCode.DS_INVALID_JDBC_URL));
    }

    @Test
    @DisplayName("rejects a URL without a database name")
    void shouldRejectMissingDatabase() {
        assertThatThrownBy(() -> JdbcUrl.parse("jdbc:postgresql://localhost:5432", DbType.POSTGRESQL))
                .isInstanceOf(DatiException.class)
                .satisfies(e -> assertThat(((DatiException) e).getCode())
                        .isEqualTo(ErrorCode.DS_DATABASE_NOT_SPECIFIED));
        assertThatThrownBy(() -> JdbcUrl.parse("jdbc:mysql://localhost:3306/", DbType.MYSQL))
                .isInstanceOf(DatiException.class)
                .satisfies(e -> assertThat(((DatiException) e).getCode())
                        .isEqualTo(ErrorCode.DS_DATABASE_NOT_SPECIFIED));
    }

    @Test
    @DisplayName("rejects an invalid or out-of-range port")
    void shouldRejectInvalidPort() {
        assertThatThrownBy(() -> JdbcUrl.parse("jdbc:postgresql://localhost:abc/app", DbType.POSTGRESQL))
                .isInstanceOf(DatiException.class)
                .satisfies(e -> assertThat(((DatiException) e).getCode())
                        .isEqualTo(ErrorCode.DS_INVALID_JDBC_URL));
        assertThatThrownBy(() -> JdbcUrl.parse("jdbc:postgresql://localhost:70000/app", DbType.POSTGRESQL))
                .isInstanceOf(DatiException.class)
                .satisfies(e -> assertThat(((DatiException) e).getCode())
                        .isEqualTo(ErrorCode.DS_INVALID_JDBC_URL));
    }

    @Test
    @DisplayName("rejects unsupported database types")
    void shouldRejectUnsupportedType() {
        assertThatThrownBy(() -> JdbcUrl.parse("jdbc:mysql://localhost:3306/app", DbType.UNKNOWN))
                .isInstanceOf(DatiException.class)
                .satisfies(e -> assertThat(((DatiException) e).getCode())
                        .isEqualTo(ErrorCode.DS_UNSUPPORTED_TYPE));
    }

    @Test
    @DisplayName("redact removes user info and password parameters")
    void redactShouldHideSecrets() {
        String redacted = JdbcUrl.redact(
                "jdbc:mysql://root:secret@db.internal:3307/shop?user=root&password=secret");

        assertThat(redacted)
                .doesNotContain("secret")
                .contains("db.internal:3307/shop");
    }

    @Test
    @DisplayName("invalid URLs are reported with the redacted URL and an example")
    void invalidUrlMessageShouldNotLeakPassword() {
        assertThatThrownBy(() -> JdbcUrl.parse("jdbc:postgresql://root:secret@", DbType.POSTGRESQL))
                .isInstanceOf(DatiException.class)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain("secret"));
    }
}
