import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;

/** A session belongs to exactly one signed-in local account. Passwords/tokens are never persisted. */
final class SyncService {
    record Conflict(SyncEntry local, SyncEntry cloud) {}
    private final DatabaseManager db;
    final String owner;
    private volatile RemoteApi api;
    private volatile boolean closed;
    private volatile String state = "Local";
    private volatile List<Conflict> conflicts = List.of();

    SyncService(DatabaseManager db, String owner) { this.db = db; this.owner = owner; }
    boolean connected() { return api != null && !closed; }
    List<Conflict> conflicts() { return conflicts; }

    String url() {
        synchronized (db) {
            try {
                String saved = db.sync.linkedUrl(owner);
                return saved != null ? saved : System.getProperty("accounting.syncUrl", System.getenv().getOrDefault("ACCOUNTING_SYNC_URL", ""));
            } catch (SQLException e) { throw new IllegalStateException("Could not read the cloud link.", e); }
        }
    }

    String status() {
        synchronized (db) {
            try {
                int pending = db.sync.entries(owner, true).size();
                String linked = db.sync.linkedUrl(owner);
                if (linked == null) return "Local - cloud not linked";
                long last = db.sync.lastSync(owner);
                String when = last == 0 ? "never" : DateTimeFormatter.ofPattern("MMM d HH:mm").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(last));
                String current = connected() ? state : "Cloud sign-in needed";
                return current + " | " + pending + " pending | Last synced: " + when;
            } catch (SQLException e) { return "Could not read sync status"; }
        }
    }

    synchronized void connect(String url, String password, boolean register) {
        RemoteApi candidate = new RemoteApi(url.trim());
        synchronized (db) {
            try {
                String saved = db.sync.linkedUrl(owner);
                if (saved != null && !saved.equals(candidate.url())) throw new IllegalStateException("This ledger is linked to another server.");
            } catch (SQLException e) { throw new IllegalStateException("Could not read the cloud link.", e); }
        }
        try {
            candidate.authenticate(register ? "register" : "login", owner, password);
            if (!owner.equals(candidate.email())) throw new IllegalStateException("The cloud account must match your local account.");
            candidate.call("GET", "/sync", null); // Do not link or upload against an older server.
            synchronized (db) { db.sync.link(owner, candidate.url()); }
            if (closed) { candidate.logout(); return; }
            api = candidate;
            state = "Connected";
        } catch (SQLException e) {
            try { candidate.logout(); } catch (IllegalStateException ignored) { }
            throw new IllegalStateException("Could not save the cloud link.", e);
        } catch (RuntimeException e) {
            try { candidate.logout(); } catch (IllegalStateException ignored) { }
            if (e instanceof RemoteApi.ApiException failure && failure.status == 404)
                throw new IllegalStateException("Deploy the updated backend before linking: this server does not support sync yet.");
            throw e;
        }
    }

    synchronized void synchronize() {
        RemoteApi client = api;
        if (client == null || closed) return;
        state = "Syncing";
        Map<String, Conflict> found = new LinkedHashMap<>();
        try {
            List<SyncEntry> pending;
            synchronized (db) { pending = db.sync.entries(owner, true); }
            for (SyncEntry sent : pending) {
                if (closed) return;
                SyncStore.Reply reply = ApiJson.GSON.fromJson(client.call("POST", "/sync", sent), SyncStore.Reply.class);
                if (reply == null || reply.entry() == null) throw new IllegalStateException("Cloud history no longer matches this ledger. Contact your administrator.");
                synchronized (db) {
                    if (reply.accepted()) db.sync.acknowledge(owner, sent, reply.entry());
                    else found.put(sent.uid(), new Conflict(sent, reply.entry()));
                }
            }
            if (closed) return;
            SyncEntry[] cloud = ApiJson.GSON.fromJson(client.call("GET", "/sync", null), SyncEntry[].class);
            synchronized (db) {
                for (SyncEntry entry : cloud) {
                    SyncEntry conflict = db.sync.pull(owner, entry);
                    if (conflict != null) found.put(entry.uid(), new Conflict(conflict, entry));
                    else found.remove(entry.uid());
                }
                conflicts = List.copyOf(found.values());
                if (conflicts.isEmpty() && db.sync.entries(owner, true).isEmpty()) db.sync.synced(owner);
            }
            state = conflicts.isEmpty() ? "Connected" : conflicts.size() + " conflicts - review needed";
        } catch (RemoteApi.ApiException e) {
            if (e.status == 401) { api = null; state = "Cloud sign-in needed"; }
            else state = e.status == 0 ? "Offline - will retry" : "Sync paused: " + e.getMessage();
            throw e;
        } catch (SQLException e) {
            state = "Sync paused - local database error";
            throw new IllegalStateException("Could not complete sync. Local changes are retained.", e);
        } catch (RuntimeException e) {
            state = "Sync paused: " + e.getMessage(); throw e;
        }
    }

    void resolve(Conflict conflict, boolean keepLocal) {
        synchronized (db) {
            try { db.sync.resolve(owner, conflict.local(), conflict.cloud(), keepLocal); }
            catch (SQLException e) { throw new IllegalStateException("Could not save your conflict choice.", e); }
        }
        conflicts = conflicts.stream().filter(c -> !c.local().uid().equals(conflict.local().uid())).toList();
    }

    void close() {
        closed = true;
        RemoteApi client = api; api = null;
        // Revocation must not block the Swing event thread while the network is unavailable.
        if (client != null) {
            Thread cleanup = new Thread(() -> { try { client.logout(); } catch (RuntimeException ignored) { } }, "sync-sign-out");
            cleanup.setDaemon(true); cleanup.start();
        }
    }
}
