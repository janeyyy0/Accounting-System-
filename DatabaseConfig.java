import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Properties;

/** Database configuration for local use and server-side MySQL deployments. */
final class DatabaseConfig {
    final String url;
    final boolean mysql;
    private final Properties properties;

    private DatabaseConfig(String url, Properties properties) {
        this.url = url;
        this.mysql = url.startsWith("jdbc:mysql:");
        this.properties = properties;
    }

    static DatabaseConfig load() {
        String configured = System.getProperty("accounting.databaseUrl", System.getenv().getOrDefault("DATABASE_URL", System.getenv("MYSQL_URL")));
        return parse(configured, System.getenv("DATABASE_USER"), System.getenv("DATABASE_PASSWORD"));
    }

    static DatabaseConfig parse(String configured, String user, String password) {
        Properties properties = new Properties();
        if (user != null) properties.setProperty("user", user);
        if (password != null) properties.setProperty("password", password);
        String url = configured;
        if (url == null || url.isBlank()) {
            url = "jdbc:sqlite:" + Path.of(System.getProperty("accounting.dataDir", "."))
                    .resolve("accounting.db").toAbsolutePath().normalize();
        } else if (url.startsWith("mysql://")) {
            try {
                URI uri = URI.create(url);
                if (uri.getHost() == null || uri.getPath() == null || uri.getPath().length() < 2)
                    throw new IllegalArgumentException();
                if (uri.getRawUserInfo() != null) {
                    String[] credentials = uri.getRawUserInfo().split(":", 2);
                    properties.setProperty("user", decode(credentials[0]));
                    if (credentials.length == 2) properties.setProperty("password", decode(credentials[1]));
                }
                url = "jdbc:mysql://" + uri.getHost() + (uri.getPort() == -1 ? "" : ":" + uri.getPort())
                        + uri.getRawPath() + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
            } catch (IllegalArgumentException invalid) {
                throw new IllegalArgumentException("DATABASE_URL must be a valid MySQL connection URL.");
            }
        }
        if (!url.startsWith("jdbc:sqlite:") && !url.startsWith("jdbc:mysql:"))
            throw new IllegalArgumentException("Only SQLite and MySQL databases are supported.");
        if (url.startsWith("jdbc:mysql:")) {
            properties.setProperty("connectTimeout", "10000");
            properties.setProperty("socketTimeout", "30000");
            properties.setProperty("sslMode", System.getenv().getOrDefault("DATABASE_SSL_MODE", "REQUIRED"));
        }
        return new DatabaseConfig(url, properties);
    }

    private static String decode(String value) {
        return URLDecoder.decode(value.replace("+", "%2B"), StandardCharsets.UTF_8);
    }

    Connection connect() throws SQLException { return DriverManager.getConnection(url, properties); }
}
