import java.math.BigDecimal;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

public class DatabaseManager implements AutoCloseable {
    private final String url;
    private Connection connection;

    public DatabaseManager() throws SQLException {
        Path databasePath = Path.of(System.getProperty("accounting.dataDir", "."))
                .resolve("accounting.db").toAbsolutePath().normalize();
        url = "jdbc:sqlite:" + databasePath;
        connection = DriverManager.getConnection(url);
        initialize();
    }

    private void initialize() throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA busy_timeout=10000");
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS users (
                        email TEXT PRIMARY KEY,
                        password TEXT NOT NULL
                    )
                    """);
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS password_resets (
                        email TEXT PRIMARY KEY,
                        code_hash TEXT NOT NULL,
                        expires_at INTEGER NOT NULL,
                        requested_at INTEGER NOT NULL,
                        attempts INTEGER NOT NULL DEFAULT 0
                    )
                    """);
            statement.executeUpdate("""
                    CREATE TABLE IF NOT EXISTS transactions (
                        id INTEGER PRIMARY KEY,
                        tx_date TEXT NOT NULL,
                        description TEXT NOT NULL,
                        debit_account TEXT NOT NULL,
                        credit_account TEXT NOT NULL,
                        amount TEXT NOT NULL,
                        adjustment INTEGER NOT NULL
                    )
                    """);
        }
    }

    public synchronized void ensureAdminUser(String email, String password) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT OR IGNORE INTO users(email, password) VALUES (?, ?)")) {
            statement.setString(1, email);
            statement.setString(2, password);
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
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO users(email, password) VALUES (?, ?)")) {
            statement.setString(1, user.getEmail());
            statement.setString(2, user.getPasswordForDatabase());
            return statement.executeUpdate() == 1;
        }
    }

    synchronized boolean userExists(String email) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("SELECT 1 FROM users WHERE email = ?")) {
            statement.setString(1, email);
            try (ResultSet result = statement.executeQuery()) {
                return result.next();
            }
        }
    }

    synchronized boolean reservePasswordReset(String email, String hash, long now) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                INSERT INTO password_resets(email, code_hash, expires_at, requested_at, attempts)
                SELECT email, ?, ?, ?, 0 FROM users WHERE email = ?
                ON CONFLICT(email) DO UPDATE SET code_hash = excluded.code_hash,
                    expires_at = excluded.expires_at, requested_at = excluded.requested_at, attempts = 0
                WHERE password_resets.requested_at <= ?
                """)) {
            statement.setString(1, hash);
            statement.setLong(2, now + PasswordResetService.CODE_LIFETIME);
            statement.setLong(3, now);
            statement.setString(4, email);
            statement.setLong(5, now - PasswordResetService.RESEND_DELAY);
            return statement.executeUpdate() == 1;
        }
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
                    "SELECT code_hash FROM password_resets WHERE email = ? AND expires_at > ? AND attempts < ?")) {
                statement.setString(1, email);
                statement.setLong(2, now);
                statement.setInt(3, PasswordResetService.MAX_ATTEMPTS);
                try (ResultSet result = statement.executeQuery()) {
                    if (result.next()) hash = result.getString(1);
                }
            }
            if (hash == null || hash.isEmpty()) {
                connection.rollback();
                return false;
            }
            if (!Passwords.matches(code, hash)) {
                try (PreparedStatement statement = connection.prepareStatement(
                        "UPDATE password_resets SET attempts = attempts + 1 WHERE email = ?")) {
                    statement.setString(1, email);
                    statement.executeUpdate();
                }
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
            connection.commit();
            return true;
        } catch (SQLException | RuntimeException exception) {
            connection.rollback();
            throw exception;
        } finally {
            connection.setAutoCommit(true);
        }
    }

    public synchronized List<Tx> loadTransactions() throws SQLException {
        List<Tx> transactions = new ArrayList<>();
        try (Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery(
                     "SELECT id, tx_date, description, debit_account, credit_account, amount, adjustment "
                             + "FROM transactions ORDER BY id DESC")) {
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
        return transactions;
    }

    public synchronized int insertTransaction(Tx tx) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO transactions(id, tx_date, description, debit_account, credit_account, amount, adjustment) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?)",
                Statement.RETURN_GENERATED_KEYS)) {
            statement.setInt(1, tx.getId());
            statement.setString(2, tx.getDate());
            statement.setString(3, tx.getDescription());
            statement.setString(4, tx.getDebit());
            statement.setString(5, tx.getCredit());
            statement.setString(6, tx.getAmount().toPlainString());
            statement.setInt(7, tx.isAdjustment() ? 1 : 0);
            statement.executeUpdate();
            try (ResultSet keys = statement.getGeneratedKeys()) {
                return keys.next() ? keys.getInt(1) : tx.getId();
            }
        }
    }

    public synchronized void deleteTransaction(int id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("DELETE FROM transactions WHERE id = ?")) {
            statement.setInt(1, id);
            statement.executeUpdate();
        }
    }

    public synchronized void resetTransactions(List<Tx> transactions) throws SQLException {
        connection.setAutoCommit(false);
        try {
            try (Statement statement = connection.createStatement()) {
                statement.executeUpdate("DELETE FROM transactions");
            }
            for (Tx tx : transactions) {
                insertTransaction(tx);
            }
            connection.commit();
        } catch (SQLException exception) {
            connection.rollback();
            throw exception;
        } finally {
            connection.setAutoCommit(true);
        }
    }

    @Override
    public synchronized void close() throws SQLException {
        if (connection != null && !connection.isClosed()) {
            connection.close();
        }
    }
}
