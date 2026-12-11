import javax.imageio.ImageIO;
import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

// Compile into target/activity-test-classes, then run on the same classpath as the app (see README).
// Each check uses a fresh database under target; the user's database and mail settings are never used.
class ActivityLogTest {
    private static int checks;

    public static void main(String[] args) throws Exception {
        System.setProperty("accounting.apiUrl", "");
        Path root = Files.createTempDirectory(Path.of("target"), "activity-tests-").toAbsolutePath();
        String originalDataDir = System.getProperty("accounting.dataDir");
        try {
            lifecycle(root.resolve("lifecycle"));
            rollback(root.resolve("rollback"));
            passwordReset(root.resolve("password-reset"));
            migration(root.resolve("migration"));
            header(root.resolve("header"));
            System.out.println("PASS: " + checks + " activity logging checks. Test artifacts: " + root);
        } finally {
            if (originalDataDir == null) System.clearProperty("accounting.dataDir");
            else System.setProperty("accounting.dataDir", originalDataDir);
        }
    }

    private static void use(Path directory) throws Exception {
        Files.createDirectories(directory);
        System.setProperty("accounting.dataDir", directory.toString());
    }

    private static Connection connect() throws Exception {
        return DriverManager.getConnection("jdbc:sqlite:" + Path.of(System.getProperty("accounting.dataDir"), "accounting.db"));
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }

    private static void fails(Runnable action, String message) {
        try {
            action.run();
            throw new AssertionError(message);
        } catch (IllegalStateException expected) {
            checks++;
        }
    }

    private static void event(AccountingEngine engine, String action, String user, String detail) {
        check(engine.getActivityLogs("", 501, 0).stream().anyMatch(entry -> entry.action().equals(action)
                && entry.user().equals(user) && entry.details().contains(detail)), "Missing event: " + action + " for " + user);
    }

    private static void lifecycle(Path dir) throws Exception {
        use(dir);
        String alice = "alice@example.com", bob = "bob@example.com";
        try (AccountingEngine engine = new AccountingEngine()) {
            fails(() -> engine.getActivityLogs("", 100, 0), "Anonymous access to logs");
            check(!engine.signIn(alice, "bad-password"), "Invalid credentials accepted");
            check(engine.signUp("  Alice@Example.com  ", "alice-secret"), "Signup failed");
            check(engine.recordTransaction("2026-12-05", "Invoice 100%_paid 'quote'", "Cash", "Service Revenue", "125.50") == null,
                    "Transaction failed");
            int transactionId = engine.getTransactions().get(0).getId();
            check(engine.recordAdjustment("2026-12-05", "Rent adjustment", "Rent Expense", "Cash", "25") == null,
                    "Adjustment failed");
            int adjustmentId = engine.getTransactions().get(0).getId();
            engine.recordPageView("Balance Sheet");
            engine.signOut();
            check(engine.signUp(bob, "bob-secret"), "Second user signup failed");
            check(engine.getTransactions().isEmpty(), "Bob inherited Alice's ledger");
            engine.deleteTransaction(transactionId);
            engine.deleteTransaction(adjustmentId);
            check(engine.getActivityLogs("Invoice", 100, 0).isEmpty(), "Bob saw Alice's history");
            engine.signOut();
            check(engine.signIn(alice, "alice-secret"), "Alice sign in failed");
            check(engine.getTransactions().size() == 2, "Bob deleted Alice's entries");
            engine.deleteTransaction(transactionId);
            engine.deleteTransaction(adjustmentId);
            int beforeNoOp = engine.getActivityLogs("", 501, 0).size();
            engine.deleteTransaction(999999);
            check(engine.getActivityLogs("", 501, 0).size() == beforeNoOp, "Nonexistent deletion produced success log");
            event(engine, "Transaction added", alice, "125.50");
            event(engine, "Transaction deleted", alice, "Invoice 100%_paid 'quote'");
            event(engine, "Adjustment added", alice, "25.00");
            event(engine, "Adjustment deleted", alice, "Rent adjustment");
            event(engine, "Page viewed", alice, "Balance Sheet");
            event(engine, "Account created", alice, "signed in");
            event(engine, "Sign in failed", alice, "unverified requester");
            event(engine, "Signed out", alice, "Signed out");
            check(engine.getActivityLogs("100%_paid 'quote'", 100, 0).size() == 2, "Literal search failed");
            check(engine.getActivityLogs("BOB@EXAMPLE.COM", 100, 0).isEmpty(), "Other user history exposed");
            engine.resetDemo();
            event(engine, "Demo reset", alice, "Activity history retained");
            event(engine, "Transaction deleted", alice, "125.50");
            engine.signOut();
            check(engine.signIn(" ALICE@EXAMPLE.COM ", "alice-secret"), "Sign in failed");
            List<ActivityLog> logs = engine.getActivityLogs("", 501, 0);
            for (int i = 1; i < logs.size(); i++) check(logs.get(i - 1).id() > logs.get(i).id(), "History not newest first");
            check(logs.stream().noneMatch(e -> e.occurredAt().isAfter(Instant.now())), "Invalid timestamps");
            check(logs.stream().noneMatch(e -> e.details().contains("secret") || e.details().contains("bad-password")), "Password in history");
        }
        try (AccountingEngine reopened = new AccountingEngine(); DatabaseManager db = new DatabaseManager()) {
            check(reopened.signIn(alice, "alice-secret"), "Reopened sign in failed");
            event(reopened, "Session ended", alice, "Closed");
            event(reopened, "Transaction added", alice, "125.50");
            reopened.signOut();
            check(reopened.signIn(bob, "bob-secret"), "Bob pagination login failed");
            for (int i = 0; i < 205; i++) db.recordActivity(bob, "Pagination check", "Item " + i);
            List<ActivityLog> first = reopened.getActivityLogs("Pagination check", 100, 0);
            List<ActivityLog> second = reopened.getActivityLogs("Pagination check", 100, 100);
            List<ActivityLog> third = reopened.getActivityLogs("Pagination check", 100, 200);
            check(first.size() == 100 && second.size() == 100 && third.size() == 5, "Pagination lost records");
            check(first.get(99).id() > second.get(0).id() && second.get(99).id() > third.get(0).id(), "Pages overlap");
            check(reopened.getActivityLogs("no-such-activity", 100, 0).isEmpty(), "Empty search failed");
        }
    }

    private static void rollback(Path dir) throws Exception {
        use(dir);
        try (AccountingEngine engine = new AccountingEngine(); Connection connection = connect(); var sql = connection.createStatement()) {
            check(engine.signIn("admin@company.com", "password123"), "Admin sign in failed");
            check(engine.recordTransaction("2026-12-05", "Keep me", "Cash", "Service Revenue", "12") == null, "Setup failed");
            int id = engine.getTransactions().get(0).getId();
            int count = engine.getTransactions().size();
            int logCount = engine.getActivityLogs("", 501, 0).size();
            sql.executeUpdate("CREATE TRIGGER fail_audit BEFORE INSERT ON activity_logs BEGIN SELECT RAISE(ABORT, 'test failure'); END");
            check(engine.recordTransaction("2026-12-05", "Must roll back", "Cash", "Service Revenue", "15") != null,
                    "Entry succeeded without a log");
            fails(() -> engine.deleteTransaction(id), "Deletion succeeded without a log");
            fails(engine::resetDemo, "Reset succeeded without a log");
            fails(() -> engine.signUp("rollback@example.com", "test-secret"), "Signup succeeded without a log");
            fails(engine::signOut, "Signout succeeded without a log");
            check(engine.getLoggedInUser().getEmail().equals("admin@company.com"), "Failed operation changed session");
            check(engine.getTransactions().size() == count && engine.getTransactions().get(0).getId() == id,
                    "Failed operation changed in-memory entries");
            try (var rows = sql.executeQuery("SELECT count(*) FROM transactions")) {
                check(rows.next() && rows.getInt(1) == count, "Failed operation changed stored entries");
            }
            try (var rows = sql.executeQuery("SELECT count(*) FROM users WHERE email = 'rollback@example.com'")) {
                check(rows.next() && rows.getInt(1) == 0, "Failed signup left an account");
            }
            check(engine.getActivityLogs("", 501, 0).size() == logCount, "Failure produced a success log");
            sql.executeUpdate("DROP TRIGGER fail_audit");
            check(engine.recordTransaction("2026-12-05", "Recovery", "Cash", "Service Revenue", "15") == null,
                    "Database did not recover after rollback");
            engine.signOut();
            sql.executeUpdate("CREATE TRIGGER fail_audit BEFORE INSERT ON activity_logs BEGIN SELECT RAISE(ABORT, 'test failure'); END");
            fails(() -> engine.signIn("admin@company.com", "password123"), "Signin succeeded without a log");
            check(engine.getLoggedInUser() == null, "Failed signin created a session");
            sql.executeUpdate("DROP TRIGGER fail_audit");
        }
    }

    private static void passwordReset(Path dir) throws Exception {
        use(dir);
        try (AccountingEngine engine = new AccountingEngine(); DatabaseManager db = new DatabaseManager();
             Connection connection = connect(); var sql = connection.createStatement()) {
            check(engine.signUp("reset@example.com", "old-secret"), "Reset user setup failed");
            String[] sentCode = {null};
            PasswordResetService service = new PasswordResetService(db, (recipient, code) -> sentCode[0] = code);
            service.requestCode("reset@example.com");
            check(sentCode[0] != null, "Email test double did not receive code");
            String wrongCode = sentCode[0].equals("000000") ? "111111" : "000000";
            check(!service.resetPassword("reset@example.com", wrongCode, "new-secret"), "Wrong code accepted");
            sql.executeUpdate("CREATE TRIGGER fail_audit BEFORE INSERT ON activity_logs BEGIN SELECT RAISE(ABORT, 'test failure'); END");
            try {
                service.resetPassword("reset@example.com", sentCode[0], "new-secret");
                throw new AssertionError("Password changed without a log");
            } catch (PasswordResetService.ResetException expected) { checks++; }
            check(db.loadUsers().stream().filter(u -> u.getEmail().equals("reset@example.com")).findFirst().orElseThrow()
                    .checkPassword("old-secret"), "Password was not rolled back");
            sql.executeUpdate("DROP TRIGGER fail_audit");
            check(service.resetPassword("reset@example.com", sentCode[0], "new-secret"), "Valid reset failed");
            check(!service.resetPassword("reset@example.com", sentCode[0], "other-secret"), "Reset code reused");
            event(engine, "Password reset requested", "reset@example.com", "unverified requester");
            event(engine, "Password reset rejected", "reset@example.com", "Incorrect");
            event(engine, "Password changed", "reset@example.com", "email verification");
            for (ActivityLog entry : engine.getActivityLogs("", 501, 0)) {
                check(!entry.details().contains(sentCode[0]) && !entry.details().contains("secret")
                        && !entry.details().contains("pbkdf2"), "Credential or code leaked to history");
            }
            engine.signOut();
            check(engine.signIn("reset@example.com", "new-secret"), "New password was not saved");
        }
    }

    private static void migration(Path dir) throws Exception {
        use(dir);
        try (Connection connection = connect(); var sql = connection.createStatement()) {
            sql.executeUpdate("CREATE TABLE users (email TEXT PRIMARY KEY, password TEXT NOT NULL)");
            sql.executeUpdate("INSERT INTO users VALUES ('legacy@example.com', 'legacy-password')");
            sql.executeUpdate("CREATE TABLE transactions (id INTEGER PRIMARY KEY, tx_date TEXT NOT NULL, description TEXT NOT NULL, "
                    + "debit_account TEXT NOT NULL, credit_account TEXT NOT NULL, amount TEXT NOT NULL, adjustment INTEGER NOT NULL)");
            sql.executeUpdate("INSERT INTO transactions VALUES (42, '2026-01-01', 'Legacy entry', 'Cash', 'Service Revenue', '10.00', 0)");
        }
        try (AccountingEngine engine = new AccountingEngine()) {
            check(engine.signIn("admin@company.com", "password123"), "Migration owner sign in");
            check(engine.getTransactions().size() == 1 && engine.getTransactions().get(0).getId() == 42, "Migration changed legacy entries");
            engine.signOut();
            check(engine.signIn("legacy@example.com", "legacy-password"), "Migration changed legacy user");
            check(engine.getTransactions().isEmpty(), "Legacy user received admin ledger");
            check(engine.getActivityLogs("", 100, 0).size() == 1, "Migration invented historical activity");
        }
    }

    private static void header(Path dir) throws Exception {
        use(dir);
        SwingUtilities.invokeAndWait(() -> {
            AccountingSystem app = new AccountingSystem();
            try {
                var field = AccountingSystem.class.getDeclaredField("engine");
                field.setAccessible(true);
                try (AccountingEngine engine = (AccountingEngine) field.get(app)) {
                    app.build();
                    JComponent header = app.header();
                    for (int width : new int[]{960, 1240}) {
                        header.setSize(width, header.getPreferredSize().height);
                        layout(header);
                        List<String> labels = new ArrayList<>();
                        for (Component child : ((Container) header.getComponent(1)).getComponents()) {
                            if (child instanceof JButton button) {
                                labels.add(button.getText());
                                check(button.getX() >= 0 && button.getX() + button.getWidth() <= button.getParent().getWidth(),
                                        "Header button clipped at " + width);
                            }
                        }
                        check(labels.equals(List.of("Activity Logs", "Sign Out")), "Wrong header button placement");
                        check(header.getComponent(0).getBounds().getMaxX() <= header.getComponent(1).getX(), "Header sections overlap");
                        BufferedImage picture = new BufferedImage(width, header.getHeight(), BufferedImage.TYPE_INT_RGB);
                        Graphics2D graphics = picture.createGraphics();
                        header.printAll(graphics);
                        graphics.dispose();
                        ImageIO.write(picture, "png", dir.resolve("header-" + width + ".png").toFile());
                    }
                    check(engine.signIn("admin@company.com", "password123"), "UI test sign in failed");
                    button(app.rootContainer, "Balance Sheet").doClick();
                    event(engine, "Page viewed", "admin@company.com", "Balance Sheet");
                    button(app.rootContainer, "Sign Out").doClick();
                    check(engine.getLoggedInUser() == null, "Header sign out failed");
                }
            } catch (Exception exception) {
                throw new RuntimeException(exception);
            }
        });
    }

    private static void layout(Container container) {
        container.doLayout();
        for (Component child : container.getComponents()) if (child instanceof Container nested) layout(nested);
    }

    private static JButton button(Container container, String text) {
        for (Component child : container.getComponents()) {
            if (child instanceof JButton button && button.getText().equals(text)) return button;
            if (child instanceof Container nested) {
                JButton found = button(nested, text);
                if (found != null) return found;
            }
        }
        return null;
    }
}
