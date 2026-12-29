package com.dati;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("Encryption key check before Flyway migrations")
class EncryptionKeyCheckTest {

    private static final String LEGACY_KEY = "legacy-root-secret-for-encryption-check";
    private static final String WRONG_KEY = "wrong-root-secret-for-encryption-check";
    private static final String SOURCE_ID = "legacy-source-1";
    private static final String SERVICE_ID = "legacy-service-1";
    private static final String PROVIDER_ID = "legacy-provider-1";
    private static final String PASSWORD = "legacy-password";
    private static final String SERVICE_KEY = "mcp_legacy_service_key";
    private static final String PROVIDER_KEY = "sk-legacy-provider-key";
    private static final Pattern STARTED_PORT = Pattern.compile("Tomcat started on port (\\d+)");

    @TempDir
    Path tempDir;

    @Test
    @DisplayName("rejects a mismatched key before migrations and leaves V14 and V15 unapplied")
    void mismatchedKeyRejectsStartupBeforeMigrations() throws Exception {
        String url = createDatabaseBeforeV11();
        Path log = tempDir.resolve("wrong-key.log");

        assertStartupRejected(url, WRONG_KEY, log,
            "data_source.encrypted_password", SOURCE_ID, "configured encryption key",
            "DATI_ENCRYPTION_KEY ", "DATI_ENCRYPTION_KEY_FILE");

        assertThat(versions(url)).containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9");
    }

    @Test
    @DisplayName("rejects startup when only the MCP service access key cannot be decrypted")
    void mcpServiceAccessKeyMismatchRejectsStartup() throws Exception {
        String url = createDatabaseWithMismatchedColumn("mcp_service");
        Path log = tempDir.resolve("access-key-mismatch.log");

        assertStartupRejected(url, LEGACY_KEY, log,
            "mcp_service.access_key", SERVICE_ID, "configured encryption key",
            "DATI_ENCRYPTION_KEY ", "DATI_ENCRYPTION_KEY_FILE");

        assertThat(versions(url))
            .containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9", "11", "12", "13", "14");
    }

    @Test
    @DisplayName("rejects startup when only the assistant provider API key cannot be decrypted")
    void assistantProviderApiKeyMismatchRejectsStartup() throws Exception {
        String url = createDatabaseWithMismatchedColumn("assistant_provider");
        Path log = tempDir.resolve("provider-key-mismatch.log");

        assertStartupRejected(url, LEGACY_KEY, log,
            "assistant_provider.api_key", PROVIDER_ID, "configured encryption key",
            "DATI_ENCRYPTION_KEY ", "DATI_ENCRYPTION_KEY_FILE");

        assertThat(versions(url))
            .containsExactly("1", "2", "3", "4", "5", "6", "7", "8", "9", "11", "12", "13", "14");
    }

    @Test
    @DisplayName("starts and migrates to the latest version with the matching key")
    void matchingKeyStartsAndMigratesToLatest() throws Exception {
        String url = createDatabaseBeforeV11();
        Path log = tempDir.resolve("matching-key.log");

        Process process = startApplication(url, LEGACY_KEY, log);
        try {
            awaitHealthy(process, log);
        } finally {
            stop(process);
        }

        assertThat(versions(url)).contains("11", "14", "15", "16", "17", "18", "19", "20").endsWith("20");
    }

    @Test
    @DisplayName("starts on an empty database and migrates to the latest version")
    void emptyDatabaseStarts() throws Exception {
        String url = databaseUrl("empty");
        Path log = tempDir.resolve("empty.log");

        Process process = startApplication(url, "empty-database-root-secret", log);
        try {
            awaitHealthy(process, log);
        } finally {
            stop(process);
        }

        assertThat(versions(url)).containsExactly(
            "1", "2", "3", "4", "5", "6", "7", "8", "9", "11", "12", "13", "14", "15", "16", "17", "18", "19", "20");
    }

    @Test
    @DisplayName("rejects startup without an encryption key even on an empty database")
    void missingKeyRejectsStartupOnEmptyDatabase() throws Exception {
        String url = databaseUrl("missing-key");
        Path log = tempDir.resolve("missing-key.log");

        Process process = startApplication(url, null, log);
        try {
            assertThat(process.waitFor(90, TimeUnit.SECONDS))
                .as("startup without an encryption key exits:\n%s", readLog(log))
                .isTrue();
            assertThat(process.exitValue()).isNotZero();
        } finally {
            stop(process);
        }

        assertThat(readLog(log))
            .contains("DATI_ENCRYPTION_KEY")
            .contains("DATI_ENCRYPTION_KEY_FILE");
        try (Connection connection = DriverManager.getConnection(url, "sa", "")) {
            assertThat(hasTable(connection, "flyway_schema_history")).isFalse();
        }
    }

    private String createDatabaseBeforeV11() throws Exception {
        String url = databaseUrl("metadata");
        Flyway.configure()
            .dataSource(url, "sa", "")
            .locations("classpath:db/migration/h2", "classpath:db/migration/common")
            .target("9")
            .load()
            .migrate();
        try (Connection connection = DriverManager.getConnection(url, "sa", "")) {
            try (PreparedStatement insert = connection.prepareStatement(
                "insert into data_source (id, name, encrypted_password, created_at, updated_at)"
                    + " values (?, ?, ?, current_timestamp, current_timestamp)")) {
                insert.setString(1, SOURCE_ID);
                insert.setString(2, "Legacy source");
                insert.setString(3, encryptWithRootSecret(LEGACY_KEY, PASSWORD));
                insert.executeUpdate();
            }
            try (PreparedStatement insert = connection.prepareStatement(
                "insert into assistant_provider (id, name, base_url, api_key, created_at, updated_at)"
                    + " values (?, ?, ?, ?, current_timestamp, current_timestamp)")) {
                insert.setString(1, PROVIDER_ID);
                insert.setString(2, "Legacy provider");
                insert.setString(3, "https://llm.example.test/v1");
                insert.setString(4, encryptWithRootSecret(LEGACY_KEY, PROVIDER_KEY));
                insert.executeUpdate();
            }
        }
        return url;
    }

    private String createDatabaseWithMismatchedColumn(String mismatchedTable) throws Exception {
        String url = databaseUrl("metadata-" + mismatchedTable);
        Flyway.configure()
            .dataSource(url, "sa", "")
            .locations("classpath:db/migration/h2", "classpath:db/migration/common")
            .target("14")
            .load()
            .migrate();
        String serviceRootSecret = "mcp_service".equals(mismatchedTable) ? WRONG_KEY : LEGACY_KEY;
        String providerRootSecret = "assistant_provider".equals(mismatchedTable) ? WRONG_KEY : LEGACY_KEY;
        try (Connection connection = DriverManager.getConnection(url, "sa", "")) {
            try (PreparedStatement insert = connection.prepareStatement(
                "insert into data_source (id, name, encrypted_password, created_at, updated_at)"
                    + " values (?, ?, ?, current_timestamp, current_timestamp)")) {
                insert.setString(1, SOURCE_ID);
                insert.setString(2, "Legacy source");
                insert.setString(3, encryptWithRootSecret(LEGACY_KEY, PASSWORD));
                insert.executeUpdate();
            }
            try (PreparedStatement insert = connection.prepareStatement(
                "insert into mcp_service (id, code, name, status, access_key, created_at, updated_at)"
                    + " values (?, ?, ?, ?, ?, current_timestamp, current_timestamp)")) {
                insert.setString(1, SERVICE_ID);
                insert.setString(2, "legacy-service");
                insert.setString(3, "Legacy service");
                insert.setString(4, "PUBLISHED");
                insert.setString(5, encryptWithRootSecret(serviceRootSecret, SERVICE_KEY));
                insert.executeUpdate();
            }
            try (PreparedStatement insert = connection.prepareStatement(
                "insert into assistant_provider (id, name, base_url, api_key, created_at, updated_at)"
                    + " values (?, ?, ?, ?, current_timestamp, current_timestamp)")) {
                insert.setString(1, PROVIDER_ID);
                insert.setString(2, "Legacy provider");
                insert.setString(3, "https://llm.example.test/v1");
                insert.setString(4, encryptWithRootSecret(providerRootSecret, PROVIDER_KEY));
                insert.executeUpdate();
            }
        }
        return url;
    }

    private void assertStartupRejected(String databaseUrl, String encryptionKey, Path log,
                                       String... expectedLogContents) throws Exception {
        Process process = startApplication(databaseUrl, encryptionKey, log);
        try {
            assertThat(process.waitFor(90, TimeUnit.SECONDS))
                .as("startup should fail:\n%s", readLog(log))
                .isTrue();
            assertThat(process.exitValue()).isNotZero();
        } finally {
            stop(process);
        }
        assertThat(readLog(log)).contains(expectedLogContents);
    }

    private String databaseUrl(String name) {
        String path = tempDir.resolve(name).toAbsolutePath().toString().replace('\\', '/');
        return "jdbc:h2:file:" + path + ";MODE=MySQL";
    }

    private Process startApplication(String databaseUrl, String encryptionKey, Path log) throws IOException {
        List<String> command = new ArrayList<>(List.of(
            javaBinary(), "-Xmx256m", "-cp", testClasspath(), "com.dati.DatIApplication"));
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.directory(tempDir.toFile());
        builder.redirectErrorStream(true);
        builder.redirectOutput(log.toFile());
        Map<String, String> environment = builder.environment();
        environment.remove("JWT_SECRET");
        environment.remove("DATI_ENCRYPTION_KEY");
        environment.remove("DATI_ENCRYPTION_KEY_FILE");
        environment.put("SPRING_PROFILES_ACTIVE", "test");
        environment.put("SERVER_ADDRESS", "127.0.0.1");
        environment.put("SERVER_PORT", "0");
        environment.put("SPRING_DATASOURCE_URL", databaseUrl);
        environment.put("SPRING_DATASOURCE_USERNAME", "sa");
        environment.put("SPRING_DATASOURCE_PASSWORD", "");
        environment.put("XIAOAI_SEARCH_ENGINE", "embedded");
        if (encryptionKey != null) {
            environment.put("DATI_ENCRYPTION_KEY", encryptionKey);
        }
        return builder.start();
    }

    private void awaitHealthy(Process process, Path log) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(120);
        int port = -1;
        while (System.nanoTime() < deadline) {
            if (!process.isAlive()) {
                throw new AssertionError("Application exited before starting:\n" + readLog(log));
            }
            Matcher matcher = STARTED_PORT.matcher(readLog(log));
            if (matcher.find()) {
                port = Integer.parseInt(matcher.group(1));
                break;
            }
            Thread.sleep(200);
        }
        if (port <= 0) {
            throw new AssertionError("Application did not start a server:\n" + readLog(log));
        }
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        URI health = URI.create("http://127.0.0.1:" + port + "/actuator/health");
        while (System.nanoTime() < deadline) {
            if (!process.isAlive()) {
                throw new AssertionError("Application exited before becoming healthy:\n" + readLog(log));
            }
            try {
                HttpResponse<String> response = client.send(
                    HttpRequest.newBuilder(health).timeout(Duration.ofSeconds(2)).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() == 200 && response.body().contains("\"UP\"")) {
                    return;
                }
            } catch (IOException ignored) {
                // The HTTP server is still starting.
            }
            Thread.sleep(500);
        }
        throw new AssertionError("Application did not become healthy:\n" + readLog(log));
    }

    private static void stop(Process process) throws InterruptedException {
        if (process.isAlive()) {
            process.destroy();
            if (!process.waitFor(20, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                process.waitFor(10, TimeUnit.SECONDS);
            }
        }
    }

    private static List<String> versions(String url) throws Exception {
        try (Connection connection = DriverManager.getConnection(url, "sa", "");
             Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery("""
                 select "version" from "flyway_schema_history"
                 where "success" = true and "version" is not null order by "installed_rank"
                 """)) {
            List<String> versions = new ArrayList<>();
            while (rows.next()) {
                versions.add(rows.getString(1));
            }
            return versions;
        }
    }

    private static boolean hasTable(Connection connection, String table) throws Exception {
        var metadata = connection.getMetaData();
        for (String candidate : List.of(table, table.toUpperCase(Locale.ROOT), table.toLowerCase(Locale.ROOT))) {
            try (ResultSet tables = metadata.getTables(connection.getCatalog(), null, candidate, null)) {
                if (tables.next()) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String readLog(Path log) {
        try {
            return Files.exists(log) ? Files.readString(log) : "";
        } catch (IOException e) {
            return "";
        }
    }

    private static String javaBinary() {
        boolean windows = System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
        return Path.of(System.getProperty("java.home"), "bin", windows ? "java.exe" : "java").toString();
    }

    private static String testClasspath() {
        String classpath = System.getProperty("surefire.test.class.path");
        return classpath != null && !classpath.isBlank() ? classpath : System.getProperty("java.class.path");
    }

    private static String encryptWithRootSecret(String rootSecret, String rawText) throws Exception {
        byte[] key = MessageDigest.getInstance("SHA-256").digest(rootSecret.getBytes(StandardCharsets.UTF_8));
        byte[] iv = new byte[12];
        new SecureRandom().nextBytes(iv);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
        byte[] ciphertext = cipher.doFinal(rawText.getBytes(StandardCharsets.UTF_8));
        return "enc:v1:" + Base64.getEncoder().encodeToString(
            ByteBuffer.allocate(iv.length + ciphertext.length).put(iv).put(ciphertext).array());
    }
}
