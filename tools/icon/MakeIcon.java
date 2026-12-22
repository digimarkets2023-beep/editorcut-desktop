import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.*;
import java.util.*;
import javax.imageio.ImageIO;

/**
 * Draws the EditorCut Desktop icon (original artwork, no outside material) and writes every
 * format the installers need. Run from the project folder: java tools/icon/MakeIcon.java
 */
public class MakeIcon {
    static BufferedImage draw(int size) {
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.scale(size / 100.0, size / 100.0);
        // The brand shape: a square with cut corners.
        double m = 5, c = 20, e = 100 - m;
        Path2D tile = poly(m + c, m, e - c, m, e, m + c, e, e - c, e - c, e, m + c, e, m, e - c, m, m + c);
        g.setPaint(new GradientPaint(10, 5, new Color(0xFF7A4D), 90, 95, new Color(0xF0431F)));
        g.fill(tile);
        // A play sign cut in two: "play" for media, the cut for editing.
        Area play = new Area(poly(35, 24, 78, 50, 35, 76));
        Area cut = new Area(poly(29, 66.5, 73, 25.5, 79, 31.5, 35, 72.5));
        Area upper = new Area(play);
        upper.subtract(cut);
        g.setColor(Color.WHITE);
        g.fill(upper);
        g.dispose();
        return img;
    }

    static Path2D poly(double... p) {
        Path2D s = new Path2D.Double();
        s.moveTo(p[0], p[1]);
        for (int i = 2; i < p.length; i += 2) s.lineTo(p[i], p[i + 1]);
        s.closePath();
        return s;
    }

    static byte[] png(int size) throws IOException {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        ImageIO.write(draw(size), "png", o);
        return o.toByteArray();
    }

    public static void main(String[] a) throws IOException {
        Path out = Path.of("app/icons");
        Files.createDirectories(out);
        Files.write(out.resolve("editorcut.png"), png(512));
        Files.write(Path.of("app/src/desktopMain/resources/editorcut-icon.png"), png(256));

        int[] ico = {16, 24, 32, 48, 64, 128, 256};
        java.util.List<byte[]> pics = new ArrayList<>();
        int total = 6 + 16 * ico.length;
        for (int s : ico) { byte[] p = png(s); pics.add(p); total += p.length; }
        ByteBuffer b = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN);
        b.putShort((short) 0).putShort((short) 1).putShort((short) ico.length);
        int at = 6 + 16 * ico.length;
        for (int i = 0; i < ico.length; i++) {
            b.put((byte) ico[i]).put((byte) ico[i]).put((byte) 0).put((byte) 0).putShort((short) 1).putShort((short) 32);
            b.putInt(pics.get(i).length).putInt(at);
            at += pics.get(i).length;
        }
        for (byte[] p : pics) b.put(p);
        Files.write(out.resolve("editorcut.ico"), b.array());

        Map<String, Integer> icns = new LinkedHashMap<>();
        icns.put("ic11", 32); icns.put("ic12", 64); icns.put("ic07", 128); icns.put("ic08", 256); icns.put("ic09", 512); icns.put("ic10", 1024);
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        DataOutputStream d = new DataOutputStream(body);
        for (var en : icns.entrySet()) { byte[] p = png(en.getValue()); d.writeBytes(en.getKey()); d.writeInt(8 + p.length); d.write(p); }
        try (DataOutputStream f = new DataOutputStream(Files.newOutputStream(out.resolve("editorcut.icns")))) {
            f.writeBytes("icns"); f.writeInt(8 + body.size()); body.writeTo(f);
        }
    }
}
