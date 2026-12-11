import java.sql.*;
import java.util.*;

/** All callers hold the DatabaseManager monitor. Data and sync metadata commit together. */
final class SyncStore {
    private final DatabaseManager db;
    private final Connection c;
    SyncStore(DatabaseManager db, Connection c) { this.db = db; this.c = c; }

    void initialize() throws SQLException {
        try (Statement s = c.createStatement()) {
            s.executeUpdate("CREATE TABLE IF NOT EXISTS sync_entries (owner_email VARCHAR(254) NOT NULL, uid VARCHAR(36) NOT NULL, local_id INTEGER, revision BIGINT NOT NULL, base_revision BIGINT NOT NULL, operation_id VARCHAR(36) NOT NULL, dirty INTEGER NOT NULL, deleted INTEGER NOT NULL, payload TEXT NOT NULL, PRIMARY KEY(owner_email,uid), UNIQUE(owner_email,local_id))");
            s.executeUpdate("CREATE TABLE IF NOT EXISTS sync_receipts (owner_email VARCHAR(254) NOT NULL, operation_id VARCHAR(36) NOT NULL, request_json TEXT NOT NULL, response_json TEXT NOT NULL, PRIMARY KEY(owner_email,operation_id))");
            s.executeUpdate("CREATE TABLE IF NOT EXISTS sync_links (owner_email VARCHAR(254) PRIMARY KEY, api_url TEXT NOT NULL, last_sync BIGINT NOT NULL)");
            if (!db.isMysql()) {
                s.executeUpdate("CREATE TABLE IF NOT EXISTS transaction_sequence (singleton INTEGER PRIMARY KEY, last_id INTEGER NOT NULL)");
                s.executeUpdate("INSERT OR IGNORE INTO transaction_sequence(singleton,last_id) SELECT 1,COALESCE(MAX(id),0) FROM transactions");
            }
        }
        // Backfill stable identities once, without rewriting existing transactions or their IDs.
        db.inTransaction(() -> {
            List<String> owners = new ArrayList<>();
            try (Statement s = c.createStatement(); ResultSet r = s.executeQuery("SELECT DISTINCT owner_email FROM transactions")) {
                while (r.next()) owners.add(r.getString(1));
            }
            for (String owner : owners) for (Tx tx : db.loadTransactions(owner)) {
                try (PreparedStatement s = c.prepareStatement("SELECT 1 FROM sync_entries WHERE owner_email=? AND local_id=?")) {
                    s.setString(1, owner); s.setInt(2, tx.getId());
                    try (ResultSet r = s.executeQuery()) { if (r.next()) continue; }
                }
                added(owner, tx.getId(), tx);
            }
            return null;
        });
    }

    void lockOwner(String owner) throws SQLException {
        // A write lock works for both SQLite and MySQL and serializes same-ledger mutations.
        try (PreparedStatement s = c.prepareStatement("UPDATE users SET email=email WHERE email=?")) {
            s.setString(1, owner); s.executeUpdate();
        }
    }

    void added(String owner, int id, Tx tx) throws SQLException {
        save(owner, id, new SyncEntry(UUID.randomUUID().toString(), 1, 0, UUID.randomUUID().toString(), false, tx), true);
    }

    void deleted(String owner, int id) throws SQLException {
        SyncEntry old = null;
        try (PreparedStatement s = c.prepareStatement("SELECT * FROM sync_entries WHERE owner_email=? AND local_id=?")) {
            s.setString(1, owner); s.setInt(2, id);
            try (ResultSet r = s.executeQuery()) { if (r.next()) old = read(r); }
        }
        if (old != null) save(owner, null, new SyncEntry(old.uid(), old.revision() + 1, old.baseRevision(), UUID.randomUUID().toString(), true, old.transaction()), true);
    }

    private SyncEntry read(ResultSet r) throws SQLException {
        return new SyncEntry(r.getString("uid"), r.getLong("revision"), r.getLong("base_revision"),
                r.getString("operation_id"), r.getInt("deleted") != 0, ApiJson.GSON.fromJson(r.getString("payload"), Tx.class));
    }

    List<SyncEntry> entries(String owner, boolean dirtyOnly) throws SQLException {
        List<SyncEntry> result = new ArrayList<>();
        try (PreparedStatement s = c.prepareStatement("SELECT * FROM sync_entries WHERE owner_email=?" + (dirtyOnly ? " AND dirty=1" : "") + " ORDER BY uid")) {
            s.setString(1, owner);
            try (ResultSet r = s.executeQuery()) { while (r.next()) result.add(read(r)); }
        }
        return result;
    }

    private SyncEntry get(String owner, String uid) throws SQLException {
        try (PreparedStatement s = c.prepareStatement("SELECT * FROM sync_entries WHERE owner_email=? AND uid=?")) {
            s.setString(1, owner); s.setString(2, uid);
            try (ResultSet r = s.executeQuery()) { return r.next() ? read(r) : null; }
        }
    }

    private Integer localId(String owner, String uid) throws SQLException {
        try (PreparedStatement s = c.prepareStatement("SELECT local_id FROM sync_entries WHERE owner_email=? AND uid=?")) {
            s.setString(1, owner); s.setString(2, uid);
            try (ResultSet r = s.executeQuery()) { if (!r.next()) return null; int id = r.getInt(1); return r.wasNull() ? null : id; }
        }
    }

    private void save(String owner, Integer id, SyncEntry e, boolean dirty) throws SQLException {
        try (PreparedStatement s = c.prepareStatement("DELETE FROM sync_entries WHERE owner_email=? AND uid=?")) {
            s.setString(1, owner); s.setString(2, e.uid()); s.executeUpdate();
        }
        try (PreparedStatement s = c.prepareStatement("INSERT INTO sync_entries(owner_email,uid,local_id,revision,base_revision,operation_id,dirty,deleted,payload) VALUES (?,?,?,?,?,?,?,?,?)")) {
            s.setString(1, owner); s.setString(2, e.uid());
            if (id == null) s.setNull(3, Types.INTEGER); else s.setInt(3, id);
            s.setLong(4, e.revision()); s.setLong(5, e.baseRevision()); s.setString(6, e.operation());
            s.setInt(7, dirty ? 1 : 0); s.setInt(8, e.deleted() ? 1 : 0); s.setString(9, ApiJson.GSON.toJson(e.transaction())); s.executeUpdate();
        }
    }

    private void install(String owner, SyncEntry e, boolean dirty) throws SQLException {
        Integer id = localId(owner, e.uid());
        if (e.deleted()) {
            if (id != null) try (PreparedStatement s = c.prepareStatement("DELETE FROM transactions WHERE owner_email=? AND id=?")) {
                s.setString(1, owner); s.setInt(2, id); s.executeUpdate();
            }
            id = null;
        } else if (id == null) id = db.insertTransactionRow(e.transaction(), owner);
        else {
            Tx tx = e.transaction();
            try (PreparedStatement s = c.prepareStatement("UPDATE transactions SET tx_date=?,description=?,debit_account=?,credit_account=?,amount=?,adjustment=? WHERE owner_email=? AND id=?")) {
                s.setString(1, tx.getDate()); s.setString(2, tx.getDescription()); s.setString(3, tx.getDebit()); s.setString(4, tx.getCredit());
                s.setString(5, tx.getAmount().toPlainString()); s.setInt(6, tx.isAdjustment() ? 1 : 0); s.setString(7, owner); s.setInt(8, id);
                if (s.executeUpdate() != 1) throw new SQLException("Linked transaction is missing.");
            }
        }
        save(owner, id, e, dirty);
    }

    record Reply(boolean accepted, SyncEntry entry) {}

    Reply accept(String owner, SyncEntry request) throws SQLException {
        return db.inTransaction(() -> {
            lockOwner(owner);
            String requestJson = ApiJson.GSON.toJson(request);
            try (PreparedStatement s = c.prepareStatement("SELECT request_json,response_json FROM sync_receipts WHERE owner_email=? AND operation_id=?")) {
                s.setString(1, owner); s.setString(2, request.operation());
                try (ResultSet r = s.executeQuery()) {
                    if (r.next()) {
                        if (!r.getString(1).equals(requestJson)) throw new IllegalArgumentException("Operation was reused.");
                        return ApiJson.GSON.fromJson(r.getString(2), Reply.class);
                    }
                }
            }
            SyncEntry old = get(owner, request.uid());
            long version = old == null ? 0 : old.revision();
            if (request.baseRevision() != version) return new Reply(false, old);
            SyncEntry saved = new SyncEntry(request.uid(), version + 1, version + 1, request.operation(), request.deleted(), request.transaction());
            install(owner, saved, false);
            db.recordActivity(owner, "Ledger synced", (saved.deleted() ? "Deleted entry " : "Saved entry ") + saved.uid());
            Reply reply = new Reply(true, saved);
            try (PreparedStatement s = c.prepareStatement("INSERT INTO sync_receipts(owner_email,operation_id,request_json,response_json) VALUES (?,?,?,?)")) {
                s.setString(1, owner); s.setString(2, request.operation()); s.setString(3, requestJson); s.setString(4, ApiJson.GSON.toJson(reply)); s.executeUpdate();
            }
            return reply;
        });
    }

    void acknowledge(String owner, SyncEntry sent, SyncEntry cloud) throws SQLException {
        db.inTransaction(() -> {
            SyncEntry local = get(owner, sent.uid());
            if (local == null) return null;
            boolean unchanged = local.operation().equals(sent.operation());
            save(owner, localId(owner, local.uid()), new SyncEntry(local.uid(), local.revision(), cloud.revision(),
                    local.operation(), local.deleted(), local.transaction()), !unchanged);
            return null;
        });
    }

    /** Returns a conflict without overwriting any pending local work. */
    SyncEntry pull(String owner, SyncEntry cloud) throws SQLException {
        return db.inTransaction(() -> {
            SyncEntry local = get(owner, cloud.uid());
            if (local != null && cloud.revision() <= local.baseRevision()) return null;
            boolean dirty;
            try (PreparedStatement s = c.prepareStatement("SELECT dirty FROM sync_entries WHERE owner_email=? AND uid=?")) {
                s.setString(1, owner); s.setString(2, cloud.uid());
                try (ResultSet r = s.executeQuery()) { dirty = r.next() && r.getInt(1) != 0; }
            }
            if (dirty && !local.sameValue(cloud)) return local;
            install(owner, new SyncEntry(cloud.uid(), cloud.revision(), cloud.revision(), cloud.operation(), cloud.deleted(), cloud.transaction()), false);
            db.recordActivity(owner, "Cloud entry received", cloud.uid());
            return null;
        });
    }

    void resolve(String owner, SyncEntry reviewedLocal, SyncEntry cloud, boolean keepLocal) throws SQLException {
        db.inTransaction(() -> {
            SyncEntry current = get(owner, reviewedLocal.uid());
            if (current == null || !current.operation().equals(reviewedLocal.operation()))
                throw new IllegalStateException("This entry changed while you reviewed it. Sync again to review the latest version.");
            if (keepLocal) save(owner, localId(owner, current.uid()), new SyncEntry(current.uid(), current.revision(), cloud.revision(), UUID.randomUUID().toString(), current.deleted(), current.transaction()), true);
            else install(owner, new SyncEntry(cloud.uid(), cloud.revision(), cloud.revision(), cloud.operation(), cloud.deleted(), cloud.transaction()), false);
            db.recordActivity(owner, "Sync conflict resolved", "Kept " + (keepLocal ? "local" : "cloud") + " version of " + current.uid());
            return null;
        });
    }

    String linkedUrl(String owner) throws SQLException {
        try (PreparedStatement s = c.prepareStatement("SELECT api_url FROM sync_links WHERE owner_email=?")) {
            s.setString(1, owner); try (ResultSet r = s.executeQuery()) { return r.next() ? r.getString(1) : null; }
        }
    }
    long lastSync(String owner) throws SQLException {
        try (PreparedStatement s = c.prepareStatement("SELECT last_sync FROM sync_links WHERE owner_email=?")) {
            s.setString(1, owner); try (ResultSet r = s.executeQuery()) { return r.next() ? r.getLong(1) : 0; }
        }
    }
    void link(String owner, String url) throws SQLException {
        String old = linkedUrl(owner);
        if (old != null && !old.equals(url)) throw new IllegalStateException("This ledger is already linked to another server.");
        if (old == null) try (PreparedStatement s = c.prepareStatement("INSERT INTO sync_links(owner_email,api_url,last_sync) VALUES (?,?,0)")) {
            s.setString(1, owner); s.setString(2, url); s.executeUpdate();
        }
    }
    void synced(String owner) throws SQLException {
        try (PreparedStatement s = c.prepareStatement("UPDATE sync_links SET last_sync=? WHERE owner_email=?")) {
            s.setLong(1, System.currentTimeMillis()); s.setString(2, owner); s.executeUpdate();
        }
    }
}
