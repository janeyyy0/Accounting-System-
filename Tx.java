import java.math.BigDecimal;

public class Tx {
    private final int id;
    private final String date;
    private final String description;
    private final String debit;
    private final String credit;
    private final BigDecimal amount;
    private final boolean adjustment;

    public Tx(int id, String date, String description, String debit, String credit, BigDecimal amount, boolean adjustment) {
        this.id = id;
        this.date = date;
        this.description = description;
        this.debit = debit;
        this.credit = credit;
        this.amount = amount;
        this.adjustment = adjustment;
    }

    public int getId() {
        return id;
    }

    public String getDate() {
        return date;
    }

    public String getDescription() {
        return description;
    }

    public String getDebit() {
        return debit;
    }

    public String getCredit() {
        return credit;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public boolean isAdjustment() {
        return adjustment;
    }
}