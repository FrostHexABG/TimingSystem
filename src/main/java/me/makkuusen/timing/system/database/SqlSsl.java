package me.makkuusen.timing.system.database;

import co.aikar.idb.PooledDatabaseOptions;
import me.makkuusen.timing.system.TimingSystem;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Applies {@code sql.sslMode} in the form the selected JDBC data source accepts.
 * Hikari sets data-source properties through JavaBean setters before connecting, so a
 * missing {@code setUseSSL} fails plugin enable. Drivers without that setter take
 * {@code sslMode} on the JDBC URL instead.
 */
final class SqlSsl {
    private static final String MARIADB_DATA_SOURCE = "org.mariadb.jdbc.MariaDbDataSource";

    private SqlSsl() {
    }

    static void useMariaDbScheme(PooledDatabaseOptions options, String hostAndPort, String database) {
        if (MARIADB_DATA_SOURCE.equals(options.getOptions().getDataSourceClassName())) {
            options.getOptions().setDsn("mariadb://" + hostAndPort + "/" + database);
        }
    }

    static void apply(PooledDatabaseOptions options, String configuredMode) {
        String mode = normalize(configuredMode);
        String className = options.getOptions().getDataSourceClassName();

        if ("disable".equals(mode) && hasUseSslSetter(className)) {
            Map<String, Object> properties = new HashMap<>();
            properties.put("useSSL", false);
            options.setDataSourceProperties(properties);
            return;
        }

        String sslMode = mysqlDriver(className) ? mysqlSslMode(mode) : mariaDbSslMode(mode);
        appendParameter(options, "sslMode=" + sslMode);
    }

    private static String normalize(String configuredMode) {
        if (configuredMode == null || configuredMode.isBlank()) {
            return "disable";
        }
        String mode = configuredMode.trim().toLowerCase(Locale.ROOT);
        return switch (mode) {
            case "disable", "disabled" -> "disable";
            case "trust" -> "trust";
            case "verify-ca", "verify_ca" -> "verify-ca";
            case "verify-full", "verify_full" -> "verify-full";
            default -> {
                TimingSystem plugin = TimingSystem.getPlugin();
                if (plugin != null) {
                    plugin.getLogger().warning("Unknown sql.sslMode '" + configuredMode + "'. Using disable.");
                }
                yield "disable";
            }
        };
    }

    /** MySQL Connector/J sslMode names. {@code trust} is encryption without certificate checks. */
    private static String mysqlSslMode(String mode) {
        return switch (mode) {
            case "trust" -> "REQUIRED";
            case "verify-ca" -> "VERIFY_CA";
            case "verify-full" -> "VERIFY_IDENTITY";
            default -> "DISABLED";
        };
    }

    /** MariaDB Connector/J sslMode names. */
    private static String mariaDbSslMode(String mode) {
        return switch (mode) {
            case "trust" -> "trust";
            case "verify-ca" -> "verify-ca";
            case "verify-full" -> "verify-full";
            default -> "disable";
        };
    }

    private static boolean mysqlDriver(String className) {
        return className != null
                && className.toLowerCase(Locale.ROOT).contains("mysql")
                && !className.toLowerCase(Locale.ROOT).contains("mariadb");
    }

    private static boolean hasUseSslSetter(String className) {
        if (className == null) {
            return false;
        }
        try {
            Class<?> type = Class.forName(className);
            try {
                type.getMethod("setUseSSL", boolean.class);
                return true;
            } catch (NoSuchMethodException ignored) {
                type.getMethod("setUseSSL", Boolean.class);
                return true;
            }
        } catch (ClassNotFoundException | NoSuchMethodException e) {
            return false;
        }
    }

    private static void appendParameter(PooledDatabaseOptions options, String query) {
        String dsn = options.getOptions().getDsn();
        options.getOptions().setDsn(dsn + (dsn.contains("?") ? "&" : "?") + query);
    }
}
