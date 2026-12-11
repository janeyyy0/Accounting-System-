import java.nio.file.*;
import java.sql.*;
import java.util.*;
import java.net.URI;
import java.net.http.*;

/** Integration tests use disposable SQLite databases, never the user's data. */
class CloudModeTest {
    static int checks;
    static void check(boolean condition, String message) { checks++; if (!condition) throw new AssertionError(message); }
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory(Path.of("target"), "cloud-tests-").toAbsolutePath();
        System.setProperty("accounting.apiUrl", "");
        System.setProperty("accounting.dataDir", root.toString());
        DatabaseConfig config = DatabaseConfig.parse(null, null, null);
        // Existing shared data migrates once and remains attached to the specified administrator.
        try (Connection c = config.connect(); Statement s = c.createStatement()) {
            s.execute("CREATE TABLE transactions(id INTEGER PRIMARY KEY, tx_date TEXT, description TEXT, debit_account TEXT, credit_account TEXT, amount TEXT, adjustment INTEGER)");
            s.execute("INSERT INTO transactions VALUES(7,'2026-01-01','Legacy','Cash','Service Revenue','10.25',0)");
        }
        try (AccountingEngine local = new AccountingEngine()) {
            check(local.getTransactions().isEmpty(), "Signed-out ledger exposed");
            check(local.signIn("admin@company.com", "password123"), "Local admin login");
            check(local.getTransactions().size() == 1 && local.getTransactions().get(0).getId() == 7, "Legacy data changed");
            check(local.signUp("local@example.com", "local-password"), "Local registration");
            check(local.getTransactions().isEmpty(), "Local account inherited admin ledger");
            local.deleteTransaction(7);
            check(local.signIn("admin@company.com", "password123") && local.getTransactions().size() == 1, "Cross-account local delete");
        }
        try (var files = Files.list(root)) { check(files.anyMatch(p -> p.toString().endsWith(".bak")), "No pre-migration backup"); }
        runApi(config);
        // An optional dedicated disposable MySQL schema can run the identical API isolation checks.
        String mysql = System.getenv("ACCOUNTING_TEST_MYSQL_URL");
        if (mysql != null && !mysql.isBlank()) runApi(DatabaseConfig.parse(mysql, null, null));
        System.out.println("PASS: " + checks + " migration, isolation, session and HTTP checks.");
        System.out.println(mysql == null ? "MySQL integration not run: set ACCOUNTING_TEST_MYSQL_URL to a disposable test database." : "MySQL integration completed.");
    }

    static void runApi(DatabaseConfig config) throws Exception {
        try (AccountingServer server = new AccountingServer(config, 0)) {
            server.start();
            String url = "http://127.0.0.1:" + server.port();
            String suffix = UUID.randomUUID().toString();
            String aliceEmail = "alice-" + suffix + "@example.com", bobEmail = "bob-" + suffix + "@example.com";
            RemoteApi alice = new RemoteApi(url), bob = new RemoteApi(url);
            check(HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(url + "/health")).build(), HttpResponse.BodyHandlers.ofString()).statusCode() == 200, "Health");
            check(HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(url + "/api/transactions")).build(), HttpResponse.BodyHandlers.ofString()).statusCode() == 401, "Anonymous access");
            check(alice.authenticate("register", aliceEmail, "alice-password"), "Alice registration");
            check(bob.authenticate("register", bobEmail, "bob-password"), "Bob registration");
            check(alice.transactions().isEmpty() && bob.transactions().isEmpty(), "New cloud ledger not empty");
            alice.call("POST", "/transactions", Map.of("date", "2026-01-01", "description", "Private 100%_invoice", "debit", "Cash", "credit", "Service Revenue", "amount", "125.50", "adjustment", false, "owner_email", bobEmail));
            int id = alice.transactions().get(0).getId();
            check(alice.transactions().get(0).getAmount().toPlainString().equals("125.50"), "Amount precision");
            check(bob.transactions().isEmpty(), "Owner spoofing or cross-account read");
            bob.call("DELETE", "/transactions/" + id, null);
            check(alice.transactions().size() == 1, "Cross-account HTTP delete");
            check(bob.logs("Private", 100, 0).isEmpty(), "Cross-account log read");
            check(alice.logs("100%_", 100, 0).size() == 1, "Literal activity search");
            System.setProperty("accounting.apiUrl", url);
            try (AccountingEngine desktop = new AccountingEngine()) {
                check(desktop.signIn(aliceEmail, "alice-password"), "Desktop API sign-in");
                check(desktop.getTransactions().size() == 1, "Desktop API ledger");
                check(desktop.recordAdjustment("2026-01-02", "Adjustment", "Rent Expense", "Cash", "5") == null, "Desktop API write");
                check(desktop.getAdjustingEntries().size() == 1, "Desktop API adjustment");
                desktop.signOut(); check(desktop.getTransactions().isEmpty(), "Logout retained data");
            } finally { System.setProperty("accounting.apiUrl", ""); }
            var writes = new ArrayList<java.util.concurrent.CompletableFuture<Void>>();
            for (int i = 0; i < 8; i++) {
                RemoteApi client = i % 2 == 0 ? alice : bob;
                int item = i;
                writes.add(java.util.concurrent.CompletableFuture.runAsync(() -> client.call("POST", "/transactions",
                        Map.of("date", "2026-01-03", "description", "Concurrent " + item, "debit", "Cash", "credit", "Service Revenue", "amount", "1.25", "adjustment", false))));
            }
            java.util.concurrent.CompletableFuture.allOf(writes.toArray(java.util.concurrent.CompletableFuture[]::new)).join();
            List<Tx> aliceEntries = alice.transactions(), bobEntries = bob.transactions();
            check(aliceEntries.size() == 6 && bobEntries.size() == 4, "Concurrent writes lost or crossed accounts");
            Set<Integer> ids = new HashSet<>();
            for (Tx tx : aliceEntries) check(ids.add(tx.getId()), "Duplicate Alice transaction ID");
            for (Tx tx : bobEntries) check(ids.add(tx.getId()), "Cross-account ID collision");
            // A successful password reset invalidates all previously issued sessions.
            try (DatabaseManager db = new DatabaseManager(config, false)) {
                db.reservePasswordReset(aliceEmail, Passwords.hash("123456"), System.currentTimeMillis());
                check(db.completePasswordReset(aliceEmail, "123456", "new-password", System.currentTimeMillis()), "Password reset");
            }
            try { alice.transactions(); throw new AssertionError("Reset left session valid"); }
            catch (IllegalStateException expected) { checks++; }
            check(alice.authenticate("login", aliceEmail, "new-password"), "Reset password login");
            alice.logout();
            try { alice.transactions(); throw new AssertionError("Logout left session valid"); }
            catch (IllegalStateException expected) { checks++; }
            bob.logout();
        }
    }
}
