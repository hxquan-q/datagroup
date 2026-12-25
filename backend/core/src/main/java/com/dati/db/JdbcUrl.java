package com.dati.db;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;

import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * JDBC URL parsed into the endpoint pieces needed for pre-flight checks and user-facing messages.
 * Instances only exist for URLs that satisfy the selected {@link DbType} and carry only connection
 * parameters from the allow list for that type; parsing throws a {@link DatiException} describing
 * exactly what is wrong otherwise.
 */
public record JdbcUrl(String raw, DbType type, String host, int port, String database) {

    private static final String SCHEME_SEPARATOR = "://";
    private static final String SOCKET_FACTORY_PARAMETER = "socketfactory";
    private static final String ALLOWED_SOCKET_FACTORY = MySqlLoginSocketFactory.class.getName();
    private static final String[] HOST_ATTRIBUTE_CHARS = {"(", ")", "=", ","};

    private static final Set<String> MYSQL_PARAMETERS = lowerCase(
            "useSSL", "requireSSL", "verifyServerCertificate", "sslMode", "tlsVersions",
            "allowPublicKeyRetrieval", "serverTimezone", "connectionTimeZone",
            "forceConnectionTimeZoneToSession", "preserveInstants", "useUnicode", "characterEncoding",
            "connectionCollation", "zeroDateTimeBehavior", "tinyInt1isBit", "yearIsDateType",
            "connectTimeout", "socketTimeout", "tcpKeepAlive", "useCompression", "useInformationSchema",
            "nullCatalogMeansCurrent", "cachePrepStmts", "prepStmtCacheSize", "prepStmtCacheSqlLimit",
            "useServerPrepStmts", "rewriteBatchedStatements", "openTelemetry", "socketFactory");
    private static final Set<String> MARIADB_PARAMETERS = lowerCase(
            "sslMode", "useSsl", "connectTimeout", "socketTimeout", "tcpKeepAlive", "timezone",
            "connectionTimeZone", "forceConnectionTimeZoneToSession", "preserveInstants", "useCompression",
            "tinyInt1isBit", "yearIsDateType", "cachePrepStmts", "prepStmtCacheSize",
            "useServerPrepStmts", "connectionCollation", "allowPublicKeyRetrieval");
    private static final Set<String> POSTGRESQL_PARAMETERS = lowerCase(
            "ssl", "sslmode", "currentSchema", "connectTimeout", "socketTimeout", "loginTimeout",
            "tcpKeepAlive", "ApplicationName", "stringtype", "prepareThreshold",
            "preparedStatementCacheQueries", "binaryTransfer", "reWriteBatchedInserts");
    private static final Set<String> CLICKHOUSE_PARAMETERS = lowerCase(
            "ssl", "ssl_mode", "compress", "connection_timeout", "socket_timeout",
            "max_execution_time", "use_server_time_zone", "use_time_zone");

    private static final Map<DbType, Set<String>> ALLOWED_PARAMETERS = Map.of(
            DbType.MYSQL, MYSQL_PARAMETERS,
            DbType.DORIS, MYSQL_PARAMETERS,
            DbType.MARIADB, MARIADB_PARAMETERS,
            DbType.POSTGRESQL, POSTGRESQL_PARAMETERS,
            DbType.CLICKHOUSE, CLICKHOUSE_PARAMETERS);

    /**
     * Parses and validates {@code jdbcUrl} for {@code type}.
     *
     * @throws DatiException {@code DS_UNSUPPORTED_TYPE} for unknown types,
     *                       {@code DS_JDBC_TYPE_MISMATCH} when the prefix belongs to another database type,
     *                       {@code DS_CONNECTION_PARAMETER_NOT_ALLOWED} when the URL carries an option
     *                       that is not on the allow list or writes attributes into the host section,
     *                       {@code DS_INVALID_JDBC_URL} when the host or port is unusable,
     *                       {@code DS_DATABASE_NOT_SPECIFIED} when the URL has no database name
     */
    public static JdbcUrl parse(String jdbcUrl, DbType type) {
        if (type == null || !type.isSupported()) {
            throw new DatiException(ErrorCode.DS_UNSUPPORTED_TYPE, type);
        }
        String raw = jdbcUrl == null ? "" : jdbcUrl.trim();
        if (!type.acceptsUrl(raw)) {
            throw new DatiException(ErrorCode.DS_JDBC_TYPE_MISMATCH,
                    type.getLabel(), type.primaryUrlPrefix(), redact(raw));
        }
        requireAllowedParameters(raw, type);

        String normalized = normalize(raw);
        String remainder = normalized.substring(normalized.indexOf(SCHEME_SEPARATOR) + SCHEME_SEPARATOR.length());
        int authorityEnd = indexOfAny(remainder, '/', '?', ';');
        String authority = authorityEnd < 0 ? remainder : remainder.substring(0, authorityEnd);

        int userInfoEnd = authority.lastIndexOf('@');
        if (userInfoEnd >= 0) {
            authority = authority.substring(userInfoEnd + 1);
        }

        Endpoint endpoint = endpointOf(authority, raw, type);
        String database = databaseOf(authorityEnd < 0 ? "" : remainder.substring(authorityEnd));
        if (database.isEmpty()) {
            throw new DatiException(ErrorCode.DS_DATABASE_NOT_SPECIFIED, type.getJdbcUrlTemplate());
        }
        return new JdbcUrl(raw, type, endpoint.host(), endpoint.port(), database);
    }

    /**
     * Rejects a URL whose host section carries connection attributes and whose query string contains
     * a parameter outside the allow list for {@code type}. Host-section checks run on the whole
     * authority, before any {@code user@} prefix is stripped, so attributes cannot hide ahead of
     * credentials. The query scan ignores userinfo and empty segments. Error messages name the
     * rejected option or character and never its value or userinfo.
     */
    public static void requireAllowedParameters(String jdbcUrl, DbType type) {
        String raw = jdbcUrl == null ? "" : jdbcUrl.trim();
        if (raw.indexOf(';') >= 0) {
            throw notAllowed(";");
        }
        int scheme = raw.indexOf(SCHEME_SEPARATOR);
        if (scheme >= 0) {
            String remainder = raw.substring(scheme + SCHEME_SEPARATOR.length());
            int authorityEnd = indexOfAny(remainder, '/', '?');
            String authority = authorityEnd < 0 ? remainder : remainder.substring(0, authorityEnd);
            for (String disallowed : HOST_ATTRIBUTE_CHARS) {
                if (authority.contains(disallowed)) {
                    throw notAllowed(disallowed);
                }
            }
        }
        String querySource = stripUserInfo(raw);
        int queryStart = querySource.indexOf('?');
        if (queryStart < 0) {
            return;
        }
        String query = querySource.substring(queryStart + 1);
        if (query.isEmpty()) {
            return;
        }
        Set<String> allowed = ALLOWED_PARAMETERS.get(type);
        for (String segment : query.split("&", -1)) {
            if (segment.isEmpty()) {
                continue;
            }
            int equals = segment.indexOf('=');
            String name = equals >= 0 ? segment.substring(0, equals) : segment;
            String key = name.toLowerCase(Locale.ROOT);
            if (allowed == null || !allowed.contains(key)) {
                throw notAllowed(displayParameterName(name));
            }
            if (SOCKET_FACTORY_PARAMETER.equals(key)) {
                String value = equals >= 0 ? segment.substring(equals + 1) : "";
                if (!ALLOWED_SOCKET_FACTORY.equals(value)) {
                    throw notAllowed(displayParameterName(name));
                }
            }
        }
    }

    /**
     * Removes the userinfo between {@code ://} and the last {@code @} before the authority ends at
     * the first {@code /} or {@code ?}.
     */
    private static String stripUserInfo(String raw) {
        int scheme = raw.indexOf(SCHEME_SEPARATOR);
        if (scheme < 0) {
            return raw;
        }
        int authorityStart = scheme + SCHEME_SEPARATOR.length();
        int authorityEnd = indexOfAny(raw.substring(authorityStart), '/', '?');
        int limit = authorityEnd < 0 ? raw.length() : authorityStart + authorityEnd;
        int at = raw.lastIndexOf('@', limit - 1);
        if (at < authorityStart) {
            return raw;
        }
        return raw.substring(0, authorityStart) + raw.substring(at + 1);
    }

    private static String displayParameterName(String name) {
        if (name.isEmpty() || name.indexOf('@') >= 0 || name.indexOf('/') >= 0) {
            return "?";
        }
        return name.length() <= 64 ? name : name.substring(0, 64);
    }

    private static DatiException notAllowed(String name) {
        return new DatiException(ErrorCode.DS_CONNECTION_PARAMETER_NOT_ALLOWED, name);
    }

    private static Set<String> lowerCase(String... names) {
        return Arrays.stream(names)
                .map(name -> name.toLowerCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
    }

    /** Parses a URL without throwing; returns {@code null} when it is not a valid URL for the type. */
    public static JdbcUrl parseOrNull(String jdbcUrl, DbType type) {
        try {
            return parse(jdbcUrl, type);
        } catch (DatiException e) {
            return null;
        }
    }

    public String endpoint() {
        return host + ":" + port;
    }

    /** Never exposes the raw URL, which may contain embedded credentials. */
    @Override
    public String toString() {
        return "JdbcUrl[type=" + type + ", endpoint=" + endpoint() + ", database=" + database + "]";
    }

    /** URL safe for logs and error messages: user info and password parameters are masked. */
    public String display() {
        return redact(raw);
    }

    public static String redact(String jdbcUrl) {
        if (jdbcUrl == null) {
            return "";
        }
        return jdbcUrl
                .replaceAll("(?i)(://[^/@:]+:)[^/@]*@", "$1***@")
                .replaceAll("(?i)([?;&](?:password|passwd|pwd|secret|token)=)[^;&]*", "$1***");
    }

    private static String normalize(String raw) {
        return raw.replaceFirst("(?i)^(jdbc:clickhouse|jdbc:ch):https?://", "$1://");
    }

    private static Endpoint endpointOf(String authority, String raw, DbType type) {
        if (authority.isBlank()) {
            throw invalidUrl(raw, type);
        }
        if (authority.charAt(0) == '[') {
            int closingBracket = authority.indexOf(']');
            if (closingBracket < 0) {
                throw invalidUrl(raw, type);
            }
            String host = authority.substring(1, closingBracket);
            String rest = authority.substring(closingBracket + 1);
            int port = rest.startsWith(":") ? portOf(rest.substring(1), raw, type) : type.getDefaultPort();
            requireHost(host, raw, type);
            return new Endpoint(host, port);
        }

        int colon = authority.lastIndexOf(':');
        if (colon < 0) {
            requireHost(authority, raw, type);
            return new Endpoint(authority, type.getDefaultPort());
        }
        String host = authority.substring(0, colon);
        requireHost(host, raw, type);
        String portText = authority.substring(colon + 1);
        return new Endpoint(host, portText.isEmpty() ? type.getDefaultPort() : portOf(portText, raw, type));
    }

    private static void requireHost(String host, String raw, DbType type) {
        if (host.isBlank()) {
            throw invalidUrl(raw, type);
        }
    }

    private static int portOf(String portText, String raw, DbType type) {
        if (!portText.chars().allMatch(Character::isDigit)) {
            throw invalidUrl(raw, type);
        }
        int port = Integer.parseInt(portText);
        if (port < 1 || port > 65535) {
            throw invalidUrl(raw, type);
        }
        return port;
    }

    private static String databaseOf(String path) {
        String database = path;
        int parameterStart = indexOfAny(database, '?', ';');
        if (parameterStart >= 0) {
            database = database.substring(0, parameterStart);
        }
        database = database.startsWith("/") ? database.substring(1) : database;
        return database.trim();
    }

    private static int indexOfAny(String text, char... candidates) {
        int result = -1;
        for (char candidate : candidates) {
            int index = text.indexOf(candidate);
            if (index >= 0 && (result < 0 || index < result)) {
                result = index;
            }
        }
        return result;
    }

    private static DatiException invalidUrl(String raw, DbType type) {
        return new DatiException(ErrorCode.DS_INVALID_JDBC_URL, redact(raw), type.getJdbcUrlTemplate());
    }

    private record Endpoint(String host, int port) {
    }
}
