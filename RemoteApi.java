import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/** Desktop HTTP transport. Database credentials never belong in this client. */
final class RemoteApi {
    private final URI base;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private String token;
    private String email;

    static RemoteApi configured() {
        String url = System.getProperty("accounting.apiUrl", System.getenv("ACCOUNTING_API_URL"));
        return url == null || url.isBlank() ? null : new RemoteApi(url);
    }

    RemoteApi(String url) {
        base = URI.create(url.replaceAll("/+$", ""));
        boolean local = "localhost".equals(base.getHost()) || "127.0.0.1".equals(base.getHost()) || "[::1]".equals(base.getHost());
        if (base.getHost() == null || base.getUserInfo() != null || base.getQuery() != null || base.getFragment() != null
                || !("https".equals(base.getScheme()) || (local && "http".equals(base.getScheme()))))
            throw new IllegalArgumentException("Use an HTTPS API URL (HTTP is allowed only on localhost).");
    }

    String email() { return email; }
    String url() { return base.toString(); }

    static final class ApiException extends IllegalStateException {
        final int status;
        ApiException(int status, String message) { super(message); this.status = status; }
    }

    boolean authenticate(String action, String email, String password) {
        token = null;
        JsonObject response = call("POST", "/auth/" + action, Map.of("email", email, "password", password)).getAsJsonObject();
        token = response.get("token").getAsString();
        this.email = response.get("email").getAsString();
        return true;
    }

    void logout() {
        try { if (token != null) call("POST", "/auth/logout", Map.of()); }
        finally { token = null; email = null; }
    }

    List<Tx> transactions() { return Arrays.asList(ApiJson.GSON.fromJson(call("GET", "/transactions", null), Tx[].class)); }
    List<ActivityLog> logs(String search, int limit, int offset) {
        String query = URLEncoder.encode(search == null ? "" : search, StandardCharsets.UTF_8);
        return Arrays.asList(ApiJson.GSON.fromJson(call("GET", "/activity?search=" + query + "&limit=" + limit + "&offset=" + offset, null), ActivityLog[].class));
    }

    JsonElement call(String method, String path, Object body) {
        try {
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(base + "/api" + path))
                    .timeout(Duration.ofSeconds(30)).header("Accept", "application/json");
            if (token != null) request.header("Authorization", "Bearer " + token);
            request.header("Content-Type", "application/json");
            request.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(ApiJson.GSON.toJson(body)));
            HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            JsonElement json = ApiJson.GSON.fromJson(response.body(), JsonElement.class);
            if (response.statusCode() >= 400) {
                if (response.statusCode() == 401) token = null;
                throw new ApiException(response.statusCode(), json != null && json.isJsonObject() && json.getAsJsonObject().has("error")
                        ? json.getAsJsonObject().get("error").getAsString() : "The server could not complete this request.");
            }
            return json;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt(); throw new IllegalStateException("Request interrupted.");
        } catch (java.io.IOException | com.google.gson.JsonParseException failure) {
            throw new ApiException(0, "Could not reach the accounting API. Your local changes are still saved.");
        }
    }
}
