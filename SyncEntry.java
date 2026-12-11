import java.util.Objects;

/** Wire format shared by SQLite clients and the API. Integer transaction IDs stay device-local. */
record SyncEntry(String uid, long revision, long baseRevision, String operation, boolean deleted, Tx transaction) {
    boolean sameValue(SyncEntry other) {
        if (other == null || deleted != other.deleted) return false;
        if (deleted) return true;
        Tx a = transaction, b = other.transaction;
        return a != null && b != null && Objects.equals(a.getDate(), b.getDate())
                && Objects.equals(a.getDescription(), b.getDescription()) && Objects.equals(a.getDebit(), b.getDebit())
                && Objects.equals(a.getCredit(), b.getCredit()) && a.getAmount().compareTo(b.getAmount()) == 0
                && a.isAdjustment() == b.isAdjustment();
    }
}
