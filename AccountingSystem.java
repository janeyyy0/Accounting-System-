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

    static Color c(int rgb) { return new Color(rgb); }
    static final Color BG = c(0xF3F4F6), S900 = c(0x0F172A), S800 = c(0x1E293B), S700 = c(0x334155),
            S600 = c(0x475569), S500 = c(0x64748B), S400 = c(0x94A3B8), S300 = c(0xCBD5E1),
            S200 = c(0xE2E8F0), S100 = c(0xF1F5F9), S50 = c(0xF8FAFC), WHITE = Color.WHITE,
            BLUE = c(0x2563EB), BLUE_D = c(0x1D4ED8), ROSE = c(0xE11D48);
    static final Color AUTH_BG = S50, AUTH_TINT = c(0xEFF6FF), AUTH_LINE = S300;
    static final int AUTH_INPUT_HEIGHT = 48, AUTH_INPUT_ARC = 24;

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

    static String money(BigDecimal v) { return "$" + String.format(Locale.US, "%,.2f", v); }
    static BigDecimal g(Map<String, BigDecimal> m, String k) { return m.getOrDefault(k, BigDecimal.ZERO); }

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
        final Color focusColor;
        final boolean rounded;
        Field(String text, String hint, boolean boxed) {
            this(text, hint, boxed, null);
        }
        Field(String text, String hint, boolean boxed, Color focusColor) {
            super(text); this.hint = hint; this.boxed = boxed;
            this.focusColor = focusColor == null ? BLUE : focusColor;
            rounded = boxed && focusColor != null;
            if (rounded) setOpaque(false);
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
            if (rounded) {
                setBackground(focus ? WHITE : AUTH_BG);
                setBorder(authInputBorder(focusColor, focus, 16));
                return;
            }
            setBackground(focus ? WHITE : S50);
            setBorder(new CompoundBorder(new LineBorder(focus ? focusColor : S300, focus ? 2 : 1, true),
                    new EmptyBorder(focus ? 9 : 10, focus ? 12 : 13, focus ? 9 : 10, focus ? 12 : 13)));
        }
        @Override protected void paintComponent(Graphics g) {
            if (rounded) paintInputBackground(this, g);
            super.paintComponent(g);
            if (hint != null && getText().isEmpty()) {
                g.setColor(S400); g.setFont(getFont());
                FontMetrics fm = g.getFontMetrics(); Insets in = getInsets();
                g.drawString(hint, in.left, (getHeight() + fm.getAscent() - fm.getDescent()) / 2);
            }
        }
    }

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

    private final AccountingEngine engine = new AccountingEngine();
    private SyncControls syncControls;
    CardLayout rootLayout;
    JPanel rootContainer;

    final List<Integer> txIds = new ArrayList<>(), adjIds = new ArrayList<>(), jKinds = new ArrayList<>();
    JLabel vAssets, vLiab, vEquity, vNet;
    DefaultTableModel txModel = model("ID", "Date", "Description", "Debit Account", "Credit Account", "Amount", "Action"),
            accModel = model("Code", "Account Name", "Type", "Normal Balance", "Financial Statement", "Current Balance"),
            jModel = model("Date", "Account Titles & Description", "Debit ($)", "Credit ($)"),
            adjModel = model("ID", "Date", "Description", "Debit Account", "Credit Account", "Amount", "Action");
    Pill countPill, adjCountPill, balBadge;
    JPanel ledgerLeft = vbox(), ledgerRight = vbox();
    Round bsLeft, bsRight;
    Field dateF, descF, amtF; JComboBox<String> debitBox, creditBox;
    JPanel alertWrap; Round alertBox; JLabel alertLbl; javax.swing.Timer alertTimer;

    Field adjDateF, adjDescF, adjAmtF; JComboBox<String> adjDebitBox, adjCreditBox;
    JPanel adjAlertWrap; Round adjAlertBox; JLabel adjAlertLbl; javax.swing.Timer adjAlertTimer;

    JComponent authPage() {
        JPanel wrap = new JPanel(new GridLayout(1, 2));
        wrap.setBackground(WHITE);

        JPanel left = new JPanel(new GridBagLayout());
        left.setBackground(S900);
        left.setBorder(new EmptyBorder(48, 48, 48, 48));
        JPanel lBox = vbox();
        JPanel brand = new JPanel(new FlowLayout(FlowLayout.LEFT, 12, 0));
        brand.setOpaque(false);
        JLabel icon = new JLabel(new AccountingLogo(38));
        icon.getAccessibleContext().setAccessibleName("Accounting System logo");
        brand.add(icon);
        brand.add(label("Accounting System", Font.BOLD, 20, WHITE));
        put(lBox, brand);
        lBox.add(Box.createVerticalStrut(36));
        put(lBox, label("Keep your books clear,", Font.BOLD, 32, WHITE));
        put(lBox, label("balanced and secure.", Font.BOLD, 32, WHITE));
        lBox.add(Box.createVerticalStrut(14));
        put(lBox, label("Record transactions, follow every dollar through the journal", Font.PLAIN, 14, S400));
        put(lBox, label("and ledger, and see your balance sheet update instantly.", Font.PLAIN, 14, S400));
        lBox.add(Box.createVerticalStrut(28));
        put(lBox, label("\u2713  Double-entry journal and general ledger", Font.PLAIN, 13, S300));
        lBox.add(Box.createVerticalStrut(8));
        put(lBox, label("\u2713  Live balance sheet and summary cards", Font.PLAIN, 13, S300));
        lBox.add(Box.createVerticalStrut(8));
        put(lBox, label("\u2713  Clean chart of accounts, ready to use", Font.PLAIN, 13, S300));
        left.add(lBox);

        JPanel right = new JPanel(new GridBagLayout());
        right.setBackground(S50);
        right.setBorder(new EmptyBorder(20, 20, 20, 20));
        Round card = new Round(WHITE, S200, 28);
        card.setLayout(new BoxLayout(card, BoxLayout.Y_AXIS));
        card.setBorder(new EmptyBorder(32, 32, 32, 32));

        final boolean[] isCreate = {false};
        Btn signInTab = authButton("Sign In", BLUE, BLUE_D, WHITE, 16);
        Btn createTab = authButton("Create Account", null, AUTH_TINT, S600, 16);
        Round switcher = new Round(S100, null, 20);
        switcher.setLayout(new GridLayout(1, 2, 4, 0));
        switcher.setBorder(new EmptyBorder(4, 4, 4, 4));

        JLabel titleLbl = label("Welcome back", Font.BOLD, 28, S900);
        JLabel subLbl = label("Sign in to open your accounting dashboard.", Font.PLAIN, 13, S500);
        Field emailF = new Field(engine.isOnline() ? "" : "admin@company.com", "you@company.com", true, BLUE);
        emailF.getAccessibleContext().setAccessibleName("Email address");
        PasswordField passF = new PasswordField(engine.isOnline() ? "" : "password123", "Password", BLUE);
        JLabel emailLabel = label("Email address", Font.BOLD, 12, S700);
        emailLabel.setLabelFor(emailF);
        JLabel passwordLabel = label("Password", Font.BOLD, 12, S700);
        passwordLabel.setLabelFor(passF);

        JTextArea msgLbl = new JTextArea();
        msgLbl.setEditable(false);
        msgLbl.setFocusable(false);
        msgLbl.setOpaque(false);
        msgLbl.setLineWrap(true);
        msgLbl.setWrapStyleWord(true);
        msgLbl.setFont(font(Font.PLAIN, 12));
        msgLbl.setForeground(ROSE);
        msgLbl.getAccessibleContext().setAccessibleName("Account status");
        Btn submitBtn = authButton("Sign In", BLUE, BLUE_D, WHITE, 24);
        submitBtn.setFont(font(Font.BOLD, 15));
        submitBtn.setBorder(new EmptyBorder(12, 16, 12, 16));
        Btn forgotBtn = authButton("Forgot password?", null, AUTH_TINT, BLUE, 8);
        forgotBtn.hoverFg = BLUE_D;
        forgotBtn.setFont(font(Font.PLAIN, 12));
        forgotBtn.setBorder(new EmptyBorder(2, 6, 2, 6));
        forgotBtn.addActionListener(e -> new PasswordResetDialog(
                SwingUtilities.getWindowAncestor(card), engine.passwordResetService(), emailF.getText(), () -> {
                    passF.setText("");
                    passF.hidePassword();
                    msgLbl.setForeground(c(0x047857));
                    msgLbl.setText("Password updated. You can now sign in.");
                }).setVisible(true));

        Runnable syncMode = () -> {
            passF.hidePassword();
            if (!isCreate[0]) {
                titleLbl.setText("Welcome back");
                subLbl.setText("Sign in to open your accounting dashboard.");
                submitBtn.setText("Sign In");
            } else {
                titleLbl.setText("Create an account");
                subLbl.setText("Register to start managing your ledger.");
                submitBtn.setText("Create Account");
            }
            signInTab.fill = isCreate[0] ? null : BLUE;
            createTab.fill = isCreate[0] ? BLUE : null;
            signInTab.hover = isCreate[0] ? AUTH_TINT : BLUE_D;
            createTab.hover = isCreate[0] ? BLUE_D : AUTH_TINT;
            signInTab.fg = isCreate[0] ? S600 : WHITE;
            createTab.fg = isCreate[0] ? WHITE : S600;
            signInTab.hoverFg = isCreate[0] ? BLUE_D : WHITE;
            createTab.hoverFg = isCreate[0] ? WHITE : BLUE_D;
            signInTab.setFont(font(isCreate[0] ? Font.PLAIN : Font.BOLD, 13));
            createTab.setFont(font(isCreate[0] ? Font.BOLD : Font.PLAIN, 13));
            msgLbl.setText("");
            msgLbl.setForeground(ROSE);
            forgotBtn.setVisible(!isCreate[0]);
            card.revalidate();
            switcher.repaint();
        };

        signInTab.addActionListener(e -> { isCreate[0] = false; syncMode.run(); });
        createTab.addActionListener(e -> { isCreate[0] = true; syncMode.run(); });

        ActionListener authAction = e -> {
            msgLbl.setForeground(ROSE);
            String email = emailF.getText().trim();
            String pass = new String(passF.getPassword());
            try {
                if (!isCreate[0]) {
                    if (!engine.signIn(email, pass)) {
                        msgLbl.setText("Invalid email or password.");
                        return;
                    }
                } else {
                    if (!engine.signUp(email, pass)) {
                        msgLbl.setText("Use a valid email and a password of 8–128 characters.");
                        return;
                    }
                }
                passF.setText("");
                passF.hidePassword();
                refresh();
                rootLayout.show(rootContainer, "APP");
            } catch (IllegalStateException exception) {
                msgLbl.setText(exception.getMessage());
            }
        };

        submitBtn.addActionListener(authAction);
        passF.addActionListener(authAction);
        emailF.addActionListener(e -> passF.requestFocusInWindow());

        switcher.add(signInTab);
        switcher.add(createTab);
        authRow(card, titleLbl, 36);
        card.add(Box.createVerticalStrut(6));
        authRow(card, subLbl, 20);
        card.add(Box.createVerticalStrut(24));
        authRow(card, switcher, 44);
        card.add(Box.createVerticalStrut(24));
        authRow(card, emailLabel, 18);
        card.add(Box.createVerticalStrut(8));
        authRow(card, emailF, AUTH_INPUT_HEIGHT);
        card.add(Box.createVerticalStrut(20));
        JPanel passwordHeading = new JPanel(new BorderLayout());
        passwordHeading.setOpaque(false);
        passwordHeading.add(passwordLabel, BorderLayout.WEST);
        passwordHeading.add(forgotBtn, BorderLayout.EAST);
        authRow(card, passwordHeading, 24);
        card.add(Box.createVerticalStrut(8));
        authRow(card, passF, AUTH_INPUT_HEIGHT);
        card.add(Box.createVerticalStrut(10));
        // Reserve room for feedback so switching modes and validation keep the layout steady.
        authRow(card, msgLbl, 36);
        card.add(Box.createVerticalStrut(10));
        authRow(card, submitBtn, 48);
        syncMode.run();

        right.add(card);
        wrap.add(left);
        wrap.add(right);
        return wrap;
    }

    private static void authRow(JPanel card, JComponent row, int height) {
        Dimension size = new Dimension(372, height);
        row.setPreferredSize(size);
        row.setMinimumSize(size);
        row.setMaximumSize(size);
        put(card, row);
    }

    static Border authInputBorder(Color accent, boolean focused, int rightInset) {
        return new AbstractBorder() {
            @Override public Insets getBorderInsets(Component component) { return new Insets(11, 16, 11, rightInset); }
            @Override public Insets getBorderInsets(Component component, Insets insets) {
                insets.set(11, 16, 11, rightInset);
                return insets;
            }
            @Override public void paintBorder(Component component, Graphics graphics, int x, int y, int width, int height) {
                Graphics2D g = (Graphics2D) graphics.create();
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setColor(focused ? accent : AUTH_LINE);
                g.setStroke(new BasicStroke(focused ? 2 : 1));
                g.drawRoundRect(x + 1, y + 1, width - 3, height - 3, AUTH_INPUT_ARC, AUTH_INPUT_ARC);
                g.dispose();
            }
        };
    }

    static void paintInputBackground(JComponent field, Graphics graphics) {
        Graphics2D g = (Graphics2D) graphics.create();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(field.getBackground());
        g.fillRoundRect(1, 1, field.getWidth() - 2, field.getHeight() - 2, AUTH_INPUT_ARC, AUTH_INPUT_ARC);
        g.dispose();
    }

    private static Btn authButton(String text, Color fill, Color hover, Color foreground, int arc) {
        Btn button = new Btn(text, fill, hover, foreground, foreground, null, arc) {
            @Override protected void paintComponent(Graphics graphics) {
                super.paintComponent(graphics);
                if (hasFocus()) {
                    Graphics2D g = (Graphics2D) graphics.create();
                    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                    g.setColor(fg);
                    g.setStroke(new BasicStroke(2));
                    g.drawRoundRect(3, 3, getWidth() - 7, getHeight() - 7, arc, arc);
                    g.dispose();
                }
            }
        };
        button.setFont(font(Font.BOLD, 14));
        return button;
    }

    JComponent build() {
        rootLayout = new CardLayout();
        rootContainer = new JPanel(rootLayout);

        JPanel appRoot = new JPanel(new BorderLayout());
        appRoot.setBackground(BG);
        appRoot.add(header(), BorderLayout.NORTH);

        JPanel cards = new JPanel(new GridLayout(1, 4, 16, 0)); cards.setOpaque(false);
        vAssets = card(cards, "Total Assets", "Cash + Accounts Rec.", c(0xECFDF5), c(0x059669), "$");
        vLiab = card(cards, "Total Liabilities", "Accounts Payable", c(0xFFFBEB), c(0xD97706), "\u2212");
        vEquity = card(cards, "Total Equity", "Capital + Earnings", c(0xEFF6FF), BLUE, "%");
        vNet = card(cards, "Net Income", "Revenue - Expenses", c(0xFAF5FF), c(0x9333EA), "\u25B2");

        String[] names = {"New Transaction", "Transactions", "Accounts", "General Journal", "Adjusting Entries", "General Ledger", "Balance Sheet"};
        JComponent[] pages = {formPage(), txPage(), accountsPage(), journalPage(), adjustmentsPage(), ledgerPage(), balancePage()};
        CardLayout cl = new CardLayout();
        Round content = new Round(WHITE, S200, 16); content.setLayout(cl); content.setBorder(new EmptyBorder(24, 28, 24, 28));
        Round tabBar = new Round(S200, S300, 16); tabBar.setLayout(new FlowLayout(FlowLayout.LEFT, 4, 0)); tabBar.setBorder(new EmptyBorder(6, 6, 6, 6));
        List<Btn> tabs = new ArrayList<>();
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            Btn b = new Btn(names[i], null, null, S600, S900, null, 10);
            b.tab = true; b.setBorder(new EmptyBorder(9, 14, 9, 14)); b.setFont(font(Font.PLAIN, 13));
            b.addActionListener(e -> {
                if (!perform(() -> engine.recordPageView(names[idx]))) return;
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
        appRoot.add(main, BorderLayout.CENTER);

        JPanel footer = new JPanel(new FlowLayout(FlowLayout.CENTER, 0, 8)); footer.setBackground(WHITE);
        footer.setBorder(new MatteBorder(1, 0, 0, 0, S200));
        footer.add(label("Accounting System \u00A9 2026 \u2022 Designed for Clean, Simple & Modern Financial Accounting", Font.PLAIN, 12, S500));
        appRoot.add(footer, BorderLayout.SOUTH);

        rootContainer.add(authPage(), "AUTH");
        rootContainer.add(appRoot, "APP");
        rootLayout.show(rootContainer, "AUTH");

        refresh();
        return rootContainer;
    }

    JComponent header() {
        JPanel h = new JPanel(new BorderLayout()); h.setBackground(S900); h.setBorder(new EmptyBorder(14, 24, 14, 24));
        JPanel left = new JPanel(new FlowLayout(FlowLayout.LEFT, 12, 0)); left.setOpaque(false);
        JLabel icon = new JLabel(new AccountingLogo(38));
        icon.getAccessibleContext().setAccessibleName("Accounting System logo"); left.add(icon);
        JPanel t = vbox(); put(t, label("Accounting System", Font.BOLD, 20, WHITE)); put(t, label("Financial Management & Ledger Dashboard", Font.PLAIN, 12, S400));
        left.add(t); h.add(left, BorderLayout.WEST);

        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 12, 0)); right.setOpaque(false);
        Round chip = new Round(S800, S700, 10); chip.setLayout(new GridBagLayout()); chip.setBorder(new EmptyBorder(7, 12, 7, 12));
        chip.add(label(LocalDate.now().toString(), Font.PLAIN, 12, S300)); right.add(chip);
        Btn logs = new Btn("Activity Logs", S800, S700, S300, WHITE, S700, 10);
        logs.setFont(font(Font.PLAIN, 12)); logs.setBorder(new EmptyBorder(8, 14, 8, 14));
        logs.addActionListener(e -> {
            if (perform(() -> engine.recordPageView("Activity Logs"))) {
                new ActivityLogDialog(SwingUtilities.getWindowAncestor(rootContainer), engine).setVisible(true);
            }
        });
        right.add(logs);
        Btn logout = new Btn("Sign Out", S800, S700, S300, WHITE, S700, 10);
        logout.setFont(font(Font.PLAIN, 12)); logout.setBorder(new EmptyBorder(8, 14, 8, 14));
        logout.addActionListener(e -> { if (perform(engine::signOut)) rootLayout.show(rootContainer, "AUTH"); });
        right.add(logout);
        h.add(right, BorderLayout.EAST);
        if (!engine.isOnline()) {
            syncControls = new SyncControls(engine, this::refresh);
            h.add(syncControls, BorderLayout.SOUTH);
        }
        return h;
    }

    private boolean perform(Runnable action) {
        try {
            action.run();
            return true;
        } catch (IllegalStateException exception) {
            JOptionPane.showMessageDialog(rootContainer, exception.getMessage(), "Action could not be completed", JOptionPane.ERROR_MESSAGE);
            return false;
        }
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
        String[] opts = AccountingEngine.ACCOUNTS.stream().map(a -> a.getName() + " [" + a.getType() + "]").toArray(String[]::new);
        debitBox = combo(opts, 0); creditBox = combo(opts, 4);
        amtF = new Field("", "0.00", false);
        Round amtBox = new Round(S50, S300, 10); amtBox.setLayout(new BorderLayout()); amtBox.setBorder(new EmptyBorder(0, 14, 0, 0));
        amtBox.add(label("$", Font.BOLD, 14, S400), BorderLayout.WEST); amtBox.add(amtF, BorderLayout.CENTER);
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

    void adjAlert(boolean ok, String msg) {
        adjAlertBox.fill = ok ? c(0xD1FAE5) : c(0xFEE2E2);
        adjAlertLbl.setForeground(ok ? c(0x065F46) : c(0xB91C1C));
        adjAlertLbl.setText((ok ? "\u2713  " : "\u2715  ") + msg);
        adjAlertWrap.setVisible(true); adjAlertWrap.revalidate(); adjAlertWrap.repaint();
        if (adjAlertTimer != null) adjAlertTimer.stop();
        if (ok) { adjAlertTimer = new javax.swing.Timer(3500, e -> adjAlertWrap.setVisible(false)); adjAlertTimer.setRepeats(false); adjAlertTimer.start(); }
    }

    void submit() {
        String date = dateF.getText().trim(), desc = descF.getText().trim();
        String d = AccountingEngine.ACCOUNTS.get(debitBox.getSelectedIndex()).getName();
        String cr = AccountingEngine.ACCOUNTS.get(creditBox.getSelectedIndex()).getName();
        String err = engine.recordTransaction(date, desc, d, cr, amtF.getText());
        if (err != null) {
            alert(false, err);
            return;
        }
        refresh();
        descF.setText("");
        amtF.setText("");
        alert(true, "Transaction added successfully! Dynamic records updated across all reports.");
    }

    void submitAdjustment() {
        String date = adjDateF.getText().trim(), desc = adjDescF.getText().trim();
        String d = AccountingEngine.ACCOUNTS.get(adjDebitBox.getSelectedIndex()).getName();
        String cr = AccountingEngine.ACCOUNTS.get(adjCreditBox.getSelectedIndex()).getName();
        String err = engine.recordAdjustment(date, desc, d, cr, adjAmtF.getText());
        if (err != null) {
            adjAlert(false, err);
            return;
        }
        refresh();
        adjDescF.setText("");
        adjAmtF.setText("");
        adjAlert(true, "Adjusting entry recorded! Ledgers, net income, and balance sheet updated.");
    }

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
                if (col == 6 && row >= 0 && row < txIds.size()) {
                    if (perform(() -> engine.deleteTransaction(txIds.get(row)))) refresh();
                }
            }
        });
        return tablePage(heading("Recorded Transactions", "History of all added accounting entries.", east), t);
    }

    static JComponent tablePage(JComponent head, JTable t) {
        JPanel p = new JPanel(new BorderLayout()); p.setOpaque(false);
        p.add(head, BorderLayout.NORTH); p.add(scroll(t, true), BorderLayout.CENTER); return p;
    }

    JComponent accountsPage() {
        JTable t = table(accModel, 42, 42, 13, 16, Set.of(5), Set.of(), 80, 260, 140, 140, 180, 160);
        TableColumnModel cm = t.getColumnModel();
        cm.getColumn(0).setCellRenderer(new Cell(SwingConstants.LEFT, mono(Font.BOLD, 12), S500, 16));
        cm.getColumn(1).setCellRenderer(new Cell(SwingConstants.LEFT, font(Font.PLAIN, 13), S900, 16));
        cm.getColumn(2).setCellRenderer(new PillCell(s -> typeColors(s), 6));
        cm.getColumn(3).setCellRenderer(new Cell(SwingConstants.LEFT, font(Font.PLAIN, 13), S500, 16));
        cm.getColumn(4).setCellRenderer(new Cell(SwingConstants.LEFT, font(Font.PLAIN, 13), S500, 16));
        cm.getColumn(5).setCellRenderer(new Cell(SwingConstants.RIGHT, font(Font.BOLD, 13), S800, 16, s -> s.startsWith("$-") ? c(0xE11D48) : S800));
        return tablePage(heading("Chart of Accounts", "List of standard accounting categories with current balances.", null), t);
    }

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

    JComponent adjustmentsPage() {
        JPanel split = new JPanel(new BorderLayout(0, 24));
        split.setOpaque(false);

        JPanel form = new JPanel(new GridLayout(2, 3, 14, 12));
        form.setOpaque(false);
        form.setBorder(new CompoundBorder(new LineBorder(S200, 1, true), new EmptyBorder(16, 18, 16, 18)));
        form.setBackground(WHITE);

        adjDateF = new Field(LocalDate.now().toString(), null, true);
        adjDescF = new Field("", "e.g. Supplies used, Accrued expense...", true);
        String[] opts = AccountingEngine.ACCOUNTS.stream().map(a -> a.getName() + " [" + a.getType() + "]").toArray(String[]::new);
        adjDebitBox = combo(opts, 6);
        adjCreditBox = combo(opts, 2);
        adjAmtF = new Field("", "0.00", false);
        Round amtBox = new Round(S50, S300, 10);
        amtBox.setLayout(new BorderLayout());
        amtBox.setBorder(new EmptyBorder(0, 14, 0, 0));
        amtBox.add(label("$", Font.BOLD, 14, S400), BorderLayout.WEST);
        amtBox.add(adjAmtF, BorderLayout.CENTER);
        adjAmtF.setBorder(new EmptyBorder(10, 8, 10, 12));

        Btn postAdj = new Btn("\u2713  Record Adjustment", BLUE, BLUE_D, WHITE, WHITE, null, 10);
        postAdj.setFont(font(Font.BOLD, 13));
        postAdj.setBorder(new EmptyBorder(10, 14, 10, 14));
        postAdj.addActionListener(e -> submitAdjustment());
        adjDescF.addActionListener(e -> submitAdjustment());
        adjAmtF.addActionListener(e -> submitAdjustment());

        form.add(labeled("Date (YYYY-MM-DD)", adjDateF));
        form.add(labeled("Debit Account", adjDebitBox));
        form.add(labeled("Credit Account", adjCreditBox));
        form.add(labeled("Description", adjDescF));
        form.add(labeled("Amount ($)", amtBox));

        JPanel btnWrap = new JPanel(new BorderLayout(0, 6));
        btnWrap.setOpaque(false);
        btnWrap.add(label("ACTION", Font.BOLD, 11, S700), BorderLayout.NORTH);
        btnWrap.add(postAdj, BorderLayout.CENTER);
        form.add(btnWrap);

        adjAlertBox = new Round(c(0xD1FAE5), null, 10);
        adjAlertBox.setLayout(new BorderLayout());
        adjAlertLbl = label("", Font.BOLD, 12, c(0x065F46));
        adjAlertLbl.setBorder(new EmptyBorder(10, 14, 10, 14));
        adjAlertBox.add(adjAlertLbl);
        adjAlertWrap = new JPanel(new BorderLayout());
        adjAlertWrap.setOpaque(false);
        adjAlertWrap.add(adjAlertBox);
        adjAlertWrap.setVisible(false);

        JPanel topArea = new JPanel(new BorderLayout(0, 10));
        topArea.setOpaque(false);
        topArea.add(form, BorderLayout.NORTH);
        topArea.add(adjAlertWrap, BorderLayout.CENTER);

        adjCountPill = new Pill("0 Adjustments", c(0xDBEAFE), c(0x1E40AF), null, 20, Font.BOLD, 12);
        JPanel east = new JPanel(new GridBagLayout()); east.setOpaque(false); east.add(adjCountPill);

        JTable t = table(adjModel, 40, 40, 13, 16, Set.of(5), Set.of(6), 60, 110, 260, 150, 150, 110, 80);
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
                t.setCursor(Cursor.getPredefinedCursor(col == 6 && row >= 0 && row < adjIds.size() ? Cursor.HAND_CURSOR : Cursor.DEFAULT_CURSOR));
            }
        });
        t.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                int col = t.columnAtPoint(e.getPoint()), row = t.rowAtPoint(e.getPoint());
                if (col == 6 && row >= 0 && row < adjIds.size()) {
                    if (perform(() -> engine.deleteTransaction(adjIds.get(row)))) refresh();
                }
            }
        });

        JPanel body = new JPanel(new BorderLayout(0, 14));
        body.setOpaque(false);
        body.add(topArea, BorderLayout.NORTH);
        body.add(scroll(t, true), BorderLayout.CENTER);

        JPanel page = new JPanel(new BorderLayout());
        page.setOpaque(false);
        page.add(heading("Adjusting Entries", "Record period-end adjustments and review posted adjusting entries.", east), BorderLayout.NORTH);
        page.add(body, BorderLayout.CENTER);
        return page;
    }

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

    JComponent ledgerCard(Account acc) {
        JPanel card = new JPanel(new BorderLayout()); card.setBackground(WHITE); card.setBorder(new LineBorder(S200, 1, true));
        JPanel hd = new JPanel(new BorderLayout()); hd.setBackground(S100); hd.setBorder(new CompoundBorder(new MatteBorder(0, 0, 1, 0, S200), new EmptyBorder(8, 16, 8, 16)));
        hd.add(label(acc.getName(), Font.BOLD, 14, S800), BorderLayout.WEST);
        JPanel e = new JPanel(new GridBagLayout()); e.setOpaque(false);
        e.add(new Pill(acc.getCode() + " (" + acc.getNormal() + ")", S200, S600, null, 6, Font.PLAIN, 11) {{ setFont(mono(Font.PLAIN, 11)); }});
        hd.add(e, BorderLayout.EAST); card.add(hd, BorderLayout.NORTH);

        DefaultTableModel m = model("Date", "Desc", "Debit", "Credit", "Bal");
        BigDecimal run = BigDecimal.ZERO;
        int n = 0;
        for (Tx t : engine.getChronologicalTransactions()) {
            boolean isDebit = t.getDebit().equals(acc.getName());
            boolean isCredit = t.getCredit().equals(acc.getName());
            if (!isDebit && !isCredit) continue;
            run = run.add(acc.signedDelta(isDebit, t.getAmount()));
            n++;
            m.addRow(new Object[]{
                    t.getDate(),
                    t.getDescription(),
                    isDebit ? money(t.getAmount()) : "-",
                    isCredit ? money(t.getAmount()) : "-",
                    money(run)
            });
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
        for (Account acc : AccountingEngine.ACCOUNTS) {
            if (acc.getType().equals("ASSET")) {
                BigDecimal v = g(bal, acc.getName());
                totalA = totalA.add(v);
                put(a, bsRow(acc.getName(), money(v)));
            }
        }
        bsLeft.add(a, BorderLayout.NORTH); bsLeft.add(total("Total Assets:", money(totalA)), BorderLayout.SOUTH);

        JPanel r = vbox(); put(r, bsSection("Liabilities", c(0xB45309)));
        for (Account acc : AccountingEngine.ACCOUNTS) {
            if (acc.getType().equals("LIABILITY")) {
                BigDecimal v = g(bal, acc.getName());
                totalL = totalL.add(v);
                put(r, bsRow(acc.getName(), money(v)));
            }
        }
        r.add(Box.createVerticalStrut(24)); put(r, bsSection("Owner's Equity", BLUE_D));
        BigDecimal net = engine.getNetIncome(bal), equity = net;
        for (Account acc : AccountingEngine.ACCOUNTS) {
            if (acc.getType().equals("EQUITY")) {
                BigDecimal value = g(bal, acc.getName());
                equity = equity.add(value);
                put(r, bsRow(acc.getName(), money(value)));
            }
        }
        put(r, bsRow("Net Income", money(net)));
        BigDecimal totalLE = totalL.add(equity);
        bsRight.add(r, BorderLayout.NORTH); bsRight.add(total("Total Liabilities & Equity:", money(totalLE)), BorderLayout.SOUTH);

        boolean ok = engine.isBalanced(totalA, totalLE);
        balBadge.setText(ok ? "\u2713  Balanced" : "\u26A0  Out of Balance");
        balBadge.fill = ok ? c(0xD1FAE5) : c(0xFFE4E6); balBadge.setForeground(ok ? c(0x065F46) : c(0x9F1239));
        balBadge.repaint(); bsLeft.revalidate(); bsRight.revalidate(); bsLeft.repaint(); bsRight.repaint();
    }

    void refresh() {
        if (syncControls != null) syncControls.updateStatus();
        Map<String, BigDecimal> bal = engine.calculateBalances();
        BigDecimal assets = engine.sumByType(bal, "ASSET");
        BigDecimal liab = engine.sumByType(bal, "LIABILITY");
        BigDecimal equity = engine.sumByType(bal, "EQUITY");
        BigDecimal net = engine.getNetIncome(bal);
        vAssets.setText(money(assets));
        vLiab.setText(money(liab));
        vEquity.setText(money(equity));
        vNet.setText(money(net));

        List<Tx> txs = engine.getTransactions();
        txModel.setRowCount(0); txIds.clear();
        countPill.setText(txs.size() + " Records");
        if (txs.isEmpty()) txModel.addRow(new Object[]{"", "", "No transactions recorded yet.", "", "", "", ""});
        for (Tx t : txs) {
            txIds.add(t.getId());
            txModel.addRow(new Object[]{"#" + t.getId(), t.getDate(), t.getDescription(), t.getDebit(), t.getCredit(), money(t.getAmount()), "Delete"});
        }

        accModel.setRowCount(0);
        for (Account acc : AccountingEngine.ACCOUNTS) {
            accModel.addRow(new Object[]{acc.getCode(), acc.getName(), acc.getType(), acc.getNormal(),
                    acc.getFinancialStatement(), money(g(bal, acc.getName()))});
        }

        jModel.setRowCount(0); jKinds.clear();
        if (txs.isEmpty()) { jModel.addRow(new Object[]{"", "Journal is empty.", "", ""}); jKinds.add(2); }
        for (Tx t : txs) {
            jModel.addRow(new Object[]{t.getDate(), t.getDebit(), money(t.getAmount()), "-"}); jKinds.add(0);
            jModel.addRow(new Object[]{"", t.getCredit(), "-", money(t.getAmount())}); jKinds.add(1);
            String tag = t.isAdjustment() ? " [Adjustment]" : "";
            jModel.addRow(new Object[]{"", "(" + t.getDescription() + ")" + tag, "", ""}); jKinds.add(2);
        }

        List<Tx> adjs = engine.getAdjustingEntries();
        adjModel.setRowCount(0); adjIds.clear();
        adjCountPill.setText(adjs.size() + (adjs.size() == 1 ? " Adjustment" : " Adjustments"));
        if (adjs.isEmpty()) adjModel.addRow(new Object[]{"", "", "No adjusting entries recorded yet.", "", "", "", ""});
        for (Tx t : adjs) {
            adjIds.add(t.getId());
            adjModel.addRow(new Object[]{"#" + t.getId(), t.getDate(), t.getDescription(), t.getDebit(), t.getCredit(), money(t.getAmount()), "Delete"});
        }

        ledgerLeft.removeAll(); ledgerRight.removeAll();
        for (int i = 0; i < AccountingEngine.ACCOUNTS.size(); i++) {
            JPanel col = i % 2 == 0 ? ledgerLeft : ledgerRight;
            if (i >= 2) col.add(Box.createVerticalStrut(24));
            put(col, ledgerCard(AccountingEngine.ACCOUNTS.get(i)));
        }
        ledgerLeft.revalidate(); ledgerRight.revalidate(); ledgerLeft.repaint(); ledgerRight.repaint();

        fillBalance(bal);
    }

    public static void main(String[] args) {
        System.setProperty("awt.useSystemAAFontSettings", "on");
        System.setProperty("swing.aatext", "true");
        SwingUtilities.invokeLater(() -> {
            JFrame f = new JFrame("Accounting System");
            f.setIconImages(AccountingLogo.windowIcons());
            AccountingSystem app = new AccountingSystem();
            f.setDefaultCloseOperation(JFrame.DO_NOTHING_ON_CLOSE);
            f.addWindowListener(new WindowAdapter() {
                @Override public void windowClosing(WindowEvent event) {
                    try {
                        app.engine.close();
                        f.dispose();
                        System.exit(0);
                    } catch (java.sql.SQLException exception) {
                        JOptionPane.showMessageDialog(f, "Could not save session activity. Please try closing again.",
                                "Unable to close", JOptionPane.ERROR_MESSAGE);
                    }
                }
            });
            f.setContentPane(app.build());
            f.setSize(1240, 900); f.setMinimumSize(new Dimension(960, 640));
            f.setLocationRelativeTo(null); f.setVisible(true);
        });
    }
}
