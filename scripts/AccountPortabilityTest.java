import java.nio.file.*;
import java.sql.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

class AccountPortabilityTest {
    static int checks;
    static void check(boolean value, String message) { checks++; if (!value) throw new AssertionError(message); }
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory(Path.of("target"), "account-portability-").toAbsolutePath();
        DatabaseConfig serverConfig = DatabaseConfig.parse("jdbc:sqlite:" + root.resolve("server.db"), null, null);
        System.setProperty("accounting.apiUrl", ""); System.setProperty("accounting.syncEnabled", "true");
        AtomicReference<String> resetCode = new AtomicReference<>();
        try (AccountingServer server = new AccountingServer(serverConfig, 0, (recipient, code) -> resetCode.set(code))) {
            server.start(); String url = "http://127.0.0.1:" + server.port();
            System.setProperty("accounting.syncUrl", url);
            RemoteApi cloud = new RemoteApi(url);
            cloud.authenticate("register", "existing@example.com", "old-app-password");
            cloud.call("POST", "/transactions", Map.of("date", "2026-12-12", "description", "Created in older app", "debit", "Cash", "credit", "Service Revenue", "amount", "35.00", "adjustment", false));

            Path fresh = Files.createDirectories(root.resolve("fresh-app"));
            System.setProperty("accounting.dataDir", fresh.toString());
            try (AccountingEngine engine = new AccountingEngine()) {
                check(!engine.signIn("existing@example.com", "wrong-password"), "Invalid cloud password accepted");
                try (DatabaseManager db = new DatabaseManager()) { check(!db.userExists("existing@example.com"), "Failed login cached an account"); }
                check(engine.signIn("existing@example.com", "old-app-password"), "Existing cloud account could not log into a fresh build");
                engine.syncService().syncWithAppSignIn(); engine.refreshAfterSync(engine.syncService());
                check(engine.getTransactions().size() == 1 && engine.getTransactions().get(0).getDescription().equals("Created in older app"), "Cloud ledger was not downloaded");
                check(cloud.transactions().size() == 1, "Existing ledger was duplicated");
                engine.signOut();
                System.setProperty("accounting.syncEnabled", "false");
                check(engine.signIn("existing@example.com", "old-app-password"), "Verified account did not work offline");
                engine.signOut(); System.setProperty("accounting.syncEnabled", "true");
                check(engine.signUp("existing-local@example.com", "local-only-password"), "Local fixture failed");
                RemoteApi unrelated = new RemoteApi(url); unrelated.authenticate("register", "existing-local@example.com", "different-cloud-password");
                engine.signOut();
                check(!engine.signIn("existing-local@example.com", "different-cloud-password"), "Unlinked local ledger unlocked through a different cloud password");
                check(engine.signIn("existing-local@example.com", "local-only-password"), "Local password was overwritten without verification");
            }

            // Recovery from a different fresh build must use the cloud, without requiring local registration.
            System.setProperty("accounting.dataDir", Files.createDirectories(root.resolve("recovery-app")).toString());
            try (AccountingEngine freshEngine = new AccountingEngine()) {
                PasswordResetService recovery = freshEngine.passwordResetService();
                recovery.requestCode("existing@example.com"); // Public API returns a generic response; no real mail configuration in this test.
                checks++;
                for (int wait = 0; wait < 100 && resetCode.get() == null; wait++) TimeUnit.MILLISECONDS.sleep(10);
                check(resetCode.get() != null, "Reset code was not generated");
                check(!recovery.resetPassword("existing@example.com", "654321", "new-cloud-password"), "Invalid reset code accepted");
                try (DatabaseManager db = new DatabaseManager()) { check(!db.userExists("existing@example.com"), "Invalid reset code cached account access"); }
                check(recovery.resetPassword("existing@example.com", resetCode.get(), "new-cloud-password"), "Cloud recovery failed on a fresh build");
                check(freshEngine.signIn("existing@example.com", "new-cloud-password"), "Recovered account failed local login");
                freshEngine.syncService().syncWithAppSignIn(); freshEngine.refreshAfterSync(freshEngine.syncService());
                check(freshEngine.getTransactions().size() == 1, "Recovery lost the cloud ledger");
                check(cloud.authenticate("login", "existing@example.com", "new-cloud-password"), "Recovery did not change cloud password");

                // A linked account with local credentials keeps the older direct-Gmail recovery path.
                AtomicReference<String> localCode = new AtomicReference<>();
                try (AccountingEngine localEngine = new AccountingEngine()) {
                    PasswordResetService localRecovery = new PasswordResetService(
                            new DatabaseManager(), (recipient, code) -> localCode.set(code), url);
                    localRecovery.requestCode("existing@example.com");
                    check(localCode.get() != null, "Linked local account did not use direct Gmail recovery");
                    check(localRecovery.resetPassword("existing@example.com", localCode.get(), "local-recovered-password"),
                            "Linked local account recovery failed");
                }
            }
        } finally {
            System.clearProperty("accounting.apiUrl"); System.clearProperty("accounting.syncEnabled");
            System.clearProperty("accounting.syncUrl"); System.clearProperty("accounting.dataDir");
        }
        System.out.println("PASS: " + checks + " fresh-install sign-in, offline access, cloud recovery and account-isolation checks.");
    }
}
