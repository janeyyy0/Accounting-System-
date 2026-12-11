import javax.swing.*;
import javax.swing.border.CompoundBorder;
import javax.swing.border.EmptyBorder;
import javax.swing.border.LineBorder;
import java.awt.*;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.event.HierarchyEvent;
import java.awt.geom.Path2D;
import java.util.Locale;

/** Password input with an accessible show/hide button inside its right edge. */
final class PasswordField extends JPasswordField {
    private final JToggleButton visibility;
    private final char maskedEcho;
    private final String fieldName;
    private final boolean rounded;

    PasswordField(String text, String name) {
        this(text, name, null);
    }

    PasswordField(String text, String name, Color focusColor) {
        super(text);
        rounded = focusColor != null;
        Color accent = rounded ? focusColor : AccountingSystem.BLUE;
        fieldName = name.toLowerCase(Locale.ROOT);
        maskedEcho = getEchoChar() == 0 ? '\u2022' : getEchoChar();
        setEchoChar(maskedEcho);
        setFont(AccountingSystem.font(Font.PLAIN, 14));
        setBackground(AccountingSystem.S50);
        setForeground(AccountingSystem.S800);
        setCaretColor(AccountingSystem.S800);
        // Reserve space so long passwords scroll before reaching the eye button.
        setBorder(new CompoundBorder(new LineBorder(AccountingSystem.S300, 1, true),
                new EmptyBorder(10, 13, 10, 46)));
        if (rounded) {
            setOpaque(false);
            setBackground(AccountingSystem.AUTH_BG);
            setBorder(AccountingSystem.authInputBorder(accent, false, 47));
        }
        addFocusListener(new FocusAdapter() {
            @Override public void focusGained(FocusEvent event) { updateBorder(true); }
            @Override public void focusLost(FocusEvent event) { updateBorder(false); }
            private void updateBorder(boolean focused) {
                if (rounded) {
                    setBackground(focused ? Color.WHITE : AccountingSystem.AUTH_BG);
                    setBorder(AccountingSystem.authInputBorder(accent, focused, 47));
                    return;
                }
                setBorder(new CompoundBorder(new LineBorder(focused ? accent : AccountingSystem.S300,
                        focused ? 2 : 1, true), new EmptyBorder(focused ? 9 : 10, focused ? 12 : 13,
                        focused ? 9 : 10, focused ? 45 : 46)));
            }
        });
        getAccessibleContext().setAccessibleName(name);
        setLayout(null);

        visibility = new JToggleButton(new EyeIcon(false)) {
            @Override protected void paintComponent(Graphics graphics) {
                Graphics2D g = (Graphics2D) graphics.create();
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                if (getModel().isRollover() && isEnabled()) {
                    g.setColor(rounded ? AccountingSystem.AUTH_TINT : AccountingSystem.S200);
                    g.fillRoundRect(0, 0, getWidth(), getHeight(), 8, 8);
                }
                if (hasFocus()) {
                    g.setColor(accent);
                    g.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 8, 8);
                }
                g.dispose();
                super.paintComponent(graphics);
            }
        };
        visibility.setSelectedIcon(new EyeIcon(true));
        visibility.setContentAreaFilled(false);
        visibility.setBorderPainted(false);
        visibility.setFocusPainted(false);
        visibility.setOpaque(false);
        visibility.setRolloverEnabled(true);
        visibility.setBorder(new EmptyBorder(3, 5, 3, 5));
        visibility.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        visibility.addActionListener(event -> {
            setEchoChar(visibility.isSelected() ? (char) 0 : maskedEcho);
            updateToggleLabel();
            requestFocusInWindow();
        });
        add(visibility);
        updateToggleLabel();
        addHierarchyListener(event -> {
            if ((event.getChangeFlags() & HierarchyEvent.SHOWING_CHANGED) != 0 && !isShowing()) {
                hidePassword();
            }
        });
    }

    void hidePassword() {
        visibility.setSelected(false);
        setEchoChar(maskedEcho);
        updateToggleLabel();
    }

    @Override protected void paintComponent(Graphics graphics) {
        if (rounded) AccountingSystem.paintInputBackground(this, graphics);
        super.paintComponent(graphics);
    }

    private void updateToggleLabel() {
        String action = (visibility.isSelected() ? "Hide " : "Show ") + fieldName;
        visibility.setToolTipText(action);
        visibility.getAccessibleContext().setAccessibleName(action);
    }

    @Override public void doLayout() {
        int height = Math.min(28, Math.max(0, getHeight() - 4));
        visibility.setBounds(Math.max(0, getWidth() - 39), (getHeight() - height) / 2, 30, height);
    }

    @Override public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        // Swing may call this before the child button is initialized.
        if (visibility != null) {
            visibility.setEnabled(enabled);
            if (!enabled) hidePassword();
        }
    }

    private static final class EyeIcon implements Icon {
        private final boolean crossed;

        EyeIcon(boolean crossed) { this.crossed = crossed; }
        @Override public int getIconWidth() { return 20; }
        @Override public int getIconHeight() { return 20; }

        @Override public void paintIcon(Component component, Graphics graphics, int x, int y) {
            Graphics2D g = (Graphics2D) graphics.create();
            g.translate(x, y);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(component.isEnabled() ? AccountingSystem.S600 : AccountingSystem.S300);
            g.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            Path2D eye = new Path2D.Double();
            eye.moveTo(1, 10);
            eye.curveTo(5, 3, 15, 3, 19, 10);
            eye.curveTo(15, 17, 5, 17, 1, 10);
            g.draw(eye);
            g.drawOval(7, 7, 6, 6);
            if (crossed) g.drawLine(3, 3, 17, 17);
            g.dispose();
        }
    }
}
