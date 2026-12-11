import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutionException;

/** Read-only, paged history shared by everyone using this accounting database. */
final class ActivityLogDialog extends JDialog {
    private static final int PAGE_SIZE = 100;
    private final AccountingEngine engine;
    private final DefaultTableModel model = AccountingSystem.model("Time", "User", "Action", "Details");
    private final AccountingSystem.Field search = new AccountingSystem.Field("", "Search user, action or details", true);
    private final JButton find = button("Search"), refresh = button("Refresh");
    private final JButton newer = button("Newer"), older = button("Older");
    private final JLabel status = AccountingSystem.label("Loading activity...", Font.PLAIN, 12, AccountingSystem.S500);
    private final JTextArea details = new JTextArea(4, 1);
    private final JTable table;
    private final DateTimeFormatter time = DateTimeFormatter.ofPattern("yyyy-MM-dd hh:mm:ss a", java.util.Locale.ENGLISH)
            .withZone(ZoneId.systemDefault());
    private int offset;
    private String query = "";
    private boolean hasOlder;
    private List<ActivityLog> entries = List.of();

    ActivityLogDialog(Window owner, AccountingEngine engine) {
        super(owner, "Activity Logs", ModalityType.APPLICATION_MODAL);
        this.engine = engine;
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        JPanel body = new JPanel(new BorderLayout(0, 14));
        body.setBackground(AccountingSystem.BG);
        body.setBorder(new EmptyBorder(22, 24, 22, 24));

        JPanel top = new JPanel(new BorderLayout(0, 4));
        top.setOpaque(false);
        top.add(AccountingSystem.heading("Activity Logs",
                "All users of this database \u00B7 Newest first \u00B7 Times in " + ZoneId.systemDefault(), null), BorderLayout.NORTH);
        JPanel filters = new JPanel(new BorderLayout(10, 0));
        filters.setOpaque(false);
        search.getAccessibleContext().setAccessibleName("Search activity logs");
        filters.add(search, BorderLayout.CENTER);
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        actions.setOpaque(false);
        actions.add(find); actions.add(refresh);
        filters.add(actions, BorderLayout.EAST);
        top.add(filters, BorderLayout.CENTER);
        body.add(top, BorderLayout.NORTH);

        table = AccountingSystem.table(model, 40, 40, 13, 12, Set.of(), Set.of(), 165, 220, 190, 390);
        table.setFocusable(true);
        table.setRowSelectionAllowed(true);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.getTableHeader().setResizingAllowed(true);
        for (int col = 0; col < model.getColumnCount(); col++) {
            table.getColumnModel().getColumn(col).setCellRenderer(new AccountingSystem.Cell(
                    SwingConstants.LEFT, AccountingSystem.font(Font.PLAIN, 13), AccountingSystem.S700, 12) {
                @Override public Component getTableCellRendererComponent(JTable t, Object value, boolean selected,
                                                                          boolean focused, int row, int column) {
                    // User-entered descriptions are plain text, never Swing HTML.
                    putClientProperty("html.disable", Boolean.TRUE);
                    Component cell = super.getTableCellRendererComponent(t, value, selected, focused, row, column);
                    cell.setBackground(selected ? AccountingSystem.S100 : AccountingSystem.WHITE);
                    return cell;
                }
            });
        }
        table.getSelectionModel().addListSelectionListener(event -> {
            int row = table.getSelectedRow();
            if (!event.getValueIsAdjusting() && row >= 0 && row < entries.size()) {
                ActivityLog entry = entries.get(row);
                details.setText(time.format(entry.occurredAt()) + " | " + entry.user() + " | " + entry.action()
                        + "\n" + entry.details());
                details.setCaretPosition(0);
            }
        });
        body.add(AccountingSystem.scroll(table, true), BorderLayout.CENTER);

        JPanel bottom = new JPanel(new BorderLayout(0, 10));
        bottom.setOpaque(false);
        details.setEditable(false);
        details.setLineWrap(true); details.setWrapStyleWord(true);
        details.setFont(AccountingSystem.font(Font.PLAIN, 13));
        details.setForeground(AccountingSystem.S700);
        details.setBorder(new EmptyBorder(10, 12, 10, 12));
        details.getAccessibleContext().setAccessibleName("Selected activity details");
        details.setText("Select an activity to read its full details.");
        bottom.add(AccountingSystem.scroll(details, true), BorderLayout.CENTER);
        JPanel pagination = new JPanel(new BorderLayout());
        pagination.setOpaque(false);
        pagination.add(status, BorderLayout.CENTER);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        buttons.add(newer); buttons.add(older);
        JButton close = button("Close");
        close.addActionListener(event -> dispose());
        buttons.add(close);
        pagination.add(buttons, BorderLayout.EAST);
        bottom.add(pagination, BorderLayout.SOUTH);
        body.add(bottom, BorderLayout.SOUTH);

        find.addActionListener(event -> search());
        search.addActionListener(event -> search());
        refresh.addActionListener(event -> search());
        newer.addActionListener(event -> load(Math.max(0, offset - PAGE_SIZE)));
        older.addActionListener(event -> load(offset + PAGE_SIZE));
        getRootPane().registerKeyboardAction(event -> dispose(), KeyStroke.getKeyStroke("ESCAPE"),
                JComponent.WHEN_IN_FOCUSED_WINDOW);
        setContentPane(body);
        setMinimumSize(new Dimension(800, 480));
        setSize(1100, 650);
        setLocationRelativeTo(owner);
        load(0);
    }

    private static JButton button(String text) {
        AccountingSystem.Btn button = new AccountingSystem.Btn(text, AccountingSystem.WHITE, AccountingSystem.S100,
                AccountingSystem.S700, AccountingSystem.S900, AccountingSystem.S300, 10);
        button.setFont(AccountingSystem.font(Font.PLAIN, 13));
        button.setBorder(new EmptyBorder(10, 14, 10, 14));
        return button;
    }

    private void search() {
        query = search.getText().trim();
        load(0);
    }

    private void busy(boolean busy) {
        search.setEnabled(!busy); find.setEnabled(!busy); refresh.setEnabled(!busy);
        newer.setEnabled(!busy && offset > 0); older.setEnabled(!busy && hasOlder);
    }

    private void load(int requestedOffset) {
        busy(true);
        status.setForeground(AccountingSystem.S500);
        status.setText("Loading activity...");
        String requestedQuery = query;
        new SwingWorker<List<ActivityLog>, Void>() {
            @Override protected List<ActivityLog> doInBackground() {
                return engine.getActivityLogs(requestedQuery, PAGE_SIZE + 1, requestedOffset);
            }

            @Override protected void done() {
                if (!isDisplayable()) return;
                try {
                    List<ActivityLog> page = get();
                    offset = requestedOffset;
                    hasOlder = page.size() > PAGE_SIZE;
                    entries = List.copyOf(page.subList(0, Math.min(PAGE_SIZE, page.size())));
                    table.clearSelection();
                    model.setRowCount(0);
                    for (ActivityLog entry : entries) {
                        model.addRow(new Object[]{time.format(entry.occurredAt()), entry.user(), entry.action(), entry.details()});
                    }
                    status.setText(entries.isEmpty() ? (query.isEmpty() ? "No activity recorded yet." : "No matching activity.")
                            : "Showing " + (offset + 1) + "\u2013" + (offset + entries.size()) + " \u00B7 Newest first");
                    details.setText(entries.isEmpty() ? "Activity history is retained when demo data is reset."
                            : "Select an activity to read its full details.");
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    loadFailed("Loading was interrupted. Try Refresh.");
                } catch (ExecutionException exception) {
                    loadFailed("Could not load activity. Try Refresh.");
                } finally {
                    busy(false);
                }
            }
        }.execute();
    }

    private void loadFailed(String message) {
        // Do not leave results from an earlier query under a failed search.
        table.clearSelection();
        model.setRowCount(0);
        entries = List.of();
        offset = 0;
        hasOlder = false;
        details.setText("Refresh to try loading the activity history again.");
        status.setForeground(AccountingSystem.ROSE);
        status.setText(message);
    }
}
