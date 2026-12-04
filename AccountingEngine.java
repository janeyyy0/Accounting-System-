import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.sql.SQLException;

public class AccountingEngine implements AutoCloseable {
    public static final List<Account> ACCOUNTS = List.of(
            new Account("1010", "Cash", "ASSET", "Debit"),
            new Account("1020", "Accounts Receivable", "ASSET", "Debit"),
            new Account("1030", "Office Supplies", "ASSET", "Debit"),
            new Account("2010", "Accounts Payable", "LIABILITY", "Credit"),
            new Account("3010", "Owner's Capital", "EQUITY", "Credit"),
            new Account("4010", "Service Revenue", "REVENUE", "Credit"),
            new Account("5010", "Rent Expense", "EXPENSE", "Debit"),
            new Account("5020", "Utilities Expense", "EXPENSE", "Debit"));

    private final List<UserAccount> users = new ArrayList<>();
    private final List<Tx> transactions = new ArrayList<>();
    private UserAccount loggedInUser;
    private int nextTxId = 1;
    private final DatabaseManager database;

    public AccountingEngine() {
        try {
            database = new DatabaseManager();
            database.ensureAdminUser("admin@company.com", Passwords.hash("password123"));
            users.addAll(database.loadUsers());
            transactions.addAll(database.loadTransactions());
            nextTxId = transactions.stream().mapToInt(Tx::getId).max().orElse(0) + 1;
            if (transactions.isEmpty()) {
                resetDemo();
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not initialize the accounting database.", exception);
        }
    }

    public boolean signUp(String email, String password) {
        if (email == null || !email.contains("@") || password == null || password.length() < 4) {
            return false;
        }
        String normalized = email.trim().toLowerCase(Locale.ROOT);
        for (UserAccount u : users) {
            if (u.getEmail().equals(normalized)) {
                return false;
            }
        }
        UserAccount created = new UserAccount(normalized, Passwords.hash(password));
        try {
            if (!database.insertUser(created)) {
                return false;
            }
            users.add(created);
            loggedInUser = created;
            return true;
        } catch (SQLException exception) {
            return false;
        }
    }

    public boolean signIn(String email, String password) {
        if (email == null || password == null) {
            return false;
        }
        String normalized = email.trim().toLowerCase(Locale.ROOT);
        try {
            List<UserAccount> savedUsers = database.loadUsers();
            users.clear();
            users.addAll(savedUsers);
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not read user accounts.", exception);
        }
        for (UserAccount u : users) {
            if (u.getEmail().equals(normalized) && u.checkPassword(password)) {
                loggedInUser = u;
                return true;
            }
        }
        return false;
    }

    PasswordResetService passwordResetService() {
        return new PasswordResetService(database, new GmailEmailSender());
    }

    @Override
    public void close() throws SQLException {
        database.close();
    }

    public void signOut() {
        loggedInUser = null;
    }

    public UserAccount getLoggedInUser() {
        return loggedInUser;
    }

    public void resetDemo() {
        transactions.clear();
        nextTxId = 1;
        addSeed("2026-10-01", "Initial Capital Investment", "Cash", "Owner's Capital", "10000", false);
        addSeed("2026-10-05", "Purchased Office Supplies on Account", "Office Supplies", "Accounts Payable", "1200", false);
        addSeed("2026-10-10", "Provided Consulting Services to Client", "Cash", "Service Revenue", "3500", false);
        addSeed("2026-10-15", "Paid Office Rent Expense", "Rent Expense", "Cash", "1500", false);
        try {
            database.resetTransactions(transactions);
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not reset transactions in the accounting database.", exception);
        }
    }

    private void addSeed(String date, String description, String debit, String credit, String rawAmount, boolean adjustment) {
        transactions.add(new Tx(nextTxId++, date, description, debit, credit, parseAmount(rawAmount), adjustment));
    }

    public Account findAccount(String name) {
        for (Account a : ACCOUNTS) {
            if (a.getName().equalsIgnoreCase(name)) {
                return a;
            }
        }
        return null;
    }

    public static void validateDate(String date) throws DateTimeParseException {
        LocalDate.parse(date);
    }

    public static BigDecimal parseAmount(String raw) throws NumberFormatException {
        String cleaned = raw.replace("$", "").replace(",", "").trim();
        if (cleaned.isEmpty()) {
            throw new NumberFormatException("Empty amount");
        }
        return new BigDecimal(cleaned).setScale(2, RoundingMode.HALF_UP);
    }

    public String recordTransaction(String date, String description, String debitAccount, String creditAccount, String rawAmount) {
        return recordEntry(date, description, debitAccount, creditAccount, rawAmount, false);
    }

    public String recordAdjustment(String date, String description, String debitAccount, String creditAccount, String rawAmount) {
        return recordEntry(date, description, debitAccount, creditAccount, rawAmount, true);
    }

    private String recordEntry(String date, String description, String debitAccount, String creditAccount, String rawAmount, boolean adjustment) {
        try {
            validateDate(date.trim());
        } catch (DateTimeParseException ex) {
            return "Date must be in YYYY-MM-DD format.";
        }

        if (debitAccount.equalsIgnoreCase(creditAccount)) {
            return "Debit and credit accounts must be different.";
        }
        if (description == null || description.trim().isEmpty()) {
            return "Please enter a description.";
        }
        if (findAccount(debitAccount) == null || findAccount(creditAccount) == null) {
            return "Selected account does not exist in the chart of accounts.";
        }

        BigDecimal amount;
        try {
            amount = parseAmount(rawAmount);
        } catch (NumberFormatException ex) {
            return "Please enter a valid numeric amount.";
        }

        if (amount.compareTo(BigDecimal.ZERO) <= 0) {
            return "Amount must be greater than zero.";
        }

        Tx transaction = new Tx(nextTxId++, date.trim(), description.trim(), debitAccount, creditAccount, amount, adjustment);
        try {
            database.insertTransaction(transaction);
            transactions.add(0, transaction);
            return null;
        } catch (SQLException exception) {
            nextTxId--;
            return "Could not save the transaction to the database.";
        }
    }

    public void deleteTransaction(int id) {
        try {
            database.deleteTransaction(id);
            transactions.removeIf(tx -> tx.getId() == id);
            if (transactions.isEmpty()) {
                nextTxId = 1;
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not delete the transaction from the accounting database.", exception);
        }
    }

    public List<Tx> getTransactions() {
        return transactions;
    }

    public List<Tx> getAdjustingEntries() {
        List<Tx> list = new ArrayList<>();
        for (Tx tx : transactions) {
            if (tx.isAdjustment()) {
                list.add(tx);
            }
        }
        return list;
    }

    public List<Tx> getChronologicalTransactions() {
        List<Tx> copy = new ArrayList<>(transactions);
        copy.sort(Comparator.comparing(Tx::getDate).thenComparingInt(Tx::getId));
        return copy;
    }

    public Map<String, BigDecimal> calculateBalances() {
        Map<String, BigDecimal> balances = new LinkedHashMap<>();
        for (Account a : ACCOUNTS) {
            balances.put(a.getName(), BigDecimal.ZERO);
        }
        for (Tx tx : transactions) {
            Account debitAcc = findAccount(tx.getDebit());
            Account creditAcc = findAccount(tx.getCredit());
            if (debitAcc != null) {
                balances.put(debitAcc.getName(),
                        balances.get(debitAcc.getName()).add(debitAcc.signedDelta(true, tx.getAmount())));
            }
            if (creditAcc != null) {
                balances.put(creditAcc.getName(),
                        balances.get(creditAcc.getName()).add(creditAcc.signedDelta(false, tx.getAmount())));
            }
        }
        return balances;
    }

    public BigDecimal sumByType(Map<String, BigDecimal> balances, String type) {
        BigDecimal total = BigDecimal.ZERO;
        for (Account a : ACCOUNTS) {
            if (a.getType().equalsIgnoreCase(type)) {
                total = total.add(balances.getOrDefault(a.getName(), BigDecimal.ZERO));
            }
        }
        return total;
    }

    public BigDecimal getNetIncome(Map<String, BigDecimal> balances) {
        return sumByType(balances, "REVENUE").subtract(sumByType(balances, "EXPENSE"));
    }

    public boolean isBalanced(BigDecimal assets, BigDecimal liabilitiesAndEquity) {
        return assets.subtract(liabilitiesAndEquity).abs().compareTo(new BigDecimal("0.01")) < 0;
    }
}
