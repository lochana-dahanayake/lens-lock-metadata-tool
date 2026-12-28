package com.lenslock.forensics;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;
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
import java.util.Locale;
import java.util.Set;

/** Byte-level and image helpers shared by the forensic passes. */
public final class Bytes {
    private Bytes() {}

    /**
     * Decoded size limit; larger photos are still read when a smaller target size is asked for. Working on a photo takes
     * about 24 bytes per pixel, so a small server gets a lower limit instead of running out of memory.
     */
    public static final long MAX_PIXELS = Math.min(80_000_000L, Runtime.getRuntime().maxMemory() / 24);
    /** RAW formats built on TIFF, which only the file extension tells apart. */
    private static final Set<String> TIFF_RAW = Set.of("DNG", "CR2", "NEF", "NRW", "ARW", "SR2", "SRF", "PEF", "SRW",
            "IIQ", "ERF", "3FR", "FFF", "DCR", "KDC", "MEF", "MOS", "RWL", "GPR");
    private static final Set<String> OTHER_RAW = Set.of("CR3", "CRW", "RAF", "RW2", "ORF", "MRW", "X3F");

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

    /** Like {@link #sniff}, but names TIFF-based RAW files after their extension (NEF, ARW, DNG…). */
    public static String format(byte[] b, String filename) {
        String format = sniff(b);
        if (!format.equals("TIFF") || filename == null) return format;
        String ext = filename.substring(filename.lastIndexOf('.') + 1).toUpperCase(Locale.ROOT);
        return TIFF_RAW.contains(ext) ? ext : format;
    }

    public static boolean isRaw(String format) {
        return TIFF_RAW.contains(format) || OTHER_RAW.contains(format);
    }

    /** JPEG | PNG | WEBP | GIF | HEIC | AVIF | TIFF | BMP | PSD | JXL | JP2 | a RAW format | UNKNOWN */
    public static String sniff(byte[] b) {
        if (JpegStructure.isJpeg(b, 0)) return "JPEG";
        if (b.length > 8 && (b[0] & 0xFF) == 0x89 && startsWith(b, 1, "PNG")) return "PNG";
        if (startsWith(b, 0, "RIFF") && startsWith(b, 8, "WEBP")) return "WEBP";
        if (startsWith(b, 0, "GIF8")) return "GIF";
        if (startsWith(b, 4, "ftyp")) {
            String brand = b.length >= 12 ? new String(b, 8, 4, StandardCharsets.ISO_8859_1) : "";
            if (brand.startsWith("avif") || brand.startsWith("avis")) return "AVIF";
            if (brand.equals("crx ")) return "CR3";
            if (brand.matches("heic|heix|hevc|hevx|mif1|msf1|heim|heis")) {
                // "mif1" only says "image file"; the compatible brands say which codec.
                int boxEnd = (int) Math.min(Math.min(u32(b, 0), 128), b.length);
                return brand.equals("mif1") && indexOf(b, "avif", 12, boxEnd) >= 0 ? "AVIF" : "HEIC";
            }
        }
        if (startsWith(b, 0, "FUJIFILMCCD-RAW")) return "RAF";
        if (startsWith(b, 0, "IIU\0")) return "RW2";
        if (startsWith(b, 0, "IIRO") || startsWith(b, 0, "IIRS") || startsWith(b, 0, "MMOR")) return "ORF";
        if (startsWith(b, 6, "HEAPCCDR")) return "CRW";
        if (startsWith(b, 0, "\0MRM")) return "MRW";
        if (startsWith(b, 0, "FOVb")) return "X3F";
        if (startsWith(b, 0, "8BPS")) return "PSD";
        if (startsWith(b, 0, "ÿ\n") || startsWith(b, 4, "JXL ")) return "JXL";
        if (startsWith(b, 4, "jP  ")) return "JP2";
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
            case "PSD" -> "image/vnd.adobe.photoshop";
            case "JXL" -> "image/jxl";
            case "JP2" -> "image/jp2";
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
                ImageReadParam param = reader.getDefaultReadParam();
                int step = targetSide > 0 ? Math.max(1, Math.max(w, h) / (targetSide * 2)) : 1;
                // 108 and 200 megapixel phone photos fit once every second pixel is skipped.
                if (targetSide > 0) while ((long) w * h / ((long) step * step) > MAX_PIXELS) step++;
                if ((long) w * h / ((long) step * step) > MAX_PIXELS) return null;
                param.setSourceSubsampling(step, step, 0, 0);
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
        // Halve first: one bilinear step beyond 2x skips pixels and breaks up small text.
        while (w > nw * 2 && h > nh * 2) {
            w = (w + 1) / 2;
            h = (h + 1) / 2;
            src = draw(src, w, h);
        }
        return draw(src, nw, nh);
    }

    private static BufferedImage draw(BufferedImage src, int w, int h) {
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, w, h);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(src, 0, 0, w, h, null);
        g.dispose();
        return out;
    }

    /** Applies an EXIF orientation (1-8) so the picture is upright. */
    public static BufferedImage orient(BufferedImage src, int orientation) {
        if (orientation <= 1 || orientation > 8) return src;
        int w = src.getWidth(), h = src.getHeight();
        boolean swap = orientation >= 5;
        int[] in = src.getRGB(0, 0, w, h, null, 0, w);
        int nw = swap ? h : w, nh = swap ? w : h;
        int[] out = new int[in.length];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int nx = switch (orientation) {
                    case 2, 3 -> w - 1 - x;
                    case 4 -> x;
                    case 5, 8 -> y;
                    default -> h - 1 - y;
                };
                int ny = switch (orientation) {
                    case 2 -> y;
                    case 3, 4 -> h - 1 - y;
                    case 5, 6 -> x;
                    default -> w - 1 - x;
                };
                out[ny * nw + nx] = in[y * w + x];
            }
        }
        BufferedImage img = new BufferedImage(nw, nh, BufferedImage.TYPE_INT_RGB);
        img.setRGB(0, 0, nw, nh, out, 0, nw);
        return img;
    }

    public static byte[] encodeJpeg(BufferedImage rgb, float quality) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpg").next();
        try (MemoryCacheImageOutputStream stream = new MemoryCacheImageOutputStream(out)) {
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(quality);
            writer.setOutput(stream);
            writer.write(null, new IIOImage(rgb, null, null), param);
        } finally {
            writer.dispose();
        }
        return out.toByteArray();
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
