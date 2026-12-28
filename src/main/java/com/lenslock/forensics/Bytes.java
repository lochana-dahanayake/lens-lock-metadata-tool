package com.lenslock.forensics;

import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Iterator;

/** Byte-level and image helpers shared by the forensic passes. */
public final class Bytes {
    private Bytes() {}

    private static final long MAX_PIXELS = 80_000_000L;

    public static int u16(byte[] b, int o) {
        return ((b[o] & 0xFF) << 8) | (b[o + 1] & 0xFF);
    }

    public static long u32(byte[] b, int o) {
        return ((long) (b[o] & 0xFF) << 24) | ((b[o + 1] & 0xFF) << 16) | ((b[o + 2] & 0xFF) << 8) | (b[o + 3] & 0xFF);
    }

    public static long u32le(byte[] b, int o) {
        return ((long) (b[o + 3] & 0xFF) << 24) | ((b[o + 2] & 0xFF) << 16) | ((b[o + 1] & 0xFF) << 8) | (b[o] & 0xFF);
    }

    public static boolean startsWith(byte[] b, int off, String ascii) {
        if (off < 0 || off + ascii.length() > b.length) return false;
        for (int i = 0; i < ascii.length(); i++) {
            if ((b[off + i] & 0xFF) != ascii.charAt(i)) return false;
        }
        return true;
    }

    public static int indexOf(byte[] b, String ascii, int from, int to) {
        byte[] p = ascii.getBytes(StandardCharsets.ISO_8859_1);
        int stop = Math.min(to, b.length) - p.length;
        outer:
        for (int i = Math.max(0, from); i <= stop; i++) {
            for (int j = 0; j < p.length; j++) {
                if (b[i + j] != p[j]) continue outer;
            }
            return i;
        }
        return -1;
    }

    /** JPEG | PNG | WEBP | GIF | HEIC | AVIF | TIFF | BMP | UNKNOWN */
    public static String sniff(byte[] b) {
        if (JpegStructure.isJpeg(b, 0)) return "JPEG";
        if (b.length > 8 && (b[0] & 0xFF) == 0x89 && startsWith(b, 1, "PNG")) return "PNG";
        if (startsWith(b, 0, "RIFF") && startsWith(b, 8, "WEBP")) return "WEBP";
        if (startsWith(b, 0, "GIF8")) return "GIF";
        if (startsWith(b, 4, "ftyp")) {
            String brand = b.length >= 12 ? new String(b, 8, 4, StandardCharsets.ISO_8859_1) : "";
            if (brand.startsWith("avif") || brand.startsWith("avis")) return "AVIF";
            if (brand.matches("heic|heix|hevc|hevx|mif1|msf1|heim|heis")) return "HEIC";
        }
        if (startsWith(b, 0, "II*\0") || startsWith(b, 0, "MM\0*")) return "TIFF";
        if (startsWith(b, 0, "BM")) return "BMP";
        return "UNKNOWN";
    }

    public static String mime(String format) {
        return switch (format) {
            case "JPEG" -> "image/jpeg";
            case "PNG" -> "image/png";
            case "WEBP" -> "image/webp";
            case "GIF" -> "image/gif";
            case "HEIC" -> "image/heic";
            case "AVIF" -> "image/avif";
            case "TIFF" -> "image/tiff";
            case "BMP" -> "image/bmp";
            default -> "application/octet-stream";
        };
    }

    /** Runs of printable ASCII, for showing what unknown binary data contains. */
    public static String printableSample(byte[] b, int from, int to, int maxChars) {
        StringBuilder out = new StringBuilder();
        StringBuilder run = new StringBuilder();
        for (int i = from; i < to && out.length() < maxChars; i++) {
            int c = b[i] & 0xFF;
            if (c >= 32 && c < 127) {
                run.append((char) c);
            } else {
                if (run.length() >= 5) out.append(run).append('\n');
                run.setLength(0);
            }
        }
        if (run.length() >= 5) out.append(run);
        String s = out.toString().trim();
        return s.length() > maxChars ? s.substring(0, maxChars) + "…" : s;
    }

    /**
     * Decodes an image, subsampling so the longest side lands near targetSide (0 = full size).
     * Returns null when no decoder handles the format or the image is unreasonably large.
     */
    public static BufferedImage decode(byte[] data, int from, int length, int targetSide) {
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(data, from, length))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) return null;
            ImageReader reader = readers.next();
            try {
                reader.setInput(in, true, true);
                int w = reader.getWidth(0), h = reader.getHeight(0);
                if ((long) w * h > MAX_PIXELS) return null;
                ImageReadParam param = reader.getDefaultReadParam();
                if (targetSide > 0) {
                    int step = Math.max(1, Math.max(w, h) / (targetSide * 2));
                    param.setSourceSubsampling(step, step, 0, 0);
                }
                return reader.read(0, param);
            } finally {
                reader.dispose();
            }
        } catch (Exception | OutOfMemoryError e) {
            return null;
        }
    }

    public static BufferedImage decode(byte[] data, int targetSide) {
        return decode(data, 0, data.length, targetSide);
    }

    /** Flattens onto white and scales down so the longest side is at most maxSide (0 = keep size). */
    public static BufferedImage toRgb(BufferedImage src, int maxSide) {
        int w = src.getWidth(), h = src.getHeight();
        double f = maxSide > 0 ? Math.min(1.0, (double) maxSide / Math.max(w, h)) : 1.0;
        int nw = Math.max(1, (int) Math.round(w * f)), nh = Math.max(1, (int) Math.round(h * f));
        BufferedImage out = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, nw, nh);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(src, 0, 0, nw, nh, null);
        g.dispose();
        return out;
    }

    public static byte[] encode(BufferedImage img, String format) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (!ImageIO.write(img, format, out)) throw new IOException("No encoder for " + format);
        return out.toByteArray();
    }

    public static String jpegDataUrl(BufferedImage img, int maxSide) {
        try {
            return "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(encode(toRgb(img, maxSide), "jpg"));
        } catch (Exception e) {
            return null;
        }
    }

    public static String humanSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format("%.1f KB", bytes / 1024.0);
        return String.format("%.1f MB", bytes / (1024.0 * 1024));
    }
}
