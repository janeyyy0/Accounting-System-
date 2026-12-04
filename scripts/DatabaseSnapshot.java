import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;

// Run in Java source-file mode by build-portable.ps1; not part of the desktop app.
class DatabaseSnapshot {
    public static void main(String[] args) throws Exception {
        Path source = Path.of(args[0]).toAbsolutePath();
        Path destination = Path.of(args[1]).toAbsolutePath();
        if (!Files.isRegularFile(source) || Files.exists(destination)) {
            throw new IllegalArgumentException("Source must exist and destination must be new.");
        }
        // SQLite creates a consistent snapshot, including committed WAL changes.
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + source);
             var statement = connection.createStatement()) {
            statement.execute("PRAGMA busy_timeout=10000");
            statement.execute("VACUUM INTO '" + destination.toString().replace("'", "''") + "'");
        }
        try (var connection = DriverManager.getConnection("jdbc:sqlite:" + destination);
             var statement = connection.createStatement();
             var result = statement.executeQuery("PRAGMA integrity_check")) {
            if (!result.next() || !"ok".equals(result.getString(1))) {
                throw new IllegalStateException("Database snapshot failed its integrity check.");
            }
        }
        System.out.println("Database snapshot created and verified.");
    }
}
