import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.AddressException;
import java.security.SecureRandom;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.util.Locale;

final class PasswordResetService {
    static final long CODE_LIFETIME = Duration.ofMinutes(10).toMillis();
    static final long RESEND_DELAY = Duration.ofMinutes(1).toMillis();
    static final int MAX_ATTEMPTS = 5;
    private final DatabaseManager database;
    private final ResetEmailSender sender;
    private final Clock clock;
    private RemoteApi remote;
    private final SecureRandom random = new SecureRandom();

    static class ResetException extends Exception {
        ResetException(String message) { super(message); }
    }

    PasswordResetService(DatabaseManager database, ResetEmailSender sender) {
        this(database, sender, Clock.systemUTC());
    }

    PasswordResetService(RemoteApi remote) {
        this(null, null, Clock.systemUTC());
        this.remote = remote;
    }

    PasswordResetService(DatabaseManager database, ResetEmailSender sender, Clock clock) {
        this.database = database;
        this.sender = sender;
        this.clock = clock;
    }

    static boolean validEmail(String email) {
        if (email == null || email.isBlank() || email.contains("\r") || email.contains("\n")) return false;
        try {
            InternetAddress address = new InternetAddress(email, true);
            address.validate();
            return address.getPersonal() == null && !address.isGroup() && email.equals(address.getAddress());
        } catch (AddressException exception) {
            return false;
        }
    }

    private static String normalize(String email) throws ResetException {
        String normalized = email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
        if (!validEmail(normalized)) throw new ResetException("Enter the email address registered to your account.");
        return normalized;
    }

    void requestCode(String email) throws ResetException {
        email = normalize(email);
        if (remote != null) {
            try { remote.call("POST", "/auth/reset/request", java.util.Map.of("email", email)); return; }
            catch (IllegalStateException e) { throw new ResetException(e.getMessage()); }
        }
        try {
            if (!database.userExists(email)) {
                database.recordActivity(email, "Password reset request rejected", "Email is not registered (unverified requester).");
                throw new ResetException("This email isn't registered in the system. Go back to sign in and choose Create Account first.");
            }
            sender.checkConfiguration();
            String code = String.format(Locale.ROOT, "%06d", random.nextInt(1_000_000));
            String hash = Passwords.hash(code);
            if (!database.reservePasswordReset(email, hash, clock.millis())) {
                throw new ResetException("Please wait 60 seconds after your last request before sending another code.");
            }
            try {
                sender.sendCode(email, code);
            } catch (ResetException exception) {
                database.invalidatePasswordReset(email, hash);
                database.recordActivity(email, "Password reset email failed", "Could not send the verification email (unverified requester).");
                throw exception;
            }
        } catch (SQLException exception) {
            throw new ResetException("Could not save the reset request. Check that the database folder is writable and try again.");
        }
    }

    boolean resetPassword(String email, String code, String newPassword) throws ResetException {
        email = normalize(email);
        if (remote != null) {
            try { return remote.call("POST", "/auth/reset/complete", java.util.Map.of("email", email, "code", code, "password", newPassword)).getAsJsonObject().get("ok").getAsBoolean(); }
            catch (IllegalStateException e) { throw new ResetException(e.getMessage()); }
        }
        if (newPassword == null || newPassword.length() < 8 || newPassword.length() > 128) {
            throw new ResetException("Use a new password between 8 and 128 characters.");
        }
        if (code == null || !code.trim().matches("[0-9]{6}")) {
            throw new ResetException("Enter the six-digit code from your email.");
        }
        try {
            return database.completePasswordReset(email, code.trim(), newPassword, clock.millis());
        } catch (SQLException exception) {
            throw new ResetException("Could not update your password. Please try again.");
        }
    }
}
