import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Date;
import java.util.Properties;

final class GmailEmailSender implements ResetEmailSender {
    private record Settings(String address, String password) {}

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
        if (!PasswordResetService.validEmail(address) || password.isBlank()) {
            throw new PasswordResetService.ResetException(
                    "Email is not configured. Add the sender's Gmail address and Google App Password to mail.properties.");
        }
        return new Settings(address, password);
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
        props.setProperty("mail.smtp.connectiontimeout", "15000");
        props.setProperty("mail.smtp.timeout", "15000");
        props.setProperty("mail.smtp.writetimeout", "15000");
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
        MessagingException failure = null;
        for (int port : new int[]{465, 587}) {
            Properties properties = smtpProperties();
            properties.setProperty("mail.smtp.port", Integer.toString(port));
            properties.setProperty(port == 465 ? "mail.smtp.ssl.enable" : "mail.smtp.starttls.enable", "true");
            properties.setProperty(port == 587 ? "mail.smtp.starttls.required" : "mail.smtp.ssl.required", "true");
            Session session = Session.getInstance(properties);
            try (var transport = session.getTransport("smtp")) {
                MimeMessage message = message(session, settings.address(), recipient, code);
                transport.connect("smtp.gmail.com", port, settings.address(), settings.password());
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
