import java.math.BigDecimal;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class DatabaseManager implements AutoCloseable {
    private final boolean mysql;
    private Connection connection;
    final SyncStore sync;

    public DatabaseManager() throws SQLException {
        this(DatabaseConfig.load());
    }

    DatabaseManager(DatabaseConfig config) throws SQLException {
        this(config, true);
    }

    DatabaseManager(DatabaseConfig config, boolean migrate) throws SQLException {
        mysql = config.mysql;
        connection = config.connect();
        sync = new SyncStore(this, connection);
        try {
            if (!mysql) try (Statement s = connection.createStatement()) { s.execute("PRAGMA busy_timeout=10000"); }
            if (migrate && !mysql) backupLegacy(config.url);
            if (migrate) { initialize(); sync.initialize(); }
        }
        catch (SQLException failure) { connection.close(); throw failure; }
    }

    boolean isMysql() { return mysql; }

    private void backupLegacy(String url) throws SQLException {
        boolean exists = false, hasOwner = false;
        try (Statement s = connection.createStatement(); ResultSet r = s.executeQuery("PRAGMA table_info(transactions)")) {
            while (r.next()) { exists = true; if ("owner_email".equals(r.getString("name"))) hasOwner = true; }
        }
        boolean hasSync;
        try (Statement s = connection.createStatement(); ResultSet r = s.executeQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name='sync_entries'")) { hasSync = r.next(); }
        if (exists && (!hasOwner || !hasSync) && !url.contains(":memory:") && !url.contains("?")) {
            Path backup = Path.of(url.substring("jdbc:sqlite:".length()) + (hasOwner ? ".before-sync-" : ".before-accounts-") + java.util.UUID.randomUUID() + ".bak");
            try (PreparedStatement s = connection.prepareStatement("VACUUM INTO ?")) {
                s.setString(1, backup.toAbsolutePath().toString()); s.execute();
            }
        }
    }

    public synchronized boolean isHealthy() throws SQLException { return connection.isValid(5); }

    synchronized void saveSession(String hash, String email, long expires) throws SQLException {
        try (PreparedStatement cleanup = connection.prepareStatement("DELETE FROM api_sessions WHERE expires_at < ?")) {
            cleanup.setLong(1, System.currentTimeMillis()); cleanup.executeUpdate();
        }
        try (PreparedStatement s = connection.prepareStatement("INSERT INTO api_sessions(token_hash,email,expires_at) VALUES (?,?,?)")) {
            s.setString(1, hash); s.setString(2, email); s.setLong(3, expires); s.executeUpdate();
        }
    }

    synchronized String sessionUser(String hash) throws SQLException {
        try (PreparedStatement s = connection.prepareStatement("SELECT email FROM api_sessions WHERE token_hash = ? AND expires_at > ?")) {
            s.setString(1, hash); s.setLong(2, System.currentTimeMillis());
            try (ResultSet r = s.executeQuery()) { return r.next() ? r.getString(1) : null; }
        }
    }

    synchronized void revokeSession(String hash) throws SQLException {
        try (PreparedStatement s = connection.prepareStatement("DELETE FROM api_sessions WHERE token_hash = ?")) {
            s.setString(1, hash); s.executeUpdate();
        }
    }

    private void initialize() throws SQLException {
        try (Statement statement = connection.createStatement()) {
            if (!mysql) statement.execute("PRAGMA busy_timeout=10000");
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS users (
                        email VARCHAR(254) PRIMARY KEY,
                        password TEXT NOT NULL
                    )
                    """);
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS password_resets (
                        email VARCHAR(254) PRIMARY KEY,
                        code_hash TEXT NOT NULL,
                        expires_at BIGINT NOT NULL,
                        requested_at BIGINT NOT NULL,
                        attempts INTEGER NOT NULL DEFAULT 0
                    )
                    """);
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS transactions (
                        id %s,
                        tx_date TEXT NOT NULL,
                        description TEXT NOT NULL,
                        debit_account TEXT NOT NULL,
                        credit_account TEXT NOT NULL,
                        amount TEXT NOT NULL,
                        adjustment INTEGER NOT NULL,
                        owner_email VARCHAR(254) NOT NULL
                    )
                    """.formatted(mysql ? "INTEGER PRIMARY KEY AUTO_INCREMENT" : "INTEGER PRIMARY KEY"));
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS activity_logs (
                        id %s,
                        occurred_at TEXT NOT NULL,
                        user_email VARCHAR(254) NOT NULL,
                        action TEXT NOT NULL,
                        details TEXT NOT NULL
                    )
                    """.formatted(mysql ? "BIGINT PRIMARY KEY AUTO_INCREMENT" : "INTEGER PRIMARY KEY AUTOINCREMENT"));
            statement.executeUpdate("CREATE TABLE IF NOT EXISTS api_sessions (token_hash VARCHAR(64) PRIMARY KEY, email VARCHAR(254) NOT NULL, expires_at BIGINT NOT NULL)");
        }
        boolean hasRole = false;
        try (ResultSet columns = connection.getMetaData().getColumns(connection.getCatalog(), null, "users", null)) {
            while (columns.next()) if ("role".equalsIgnoreCase(columns.getString("COLUMN_NAME"))) hasRole = true;
        }
        if (!hasRole) {
            try (Statement s = connection.createStatement()) { s.executeUpdate("ALTER TABLE users ADD COLUMN role VARCHAR(16) NOT NULL DEFAULT 'USER'"); }
            // Upgrade the designated existing account once, preserving its password and ledger.
            try (PreparedStatement s = connection.prepareStatement("UPDATE users SET role='ADMIN' WHERE email=?")) {
                s.setString(1, AccessPolicy.ADMIN_EMAIL); s.executeUpdate();
            }
        }
        if (!mysql) {
            boolean hasOwner = false;
            try (Statement s = connection.createStatement(); ResultSet columns = s.executeQuery("PRAGMA table_info(transactions)")) {
                while (columns.next()) if ("owner_email".equals(columns.getString("name"))) hasOwner = true;
            }
            if (!hasOwner) {
                try (Statement s = connection.createStatement()) {
                    s.executeUpdate("ALTER TABLE transactions ADD COLUMN owner_email VARCHAR(254) NOT NULL DEFAULT 'admin@company.com'");
                }
            }
        }
    }

    @FunctionalInterface
    interface DatabaseAction<T> { T run() throws SQLException; }

    // Keep each data change and its history entry in the same commit.
    <T> T inTransaction(DatabaseAction<T> action) throws SQLException {
        connection.setAutoCommit(false);
        try {
            T result = action.run();
            connection.commit();
            return result;
        } catch (SQLException | RuntimeException exception) {
            connection.rollback();
            throw exception;
        } finally {
            connection.setAutoCommit(true);
        }
    }

    public synchronized void recordActivity(String user, String action, String details) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO activity_logs(occurred_at, user_email, action, details) VALUES (?, ?, ?, ?)")) {
            statement.setString(1, Instant.now().toString());
            statement.setString(2, user);
            statement.setString(3, action);
            statement.setString(4, details);
            statement.executeUpdate();
        }
    }

    public synchronized List<ActivityLog> loadActivityLogs(String search, int limit, int offset) throws SQLException {
        return loadActivityLogs(search, limit, offset, "admin@company.com");
    }
    public synchronized List<ActivityLog> loadActivityLogs(String search, int limit, int offset, String owner) throws SQLException {
        if (owner == null) throw new IllegalArgumentException("An account is required.");
        return queryActivityLogs(search, limit, offset, owner);
    }

    synchronized boolean isAdministrator(String email) throws SQLException {
        if (!AccessPolicy.reservedAdmin(email)) return false;
        try (PreparedStatement s = connection.prepareStatement("SELECT role FROM users WHERE email=?")) {
            s.setString(1, email);
            try (ResultSet r = s.executeQuery()) { return r.next() && "ADMIN".equals(r.getString(1)); }
        }
    }

    synchronized List<ActivityLog> loadAllActivityLogs(String actor, String search, int limit, int offset) throws SQLException {
        if (!isAdministrator(actor)) throw new SecurityException("Administrator access is required.");
        return queryActivityLogs(search, limit, offset, null);
    }

    private List<ActivityLog> queryActivityLogs(String search, int limit, int offset, String owner) throws SQLException {
        if (limit < 1 || limit > 501 || offset < 0) throw new IllegalArgumentException("Invalid activity page.");
        List<ActivityLog> entries = new ArrayList<>();
        // Literal substring search: %, _ and quotes in the search box are not SQL wildcards.
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT id, occurred_at, user_email, action, details FROM activity_logs
                WHERE %s > 0 %s
                ORDER BY id DESC LIMIT ? OFFSET ?
                """.formatted(mysql
                        ? "instr(lower(concat(user_email, ' ', action, ' ', details, ' ', occurred_at)), ?)"
                        : "instr(lower(user_email || ' ' || action || ' ' || details || ' ' || occurred_at), ?)", owner == null ? "" : "AND user_email = ?"))) {
            statement.setString(1, search == null ? "" : search.trim().toLowerCase(Locale.ROOT));
            int parameter = 2;
            if (owner != null) statement.setString(parameter++, owner);
            statement.setInt(parameter++, limit);
            statement.setInt(parameter, offset);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    entries.add(new ActivityLog(result.getLong("id"), Instant.parse(result.getString("occurred_at")),
                            result.getString("user_email"), result.getString("action"), result.getString("details")));
                }
            }
        }
        return entries;
    }

    public synchronized void ensureAdminUser(String email, String password) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                mysql ? "INSERT INTO users(email, password, role) VALUES (?, ?, ?) ON DUPLICATE KEY UPDATE email = email"
                        : "INSERT INTO users(email, password, role) VALUES (?, ?, ?) ON CONFLICT(email) DO NOTHING")) {
            statement.setString(1, email);
            statement.setString(2, password);
            statement.setString(3, AccessPolicy.reservedAdmin(email) ? "ADMIN" : "USER");
            statement.executeUpdate();
        }
    }

    public synchronized List<UserAccount> loadUsers() throws SQLException {
        List<UserAccount> users = new ArrayList<>();
        try (Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("SELECT email, password FROM users ORDER BY email")) {
            while (result.next()) {
                users.add(new UserAccount(result.getString("email"), result.getString("password")));
            }
        }
        return users;
    }

    public synchronized boolean insertUser(UserAccount user) throws SQLException {
        return inTransaction(() -> {
            try (PreparedStatement statement = connection.prepareStatement(
                    "INSERT INTO users(email, password) VALUES (?, ?)")) {
                statement.setString(1, user.getEmail());
                statement.setString(2, user.getPasswordForDatabase());
                if (statement.executeUpdate() != 1) return false;
            }
            recordActivity(user.getEmail(), "Account created", "Created an account and signed in.");
            return true;
        });
    }

    synchronized boolean userExists(String email) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT 1 FROM users WHERE email = ?")) {
            statement.setString(1, email);
            try (ResultSet result = statement.executeQuery()) {
                return result.next();
            }
        }
    }

    /** Call only after the API has verified the password or a password-reset code. */
    synchronized void rememberCloudAccount(String email, String password, String url) throws SQLException {
        inTransaction(() -> {
            sync.link(email, url); // Reject a different server before changing any local credentials.
            try (PreparedStatement s = connection.prepareStatement(mysql
                    ? "INSERT INTO users(email,password) VALUES (?,?) ON DUPLICATE KEY UPDATE password=VALUES(password)"
                    : "INSERT INTO users(email,password) VALUES (?,?) ON CONFLICT(email) DO UPDATE SET password=excluded.password")) {
                s.setString(1, email); s.setString(2, Passwords.hash(password)); s.executeUpdate();
            }
            recordActivity(email, "Cloud account verified", "Saved verified account access for offline sign-in on this device.");
            return null;
        });
    }

    synchronized boolean reservePasswordReset(String email, String hash, long now) throws SQLException {
        return inTransaction(() -> {
            if (mysql) {
                try (PreparedStatement lock = connection.prepareStatement("SELECT email FROM users WHERE email = ? FOR UPDATE")) {
                    lock.setString(1, email); try (ResultSet row = lock.executeQuery()) { if (!row.next()) return false; }
                }
            }
            try (PreparedStatement existing = connection.prepareStatement("SELECT requested_at FROM password_resets WHERE email = ?")) {
                existing.setString(1, email);
                try (ResultSet row = existing.executeQuery()) {
                    if (row.next() && row.getLong(1) > now - PasswordResetService.RESEND_DELAY) return false;
                }
            }
            try (PreparedStatement remove = connection.prepareStatement("DELETE FROM password_resets WHERE email = ?")) {
                remove.setString(1, email); remove.executeUpdate();
            }
            try (PreparedStatement statement = connection.prepareStatement(
                    "INSERT INTO password_resets(email, code_hash, expires_at, requested_at, attempts) VALUES (?, ?, ?, ?, 0)")) {
                statement.setString(1, email); statement.setString(2, hash);
                statement.setLong(3, now + PasswordResetService.CODE_LIFETIME); statement.setLong(4, now);
                boolean reserved = statement.executeUpdate() == 1;
                recordActivity(email, reserved ? "Password reset requested" : "Password reset request rejected",
                        reserved ? "Requested an email verification code (unverified requester)."
                                : "Reset request was unavailable or too soon (unverified requester).");
                return reserved;
            }
        });
    }

    synchronized void invalidatePasswordReset(String email, String hash) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "UPDATE password_resets SET code_hash = '', expires_at = 0 WHERE email = ? AND code_hash = ?")) {
            statement.setString(1, email);
            statement.setString(2, hash);
            statement.executeUpdate();
        }
    }

    synchronized boolean completePasswordReset(String email, String code, String password, long now) throws SQLException {
        connection.setAutoCommit(false);
        try {
            String hash = null;
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT code_hash FROM password_resets WHERE email = ? AND expires_at > ? AND attempts < ?" + (mysql ? " FOR UPDATE" : ""))) {
                statement.setString(1, email);
                statement.setLong(2, now);
                statement.setInt(3, PasswordResetService.MAX_ATTEMPTS);
                try (ResultSet result = statement.executeQuery()) {
                    if (result.next()) hash = result.getString(1);
                }
            }
            if (hash == null || hash.isEmpty()) {
                recordActivity(email, "Password reset rejected", "No active verification code (unverified requester).");
                connection.commit();
                return false;
            }
            if (!Passwords.matches(code, hash)) {
                try (PreparedStatement statement = connection.prepareStatement(
                        "UPDATE password_resets SET attempts = attempts + 1 WHERE email = ?")) {
                    statement.setString(1, email);
                    statement.executeUpdate();
                }
                recordActivity(email, "Password reset rejected", "Incorrect verification code (unverified requester).");
                connection.commit();
                return false;
            }
            try (PreparedStatement statement = connection.prepareStatement("UPDATE users SET password = ? WHERE email = ?")) {
                statement.setString(1, Passwords.hash(password));
                statement.setString(2, email);
                if (statement.executeUpdate() != 1) {
                    connection.rollback();
                    return false;
                }
            }
            invalidatePasswordReset(email, hash);
            try (PreparedStatement s = connection.prepareStatement("DELETE FROM api_sessions WHERE email = ?")) {
                s.setString(1, email); s.executeUpdate();
            }
            recordActivity(email, "Password changed", "Password reset completed using email verification.");
            connection.commit();
            return true;
        } catch (SQLException | RuntimeException exception) {
            connection.rollback();
            throw exception;
        } finally {
            connection.setAutoCommit(true);
        }
    }

    public synchronized List<Tx> loadTransactions() throws SQLException { return loadTransactions("admin@company.com"); }

    public synchronized List<Tx> loadTransactions(String owner) throws SQLException {
        List<Tx> transactions = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement("SELECT * FROM transactions WHERE owner_email = ? ORDER BY id DESC")) {
            statement.setString(1, owner);
            try (ResultSet result = statement.executeQuery()) {
            while (result.next()) {
                transactions.add(new Tx(
                        result.getInt("id"),
                        result.getString("tx_date"),
                        result.getString("description"),
                        result.getString("debit_account"),
                        result.getString("credit_account"),
                        new BigDecimal(result.getString("amount")),
                        result.getInt("adjustment") == 1));
            }
        }
        }
        return transactions;
    }

    public synchronized int insertTransaction(Tx tx, String user) throws SQLException {
        return inTransaction(() -> {
            sync.lockOwner(user);
            int id = insertTransactionRow(tx, user);
            sync.added(user, id, tx);
            recordActivity(user, tx.isAdjustment() ? "Adjustment added" : "Transaction added",
                    ActivityLog.transactionDetails(new Tx(id, tx.getDate(), tx.getDescription(), tx.getDebit(), tx.getCredit(), tx.getAmount(), tx.isAdjustment())));
            return id;
        });
    }

    int insertTransactionRow(Tx tx, String user) throws SQLException {
        int localId = 0;
        if (!mysql) {
            try (Statement s = connection.createStatement()) {
                s.executeUpdate("UPDATE transaction_sequence SET last_id=MAX(last_id,(SELECT COALESCE(MAX(id),0) FROM transactions))+1 WHERE singleton=1");
                try (ResultSet r = s.executeQuery("SELECT last_id FROM transaction_sequence WHERE singleton=1")) { if (!r.next()) throw new SQLException("Missing ID sequence."); localId = r.getInt(1); }
            }
        }
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO transactions(tx_date, description, debit_account, credit_account, amount, adjustment, owner_email" + (mysql ? "" : ",id") + ") VALUES (?, ?, ?, ?, ?, ?, ?" + (mysql ? "" : ",?") + ")", Statement.RETURN_GENERATED_KEYS)) {
            statement.setString(1, tx.getDate()); statement.setString(2, tx.getDescription());
            statement.setString(3, tx.getDebit()); statement.setString(4, tx.getCredit());
            statement.setString(5, tx.getAmount().toPlainString()); statement.setInt(6, tx.isAdjustment() ? 1 : 0);
            statement.setString(7, user);
            if (!mysql) statement.setInt(8, localId);
            statement.executeUpdate();
            try (ResultSet keys = statement.getGeneratedKeys()) {
                if (!keys.next()) throw new SQLException("No transaction ID returned.");
                return keys.getInt(1);
            }
        }
    }

    public synchronized void deleteTransaction(int id, String user) throws SQLException {
        inTransaction(() -> {
            sync.lockOwner(user);
            Tx deleted;
            try (PreparedStatement statement = connection.prepareStatement("SELECT * FROM transactions WHERE id = ? AND owner_email = ?")) {
                statement.setInt(1, id);
                statement.setString(2, user);
                try (ResultSet result = statement.executeQuery()) {
                    if (!result.next()) return null;
                    deleted = new Tx(id, result.getString("tx_date"), result.getString("description"),
                            result.getString("debit_account"), result.getString("credit_account"),
                            new BigDecimal(result.getString("amount")), result.getInt("adjustment") == 1);
                }
            }
            sync.deleted(user, id);
            try (PreparedStatement statement = connection.prepareStatement("DELETE FROM transactions WHERE id = ? AND owner_email = ?")) {
                statement.setInt(1, id);
                statement.setString(2, user);
                statement.executeUpdate();
            }
            recordActivity(user, deleted.isAdjustment() ? "Adjustment deleted" : "Transaction deleted",
                    ActivityLog.transactionDetails(deleted));
            return null;
        });
    }

    public synchronized void resetTransactions(List<Tx> transactions, String user, boolean initialSeed) throws SQLException {
        inTransaction(() -> {
            sync.lockOwner(user);
            for (Tx old : loadTransactions(user)) sync.deleted(user, old.getId());
            int removed;
            try (PreparedStatement statement = connection.prepareStatement("DELETE FROM transactions WHERE owner_email = ?")) {
                statement.setString(1, user);
                removed = statement.executeUpdate();
            }
            for (Tx tx : transactions) {
                int id = insertTransactionRow(tx, user);
                sync.added(user, id, tx);
            }
            recordActivity(user, initialSeed ? "Demo initialized" : "Demo reset",
                    "Replaced " + removed + " entries with " + transactions.size() + " demo entries. Activity history retained.");
            return null;
        });
    }

    @Override
    public synchronized void close() throws SQLException {
        if (connection != null && !connection.isClosed()) {
            connection.close();
        }
    }
}
