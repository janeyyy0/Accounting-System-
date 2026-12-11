import java.math.BigDecimal;
import java.nio.file.*;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;

/** Disposable two-device integration checks. Optional MySQL uses a dedicated test schema only. */
class SyncTest {
    static int checks;
    static void check(boolean ok, String message) { checks++; if (!ok) throw new AssertionError(message); }
    static Tx tx(String description) { return new Tx(0, "2026-12-12", description, "Cash", "Service Revenue", new BigDecimal("12.34"), false); }
    static DatabaseConfig sqlite(Path file) { return DatabaseConfig.parse("jdbc:sqlite:" + file.toAbsolutePath(), null, null); }
    static List<SyncEntry> entries(RemoteApi api) { return Arrays.asList(ApiJson.GSON.fromJson(api.call("GET", "/sync", null), SyncEntry[].class)); }
    static SyncStore.Reply push(RemoteApi api, SyncEntry e) { return ApiJson.GSON.fromJson(api.call("POST", "/sync", e), SyncStore.Reply.class); }
    static SyncEntry change(SyncEntry e, String description) { return new SyncEntry(e.uid(), e.revision(), e.revision(), UUID.randomUUID().toString(), false, tx(description)); }

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory(Path.of("target"), "sync-tests-").toAbsolutePath();
        run(sqlite(root.resolve("server.db")), root.resolve("sqlite"));
        String mysql = System.getenv("ACCOUNTING_TEST_MYSQL_URL");
        if (mysql != null && !mysql.isBlank()) run(DatabaseConfig.parse(mysql, null, null), root.resolve("mysql"));
        migration(root.resolve("migration.db"));
        System.out.println("PASS: " + checks + " sync checks (two devices, retry, deletion, conflicts, account isolation, offline restart).");
        if (mysql == null) System.out.println("MySQL integration not run locally; CI runs the same tests against MySQL.");
    }

    static void run(DatabaseConfig serverConfig, Path root) throws Exception {
        Files.createDirectories(root);
        String owner = "sync-" + UUID.randomUUID() + "@example.com", other = "other-" + UUID.randomUUID() + "@example.com";
        DatabaseConfig oneConfig = sqlite(root.resolve("one.db")), twoConfig = sqlite(root.resolve("two.db"));
        try (AccountingServer server = new AccountingServer(serverConfig, 0);
             DatabaseManager one = new DatabaseManager(oneConfig); DatabaseManager two = new DatabaseManager(twoConfig)) {
            server.start(); String url = "http://127.0.0.1:" + server.port();
            RemoteApi api = new RemoteApi(url), stranger = new RemoteApi(url);
            api.authenticate("register", owner, "cloud-password"); stranger.authenticate("register", other, "other-password");
            try { new RemoteApi(url).call("GET", "/sync", null); throw new AssertionError("Anonymous sync allowed"); }
            catch (RemoteApi.ApiException expected) { check(expected.status == 401, "Sync did not require authentication"); }
            SyncEntry invalid = new SyncEntry(UUID.randomUUID().toString(), 1, 0, UUID.randomUUID().toString(), false,
                    new Tx(0, "invalid", "Bad", "Cash", "Service Revenue", new BigDecimal("1.00"), false));
            try { push(api, invalid); throw new AssertionError("Invalid sync entry accepted"); }
            catch (RemoteApi.ApiException expected) { check(expected.status == 400 && api.transactions().isEmpty(), "Invalid request changed the ledger"); }
            one.insertUser(new UserAccount(owner, Passwords.hash("local-password")));
            two.insertUser(new UserAccount(owner, Passwords.hash("device-two-password")));
            one.insertUser(new UserAccount(other, Passwords.hash("other-password")));
            one.insertTransaction(tx("Existing local"), owner);
            one.insertTransaction(tx("Other user's private data"), other);
            SyncService first = new SyncService(one, owner), second = new SyncService(two, owner);
            first.connect(url, "cloud-password", false); second.connect(url, "cloud-password", false);
            first.synchronize(); second.synchronize();
            check(api.transactions().size() == 1 && two.loadTransactions(owner).size() == 1, "Initial merge lost or duplicated entries");
            check(stranger.transactions().isEmpty() && entries(stranger).isEmpty(), "Sync leaked another account");
            check(one.loadUsers().stream().filter(u -> u.getEmail().equals(owner)).findFirst().orElseThrow().checkPassword("local-password"), "Cloud link overwrote local password");
            check(one.sync.lastSync(owner) > 0, "Successful sync time missing");
            int idBefore = two.loadTransactions(owner).get(0).getId();
            first.synchronize(); second.synchronize();
            check(api.transactions().size() == 1 && two.loadTransactions(owner).get(0).getId() == idBefore, "Repeated pull changed IDs or created duplicates");

            // A lost HTTP response is retried using the same durable operation ID.
            one.insertTransaction(tx("Retry me"), owner);
            SyncEntry sent = one.sync.entries(owner, true).get(0);
            SyncStore.Reply reply = push(api, sent), retry = push(api, sent);
            check(reply.accepted() && retry.accepted() && reply.entry().revision() == retry.entry().revision(), "Retry was not idempotent");
            first.synchronize(); second.synchronize();
            check(api.transactions().size() == 2 && one.sync.entries(owner, true).isEmpty(), "Lost response left duplicate or pending entry");
            SyncEntry forged = new SyncEntry(sent.uid(), sent.revision(), sent.baseRevision(), sent.operation(), false, tx("Changed retry"));
            try { push(api, forged); throw new AssertionError("Reused operation accepted different content"); }
            catch (RemoteApi.ApiException expected) { check(expected.status == 400, "Wrong reused-operation rejection"); }

            // Local writes that happen during the HTTP request must survive its acknowledgement.
            int duringId = one.insertTransaction(tx("Delete during upload"), owner);
            SyncEntry during = one.sync.entries(owner, true).get(0);
            SyncStore.Reply duringReply = push(api, during);
            one.deleteTransaction(duringId, owner);
            one.sync.acknowledge(owner, during, duringReply.entry());
            check(one.sync.entries(owner, true).size() == 1 && one.sync.entries(owner, true).get(0).deleted(), "Acknowledgement discarded newer local deletion");
            first.synchronize(); second.synchronize();
            check(api.transactions().size() == 2 && two.loadTransactions(owner).size() == 2, "Deletion during upload did not converge");

            // A direct online deletion is downloaded and never resurrected by an older device.
            int deletedCloudId = api.transactions().get(0).getId();
            api.call("DELETE", "/transactions/" + deletedCloudId, null);
            first.synchronize(); second.synchronize(); first.synchronize();
            check(api.transactions().size() == 1 && one.loadTransactions(owner).size() == 1 && two.loadTransactions(owner).size() == 1, "Cloud deletion resurrected");
            check(entries(api).stream().filter(SyncEntry::deleted).count() == 2, "Deletion markers lost");

            // Delete locally while the same entry changes remotely: explicit review is required.
            SyncEntry active = entries(api).stream().filter(e -> !e.deleted()).findFirst().orElseThrow();
            one.deleteTransaction(one.loadTransactions(owner).get(0).getId(), owner);
            check(push(api, change(active, "Changed on device two")).accepted(), "Remote update failed");
            first.synchronize();
            check(first.conflicts().size() == 1 && one.loadTransactions(owner).isEmpty(), "Conflict silently overwrote local deletion");
            check(api.transactions().get(0).getDescription().equals("Changed on device two"), "Conflict silently overwrote cloud version");
            SyncService.Conflict reviewed = first.conflicts().get(0);
            first.resolve(reviewed, false);
            try { first.resolve(reviewed, true); throw new AssertionError("Stale review overwrote newer local state"); }
            catch (IllegalStateException expected) { check(one.loadTransactions(owner).size() == 1, "Stale review changed local ledger"); }
            first.synchronize();
            check(one.loadTransactions(owner).size() == 1 && one.loadTransactions(owner).get(0).getDescription().equals("Changed on device two"), "Keep Cloud failed");

            active = entries(api).stream().filter(e -> !e.deleted()).findFirst().orElseThrow();
            one.deleteTransaction(one.loadTransactions(owner).get(0).getId(), owner);
            push(api, change(active, "Another change")); first.synchronize();
            first.resolve(first.conflicts().get(0), true);
            // A third write after review must conflict again, not be overwritten by the choice.
            active = entries(api).stream().filter(e -> !e.deleted()).findFirst().orElseThrow();
            push(api, change(active, "Changed after review")); first.synchronize();
            check(first.conflicts().size() == 1 && api.transactions().size() == 1, "Review bypassed version check");
            first.resolve(first.conflicts().get(0), true); first.synchronize(); second.synchronize();
            check(api.transactions().isEmpty() && one.loadTransactions(owner).isEmpty() && two.loadTransactions(owner).isEmpty(), "Keep Local failed");

            // Concurrent requests based on one version: only one is accepted.
            one.insertTransaction(tx("Concurrent base"), owner); first.synchronize();
            active = entries(api).stream().filter(e -> !e.deleted()).findFirst().orElseThrow();
            SyncEntry raceA = change(active, "Race A"), raceB = change(active, "Race B");
            CompletableFuture<SyncStore.Reply> a = CompletableFuture.supplyAsync(() -> push(api, raceA));
            CompletableFuture<SyncStore.Reply> b = CompletableFuture.supplyAsync(() -> push(api, raceB));
            check(a.get().accepted() != b.get().accepted(), "Concurrent updates both accepted");
            first.synchronize(); second.synchronize();
            check(one.loadTransactions(owner).get(0).getDescription().equals(two.loadTransactions(owner).get(0).getDescription()), "Concurrent result did not converge");

            // Another account cannot mutate this identity by reusing its UID and version.
            active = entries(api).stream().filter(e -> !e.deleted()).findFirst().orElseThrow();
            SyncStore.Reply unauthorized = push(stranger, change(active, "Cross account"));
            check(!unauthorized.accepted() && unauthorized.entry() == null && stranger.transactions().isEmpty(), "Cross-account identity mutation");
            one.deleteTransaction(one.loadTransactions(owner).get(0).getId(), other);
            check(one.loadTransactions(owner).size() == 1, "Cross-account local deletion");

            // Offline work and the endpoint survive reopening; cloud credentials do not.
            first.close(); second.close();
            one.insertTransaction(tx("Offline work"), owner);
            try (DatabaseManager reopened = new DatabaseManager(oneConfig)) {
                SyncService restarted = new SyncService(reopened, owner);
                check(!restarted.connected() && restarted.url().equals(url), "Restart retained credentials or lost endpoint");
                check(reopened.sync.entries(owner, true).size() == 1, "Restart lost pending work");
                restarted.connect(url, "cloud-password", false); restarted.synchronize();
                check(api.transactions().size() == 2, "Offline work failed to upload after restart");
                // Revoked sessions preserve pending data and request cloud sign-in.
                reopened.insertTransaction(tx("After revocation"), owner);
                try (DatabaseManager serverDb = new DatabaseManager(serverConfig, false)) {
                    serverDb.reservePasswordReset(owner, Passwords.hash("123456"), System.currentTimeMillis());
                    check(serverDb.completePasswordReset(owner, "123456", "new-password", System.currentTimeMillis()), "Reset setup failed");
                }
                try { restarted.synchronize(); throw new AssertionError("Revoked cloud session accepted"); }
                catch (RemoteApi.ApiException expected) { check(expected.status == 401 && !restarted.connected(), "Revocation did not prompt reauthentication"); }
                check(reopened.sync.entries(owner, true).size() == 1 && reopened.loadTransactions(owner).size() == 3, "Revocation lost offline changes");
                restarted.connect(url, "new-password", false);
                long previousSync = reopened.sync.lastSync(owner);
                int serverPort = server.port();
                server.close();
                try { restarted.synchronize(); throw new AssertionError("Offline server accepted sync"); }
                catch (RemoteApi.ApiException expected) { check(expected.status == 0 && restarted.connected(), "Network outage discarded reconnect session"); }
                check(reopened.sync.entries(owner, true).size() == 1 && reopened.sync.lastSync(owner) == previousSync, "Outage lost work or reported a successful sync");
                check(restarted.status().contains("Offline"), "Offline status missing");
                try (AccountingServer recovered = new AccountingServer(serverConfig, serverPort)) {
                    recovered.start(); restarted.synchronize();
                    check(reopened.sync.entries(owner, true).isEmpty(), "Automatic retry did not upload after reconnect");
                    restarted.synchronize();
                    check(reopened.loadTransactions(owner).size() == 3, "Reconnect retry duplicated work");
                }
                restarted.close();
            }
        }
    }

    static void migration(Path path) throws Exception {
        DatabaseConfig config = sqlite(path);
        try (Connection c = config.connect(); Statement s = c.createStatement()) {
            s.execute("CREATE TABLE transactions(id INTEGER PRIMARY KEY,tx_date TEXT,description TEXT,debit_account TEXT,credit_account TEXT,amount TEXT,adjustment INTEGER,owner_email VARCHAR(254))");
            s.execute("INSERT INTO transactions VALUES(7,'2026-12-12','Existing','Cash','Service Revenue','12.34',0,'admin@company.com')");
        }
        String uid;
        try (DatabaseManager db = new DatabaseManager(config)) {
            uid = db.sync.entries("admin@company.com", false).get(0).uid();
            check(db.loadTransactions("admin@company.com").get(0).getId() == 7, "Migration rewrote existing transaction ID");
            db.deleteTransaction(7, "admin@company.com");
            check(db.insertTransaction(tx("Next"), "admin@company.com") > 7, "Deleted IDs were reused");
        }
        try (DatabaseManager db = new DatabaseManager(config)) {
            check(db.sync.entries("admin@company.com", false).stream().anyMatch(e -> e.uid().equals(uid) && e.deleted()), "Restart lost stable deletion identity");
        }
        try (var paths = Files.list(path.getParent())) { check(paths.anyMatch(p -> p.getFileName().toString().startsWith(path.getFileName() + ".before-sync-")), "Pre-sync migration backup missing"); }
    }
}
