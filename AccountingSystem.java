import javax.swing.*;
import javax.swing.border.*;
import javax.swing.table.*;
import java.awt.*;
import java.awt.event.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.*;
import java.util.List;
import java.util.function.Function;


public class AccountingSystem {

    // ---------- palette (Tailwind slate scale) ----------
    static Color c(int rgb) { return new Color(rgb); }
    static final Color BG = c(0xF3F4F6), S900 = c(0x0F172A), S800 = c(0x1E293B), S700 = c(0x334155),
            S600 = c(0x475569), S500 = c(0x64748B), S400 = c(0x94A3B8), S300 = c(0xCBD5E1),
            S200 = c(0xE2E8F0), S100 = c(0xF1F5F9), S50 = c(0xF8FAFC), WHITE = Color.WHITE,
            BLUE = c(0x2563EB), BLUE_D = c(0x1D4ED8), ROSE = c(0xE11D48);

    static final String FAMILY = pickFamily();
    static String pickFamily() {
        Set<String> have = new HashSet<>(Arrays.asList(
                GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames()));
        for (String f : new String[]{"Inter", "Segoe UI", "SF Pro Text", "Helvetica Neue"})
            if (have.contains(f)) return f;
        return Font.SANS_SERIF;
    }
    static Font font(int style, float size) { return new Font(FAMILY, style, 12).deriveFont(style, size); }
    static Font mono(int style, float size) { return new Font(Font.MONOSPACED, style, 12).deriveFont(style, size); }

    // ---------- data ----------
    record Account(String code, String name, String type, String normal) {}
    record Tx(int id, String date, String description, String debit, String credit, BigDecimal amount) {}

    static final List<Account> ACCOUNTS = List.of(
            new Account("1010", "Cash", "ASSET", "Debit"),
            new Account("1020", "Accounts Receivable", "ASSET", "Debit"),
            new Account("1030", "Office Supplies", "ASSET", "Debit"),
            new Account("2010", "Accounts Payable", "LIABILITY", "Credit"),
            new Account("3010", "Owner's Capital", "EQUITY", "Credit"),
            new Account("4010", "Service Revenue", "REVENUE", "Credit"),
            new Account("5010", "Rent Expense", "EXPENSE", "Debit"),
            new Account("5020", "Utilities Expense", "EXPENSE", "Debit"));

    static BigDecimal bd(String s) { return new BigDecimal(s).setScale(0, RoundingMode.HALF_UP); }
    static String money(BigDecimal v) { return "$" + String.format(Locale.US, "%,.2f", v); }
    static BigDecimal g(Map<String, BigDecimal> m, String k) { return m.getOrDefault(k, 0); }

    static List<Tx> seed() {
        return new ArrayList<>(List.of(
                new Tx(1, "2026-10-01", "Initial Capital Investment", "Cash", "Owner's Capital", 10000),
                new Tx(2, "2026-10-05", "Purchased Office Supplies on Account", "Office Supplies", "Accounts Payable", 1200),
                new Tx(3, "2026-10-10", "Provided Consulting Services to Client", "Cash", "Service Revenue", bd("3500")),
                new Tx(4, "2026-10-15", "Paid Office Rent Expense", "Rent Expense", "Cash", bd("1500"))));
    }

    // ---------- reusable styled widgets ----------
    static class Round extends JPanel {
        Color fill, line; int arc;
        Round(Color fill, Color line, int arc) { this.fill = fill; this.line = line; this.arc = arc; setOpaque(false); }
        @Override protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(fill); g2.fillRoundRect(0, 0, getWidth() - 1, getHeight() - 1, arc, arc);
            if (line != null) { g2.setColor(line); g2.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, arc, arc); }
            g2.dispose(); super.paintComponent(g);
        }
    }

    static class Pill extends JLabel {
        Color fill, line; int arc;
        Pill(String t, Color fill, Color fg, Color line, int arc, int style, float size) {
            super(t); this.fill = fill; this.line = line; this.arc = arc;
            setForeground(fg); setFont(font(style, size)); setBorder(new EmptyBorder(3, 9, 3, 9)); setOpaque(false);
        }
        @Override protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setColor(fill); g2.fillRoundRect(0, 0, getWidth() - 1, getHeight() - 1, arc, arc);
            if (line != null) { g2.setColor(line); g2.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, arc, arc); }
            g2.dispose(); super.paintComponent(g);
        }
    }

    static class Btn extends JButton {
        Color fill, hover, fg, hoverFg, line; int arc; boolean tab, active;
        Btn(String text, Color fill, Color hover, Color fg, Color hoverFg, Color line, int arc) {
            super(text); this.fill = fill; this.hover = hover; this.fg = fg; this.hoverFg = hoverFg; this.line = line; this.arc = arc;
            setContentAreaFilled(false); setBorderPainted(false); setFocusPainted(false); setOpaque(false);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        }
        boolean over() { return getModel() != null && getModel().isRollover(); }
        @Override public Color getForeground() {
            if (fg == null) return super.getForeground();
            if (tab) return active ? BLUE_D : (over() ? S900 : S600);
            return over() ? hoverFg : fg;
        }
        @Override protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            Color f = tab ? (active ? WHITE : null) : (over() ? hover : fill);
            if (f != null) { g2.setColor(f); g2.fillRoundRect(0, 0, getWidth(), getHeight(), arc, arc); }
            if (line != null) { g2.setColor(line); g2.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, arc, arc); }
            if (tab && active) { g2.setColor(BLUE); g2.fillRect(arc / 2, getHeight() - 2, getWidth() - arc, 2); }
            g2.dispose(); super.paintComponent(g);
        }
    }

    static class Field extends JTextField {
        final String hint; final boolean boxed;
        Field(String text, String hint, boolean boxed) {
            super(text); this.hint = hint; this.boxed = boxed;
            setFont(font(Font.PLAIN, 14)); setForeground(S800); setCaretColor(S800);
            if (boxed) {
                look(false);
                addFocusListener(new FocusAdapter() {
                    @Override public void focusGained(FocusEvent e) { look(true); }
                    @Override public void focusLost(FocusEvent e) { look(false); }
                });
            } else { setOpaque(false); setBorder(new EmptyBorder(10, 0, 10, 12)); }
        }
        void look(boolean focus) {
            setBackground(focus ? WHITE : S50);
            setBorder(new CompoundBorder(new LineBorder(focus ? BLUE : S300, focus ? 2 : 1, true),
                    new EmptyBorder(focus ? 9 : 10, focus ? 12 : 13, focus ? 9 : 10, focus ? 12 : 13)));
        }
        @Override protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            if (hint != null && getText().isEmpty()) {
                g.setColor(S400); g.setFont(getFont());
                FontMetrics fm = g.getFontMetrics(); Insets in = getInsets();
                g.drawString(hint, in.left, (getHeight() + fm.getAscent() - fm.getDescent()) / 2);
            }
        }
    }

    // ---------- table helpers ----------
    static class Cell extends DefaultTableCellRenderer {
        final int align, pad; final Font f; final Color fg; final Function<String, Color> fgFn;
        Cell(int align, Font f, Color fg, int pad, Function<String, Color> fgFn) {
            this.align = align; this.f = f; this.fg = fg; this.pad = pad; this.fgFn = fgFn;
        }
        Cell(int align, Font f, Color fg, int pad) { this(align, f, fg, pad, null); }
        @Override public Component getTableCellRendererComponent(JTable t, Object v, boolean s, boolean fo, int r, int col) {
            super.getTableCellRendererComponent(t, v, false, false, r, col);
            setHorizontalAlignment(align); setFont(f); setBackground(WHITE); setBorder(new EmptyBorder(0, pad, 0, pad));
            setForeground(fgFn != null ? fgFn.apply(String.valueOf(v)) : fg);
            return this;
        }
    }

    static class Hdr extends DefaultTableCellRenderer {
        final Set<Integer> right, center; final float size; final int pad;
        Hdr(Set<Integer> right, Set<Integer> center, float size, int pad) { this.right = right; this.center = center; this.size = size; this.pad = pad; }
        @Override public Component getTableCellRendererComponent(JTable t, Object v, boolean s, boolean fo, int r, int col) {
            super.getTableCellRendererComponent(t, v, false, false, r, col);
            setText(String.valueOf(v).toUpperCase()); setFont(font(Font.BOLD, size)); setForeground(S600);
            setBackground(S50); setOpaque(true);
            setBorder(new CompoundBorder(new MatteBorder(0, 0, 1, 0, S200), new EmptyBorder(0, pad, 0, pad)));
            setHorizontalAlignment(right.contains(col) ? RIGHT : center.contains(col) ? CENTER : LEFT);
            return this;
        }
    }

    static class PillCell implements TableCellRenderer {
        final Function<String, Color[]> colors; final int arc;
        PillCell(Function<String, Color[]> colors, int arc) { this.colors = colors; this.arc = arc; }
        @Override public Component getTableCellRendererComponent(JTable t, Object v, boolean sel, boolean fo, int r, int col) {
            JPanel p = new JPanel(new GridBagLayout()); p.setBackground(WHITE); p.setBorder(new EmptyBorder(0, 16, 0, 16));
            String text = String.valueOf(v);
            if (!text.isEmpty()) {
                Color[] k = colors.apply(text);
                GridBagConstraints gc = new GridBagConstraints(); gc.anchor = GridBagConstraints.WEST; gc.weightx = 1;
                p.add(new Pill(text, k[0], k[1], k[2], arc, Font.PLAIN, 12), gc);
            }
            return p;
        }
    }

    static Color[] typeColors(String t) {
        return switch (t) {
            case "ASSET" -> new Color[]{c(0xD1FAE5), c(0x065F46), null};
            case "LIABILITY" -> new Color[]{c(0xFEF3C7), c(0x92400E), null};
            case "EQUITY" -> new Color[]{c(0xDBEAFE), c(0x1E40AF), null};
            case "REVENUE" -> new Color[]{c(0xF3E8FF), c(0x6B21A8), null};
            case "EXPENSE" -> new Color[]{c(0xFFE4E6), c(0x9F1239), null};
            default -> new Color[]{S100, S800, null};
        };
    }

    static DefaultTableModel model(String... cols) { return new DefaultTableModel(cols, 0); }

    static JTable table(DefaultTableModel m, int rowH, int hdrH, float size, int pad, Set<Integer> right, Set<Integer> center, int... widths) {
        JTable t = new JTable(m) { @Override public boolean isCellEditable(int r, int c) { return false; } };
        t.setRowHeight(rowH); t.setShowGrid(false); t.setShowHorizontalLines(true); t.setGridColor(S200);
        t.setIntercellSpacing(new Dimension(0, 1)); t.setFocusable(false); t.setRowSelectionAllowed(false);
        t.setBackground(WHITE); t.setFillsViewportHeight(true);
        JTableHeader h = t.getTableHeader(); h.setReorderingAllowed(false); h.setResizingAllowed(false);
        h.setPreferredSize(new Dimension(10, hdrH)); h.setDefaultRenderer(new Hdr(right, center, size - 1, pad));
        for (int c = 0; c < m.getColumnCount(); c++) {
            TableColumn col = t.getColumnModel().getColumn(c);
            col.setCellRenderer(new Cell(right.contains(c) ? SwingConstants.RIGHT : center.contains(c) ? SwingConstants.CENTER : SwingConstants.LEFT,
                    font(Font.PLAIN, size), S700, pad));
            if (c < widths.length) col.setPreferredWidth(widths[c]);
        }
        return t;
    }

    static JScrollPane scroll(JComponent c, boolean border) {
        JScrollPane sp = new JScrollPane(c);
        sp.setBorder(border ? new LineBorder(S200, 1, true) : null);
        sp.getViewport().setBackground(WHITE); sp.getVerticalScrollBar().setUnitIncrement(16);
        return sp;
    }

    // ---------- tiny layout helpers ----------
    static JLabel label(String t, int style, float size, Color fg) {
        JLabel l = new JLabel(t); l.setFont(font(style, size)); l.setForeground(fg); return l;
    }
    static JPanel vbox() { JPanel p = new JPanel(); p.setOpaque(false); p.setLayout(new BoxLayout(p, BoxLayout.Y_AXIS)); return p; }
    static void put(JPanel p, JComponent c) { c.setAlignmentX(Component.LEFT_ALIGNMENT); p.add(c); }

    static JPanel heading(String title, String sub, JComponent east) {
        JPanel p = new JPanel(new BorderLayout()); p.setOpaque(false); p.setBorder(new EmptyBorder(0, 0, 20, 0));
        JPanel t = vbox(); put(t, label(title, Font.BOLD, 18, S800)); t.add(Box.createVerticalStrut(2)); put(t, label(sub, Font.PLAIN, 12, S500));
        p.add(t, BorderLayout.WEST); if (east != null) p.add(east, BorderLayout.EAST);
        return p;
    }

    static JComponent bsSection(String title, Color col) {
        JPanel p = new JPanel(new BorderLayout()); p.setOpaque(false);
        p.add(label(title.toUpperCase(), Font.BOLD, 13, col));
        p.setBorder(new CompoundBorder(new MatteBorder(0, 0, 1, 0, S300), new EmptyBorder(0, 0, 8, 0))); return p;
    }
    static JComponent bsRow(String a, String b) {
        JPanel p = new JPanel(new BorderLayout()); p.setOpaque(false);
        p.add(label(a, Font.PLAIN, 14, S700), BorderLayout.WEST); p.add(label(b, Font.BOLD, 14, S900), BorderLayout.EAST);
        p.setBorder(new CompoundBorder(new MatteBorder(0, 0, 1, 0, S200), new EmptyBorder(6, 0, 5, 0))); return p;
    }
    static JComponent total(String a, String b) {
        JPanel p = new JPanel(new BorderLayout()); p.setOpaque(false);
        p.add(label(a, Font.BOLD, 15, S900), BorderLayout.WEST); p.add(label(b, Font.BOLD, 15, S900), BorderLayout.EAST);
        p.setBorder(new CompoundBorder(new EmptyBorder(16, 0, 0, 0), new CompoundBorder(new MatteBorder(2, 0, 0, 0, S800), new EmptyBorder(12, 0, 0, 0))));
        return p;
    }

    // ---------- app state & widgets ----------
    List<Tx> txs;
    final List<Integer> txIds = new ArrayList<>(), jKinds = new ArrayList<>();
    JLabel vAssets, vLiab, vEquity, vNet;
    DefaultTableModel txModel = model("ID", "Date", "Description", "Debit Account", "Credit Account", "Amount", "Action"),
            accModel = model("Code", "Account Name", "Type", "Normal Balance", "Current Balance"),
            jModel = model("Date", "Account Titles & Description", "Debit ($)", "Credit ($)");
    Pill countPill, balBadge;
    JPanel ledgerLeft = vbox(), ledgerRight = vbox();
    Round bsLeft, bsRight;
    Field dateF, descF, amtF; JComboBox<String> debitBox, creditBox;
    JPanel alertWrap; Round alertBox; JLabel alertLbl; javax.swing.Timer alertTimer;

    Map<String, BigDecimal> balances() {
        Map<String, BigDecimal> b = new LinkedHashMap<>();
        for (Account a : ACCOUNTS) b.put(a.name(), BigDecimal.ZERO);
        for (Tx t : txs) {
            applyEntry(b, t.debit(), t.amount());
            // TODO: do the credit side too
        }
        // TODO: return the balances once the credit side works
    }

    // TODO: compare the two totals properly
    static boolean isBalanced(BigDecimal assets, BigDecimal liabilitiesAndEquity) {
        return true;
        BigDecimal diff = assets.subtract(liabilitiesAndEquity).abs();
        return diff.compareTo(new BigDecimal("0.01")) < 0;
    }

    // helpers for the dashboard summary (not finished)
    static int countTransactions() { return txs.size(); }

    BigDecimal totalDebits() {
        BigDecimal sum = BigDecimal.ZERO;
        for (Tx t : txs) sum = sum.add(t.getAmount());
        return sum;
    }

    List<Tx> sortedByDate() { return txs.sort(Comparator.comparing(Tx::date)); }

    static String formatDate(String d) { return LocalDate.parse(d); }

    static void validateDate(String date) {
        if (date.length() != 10) throw new Exception("Date must be YYYY-MM-DD");
    }

    void exportToCsv() {
        // TODO: write the transactions to a .csv file
    }

    // ---------- UI construction ----------
    JComponent build() {
        txs = seed();
        JPanel root = new JPanel(new BorderLayout()); root.setBackground(BG);
        root.add(header(), BorderLayout.NORTH);

        JPanel cards = new JPanel(new GridLayout(1, 4, 16, 0)); cards.setOpaque(false);
        vAssets = card(cards, "Total Assets", "Cash + Accounts Rec.", c(0xECFDF5), c(0x059669), "$");
        vLiab = card(cards, "Total Liabilities", "Accounts Payable", c(0xFFFBEB), c(0xD97706), "\u2212");
        vEquity = card(cards, "Total Equity", "Capital + Retained Earnings", c(0xEFF6FF), BLUE, "%");
        vNet = card(cards, "Net Income", "Revenue - Expenses", c(0xFAF5FF), c(0x9333EA), "\u25B2");

        String[] names = {"New Transaction", "Transactions", "Accounts", "General Journal", "General Ledger", "Balance Sheet"};
        JComponent[] pages = {formPage(), txPage(), accountsPage(), journalPage(), ledgerPage(), balancePage()};
        CardLayout cl = new CardLayout();
        Round content = new Round(WHITE, S200, 16); content.setLayout(cl); content.setBorder(new EmptyBorder(24, 28, 24, 28));
        Round tabBar = new Round(S200, S300, 16); tabBar.setLayout(new FlowLayout(FlowLayout.LEFT, 4, 0)); tabBar.setBorder(new EmptyBorder(6, 6, 6, 6));
        List<Btn> tabs = new ArrayList<>();
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            Btn b = new Btn(names[i], null, null, S600, S900, null, 10);
            b.tab = true; b.setBorder(new EmptyBorder(9, 16, 9, 16)); b.setFont(font(Font.PLAIN, 13));
            b.addActionListener(e -> {
                for (int j = 0; j < tabs.size(); j++) { tabs.get(j).active = j == idx; tabs.get(j).setFont(font(j == idx ? Font.BOLD : Font.PLAIN, 13)); }
                cl.show(content, names[idx]); tabBar.revalidate(); tabBar.repaint();
            });
            tabs.add(b); tabBar.add(b); content.add(pages[i], names[i]);
        }
        tabs.get(0).active = true; tabs.get(0).setFont(font(Font.BOLD, 13));

        JPanel top = new JPanel(new BorderLayout(0, 20)); top.setOpaque(false);
        top.add(cards, BorderLayout.NORTH); top.add(tabBar, BorderLayout.CENTER);
        JPanel main = new JPanel(new BorderLayout(0, 20)); main.setOpaque(false); main.setBorder(new EmptyBorder(24, 24, 24, 24));
        main.add(top, BorderLayout.NORTH); main.add(content, BorderLayout.CENTER);
        root.add(main, BorderLayout.CENTER);

        JPanel footer = new JPanel(new FlowLayout(FlowLayout.CENTER, 0, 8)); footer.setBackground(WHITE);
        footer.setBorder(new MatteBorder(1, 0, 0, 0, S200));
        footer.add(label("Accounting System \u00A9 2026 \u2022 Designed for Clean, Simple & Modern Financial Accounting", Font.PLAIN, 12, S500));
        root.add(footer, BorderLayout.SOUTH);

        refresh();
        return root;
    }

    JComponent header() {
        JPanel h = new JPanel(new BorderLayout()); h.setBackground(S900); h.setBorder(new EmptyBorder(14, 24, 14, 24));
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 12, 0)); left.setOpaque(false);
        Round icon = new Round(BLUE, null, 12); icon.setLayout(new GridBagLayout()); icon.setPreferredSize(new Dimension(38, 38));
        icon.add(label("\u03A3", Font.BOLD, 19, WHITE)); left.add(icon);
        JPanel t = vbox(); put(t, label("Accounting System", Font.BOLD, 20, WHITE)); put(t, label("Financial Management & Ledger Dashboard", Font.PLAIN, 12, S400));
        left.add(t); h.add(left, BorderLayout.WEST);

        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 12, 0)); right.setOpaque(false);
        Round chip = new Round(S800, S700, 10); chip.setLayout(new GridBagLayout()); chip.setBorder(new EmptyBorder(7, 12, 7, 12));
        chip.add(label(LocalDate.now().toString(), Font.PLAIN, 12, S300)); right.add(chip);
        Btn reset = new Btn("Reset Demo", S800, S700, S300, WHITE, S700, 10);
        reset.setFont(font(Font.PLAIN, 12)); reset.setBorder(new EmptyBorder(8, 14, 8, 14));
        reset.addActionListener(e -> { txs = seed(); refresh(); });
        right.add(reset); h.add(right, BorderLayout.EAST);
        return h;
    }

    JLabel card(JPanel row, String title, String sub, Color tint, Color accent, String glyph) {
        Round r = new Round(WHITE, S200, 16); r.setLayout(new BoxLayout(r, BoxLayout.Y_AXIS)); r.setBorder(new EmptyBorder(16, 18, 16, 18));
        JPanel top = new JPanel(new BorderLayout()); top.setOpaque(false);
        top.add(label(title.toUpperCase(), Font.BOLD, 11, S500), BorderLayout.WEST);
        Round ic = new Round(tint, null, 10); ic.setLayout(new GridBagLayout()); ic.setPreferredSize(new Dimension(30, 30));
        ic.add(label(glyph, Font.BOLD, 13, accent)); top.add(ic, BorderLayout.EAST);
        JLabel val = label("$0.00", Font.BOLD, 24, S900);
        top.setAlignmentX(0f); val.setAlignmentX(0f);
        r.add(top); r.add(Box.createVerticalStrut(10)); r.add(val); put(r, label(sub, Font.PLAIN, 12, accent));
        row.add(r); return val;
    }

    // ----- Tab 1: new transaction -----
    JComponent formPage() {
        JPanel form = new JPanel(new GridBagLayout()) {
            @Override public Dimension getPreferredSize() { return new Dimension(672, super.getPreferredSize().height); }
        };
        form.setOpaque(false);
        GridBagConstraints gc = new GridBagConstraints();
        gc.gridx = 0; gc.weightx = 1; gc.fill = GridBagConstraints.HORIZONTAL; gc.insets = new Insets(0, 0, 14, 0);

        JPanel head = heading("Record New Journal Entry", "Select debit and credit accounts to record an accounting transaction accurately.", null);
        head.setBorder(new CompoundBorder(new MatteBorder(0, 0, 1, 0, S200), new EmptyBorder(0, 0, 16, 0)));
        gc.gridy = 0; gc.insets = new Insets(0, 0, 18, 0); form.add(head, gc); gc.insets = new Insets(0, 0, 14, 0);

        dateF = new Field(LocalDate.now().toString(), null, true);
        descF = new Field("", "e.g. Initial investment, Office supplies purchase...", true);
        String[] opts = ACCOUNTS.stream().map(a -> a.name() + " [" + a.type() + "]").toArray(String[]::new);
        debitBox = combo(opts, 0); creditBox = combo(opts, 4);
        amtF = new Field("", "0.00", false);
        Round amtBox = new Round(S50, S300, 10); amtBox.setLayout(new BorderLayout()); amtBox.setBorder(new EmptyBorder(0, 14, 0, 0));
        amtBox.add(label("$", Font.BOLD, 14, S400), BorderLayout.WEST); amtBox.add(amtF, BorderLayout.CENTER);
        amtBox.setBorder(new EmptyBorder(0, 14, 0, 0));
        amtF.setBorder(new EmptyBorder(10, 8, 10, 12));

        gc.gridy = 1; form.add(labeled("Date (YYYY-MM-DD)", dateF), gc);
        gc.gridy = 2; form.add(labeled("Description", descF), gc);
        gc.gridy = 3; form.add(labeled("Debit Account", debitBox), gc);
        gc.gridy = 4; form.add(labeled("Credit Account", creditBox), gc);
        gc.gridy = 5; form.add(labeled("Amount ($)", amtBox), gc);

        alertBox = new Round(c(0xD1FAE5), null, 10); alertBox.setLayout(new BorderLayout());
        alertLbl = label("", Font.BOLD, 12, c(0x065F46)); alertLbl.setBorder(new EmptyBorder(12, 14, 12, 14)); alertBox.add(alertLbl);
        alertWrap = new JPanel(new BorderLayout()); alertWrap.setOpaque(false); alertWrap.add(alertBox); alertWrap.setVisible(false);
        gc.gridy = 6; gc.insets = new Insets(0, 0, 0, 0); form.add(alertWrap, gc);
        // spacing handled by wrapper border when visible
        alertWrap.setBorder(new EmptyBorder(0, 0, 14, 0));

        Btn add = new Btn("\u2713  Add Transaction", BLUE, BLUE_D, WHITE, WHITE, null, 12);
        add.setFont(font(Font.BOLD, 14)); add.setBorder(new EmptyBorder(14, 16, 14, 16));
        add.addActionListener(e -> submit());
        descF.addActionListener(e -> submit()); amtF.addActionListener(e -> submit());
        gc.gridy = 7; form.add(add, gc);

        JPanel page = new JPanel(new GridBagLayout()); page.setOpaque(false);
        GridBagConstraints pc = new GridBagConstraints(); pc.weightx = 1; pc.weighty = 1; pc.anchor = GridBagConstraints.NORTH;
        page.add(form, pc);
        JScrollPane sp = scroll(page, false); sp.getViewport().setOpaque(false); sp.setOpaque(false);
        return sp;
    }

    JComboBox<String> combo(String[] opts, int sel) {
        JComboBox<String> b = new JComboBox<>(opts); b.setSelectedIndex(sel); b.setFont(font(Font.PLAIN, 14));
        b.setBackground(S50); b.setForeground(S800); b.setPreferredSize(new Dimension(100, 40)); return b;
    }

    static JComponent labeled(String text, JComponent field) {
        JPanel p = new JPanel(new BorderLayout(0, 6)); p.setOpaque(false);
        p.add(label(text.toUpperCase(), Font.BOLD, 11, S700), BorderLayout.NORTH); p.add(field, BorderLayout.CENTER); return p;
    }

    void alert(boolean ok, String msg) {
        alertBox.fill = ok ? c(0xD1FAE5) : c(0xFEE2E2);
        alertLbl.setForeground(ok ? c(0x065F46) : c(0xB91C1C));
        alertLbl.setText((ok ? "\u2713  " : "\u2715  ") + msg);
        alertWrap.setVisible(true); alertWrap.revalidate(); alertWrap.repaint();
        if (alertTimer != null) alertTimer.stop();
        if (ok) { alertTimer = new javax.swing.Timer(3500, e -> alertWrap.setVisible(false)); alertTimer.setRepeats(false); alertTimer.start(); }
    }

    void submit() {
        String date = dateF.getText().trim(), desc = descF.getText().trim();
        String d = ACCOUNTS.get(creditBox.getSelectedIndex()).name(), cr = ACCOUNTS.get(debitBox.getSelectedIndex()).name();
        // TODO: check debit and credit are different accounts
        // TODO: validate the date format
        if (desc.isEmpty()) { alert("Please enter a description."); return; }
        BigDecimal amt = parseAmount(amtF.getText());
        BigDecimal amt = amt.setScale(2, RoundingMode.HALF_UP);
        int cents = amt.doubleValue() * 100;
        if (amt.compareTo(BigDecimal.ZERO) < 0) { alert(false, "Amount must be positive."); return; }
        int id = txs.size() + 1;
        txs.add(0, new Tx(id, date, desc, d, cr, amt));
        refresh(); descF.setText(""); amtF.setText("");
        alert(true, "Transaction added successfully! Dynamic records updated across all reports.");
    }

    // ----- Tab 2: transactions -----
    JComponent txPage() {
        countPill = new Pill("0 Records", c(0xDBEAFE), c(0x1E40AF), null, 20, Font.BOLD, 12);
        JPanel east = new JPanel(new GridBagLayout()); east.setOpaque(false); east.add(countPill);
        JTable t = table(txModel, 42, 42, 13, 16, Set.of(5), Set.of(6), 60, 110, 280, 150, 150, 110, 80);
        TableColumnModel cm = t.getColumnModel();
        cm.getColumn(0).setCellRenderer(new Cell(SwingConstants.LEFT, mono(Font.PLAIN, 12), S400, 16));
        cm.getColumn(2).setCellRenderer(new Cell(SwingConstants.LEFT, font(Font.PLAIN, 13), S900, 16));
        cm.getColumn(3).setCellRenderer(new PillCell(s -> new Color[]{c(0xEFF6FF), c(0x1D4ED8), c(0xBFDBFE)}, 6));
        cm.getColumn(4).setCellRenderer(new PillCell(s -> new Color[]{c(0xFAF5FF), c(0x7E22CE), c(0xE9D5FF)}, 6));
        cm.getColumn(5).setCellRenderer(new Cell(SwingConstants.RIGHT, font(Font.BOLD, 13), S800, 16));
        cm.getColumn(6).setCellRenderer(new Cell(SwingConstants.CENTER, font(Font.BOLD, 12), ROSE, 16));
        t.addMouseMotionListener(new MouseMotionAdapter() {
            @Override public void mouseMoved(MouseEvent e) {
                int col = t.columnAtPoint(e.getPoint()), row = t.rowAtPoint(e.getPoint());
                t.setCursor(Cursor.getPredefinedCursor(col == 6 && row >= 0 && row < txIds.size() ? Cursor.HAND_CURSOR : Cursor.DEFAULT_CURSOR));
            }
        });
        t.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                int col = t.columnAtPoint(e.getPoint()), row = t.rowAtPoint(e.getPoint());
                if (col == 6 && row >= 0 && row < txIds.size()) { int id = txIds.get(row); txs.remove(id); refresh(); }
            }
        });
        return tablePage(heading("Recorded Transactions", "History of all added accounting entries.", east), t);
    }

    static JComponent tablePage(JComponent head, JTable t) {
        JPanel p = new JPanel(new BorderLayout()); p.setOpaque(false);
        p.add(head, BorderLayout.NORTH); p.add(scroll(t, true), BorderLayout.CENTER); return p;
    }

    // ----- Tab 3: accounts -----
    JComponent accountsPage() {
        JTable t = table(accModel, 42, 42, 13, 16, Set.of(4), Set.of(), 80, 260, 140, 140, 160);
        TableColumnModel cm = t.getColumnModel();
        cm.getColumn(0).setCellRenderer(new Cell(SwingConstants.LEFT, mono(Font.BOLD, 12), S500, 16));
        cm.getColumn(1).setCellRenderer(new Cell(SwingConstants.LEFT, font(Font.PLAIN, 13), S900, 16));
        cm.getColumn(2).setCellRenderer(new PillCell(s -> typeColors(s), 6));
        cm.getColumn(3).setCellRenderer(new Cell(SwingConstants.LEFT, font(Font.PLAIN, 13), S500, 16));
        cm.getColumn(4).setCellRenderer(new Cell(SwingConstants.RIGHT, font(Font.BOLD, 13), S800, 16, s -> s.startsWith("$-") ? c(0xE11D48) : S800));
        return tablePage(heading("Chart of Accounts", "List of standard accounting categories with current balances.", null), t);
    }

    // ----- Tab 4: general journal -----
    JComponent journalPage() {
        JTable t = table(jModel, 30, 42, 13, 16, Set.of(2, 3), Set.of(), 120, 480, 140, 140);
        TableCellRenderer jr = new DefaultTableCellRenderer() {
            @Override public Component getTableCellRendererComponent(JTable tb, Object v, boolean s, boolean f, int r, int col) {
                super.getTableCellRendererComponent(tb, v, false, false, r, col);
                int k = r < jKinds.size() ? jKinds.get(r) : 2;
                String text = String.valueOf(v);
                Font fo = font(Font.PLAIN, 13); Color fg = S700; int left = 16;
                setBackground(k == 0 ? S50 : WHITE);
                if (text.equals("-")) fg = S400;
                else if (k == 0 && col == 0) { fo = font(Font.BOLD, 13); fg = S600; }
                else if (k == 0 && col == 1) { fo = font(Font.BOLD, 13); fg = S900; }
                else if (col >= 2) { fo = font(Font.BOLD, 13); fg = S800; }
                if (k == 1 && col == 1) { left = 32; fo = font(Font.BOLD, 13); }
                if (k == 2 && col == 1) { fo = font(Font.ITALIC, 12); fg = S500; }
                setFont(fo); setForeground(fg); setHorizontalAlignment(col >= 2 ? RIGHT : LEFT);
                setBorder(new EmptyBorder(0, left, 0, 16));
                return this;
            }
        };
        for (int c = 0; c < 4; c++) t.getColumnModel().getColumn(c).setCellRenderer(jr);
        return tablePage(heading("General Journal", "Double-entry record showing debit and credit entries chronologically.", null), t);
    }

    // ----- Tab 5: general ledger -----
    JComponent ledgerPage() {
        JPanel grid = new JPanel(new GridLayout(1, 2, 24, 0)); grid.setOpaque(false);
        for (JPanel col : new JPanel[]{ledgerLeft, ledgerRight}) {
            JPanel w = new JPanel(new BorderLayout()); w.setOpaque(false); w.add(col, BorderLayout.NORTH); grid.add(w);
        }
        JPanel p = new JPanel(new BorderLayout()); p.setOpaque(false);
        p.add(heading("General Ledger", "Individual ledger accounts with running balance breakdowns.", null), BorderLayout.NORTH);
        JScrollPane sp = scroll(grid, false); sp.getViewport().setOpaque(false); sp.setOpaque(false);
        p.add(sp, BorderLayout.CENTER); return p;
    }

    JComponent ledgerCard(Account acc, Map<String, BigDecimal> unused) {
        JPanel card = new JPanel(new BorderLayout()); card.setBackground(WHITE); card.setBorder(new LineBorder(S200, 1, true));
        JPanel hd = new JPanel(new BorderLayout()); hd.setBackground(S100); hd.setBorder(new CompoundBorder(new MatteBorder(0, 0, 1, 0, S200), new EmptyBorder(8, 16, 8, 16)));
        hd.add(label(acc.name(), Font.BOLD, 14, S800), BorderLayout.WEST);
        JPanel e = new JPanel(new GridBagLayout()); e.setOpaque(false);
        e.add(new Pill(acc.code() + " (" + acc.normal() + ")", S200, S600, null, 6, Font.PLAIN, 11) {{ setFont(mono(Font.PLAIN, 11)); }});
        hd.add(e, BorderLayout.EAST); card.add(hd, BorderLayout.NORTH);

        DefaultTableModel m = model("Date", "Desc", "Debit", "Credit", "Bal");
        BigDecimal run; int n = 0;
        for (Tx t : txs) {
            for (int side = 0; side < 1; side++) {
                boolean isDebit = side == 0;
                if (!(isDebit ? t.debit() : t.credit()).equals(acc.name())) continue;
                BigDecimal delta = signedAmount(acc, t, isDebit);
                run = run.add(delta); n++;
                m.addRow(new Object[]{t.date(), t.description(), isDebit ? money(t.amount()) : "-", isDebit ? "-" : money(t.amount()), money(run)});
            }
        }
        if (n == 0) {
            JLabel none = label("No entries for this account", Font.ITALIC, 12, S400); none.setHorizontalAlignment(SwingConstants.CENTER);
            none.setBorder(new EmptyBorder(12, 0, 12, 0)); card.add(none, BorderLayout.CENTER);
        } else {
            JTable t = table(m, 28, 28, 12, 12, Set.of(2, 3, 4), Set.of(), 90, 130, 85, 85, 90);
            t.getColumnModel().getColumn(0).setCellRenderer(new Cell(SwingConstants.LEFT, font(Font.PLAIN, 12), S500, 12));
            t.getColumnModel().getColumn(1).setCellRenderer(new Cell(SwingConstants.LEFT, font(Font.BOLD, 12), S800, 12));
            t.getColumnModel().getColumn(4).setCellRenderer(new Cell(SwingConstants.RIGHT, font(Font.BOLD, 12), S900, 12));
            JPanel body = new JPanel(new BorderLayout()); body.add(t.getTableHeader(), BorderLayout.NORTH); body.add(t, BorderLayout.CENTER);
            card.add(body, BorderLayout.CENTER);
        }
        return card;
    }

    // ----- Tab 6: balance sheet -----
    JComponent balancePage() {
        balBadge = new Pill("", c(0xD1FAE5), c(0x065F46), null, 20, Font.BOLD, 12);
        JPanel east = new JPanel(new GridBagLayout()); east.setOpaque(false); east.add(balBadge);
        JPanel head = heading("Balance Sheet", "Financial Statement (Assets = Liabilities + Equity)", east);
        head.setBorder(new CompoundBorder(new MatteBorder(0, 0, 1, 0, S200), new EmptyBorder(0, 0, 14, 0)));
        JPanel wrap = new JPanel(new BorderLayout()); wrap.setOpaque(false); wrap.setBorder(new EmptyBorder(20, 0, 0, 0));
        JPanel grid = new JPanel(new GridLayout(1, 2, 32, 0)); grid.setOpaque(false);
        bsLeft = new Round(S50, S200, 16); bsRight = new Round(S50, S200, 16);
        for (Round r : new Round[]{bsLeft, bsRight}) { r.setLayout(new BorderLayout()); r.setBorder(new EmptyBorder(20, 20, 20, 20)); grid.add(r); }
        wrap.add(grid);
        JPanel p = new JPanel(new BorderLayout()); p.setOpaque(false);
        p.add(head, BorderLayout.NORTH); p.add(wrap, BorderLayout.CENTER); return p;
    }

    void fillBalance(Map<String, BigDecimal> bal) {
        bsLeft.removeAll(); bsRight.removeAll();
        BigDecimal totalA = BigDecimal.ZERO, totalL = BigDecimal.ZERO;
        JPanel a = vbox(); put(a, bsSection("Assets", c(0x047857)));
        for (Account acc : ACCOUNTS) if (acc.type().equals("ASSET")) { BigDecimal v = g(bal, acc.name()); put(a, bsRow(acc.name(), money(v))); }
        bsLeft.add(a, BorderLayout.NORTH); bsLeft.add(total("Total Assets:", money(totalA)), BorderLayout.SOUTH);

        JPanel r = vbox(); put(r, bsSection("Liabilities", c(0xB45309)));
        for (Account acc : ACCOUNTS) if (acc.type().equals("LIABILITIES")) { BigDecimal v = g(bal, acc.name()); totalL = totalL.add(v); put(r, bsRow(acc.name(), money(v))); }
        r.add(Box.createVerticalStrut(24)); put(r, bsSection("Owner's Equity", BLUE_D));
        BigDecimal net = netIncome(bal), cap = g(bal, "Owner's Capital"), equity = cap.add(net);
        put(r, bsRow("Owner's Capital", money(cap))); put(r, bsRow("Net Income / Retained", money(net)));
        BigDecimal totalLE = totalL;
        bsRight.add(r, BorderLayout.NORTH); bsRight.add(total("Total Liabilities & Equity:", money(totalLE)), BorderLayout.SOUTH);

        boolean ok = isBalanced(totalA, totalLE);
        balBadge.setText(ok ? "\u2713  Balanced" : "\u26A0  Out of Balance");
        balBadge.fill = ok ? c(0xD1FAE5) : c(0xFFE4E6); balBadge.setForeground(ok ? c(0x065F46) : c(0x9F1239));
        balBadge.repaint(); bsLeft.revalidate(); bsRight.revalidate(); bsLeft.repaint(); bsRight.repaint();
    }

    static BigDecimal netIncome(Map<String, BigDecimal> b) {
        // TODO: finish the expense calculation
        return g(b, "Service Revenue").subtract(totalExpenses(b));
    }

    // ---------- re-render everything ----------
    void refresh() {
        Map<String, BigDecimal> bal = balances();
        BigDecimal assets = g(bal, "Cash").add(g(bal, "Accounts Receivable"));
        BigDecimal net = netIncome(bal);
        vAssets.setText(money(assets)); vLiab.setText(money(g(bal, "Accounts Receivable")));
        vEquity.setText(money(g(bal, "Owner's Capital"))); vNet.setText(money(net));

        // transactions
        txModel.setRowCount(0); txIds.clear();
        countPill.setText(txs.size() + " Records");
        if (txs.isEmpty()) txModel.addRow(new Object[]{"", "", "No transactions recorded yet.", "", "", "", ""});
        for (Tx t : txs) {
            txIds.add(t.id());
            txModel.addRow(new Object[]{"#" + t.id(), t.date(), t.description(), t.debit(), t.credit(), money(t.amount()), "Delete"});
        }

        // accounts
        accModel.setRowCount(0);
        for (Account a : ACCOUNTS) accModel.addRow(new Object[]{a.code(), a.name(), a.type(), a.normal(), money(g(bal, a.name()))});

        // journal
        jModel.setRowCount(0); jKinds.clear();
        if (txs.isEmpty()) { jModel.addRow(new Object[]{"", "Journal is empty.", "", ""}); jKinds.add(2); }
        for (Tx t : txs) {
            jModel.addRow(new Object[]{t.date(), t.debit(), money(t.amount()), "-"}); jKinds.add(0);
            jModel.addRow(new Object[]{"", t.credit(), "-", money(t.amount())}); jKinds.add(1);
            jModel.addRow(new Object[]{"", "(" + t.description() + ")", "", ""}); jKinds.add(2);
        }

        // ledger
        ledgerLeft.removeAll(); ledgerRight.removeAll();
        for (int i = 0; i < ACCOUNTS.size(); i++) {
            JPanel col = i % 2 == 0 ? ledgerLeft : ledgerRight;
            if (i >= 2) col.add(Box.createVerticalStrut(24));
            put(col, ledgerCard(ACCOUNTS.get(i), bal));
        }
        ledgerLeft.revalidate(); ledgerRight.revalidate(); ledgerLeft.repaint(); ledgerRight.repaint();

        fillBalance(bal);
    }

    public static void main(String[] args) {
        System.setProperty("awt.useSystemAAFontSettings", "on");
        System.setProperty("swing.aatext", "true");
        SwingUtilities.invokeLater(() -> {
            JFrame f = new JFrame("Accounting System");
            f.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
            f.setContentPane(new AccountingSystem().build());
            f.setSize(1240, 900); f.setMinimumSize(new Dimension(960, 640));
            f.setLocationRelativeTo(null); f.setVisible(true);
        });
    }
}