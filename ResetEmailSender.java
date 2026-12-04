@FunctionalInterface
interface ResetEmailSender {
    void sendCode(String recipient, String code) throws PasswordResetService.ResetException;

    default void checkConfiguration() throws PasswordResetService.ResetException {}
}
