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
            new Account("1001", "Cash", "ASSET", "Debit", "Balance Sheet"),
            new Account("1010", "Accounts Receivable", "ASSET", "Debit", "Balance Sheet"),
            new Account("1020", "Prepaid Expenses", "ASSET", "Debit", "Balance Sheet"),
            new Account("1030", "Inventory", "ASSET", "Debit", "Balance Sheet"),
            new Account("1040", "Fixed Assets", "ASSET", "Debit", "Balance Sheet"),
            new Account("1050", "Accumulated Depreciation", "ASSET", "Credit", "Balance Sheet"),
            new Account("1060", "Other Assets", "ASSET", "Debit", "Balance Sheet"),
            new Account("2001", "Accounts Payable", "LIABILITY", "Credit", "Balance Sheet"),
            new Account("2010", "Accrued Liabilities", "LIABILITY", "Credit", "Balance Sheet"),
            new Account("2020", "Taxes Payable", "LIABILITY", "Credit", "Balance Sheet"),
            new Account("2030", "Payroll Payable", "LIABILITY", "Credit", "Balance Sheet"),
            new Account("2040", "Notes Payable", "LIABILITY", "Credit", "Balance Sheet"),
            new Account("3001", "Common Stock", "EQUITY", "Credit", "Balance Sheet"),
            new Account("3010", "Retained Earnings", "EQUITY", "Credit", "Balance Sheet"),
            new Account("3020", "Additional Paid in Capital", "EQUITY", "Credit", "Balance Sheet"),
            new Account("4001", "Revenue", "REVENUE", "Credit", "Income Statement"),
            new Account("4010", "Sales Returns and Allowances", "REVENUE", "Debit", "Income Statement"),
            new Account("5001", "Cost of Goods Sold", "EXPENSE", "Debit", "Income Statement"),
            new Account("5010", "Advertising Expense", "EXPENSE", "Debit", "Income Statement"),
            new Account("5020", "Bank Fees", "EXPENSE", "Debit", "Income Statement"),
            new Account("5030", "Depreciation Expense", "EXPENSE", "Debit", "Income Statement"),
            new Account("5040", "Payroll Tax Expense", "EXPENSE", "Debit", "Income Statement"),
            new Account("5050", "Rent Expense", "EXPENSE", "Debit", "Income Statement"),
            new Account("5060", "Supplies Expense", "EXPENSE", "Debit", "Income Statement"),
            new Account("5070", "Utilities Expense", "EXPENSE", "Debit", "Income Statement"),
            new Account("5080", "Wages Expense", "EXPENSE", "Debit", "Income Statement"),
            new Account("6001", "Other Expenses", "OTHER", "Debit", "Income Statement"));

    private final List<UserAccount> users = new ArrayList<>();
    private final List<Tx> transactions = new ArrayList<>();
    private UserAccount loggedInUser;
    private int nextTxId = 1;
    private final DatabaseManager database;
    private final RemoteApi remote;
    private SyncService syncService;

    SyncService syncService() {
        if (remote != null || loggedInUser == null) return null;
        if (syncService == null || !syncService.owner.equals(currentUser())) {
            if (syncService != null) syncService.close();
            syncService = new SyncService(database, currentUser());
        }
        return syncService;
    }

    void refreshAfterSync(SyncService source) {
        if (source == syncService && loggedInUser != null) reloadTransactions();
    }

    public AccountingEngine() {
        remote = RemoteApi.configured();
        if (remote != null) { database = null; return; }
        try {
            database = new DatabaseManager(DatabaseConfig.parse(null, null, null));
            database.ensureAdminUser("admin@company.com", Passwords.hash("password123"));
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not initialize the local database.", exception);
        }
    }

    AccountingEngine(DatabaseManager database) { this.database = database; this.remote = null; }

    boolean isOnline() { return remote != null; }

    void resumeUser(String email) {
        loggedInUser = new UserAccount(email, "");
        reloadTransactions();
    }

    private void reloadTransactions() {
        try {
            transactions.clear();
            if (loggedInUser != null) transactions.addAll(remote == null
                    ? database.loadTransactions(currentUser()) : remote.transactions());
        } catch (SQLException exception) { throw new IllegalStateException("Could not load your ledger.", exception); }
    }

    public boolean signUp(String email, String password) {
        if (remote != null) { if (!remote.authenticate("register", email, password)) return false; resumeUser(remote.email()); return true; }
        if (!PasswordResetService.validEmail(email == null ? null : email.trim()) || email.length() > 254 || password == null || password.length() < 8 || password.length() > 128) {
            recordActivity(attemptedUser(email), "Account creation rejected", "Invalid registration fields (unverified requester).");
            return false;
        }
        String normalized = email.trim().toLowerCase(Locale.ROOT);
        try { users.clear(); users.addAll(database.loadUsers()); } catch (SQLException e) { throw new IllegalStateException("Could not read accounts.", e); }
        for (UserAccount u : users) {
            if (u.getEmail().equals(normalized)) {
                recordActivity(normalized, "Account creation rejected", "Email already registered (unverified requester).");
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
            reloadTransactions();
            return true;
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not create the account and save its activity log.", exception);
        }
    }

    public boolean signIn(String email, String password) {
        if (remote != null) { if (!remote.authenticate("login", email, password)) return false; resumeUser(remote.email()); return true; }
        if (email == null || password == null) {
            recordActivity(attemptedUser(email), "Sign in failed", "Missing credentials (unverified requester).");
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
                recordActivity(u.getEmail(), "Signed in", "Opened the accounting dashboard.");
                loggedInUser = u;
                reloadTransactions();
                return true;
            }
        }
        recordActivity(attemptedUser(email), "Sign in failed", "Invalid email or password (unverified requester).");
        return false;
    }

    PasswordResetService passwordResetService() {
        return remote == null ? new PasswordResetService(database, new GmailEmailSender()) : new PasswordResetService(remote);
    }

    @Override
    public void close() throws SQLException {
        if (syncService != null) { syncService.close(); syncService = null; }
        if (remote != null) {
            try { remote.logout(); } catch (IllegalStateException ignored) { /* Server sessions also expire automatically. */ }
            loggedInUser = null; transactions.clear(); return;
        }
        if (loggedInUser != null) {
            database.recordActivity(loggedInUser.getEmail(), "Session ended", "Closed the accounting application.");
            loggedInUser = null;
        }
        database.close();
    }

    public void signOut() {
        if (syncService != null) { syncService.close(); syncService = null; }
        if (remote != null) {
            try { remote.logout(); } catch (IllegalStateException ignored) { /* Clear local access even if offline. */ }
            loggedInUser = null; transactions.clear(); return;
        }
        if (loggedInUser != null) {
            recordActivity(loggedInUser.getEmail(), "Signed out", "Signed out of the accounting dashboard.");
        }
        loggedInUser = null;
        transactions.clear();
    }

    private static String attemptedUser(String email) {
        return email == null || email.isBlank() ? "Unknown" : email.trim().toLowerCase(Locale.ROOT);
    }

    private String currentUser() {
        if (loggedInUser == null) throw new IllegalStateException("Sign in to continue.");
        return loggedInUser.getEmail();
    }

    private void recordActivity(String user, String action, String details) {
        try {
            database.recordActivity(user, action, details);
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not save the activity log. Please try again.", exception);
        }
    }

    public void recordPageView(String page) {
        if (remote != null) { remote.call("POST", "/activity", java.util.Map.of("page", page)); reloadTransactions(); return; }
        recordActivity(currentUser(), "Page viewed", "Opened " + page + ".");
    }

    public List<ActivityLog> getActivityLogs(String search, int limit, int offset) {
        currentUser();
        if (remote != null) return remote.logs(search, limit, offset);
        try {
            return database.loadActivityLogs(search, limit, offset, currentUser());
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not load activity logs. Please try again.", exception);
        }
    }

    public UserAccount getLoggedInUser() {
        return loggedInUser;
    }

    public void resetDemo() {
        if (remote != null) throw new IllegalStateException("Demo reset is unavailable online.");
        resetDemoEntries(currentUser(), false);
    }

    private void resetDemoEntries(String user, boolean initialSeed) {
        List<Tx> seeds = List.of(
                new Tx(1, "2026-10-01", "Initial Capital Investment", "Cash", "Common Stock", parseAmount("10000"), false),
                new Tx(2, "2026-10-05", "Purchased Prepaid Expenses on Account", "Prepaid Expenses", "Accounts Payable", parseAmount("1200"), false),
                new Tx(3, "2026-10-10", "Provided Consulting Services to Client", "Cash", "Revenue", parseAmount("3500"), false),
                new Tx(4, "2026-10-15", "Paid Office Rent Expense", "Rent Expense", "Cash", parseAmount("1500"), false));
        try {
            database.resetTransactions(seeds, user, initialSeed);
            transactions.clear();
            transactions.addAll(database.loadTransactions(user));
            nextTxId = seeds.size() + 1;
        } catch (SQLException exception) {
            throw new IllegalStateException("Could not reset transactions in the accounting database.", exception);
        }
    }

    public Account findAccount(String name) {
        for (Account a : ACCOUNTS) {
            if (a.getName().equalsIgnoreCase(name)) {
                return a;
            }
        }
        if ("Office Supplies".equalsIgnoreCase(name)) return findAccount("Prepaid Expenses");
        if ("Service Revenue".equalsIgnoreCase(name)) return findAccount("Revenue");
        if ("Owner's Capital".equalsIgnoreCase(name)) return findAccount("Common Stock");
        return null;
    }

    public static void validateDate(String date) throws DateTimeParseException {
        LocalDate.parse(date);
    }

    public static BigDecimal parseAmount(String raw) throws NumberFormatException {
        String cleaned = raw.replace("$", "").replace(",", "").trim();
        if (!cleaned.matches("[0-9]{1,15}(\\.[0-9]{1,4})?")) throw new NumberFormatException("Invalid amount");
        return new BigDecimal(cleaned).setScale(2, RoundingMode.HALF_UP);
    }

    public String recordTransaction(String date, String description, String debitAccount, String creditAccount, String rawAmount) {
        return recordEntry(date, description, debitAccount, creditAccount, rawAmount, false);
    }

    public String recordAdjustment(String date, String description, String debitAccount, String creditAccount, String rawAmount) {
        return recordEntry(date, description, debitAccount, creditAccount, rawAmount, true);
    }

    private String recordEntry(String date, String description, String debitAccount, String creditAccount, String rawAmount, boolean adjustment) {
        String user = currentUser();
        if (remote != null) {
            try { remote.call("POST", "/transactions", java.util.Map.of("date", date, "description", description, "debit", debitAccount, "credit", creditAccount, "amount", rawAmount, "adjustment", adjustment)); reloadTransactions(); return null; }
            catch (IllegalStateException failure) { return failure.getMessage(); }
        }
        try {
            validateDate(date.trim());
        } catch (DateTimeParseException ex) {
            return "Date must be in YYYY-MM-DD format.";
        }

        if (debitAccount.equalsIgnoreCase(creditAccount)) {
            return "Debit and credit accounts must be different.";
        }
        if (description == null || description.trim().isEmpty() || description.trim().length() > 1000) {
            return "Please enter a description of 1 to 1000 characters.";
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
            int savedId = database.insertTransaction(transaction, user);
            transactions.add(0, new Tx(savedId, transaction.getDate(), transaction.getDescription(), transaction.getDebit(), transaction.getCredit(), transaction.getAmount(), transaction.isAdjustment()));
            return null;
        } catch (SQLException exception) {
            nextTxId--;
            return "Could not save the transaction to the database.";
        }
    }

    public void deleteTransaction(int id) {
        if (remote != null) { remote.call("DELETE", "/transactions/" + id, null); reloadTransactions(); return; }
        String user = currentUser();
        try {
            database.deleteTransaction(id, user);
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
