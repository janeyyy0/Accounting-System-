import java.math.BigDecimal;

public class Account {
    private final String code;
    private final String name;
    private final String type;
    private final String normal;
    private final String financialStatement;

    public Account(String code, String name, String type, String normal, String financialStatement) {
        this.code = code;
        this.name = name;
        this.type = type.toUpperCase();
        this.normal = normal;
        this.financialStatement = financialStatement;
    }

    public String getCode() {
        return code;
    }

    public String getName() {
        return name;
    }

    public String getType() {
        return type;
    }

    public String getNormal() {
        return normal;
    }

    public String getFinancialStatement() {
        return financialStatement;
    }

    public boolean isDebitNormal() {
        return "Debit".equalsIgnoreCase(normal);
    }

    public BigDecimal signedDelta(boolean isDebit, BigDecimal amount) {
        if (isDebitNormal()) {
            return isDebit ? amount : amount.negate();
        }
        return isDebit ? amount.negate() : amount;
    }
}