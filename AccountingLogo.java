import javax.imageio.ImageIO;
import javax.swing.Icon;
import javax.swing.ImageIcon;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.stream.IntStream;

/** Packaged blue logo with transparent surroundings, drawn at the requested UI size. */
final class AccountingLogo implements Icon {
    private static final BufferedImage IMAGE = load();
    private final int size;
    private final Image scaledImage;

    AccountingLogo(int size) {
        this.size = size;
        // Average fine artwork when reducing the source to a small header icon.
        scaledImage = new ImageIcon(IMAGE.getScaledInstance(size, size, Image.SCALE_SMOOTH)).getImage();
    }
    @Override public int getIconWidth() { return size; }
    @Override public int getIconHeight() { return size; }

    static List<Image> windowIcons() {
        return IntStream.of(16, 24, 32, 48, 64, 128, 256)
                .mapToObj(size -> new AccountingLogo(size).scaledImage)
                .toList();
    }

    private static BufferedImage load() {
        try (InputStream source = AccountingLogo.class.getResourceAsStream("/branding/accounting-logo-blue.png")) {
            if (source == null) throw new IOException("Missing accounting logo resource");
            BufferedImage image = ImageIO.read(source);
            if (image == null) throw new IOException("Invalid accounting logo resource");
            return image;
        } catch (IOException exception) {
            throw new IllegalStateException("Could not load the accounting logo.", exception);
        }
    }

    @Override public void paintIcon(Component component, Graphics graphics, int x, int y) {
        Graphics2D g = (Graphics2D) graphics.create();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.drawImage(scaledImage, x, y, size, size, null);
        g.dispose();
    }
}
