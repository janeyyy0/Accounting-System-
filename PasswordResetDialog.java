import java.awt.BorderLayout;
import java.awt.Dialog;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Window;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import javax.swing.*;
import javax.swing.border.EmptyBorder;

final class PasswordResetDialog extends JDialog {
    private final AccountingSystem.Field email;
    private final AccountingSystem.Field code = new AccountingSystem.Field("", "Six-digit email code", true);
    private final JPasswordField password = new JPasswordField();
    private final JPasswordField confirmation = new JPasswordField();
    private final JButton send = new JButton("Send code");
    private final JButton reset = new JButton("Reset password");
    private final JButton back = new JButton("Back to sign in");
    private final JLabel status = new JLabel(" ");

    PasswordResetDialog(Window owner, PasswordResetService service, String initialEmail, Runnable onSuccess) {
        super(owner, "Reset your password", Dialog.ModalityType.APPLICATION_MODAL);
        email = new AccountingSystem.Field(initialEmail, "Your registered email address", true);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        JPanel form = AccountingSystem.vbox();
        form.setBackground(AccountingSystem.WHITE);
        form.setBorder(new EmptyBorder(24, 28, 24, 28));
        AccountingSystem.put(form, AccountingSystem.label("Forgot your password?", Font.BOLD, 23, AccountingSystem.S900));
        form.add(Box.createVerticalStrut(10));
        AccountingSystem.put(form, new JLabel("<html>We will email a code to your registered address.<br>Codes expire in 10 minutes. Check Spam if needed.</html>"));
        form.add(Box.createVerticalStrut(20));
        AccountingSystem.put(form, AccountingSystem.labeled("Email", email));
        form.add(Box.createVerticalStrut(8));
        AccountingSystem.put(form, send);
        form.add(Box.createVerticalStrut(16));
        AccountingSystem.put(form, AccountingSystem.labeled("Verification code", code));
        form.add(Box.createVerticalStrut(12));
        for (JPasswordField field : new JPasswordField[]{password, confirmation}) {
            field.setFont(AccountingSystem.font(Font.PLAIN, 14));
            field.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(AccountingSystem.S300), new EmptyBorder(9, 12, 9, 12)));
        }
        AccountingSystem.put(form, AccountingSystem.labeled("New password (8-128 characters)", password));
        form.add(Box.createVerticalStrut(12));
        AccountingSystem.put(form, AccountingSystem.labeled("Confirm new password", confirmation));
        form.add(Box.createVerticalStrut(12));
        status.setPreferredSize(new Dimension(440, 65));
        status.setMaximumSize(new Dimension(440, 65));
        AccountingSystem.put(form, status);
        JPanel buttons = new JPanel(new BorderLayout(12, 0));
        buttons.setOpaque(false);
        buttons.add(back, BorderLayout.WEST);
        buttons.add(reset, BorderLayout.EAST);
        AccountingSystem.put(form, buttons);
        setContentPane(form);
        setSize(530, 640);
        setResizable(false);
        setLocationRelativeTo(owner);

        send.addActionListener(event -> {
            String address = email.getText();
            runTask(() -> { service.requestCode(address); return true; }, ignored -> {
                showStatus("A reset code has been sent to your registered email. Check your inbox and Spam. The code expires in 10 minutes.", false);
                code.requestFocusInWindow();
            });
        });
        reset.addActionListener(event -> {
            String address = email.getText();
            String enteredCode = code.getText();
            String newPassword = new String(password.getPassword());
            String repeated = new String(confirmation.getPassword());
            if (!newPassword.equals(repeated)) {
                showStatus("The new passwords do not match.", true);
                return;
            }
            runTask(() -> service.resetPassword(address, enteredCode, newPassword), success -> {
                if (success) {
                    password.setText("");
                    confirmation.setText("");
                    dispose();
                    onSuccess.run();
                } else {
                    showStatus("Invalid or expired code. After five incorrect attempts, request a new code.", true);
                }
            });
        });
        back.addActionListener(event -> dispose());
    }

    private void showStatus(String text, boolean error) {
        status.setForeground(error ? AccountingSystem.ROSE : AccountingSystem.S700);
        status.setText("<html><div style='width:325px'>" + text + "</div></html>");
    }

    private void busy(boolean busy) {
        for (JComponent component : new JComponent[]{email, code, password, confirmation, send, reset, back}) {
            component.setEnabled(!busy);
        }
        setDefaultCloseOperation(busy ? DO_NOTHING_ON_CLOSE : DISPOSE_ON_CLOSE);
    }

    private void runTask(Callable<Boolean> task, Consumer<Boolean> onSuccess) {
        busy(true);
        showStatus("Please wait...", false);
        new SwingWorker<Boolean, Void>() {
            @Override protected Boolean doInBackground() throws Exception { return task.call(); }
            @Override protected void done() {
                busy(false);
                try {
                    onSuccess.accept(get());
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    showStatus("The request was interrupted. Please try again.", true);
                } catch (ExecutionException exception) {
                    Throwable cause = exception.getCause();
                    showStatus(cause instanceof PasswordResetService.ResetException ? cause.getMessage()
                            : "The request could not be completed. Please try again.", true);
                }
            }
        }.execute();
    }
}
