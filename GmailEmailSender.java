import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import com.google.gson.JsonObject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Date;
import java.util.Properties;

final class GmailEmailSender implements ResetEmailSender {
    private enum Delivery { SMTP, SEND_GRID, GMAIL_API }
    private record Settings(String address, String credential, Delivery delivery,
                            String clientId, String clientSecret, String refreshToken) {}

    @Override
    public void checkConfiguration() throws PasswordResetService.ResetException {
        settings();
    }

    private Settings settings() throws PasswordResetService.ResetException {
        Properties config = new Properties();
        Path file = Path.of(System.getProperty("accounting.dataDir", ".")).resolve("mail.properties");
        if (Files.exists(file)) {
            try (var reader = Files.newBufferedReader(file)) {
                config.load(reader);
            } catch (IOException | IllegalArgumentException exception) {
                throw new PasswordResetService.ResetException("Cannot read mail.properties. Check the email settings file.");
            }
        }
        String address = setting("ACCOUNTING_GMAIL_ADDRESS", "gmail.address", "gmail.address", config).trim();
        String password = setting("ACCOUNTING_GMAIL_APP_PASSWORD", "gmail.appPassword", "gmail.appPassword", config).replace(" ", "");
        String sendGridKey = setting("SENDGRID_API_KEY", "sendgrid.apiKey", "sendgrid.apiKey", config);
        String sendGridFrom = setting("SENDGRID_FROM_ADDRESS", "sendgrid.fromAddress", "sendgrid.fromAddress", config).trim();
        String clientId = setting("GMAIL_OAUTH_CLIENT_ID", "gmail.oauthClientId", "gmail.oauthClientId", config);
        String clientSecret = setting("GMAIL_OAUTH_CLIENT_SECRET", "gmail.oauthClientSecret", "gmail.oauthClientSecret", config);
        String refreshToken = setting("GMAIL_OAUTH_REFRESH_TOKEN", "gmail.oauthRefreshToken", "gmail.oauthRefreshToken", config);
        boolean oauth = !clientId.isBlank() && !clientSecret.isBlank() && !refreshToken.isBlank();
        if (!PasswordResetService.validEmail(address) || (!oauth && sendGridKey.isBlank() && password.isBlank())) {
            throw new PasswordResetService.ResetException(
                    "Email is not configured. Add Gmail OAuth credentials, a SendGrid API key, or Gmail sender credentials.");
        }
        if (oauth) return new Settings(address, "", Delivery.GMAIL_API, clientId, clientSecret, refreshToken);
        if (!sendGridKey.isBlank()) return new Settings(sendGridFrom.isBlank() ? address : sendGridFrom,
                sendGridKey, Delivery.SEND_GRID, "", "", "");
        return new Settings(address, password, Delivery.SMTP, "", "", "");
    }

    private static String setting(String environment, String alternateEnvironment, String key, Properties config) {
        String value = System.getenv(environment);
        if (value != null && !value.isBlank()) return value;
        value = System.getenv(alternateEnvironment);
        return value == null || value.isBlank() ? config.getProperty(key, "") : value;
    }

    static Properties smtpProperties() {
        Properties props = new Properties();
        props.setProperty("mail.smtp.host", "smtp.gmail.com");
        props.setProperty("mail.smtp.auth", "true");
        props.setProperty("mail.smtp.ssl.checkserveridentity", "true");
        props.setProperty("mail.smtp.connectiontimeout", "5000");
        props.setProperty("mail.smtp.timeout", "5000");
        props.setProperty("mail.smtp.writetimeout", "5000");
        return props;
    }

    static MimeMessage message(Session session, String sender, String recipient, String code) throws MessagingException {
        MimeMessage message = new MimeMessage(session);
        message.setFrom(new InternetAddress(sender, true));
        message.setRecipient(Message.RecipientType.TO, new InternetAddress(recipient, true));
        message.setSubject("Accounting System - password reset code", "UTF-8");
        message.setSentDate(new Date());
        message.setText("Your Accounting System password reset code is:\n\n" + code
                + "\n\nThis code expires in 10 minutes and can be used once."
                + "\nEnter it in the app where you requested the reset."
                + "\nIf you did not request this, ignore this email. Your password has not changed.\n", "UTF-8");
        message.saveChanges();
        return message;
    }

    @Override
    public void sendCode(String recipient, String code) throws PasswordResetService.ResetException {
        Settings settings = settings();
        switch (settings.delivery()) {
            case GMAIL_API -> sendWithGmailApi(settings, recipient, code);
            case SEND_GRID -> sendWithSendGrid(settings, recipient, code);
            case SMTP -> sendWithSmtp(settings, recipient, code);
        }
    }

    private void sendWithGmailApi(Settings settings, String recipient, String code)
            throws PasswordResetService.ResetException {
        HttpClient client = HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(5)).build();
        try {
            String tokenBody = "client_id=" + encode(settings.clientId())
                    + "&client_secret=" + encode(settings.clientSecret())
                    + "&refresh_token=" + encode(settings.refreshToken())
                    + "&grant_type=refresh_token";
            HttpResponse<String> tokenResponse = client.send(HttpRequest.newBuilder(
                            URI.create("https://oauth2.googleapis.com/token"))
                    .timeout(java.time.Duration.ofSeconds(10))
                    .header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(tokenBody))
                    .build(), HttpResponse.BodyHandlers.ofString());
            JsonObject tokenJson = ApiJson.GSON.fromJson(tokenResponse.body(), JsonObject.class);
            if (tokenResponse.statusCode() >= 300 || tokenJson == null || !tokenJson.has("access_token")) {
                throw new PasswordResetService.ResetException(
                        "Gmail OAuth rejected the refresh token. Reauthorize the Gmail sender and update the Railway variables.");
            }
            String accessToken = tokenJson.get("access_token").getAsString();
            String body = ApiJson.GSON.toJson(java.util.Map.of("raw", rawMessage(settings.address(), recipient, code)));
            HttpResponse<String> sendResponse = client.send(HttpRequest.newBuilder(
                            URI.create("https://gmail.googleapis.com/gmail/v1/users/me/messages/send"))
                    .timeout(java.time.Duration.ofSeconds(10))
                    .header("Authorization", "Bearer " + accessToken)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build(), HttpResponse.BodyHandlers.ofString());
            if (sendResponse.statusCode() >= 300) {
                throw new PasswordResetService.ResetException(
                        "Gmail rejected the reset message. Verify Gmail API access and the sender account.");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new PasswordResetService.ResetException("Could not send the email. The request was interrupted.");
        } catch (IOException | com.google.gson.JsonParseException exception) {
            throw new PasswordResetService.ResetException(
                    "Could not send the email through Gmail API. Check the OAuth configuration and try again.", exception);
        } catch (MessagingException exception) {
            throw new PasswordResetService.ResetException("Could not create the Gmail reset message.", exception);
        }
    }

    private static String rawMessage(String sender, String recipient, String code) throws MessagingException, IOException {
        Session session = Session.getInstance(new Properties());
        MimeMessage message = message(session, sender, recipient, code);
        try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            message.writeTo(output);
            return Base64.getUrlEncoder().withoutPadding().encodeToString(output.toByteArray());
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private void sendWithSendGrid(Settings settings, String recipient, String code)
            throws PasswordResetService.ResetException {
        try {
            String body = ApiJson.GSON.toJson(java.util.Map.of(
                    "from", java.util.Map.of("email", settings.address()),
                    "personalizations", java.util.List.of(java.util.Map.of(
                            "to", java.util.List.of(java.util.Map.of("email", recipient)))),
                    "subject", "Accounting System - password reset code",
                    "content", java.util.List.of(java.util.Map.of(
                            "type", "text/plain",
                            "value", "Your Accounting System password reset code is:\n\n" + code
                                    + "\n\nThis code expires in 10 minutes and can be used once."
                                    + "\nEnter it in the app where you requested the reset."
                                    + "\nIf you did not request this, ignore this email. Your password has not changed.\n"))));
            HttpResponse<String> response = HttpClient.newBuilder()
                    .connectTimeout(java.time.Duration.ofSeconds(5))
                    .build()
                    .send(HttpRequest.newBuilder(URI.create("https://api.sendgrid.com/v3/mail/send"))
                            .timeout(java.time.Duration.ofSeconds(10))
                            .header("Authorization", "Bearer " + settings.credential())
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString(body))
                            .build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 300) {
                throw new PasswordResetService.ResetException(
                        "The email provider rejected the reset message. Check the SendGrid API key and verified sender.");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new PasswordResetService.ResetException("Could not send the email. The request was interrupted.");
        } catch (IOException exception) {
            throw new PasswordResetService.ResetException(
                    "Could not send the email. Check the email provider connection and try again.", exception);
        }
    }

    private void sendWithSmtp(Settings settings, String recipient, String code)
            throws PasswordResetService.ResetException {
        MessagingException failure = null;
        for (int port : new int[]{465, 587}) {
            Properties properties = smtpProperties();
            properties.setProperty("mail.smtp.port", Integer.toString(port));
            properties.setProperty(port == 465 ? "mail.smtp.ssl.enable" : "mail.smtp.starttls.enable", "true");
            properties.setProperty(port == 587 ? "mail.smtp.starttls.required" : "mail.smtp.ssl.required", "true");
            Session session = Session.getInstance(properties);
            try (var transport = session.getTransport("smtp")) {
                MimeMessage message = message(session, settings.address(), recipient, code);
                transport.connect("smtp.gmail.com", port, settings.address(), settings.credential());
                transport.sendMessage(message, message.getAllRecipients());
                return;
            } catch (AuthenticationFailedException exception) {
                throw new PasswordResetService.ResetException(
                        "Gmail rejected the sender login. Check the Google App Password in mail.properties.", exception);
            } catch (MessagingException exception) {
                failure = exception;
            }
        }
        throw new PasswordResetService.ResetException(
                "Could not send the email. Check your internet connection and Gmail settings, then try again in a minute.", failure);
    }
}
