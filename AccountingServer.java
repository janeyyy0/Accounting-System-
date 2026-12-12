import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.*;

/** Railway entry point; the desktop continues to use AccountingSystem. */
public final class AccountingServer implements AutoCloseable {
    private final DatabaseConfig config;
    private final HttpServer server;
    private final ResetEmailSender emailSender;
    private final ExecutorService executor = new ThreadPoolExecutor(4, 8, 60, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(128), new ThreadPoolExecutor.CallerRunsPolicy());
    private final Map<String, long[]> attempts = new HashMap<>();
    private static final SecureRandom RANDOM = new SecureRandom();

    AccountingServer(DatabaseConfig config, int port) throws Exception {
        this(config, port, new GmailEmailSender());
    }

    AccountingServer(DatabaseConfig config, int port, ResetEmailSender emailSender) throws Exception {
        this.config = config;
        this.emailSender = emailSender;
        try (DatabaseManager db = new DatabaseManager(config)) {
            if (!db.isHealthy()) throw new SQLException("Database unavailable.");
            String initialPassword = System.getenv("ACCOUNTING_ADMIN_PASSWORD");
            if (!db.userExists(AccessPolicy.ADMIN_EMAIL) && initialPassword != null && !initialPassword.isBlank()) {
                if (initialPassword.length() < 12 || initialPassword.length() > 128)
                    throw new IllegalArgumentException("ACCOUNTING_ADMIN_PASSWORD must contain 12-128 characters.");
                db.ensureAdminUser(AccessPolicy.ADMIN_EMAIL, Passwords.hash(initialPassword));
                db.recordActivity(AccessPolicy.ADMIN_EMAIL, "Administrator provisioned", "Created the designated administrator through server configuration.");
            }
        }
        server = HttpServer.create(new InetSocketAddress("0.0.0.0", port), 64);
        server.setExecutor(executor);
        server.createContext("/", this::handle);
    }
    void start() { server.start(); }
    int port() { return server.getAddress().getPort(); }
    @Override public void close() { server.stop(1); executor.shutdown(); }

    public static void main(String[] args) throws Exception {
        DatabaseConfig config = DatabaseConfig.load();
        if (!config.mysql && !"true".equalsIgnoreCase(System.getenv("ACCOUNTING_SERVER_LOCAL")))
            throw new IllegalArgumentException("Set MYSQL_URL for deployment, or ACCOUNTING_SERVER_LOCAL=true for a local API test.");
        AccountingServer app = new AccountingServer(config, Integer.parseInt(System.getenv().getOrDefault("PORT", "8080")));
        Runtime.getRuntime().addShutdownHook(new Thread(app::close));
        app.start();
        System.out.println("Accounting API listening on port " + app.port());
    }

    private synchronized boolean rateAllowed(String key) {
        long now = System.currentTimeMillis();
        attempts.entrySet().removeIf(entry -> entry.getValue()[0] < now - 60_000);
        if (!attempts.containsKey(key) && attempts.size() >= 10000) return false;
        long[] state = attempts.computeIfAbsent(key, ignored -> new long[]{now, 0});
        return ++state[1] <= 30;
    }

    private void handle(HttpExchange exchange) throws IOException {
        try {
            String path = exchange.getRequestURI().getPath();
            String method = exchange.getRequestMethod();
            if (path.equals("/health") && method.equals("GET")) {
                try (var connection = config.connect()) { send(exchange, connection.isValid(5) ? 200 : 503, Map.of("status", "ready")); }
                return;
            }
            if (!path.startsWith("/api/")) { send(exchange, 404, Map.of("error", "Not found.")); return; }
            if (path.startsWith("/api/auth/") && !rateAllowed(exchange.getRemoteAddress().getAddress().getHostAddress())) {
                exchange.getResponseHeaders().set("Retry-After", "60"); send(exchange, 429, Map.of("error", "Too many attempts. Try again in a minute.")); return;
            }
            JsonObject body = new JsonObject();
            if (method.equals("POST")) {
                if (!Optional.ofNullable(exchange.getRequestHeaders().getFirst("Content-Type")).orElse("").startsWith("application/json"))
                    throw new IllegalArgumentException("Send application/json.");
                byte[] bytes = exchange.getRequestBody().readNBytes(16385);
                if (bytes.length > 16384) { send(exchange, 413, Map.of("error", "Request too large.")); return; }
                body = ApiJson.GSON.fromJson(new String(bytes, StandardCharsets.UTF_8), JsonObject.class);
                if (body == null) throw new IllegalArgumentException("A JSON object is required.");
            }
            try (DatabaseManager db = new DatabaseManager(config, false)) {
                AccountingEngine engine = new AccountingEngine(db);
                if (method.equals("POST") && (path.equals("/api/auth/login") || path.equals("/api/auth/register"))) {
                    String email = text(body, "email", 254).trim().toLowerCase(Locale.ROOT);
                    String password = text(body, "password", 128);
                    if (path.endsWith("register") && AccessPolicy.reservedAdmin(email)) {
                        send(exchange, 403, Map.of("error", "This administrator account is managed by the server owner.")); return;
                    }
                    boolean accepted = path.endsWith("register") ? engine.signUp(email, password) : engine.signIn(email, password);
                    if (!accepted) { send(exchange, 401, Map.of("error", "Invalid credentials or registration details. New passwords need 8–128 characters.")); return; }
                    byte[] token = new byte[32]; RANDOM.nextBytes(token);
                    String bearer = Base64.getUrlEncoder().withoutPadding().encodeToString(token);
                    db.saveSession(hash(bearer), email, System.currentTimeMillis() + 8 * 3600_000L);
                    send(exchange, 200, Map.of("token", bearer, "email", email, "role", db.isAdministrator(email) ? "ADMIN" : "USER")); return;
                }
                if (method.equals("POST") && path.equals("/api/auth/reset/request")) {
                    try { new PasswordResetService(db, emailSender).requestCode(text(body, "email", 254)); }
                    catch (PasswordResetService.ResetException failure) {
                        Throwable cause = failure.getCause();
                        System.err.println("Password reset request failed: " + failure.getMessage()
                                + (cause == null ? "" : " Cause: " + cause.getClass().getSimpleName() + ": " + cause.getMessage()));
                        if (failure.getMessage().startsWith("Could not send the email.")
                                || failure.getMessage().startsWith("Gmail rejected the sender login.")
                                || failure.getMessage().startsWith("Email is not configured.")) {
                            send(exchange, 503, Map.of("error", failure.getMessage())); return;
                        }
                    }
                    send(exchange, 200, Map.of("ok", true)); return;
                }
                if (method.equals("POST") && path.equals("/api/auth/reset/complete")) {
                    boolean ok = new PasswordResetService(db, emailSender).resetPassword(text(body, "email", 254), text(body, "code", 6), text(body, "password", 128));
                    send(exchange, 200, Map.of("ok", ok)); return;
                }
                String authorization = exchange.getRequestHeaders().getFirst("Authorization");
                String token = authorization != null && authorization.startsWith("Bearer ") ? authorization.substring(7) : "";
                String owner = token.length() == 43 ? db.sessionUser(hash(token)) : null;
                if (owner == null) { send(exchange, 401, Map.of("error", "Sign in again to continue.")); return; }
                engine.resumeUser(owner); // Identity always comes from the validated session, never the request body.
                if (method.equals("POST") && path.equals("/api/auth/logout")) {
                    db.revokeSession(hash(token)); engine.signOut(); send(exchange, 200, Map.of("ok", true));
                } else if (method.equals("GET") && path.equals("/api/sync")) {
                    send(exchange, 200, db.sync.entries(owner, false));
                } else if (method.equals("POST") && path.equals("/api/sync")) {
                    SyncEntry entry = ApiJson.GSON.fromJson(body, SyncEntry.class);
                    validateSync(entry, engine);
                    send(exchange, 200, db.sync.accept(owner, entry));
                } else if (method.equals("GET") && path.equals("/api/transactions")) {
                    send(exchange, 200, engine.getTransactions());
                } else if (method.equals("POST") && path.equals("/api/transactions")) {
                    String date = text(body, "date", 10), description = text(body, "description", 1000);
                    String debit = text(body, "debit", 100), credit = text(body, "credit", 100), amount = text(body, "amount", 32);
                    String error = body.has("adjustment") && body.get("adjustment").getAsBoolean()
                            ? engine.recordAdjustment(date, description, debit, credit, amount)
                            : engine.recordTransaction(date, description, debit, credit, amount);
                    send(exchange, error == null ? 201 : 400, error == null ? Map.of("ok", true) : Map.of("error", error));
                } else if (method.equals("DELETE") && path.matches("/api/transactions/[0-9]+")) {
                    engine.deleteTransaction(Integer.parseInt(path.substring(path.lastIndexOf('/') + 1)));
                    send(exchange, 200, Map.of("ok", true));
                } else if (method.equals("POST") && path.equals("/api/activity")) {
                    engine.recordPageView(text(body, "page", 100)); send(exchange, 200, Map.of("ok", true));
                } else if (method.equals("GET") && path.equals("/api/admin/activity")) {
                    if (!db.isAdministrator(owner)) { send(exchange, 403, Map.of("error", "Administrator access is required.")); return; }
                    Map<String, String> query = query(exchange);
                    var logs = db.loadAllActivityLogs(owner, query.getOrDefault("search", ""),
                            Integer.parseInt(query.getOrDefault("limit", "100")), Integer.parseInt(query.getOrDefault("offset", "0")));
                    db.recordActivity(owner, "Administrator activity viewed", "Viewed cloud activity across accounts.");
                    send(exchange, 200, logs);
                } else if (method.equals("GET") && path.equals("/api/activity")) {
                    Map<String, String> query = query(exchange);
                    send(exchange, 200, engine.getActivityLogs(query.getOrDefault("search", ""),
                            Integer.parseInt(query.getOrDefault("limit", "100")), Integer.parseInt(query.getOrDefault("offset", "0"))));
                } else send(exchange, 404, Map.of("error", "Not found."));
            }
        } catch (IllegalArgumentException | com.google.gson.JsonParseException | PasswordResetService.ResetException failure) {
            send(exchange, 400, Map.of("error", "Invalid request. Check the supplied fields."));
        } catch (Exception failure) {
            // Never put SQL, credentials, tokens, or connection URLs in a public response or log.
            System.err.println("API request failed: " + failure.getClass().getSimpleName());
            send(exchange, 503, Map.of("error", "Service unavailable. Please try again."));
        } finally { exchange.close(); }
    }

    private static String text(JsonObject body, String key, int limit) {
        if (!body.has(key) || !body.get(key).isJsonPrimitive() || !body.getAsJsonPrimitive(key).isString())
            throw new IllegalArgumentException("Missing field.");
        String value = body.get(key).getAsString();
        if (value.isBlank() || value.length() > limit) throw new IllegalArgumentException("Invalid field length.");
        return value;
    }
    private static void validateSync(SyncEntry e, AccountingEngine engine) {
        if (e == null || e.uid() == null || e.operation() == null
                || !e.uid().matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
                || !e.operation().matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")
                || e.baseRevision() < 0 || e.baseRevision() == Long.MAX_VALUE) throw new IllegalArgumentException("Invalid sync identity.");
        Tx tx = e.transaction();
        if (tx == null || tx.getDate() == null || tx.getDate().length() != 10
                || tx.getDescription() == null || tx.getDescription().isBlank() || tx.getDescription().length() > 1000
                || tx.getDebit() == null || tx.getCredit() == null || engine.findAccount(tx.getDebit()) == null
                || engine.findAccount(tx.getCredit()) == null || tx.getDebit().equalsIgnoreCase(tx.getCredit())
                || tx.getAmount() == null || tx.getAmount().signum() <= 0 || tx.getAmount().scale() > 2
                || tx.getAmount().precision() - tx.getAmount().scale() > 15) throw new IllegalArgumentException("Invalid entry.");
        try { AccountingEngine.validateDate(tx.getDate()); }
        catch (java.time.format.DateTimeParseException invalid) { throw new IllegalArgumentException("Invalid date."); }
    }
    private static String hash(String token) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
    }
    private static Map<String, String> query(HttpExchange exchange) {
        Map<String, String> result = new HashMap<>(); String raw = exchange.getRequestURI().getRawQuery();
        if (raw != null) for (String item : raw.split("&")) {
            String[] pair = item.split("=", 2);
            result.put(URLDecoder.decode(pair[0], StandardCharsets.UTF_8), pair.length == 2 ? URLDecoder.decode(pair[1], StandardCharsets.UTF_8) : "");
        }
        return result;
    }
    private static void send(HttpExchange exchange, int code, Object value) throws IOException {
        byte[] bytes = ApiJson.GSON.toJson(value).getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        exchange.sendResponseHeaders(code, bytes.length); exchange.getResponseBody().write(bytes);
    }
}
