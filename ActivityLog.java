import java.time.Instant;

/** A persisted activity entry. Details must never contain credentials or reset codes. */
public record ActivityLog(long id, Instant occurredAt, String user, String action, String details) {
    static String transactionDetails(Tx tx) {
        return "#" + tx.getId() + " | " + tx.getDate() + " | " + tx.getDescription()
                + " | Debit: " + tx.getDebit() + " | Credit: " + tx.getCredit()
                + " | Amount: " + tx.getAmount().toPlainString();
    }
}
