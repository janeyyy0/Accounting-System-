import javax.imageio.ImageIO;
import javax.swing.ImageIcon;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;

/** Packages the existing logo into a Windows ICO containing several icon sizes. */
class BuildAppIcon {
    public static void main(String[] args) throws Exception {
        if (args.length != 2) throw new IllegalArgumentException("Usage: BuildAppIcon source.png output.ico");
        BufferedImage source = ImageIO.read(Path.of(args[0]).toFile());
        if (source == null) throw new IllegalArgumentException("Cannot read the source logo.");

        int[] sizes = {16, 24, 32, 48, 64, 128, 256};
        byte[][] images = new byte[sizes.length][];
        int directorySize = 6 + 16 * sizes.length;
        int totalSize = directorySize;
        for (int i = 0; i < sizes.length; i++) {
            int size = sizes[i];
            BufferedImage icon = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
            Graphics2D graphics = icon.createGraphics();
            try {
                Image scaled = new ImageIcon(source.getScaledInstance(size, size, Image.SCALE_SMOOTH)).getImage();
                graphics.drawImage(scaled, 0, 0, null);
            } finally {
                graphics.dispose();
            }
            ByteArrayOutputStream png = new ByteArrayOutputStream();
            if (!ImageIO.write(icon, "png", png)) throw new IllegalStateException("PNG encoder unavailable.");
            images[i] = png.toByteArray();
            totalSize += images[i].length;
        }

        ByteBuffer ico = ByteBuffer.allocate(totalSize).order(ByteOrder.LITTLE_ENDIAN);
        ico.putShort((short) 0).putShort((short) 1).putShort((short) sizes.length);
        int offset = directorySize;
        for (int i = 0; i < sizes.length; i++) {
            int dimension = sizes[i] == 256 ? 0 : sizes[i];
            ico.put((byte) dimension).put((byte) dimension).put((byte) 0).put((byte) 0);
            ico.putShort((short) 1).putShort((short) 32);
            ico.putInt(images[i].length).putInt(offset);
            offset += images[i].length;
        }
        for (byte[] png : images) ico.put(png);
        Path output = Path.of(args[1]);
        Files.createDirectories(output.toAbsolutePath().getParent());
        Files.write(output, ico.array());
        System.out.println("Windows app icon: " + output.toAbsolutePath());
    }
}
