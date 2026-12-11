import javax.swing.*;
import java.awt.*;
import java.util.Arrays;
import java.util.concurrent.ExecutionException;

/** Network requests run off the event thread; all form and ledger refreshes run on it. */
final class SyncControls extends JPanel {
    private final AccountingEngine engine;
    private final Runnable refresh;
    private final JLabel status = new JLabel("Local - cloud not linked");
    private final JButton link = button("Link Cloud"), sync = button("Sync Now"), review = button("Review Conflicts");
    private final Timer timer;
    private boolean busy, reviewing;

    SyncControls(AccountingEngine engine, Runnable refresh) {
        super(new FlowLayout(FlowLayout.LEFT, 10, 6));
        this.engine = engine; this.refresh = refresh;
        setOpaque(false);
        status.setForeground(AccountingSystem.S300); status.setFont(AccountingSystem.font(Font.PLAIN, 12));
        for (JButton button : new JButton[]{link, sync, review}) {
            add(button);
        }
        add(status);
        link.addActionListener(e -> connect());
        sync.addActionListener(e -> runSync(true));
        review.addActionListener(e -> review());
        timer = new Timer(30_000, e -> { updateStatus(); if (isShowing() && !reviewing) runSync(false); });
        updateStatus();
    }
    @Override public void addNotify() { super.addNotify(); timer.start(); }
    @Override public void removeNotify() { timer.stop(); super.removeNotify(); }

    private static JButton button(String title) {
        JButton button = new AccountingSystem.Btn(title, AccountingSystem.S800, AccountingSystem.S700,
                AccountingSystem.S300, Color.WHITE, AccountingSystem.S700, 10);
        button.setFont(AccountingSystem.font(Font.PLAIN, 12));
        button.setBorder(new javax.swing.border.EmptyBorder(8, 12, 8, 12));
        return button;
    }

    void updateStatus() {
        SyncService service = engine.syncService();
        String message = service == null ? "Sign in to link your ledger" : service.status();
        status.setText(message.length() > 75 ? message.substring(0, 72) + "..." : message);
        status.setToolTipText(message);
        link.setText(service != null && service.connected() ? "Cloud Connected" : "Link / Sign In to Cloud");
        link.setEnabled(service != null && !service.connected() && !busy);
        sync.setEnabled(service != null && service.connected() && !busy);
        review.setVisible(service != null && !service.conflicts().isEmpty());
        review.setEnabled(!busy);
    }

    private void connect() {
        SyncService service = engine.syncService();
        if (service == null || busy) return;
        JTextField url = new JTextField(service.url(), 36);
        JPasswordField password = new JPasswordField(24);
        JCheckBox register = new JCheckBox("Create this account in the cloud");
        JPanel form = new JPanel(new GridLayout(0, 1, 4, 4));
        form.add(new JLabel("Account: " + service.owner));
        form.add(new JLabel("Backend HTTPS URL (without /health):")); form.add(url);
        form.add(new JLabel("Cloud password:")); form.add(password); form.add(register);
        form.add(new JLabel("Linking combines this account's local and cloud entries."));
        form.add(new JLabel("Separate copies of the same entry are not automatically deduplicated."));
        form.add(new JLabel("After linking, changes sync every 30 seconds while signed in to cloud."));
        if (JOptionPane.showConfirmDialog(this, form, "Link this ledger to cloud", JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) {
            password.setText(""); return;
        }
        char[] secret = password.getPassword(); password.setText("");
        String target = url.getText(); boolean create = register.isSelected();
        execute(service, true, () -> {
            try { service.connect(target, new String(secret), create); service.synchronize(); }
            finally { Arrays.fill(secret, '\0'); }
        });
    }

    private void runSync(boolean manual) {
        SyncService service = engine.syncService();
        if (busy || service == null || !service.connected()) return;
        execute(service, manual, service::synchronize);
    }

    private void execute(SyncService service, boolean manual, Runnable task) {
        busy = true; updateStatus(); status.setText("Connecting / syncing...");
        new SwingWorker<Void, Void>() {
            @Override protected Void doInBackground() { task.run(); return null; }
            @Override protected void done() {
                busy = false;
                if (engine.syncService() != service) { updateStatus(); return; }
                String failure = null;
                try { get(); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); failure = "Sync interrupted."; }
                catch (ExecutionException e) { failure = e.getCause().getMessage(); }
                engine.refreshAfterSync(service); refresh.run(); updateStatus();
                if (manual && failure != null) JOptionPane.showMessageDialog(SyncControls.this, failure, "Sync paused", JOptionPane.WARNING_MESSAGE);
                else if (manual && !service.conflicts().isEmpty()) review();
            }
        }.execute();
    }

    private void review() {
        SyncService service = engine.syncService();
        if (service == null || busy) return;
        reviewing = true;
        try {
            for (SyncService.Conflict conflict : service.conflicts()) {
                JTextArea details = new JTextArea("Both copies changed. Choose the version to retain.\n\nLOCAL\n"
                        + describe(conflict.local()) + "\n\nCLOUD\n" + describe(conflict.cloud()), 14, 55);
                details.setEditable(false); details.setLineWrap(true); details.setWrapStyleWord(true); details.setCaretPosition(0);
                int choice = JOptionPane.showOptionDialog(this, new JScrollPane(details), "Review ledger conflict",
                        JOptionPane.DEFAULT_OPTION, JOptionPane.WARNING_MESSAGE, null,
                        new String[]{"Keep Local", "Keep Cloud", "Decide Later"}, "Decide Later");
                if (choice < 0 || choice == 2) break;
                try { service.resolve(conflict, choice == 0); }
                catch (IllegalStateException e) { JOptionPane.showMessageDialog(this, e.getMessage()); break; }
            }
            engine.refreshAfterSync(service); refresh.run(); updateStatus();
        } finally { reviewing = false; }
        runSync(false);
    }
    private static String describe(SyncEntry entry) {
        Tx tx = entry.transaction();
        return (entry.deleted() ? "DELETED\n" : "Present\n") + tx.getDate() + " - " + tx.getDescription()
                + "\nDebit: " + tx.getDebit() + "\nCredit: " + tx.getCredit() + "\nAmount: " + tx.getAmount().toPlainString()
                + (tx.isAdjustment() ? "\nAdjusting entry" : "");
    }
}
