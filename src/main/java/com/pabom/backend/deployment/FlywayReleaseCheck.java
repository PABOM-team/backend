package com.pabom.backend.deployment;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Set;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.CoreMigrationType;
import org.flywaydb.core.api.MigrationState;

/** 배포 JAR에 포함된 JDBC 드라이버와 SQL·Java 마이그레이션으로 검사한다. */
public final class FlywayReleaseCheck {

    private FlywayReleaseCheck() {
    }

    public static void main(String[] args) throws SQLException {
        String dbUrl = System.getenv("DB_URL");
        if ("endpoint".equals(args[0])) {
            URI endpoint = URI.create(dbUrl.substring("jdbc:".length()));
            System.out.println(endpoint.getHost() + " " + (endpoint.getPort() == -1 ? 3306 : endpoint.getPort()));
            return;
        }
        if ("region".equals(args[0])) {
            System.out.println(required("AWS_REGION"));
            return;
        }
        String username = required("DB_USERNAME");
        String password = required("DB_PASSWORD");
        if ("inspect-prod".equals(args[0])) {
            validateRuntimeEnvironment(dbUrl);
            rejectUnmanagedSchema(dbUrl, username, password);
        }
        var configuration = Flyway.configure(FlywayReleaseCheck.class.getClassLoader())
                .dataSource(dbUrl, username, password)
                .baselineOnMigrate(false)
                .cleanDisabled(true)
                .validateMigrationNaming(true)
                // 운영 스크립트가 stdout에서 pending 수만 읽는다.
                .loggers();
        switch (args[0]) {
            case "seed-ci" -> {
                if (!System.getenv("DB_URL").startsWith("jdbc:mysql://127.0.0.1:3306/pabom_ci?")) {
                    throw new IllegalArgumentException("Expected the isolated CI database");
                }
                configuration.target(args[1]).load().migrate();
            }
            case "inspect", "inspect-prod" -> {
                var flyway = configuration.ignoreMigrationPatterns("*:pending").load();
                flyway.validate();
                int pending = 0;
                for (var migration : flyway.info().all()) {
                    if (!Set.of(MigrationState.SUCCESS, MigrationState.PENDING).contains(migration.getState())) {
                        throw new IllegalStateException("Unexpected Flyway state at " + migration.getVersion());
                    }
                    // 기존 Java 마이그레이션의 소스는 Git에서 보호하고, 신규 파일에는 checksum을 요구한다.
                    if (migration.getType() == CoreMigrationType.JDBC && migration.getChecksum() == null
                            && !"20261129000100".equals(String.valueOf(migration.getVersion()))) {
                        throw new IllegalStateException("Java migration requires a checksum: " + migration.getVersion());
                    }
                    if (migration.getState() == MigrationState.PENDING) {
                        pending++;
                    }
                }
                System.out.println(pending);
            }
            case "validate" -> configuration.ignoreMigrationPatterns(new String[0]).load().validate();
            default -> throw new IllegalArgumentException("Unknown Flyway release check");
        }
    }

    private static void rejectUnmanagedSchema(String url, String username, String password) throws SQLException {
        // 운영의 빈 DB는 허용하고 Flyway 이력 없이 테이블이 있는 DB는 배포 전에 중단한다.
        try (var connection = DriverManager.getConnection(url, username, password);
                var query = connection.createStatement();
                var result = query.executeQuery("""
                        SELECT COUNT(*) AS table_count,
                               COUNT(CASE WHEN table_name = 'flyway_schema_history' THEN 1 END) AS history_count
                        FROM information_schema.tables
                        WHERE table_schema = DATABASE()
                        """)) {
            if (result.next() && result.getInt("table_count") > 0 && result.getInt("history_count") == 0) {
                throw new IllegalStateException("Production database has objects without Flyway history");
            }
        }
    }

    private static void validateRuntimeEnvironment(String dbUrl) {
        for (String name : Set.of("KAKAO_CLIENT_ID", "KAKAO_CLIENT_SECRET", "GOOGLE_CLIENT_ID",
                "GOOGLE_CLIENT_SECRET", "AUTH_ALLOWED_ORIGINS", "AWS_REGION", "S3_BUCKET")) {
            required(name);
        }
        String jwt = required("JWT_SECRET");
        String export = required("EXPORT_HMAC_SECRET");
        if (jwt.getBytes(StandardCharsets.UTF_8).length < 32
                || export.getBytes(StandardCharsets.UTF_8).length < 32 || jwt.equals(export)) {
            throw new IllegalArgumentException("JWT_SECRET and EXPORT_HMAC_SECRET must be distinct and at least 32 bytes");
        }
        if (!dbUrl.startsWith("jdbc:mysql://") || !dbUrl.matches(".*[?&]sslMode=VERIFY_IDENTITY(?:&.*)?")) {
            throw new IllegalArgumentException("Production DB_URL must verify the RDS TLS identity");
        }
    }

    private static String required(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank() || value.startsWith("replace_with_")) {
            throw new IllegalArgumentException("Missing required environment variable: " + name);
        }
        return value;
    }
}
