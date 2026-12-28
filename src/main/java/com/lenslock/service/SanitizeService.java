package com.lenslock.service;

import com.lenslock.forensics.Bytes;
import com.lenslock.forensics.JpegStructure;
import org.springframework.stereotype.Service;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.zip.CRC32;

/**
 * Removes metadata without touching the pixels. JPEG, PNG and WebP are rewritten at the container level,
 * so the compressed image data is copied byte-for-byte and there is no quality loss.
 */
@Service
public class SanitizeService {

    public record Options(boolean keepOrientation, boolean keepColorProfile) {}

    public record Result(byte[] bytes, String filename, String mimeType, boolean lossless, List<String> removed) {}

    private static final Set<String> PNG_KEEP = Set.of("IHDR", "PLTE", "IDAT", "IEND", "tRNS", "gAMA", "cHRM",
            "sRGB", "sBIT", "bKGD", "pHYs", "acTL", "fcTL", "fdAT");
    private static final Set<String> WEBP_KEEP = Set.of("VP8X", "VP8 ", "VP8L", "ALPH", "ANIM", "ANMF");

    public Result sanitize(String filename, byte[] in, Options opt) throws IOException {
        String format = Bytes.sniff(in);
        String name = "clean_" + (filename == null || filename.isBlank() ? "image" : filename.replaceAll("[\\\\/:*?\"<>|]", "_"));
        int orientation = opt.keepOrientation() ? orientation(in) : 1;
        List<String> removed = new ArrayList<>();
        return switch (format) {
            case "JPEG" -> new Result(jpeg(in, orientation, opt, removed), name, "image/jpeg", true, removed);
            case "PNG" -> new Result(png(in, orientation, opt, removed), name, "image/png", true, removed);
            case "WEBP" -> new Result(webp(in, orientation, opt, removed), name, "image/webp", true, removed);
            default -> {
                BufferedImage img = Bytes.decode(in, 0);
                if (img == null) {
                    throw new UnsupportedOperationException(format.equals("UNKNOWN")
                            ? "This file is not a supported image."
                            : format + " files can be analysed but not cleaned yet. Convert to JPEG or PNG first.");
                }
                removed.add("All metadata (pixels re-encoded as PNG)");
                yield new Result(Bytes.encode(img, "png"), name.replaceAll("\\.[^.]+$", "") + ".png", "image/png", false, removed);
            }
        };
    }

    // ---- JPEG ---------------------------------------------------------------------------------

    private byte[] jpeg(byte[] in, int orientation, Options opt, List<String> removed) {
        JpegStructure s = JpegStructure.parse(in, 0);
        int scan = s.scanStart < 0 ? s.end : s.scanStart;
        ByteArrayOutputStream head = new ByteArrayOutputStream();
        ByteArrayOutputStream rest = new ByteArrayOutputStream();

        for (JpegStructure.Segment seg : s.segments) {
            if (seg.offset() >= scan) break;
            int m = seg.marker();
            boolean app = m >= 0xE0 && m <= 0xEF;
            if (m == 0xE0 && Bytes.startsWith(in, seg.dataOffset(), "JFIF\0")) {
                if (seg.dataLength() > 14) {
                    // JFIF header with an embedded thumbnail: keep the header, drop the thumbnail.
                    head.write(0xFF);
                    head.write(0xE0);
                    head.write(0);
                    head.write(16);
                    head.write(in, seg.dataOffset(), 12);
                    head.write(0);
                    head.write(0);
                    removed.add("JFIF thumbnail (" + Bytes.humanSize(seg.dataLength() - 14) + ")");
                } else {
                    head.write(in, seg.offset(), seg.totalLength());
                }
            } else if (m == 0xE2 && Bytes.startsWith(in, seg.dataOffset(), "ICC_PROFILE\0") && opt.keepColorProfile()) {
                rest.write(in, seg.offset(), seg.totalLength());
            } else if (m == 0xEE && Bytes.startsWith(in, seg.dataOffset(), "Adobe")) {
                rest.write(in, seg.offset(), seg.totalLength()); // needed to decode CMYK / YCCK colours correctly
            } else if (app || m == 0xFE) {
                removed.add(describe(in, seg) + " (" + Bytes.humanSize(seg.totalLength()) + ")");
            } else {
                rest.write(in, seg.offset(), seg.totalLength());
            }
        }

        ByteArrayOutputStream out = new ByteArrayOutputStream(in.length);
        out.write(0xFF);
        out.write(0xD8);
        out.writeBytes(head.toByteArray());
        if (orientation > 1) {
            byte[] tiff = orientationTiff(orientation);
            out.write(0xFF);
            out.write(0xE1);
            out.write(0);
            out.write(2 + 6 + tiff.length);
            out.writeBytes("Exif\0\0".getBytes(StandardCharsets.ISO_8859_1));
            out.writeBytes(tiff);
        }
        out.writeBytes(rest.toByteArray());
        out.write(in, scan, s.end - scan);
        if (s.end < in.length) removed.add("Data after end of image (" + Bytes.humanSize(in.length - s.end) + ")");
        return out.toByteArray();
    }

    private static String describe(byte[] in, JpegStructure.Segment seg) {
        int d = seg.dataOffset();
        if (seg.marker() == 0xFE) return "Comment";
        if (Bytes.startsWith(in, d, "Exif\0")) return "EXIF block";
        if (Bytes.startsWith(in, d, "http://ns.adobe.com/xap/")) return "XMP packet";
        if (Bytes.startsWith(in, d, "http://ns.adobe.com/xmp/extension/")) return "Extended XMP";
        if (Bytes.startsWith(in, d, "Photoshop 3.0")) return "Photoshop / IPTC block";
        if (Bytes.startsWith(in, d, "ICC_PROFILE")) return "ICC colour profile";
        if (Bytes.startsWith(in, d, "MPF\0")) return "Multi-picture index";
        if (Bytes.startsWith(in, d, "JFXX")) return "JFIF extension thumbnail";
        if (seg.marker() == 0xEB) return "JUMBF / Content Credentials";
        return "APP" + (seg.marker() - 0xE0) + " vendor data";
    }

    /** Smallest valid TIFF: one IFD holding only the Orientation tag. */
    private static byte[] orientationTiff(int orientation) {
        return new byte[]{'M', 'M', 0, 42, 0, 0, 0, 8,
                0, 1,
                0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, (byte) orientation, 0, 0,
                0, 0, 0, 0};
    }

    // ---- PNG ----------------------------------------------------------------------------------

    private byte[] png(byte[] in, int orientation, Options opt, List<String> removed) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(in.length);
        out.write(in, 0, 8);
        int p = 8;
        boolean wroteExif = orientation <= 1;
        while (p + 12 <= in.length) {
            long len = Bytes.u32(in, p);
            String type = new String(in, p + 4, 4, StandardCharsets.ISO_8859_1);
            int total = (int) len + 12;
            if (p + total > in.length) break;
            if (type.equals("IDAT") && !wroteExif) {
                writePngChunk(out, "eXIf", orientationTiff(orientation));
                wroteExif = true;
            }
            if (PNG_KEEP.contains(type) || (type.equals("iCCP") && opt.keepColorProfile())) {
                out.write(in, p, total);
            } else {
                removed.add("PNG " + type + " chunk (" + Bytes.humanSize(len) + ")");
            }
            p += total;
            if (type.equals("IEND")) break;
        }
        if (p < in.length) removed.add("Data after end of image (" + Bytes.humanSize(in.length - p) + ")");
        return out.toByteArray();
    }

    private static void writePngChunk(ByteArrayOutputStream out, String type, byte[] data) {
        byte[] t = type.getBytes(StandardCharsets.ISO_8859_1);
        writeInt(out, data.length);
        out.writeBytes(t);
        out.writeBytes(data);
        CRC32 crc = new CRC32();
        crc.update(t);
        crc.update(data);
        writeInt(out, (int) crc.getValue());
    }

    private static void writeInt(ByteArrayOutputStream out, int v) {
        out.write(v >>> 24);
        out.write(v >>> 16);
        out.write(v >>> 8);
        out.write(v);
    }

    // ---- WebP ---------------------------------------------------------------------------------

    private byte[] webp(byte[] in, int orientation, Options opt, List<String> removed) {
        ByteArrayOutputStream body = new ByteArrayOutputStream(in.length);
        int end = (int) Math.min(in.length, Bytes.u32le(in, 4) + 8);
        int p = 12;
        boolean extended = false;
        while (p + 8 <= end) {
            String type = new String(in, p, 4, StandardCharsets.ISO_8859_1);
            int len = (int) Bytes.u32le(in, p + 4);
            int total = 8 + len + (len & 1);
            if (len < 0 || p + 8 + len > end) break;
            total = Math.min(total, end - p);
            if (type.equals("VP8X") && len >= 10) {
                extended = true;
                byte[] chunk = java.util.Arrays.copyOfRange(in, p, p + total);
                int flags = chunk[8] & 0xFF;
                flags &= ~0x04;                                  // XMP
                if (orientation <= 1) flags &= ~0x08;            // EXIF
                else flags |= 0x08;
                if (!opt.keepColorProfile()) flags &= ~0x20;     // ICC
                chunk[8] = (byte) flags;
                body.writeBytes(chunk);
            } else if (WEBP_KEEP.contains(type) || (type.equals("ICCP") && opt.keepColorProfile())) {
                body.write(in, p, total);
            } else {
                removed.add("WebP " + type.trim() + " chunk (" + Bytes.humanSize(len) + ")");
            }
            p += total;
        }
        if (extended && orientation > 1) {
            byte[] tiff = orientationTiff(orientation);
            body.writeBytes("EXIF".getBytes(StandardCharsets.ISO_8859_1));
            writeIntLe(body, tiff.length);
            body.writeBytes(tiff);
        }
        if (end < in.length) removed.add("Data after end of image (" + Bytes.humanSize(in.length - end) + ")");

        ByteArrayOutputStream out = new ByteArrayOutputStream(body.size() + 12);
        out.writeBytes("RIFF".getBytes(StandardCharsets.ISO_8859_1));
        writeIntLe(out, body.size() + 4);
        out.writeBytes("WEBP".getBytes(StandardCharsets.ISO_8859_1));
        out.writeBytes(body.toByteArray());
        return out.toByteArray();
    }

    private static void writeIntLe(ByteArrayOutputStream out, int v) {
        out.write(v);
        out.write(v >>> 8);
        out.write(v >>> 16);
        out.write(v >>> 24);
    }

    private static int orientation(byte[] in) {
        try {
            com.drew.metadata.Metadata md = com.drew.imaging.ImageMetadataReader.readMetadata(
                    new java.io.ByteArrayInputStream(in), in.length);
            Integer o = MetadataService.exifInt(md, 0x0112);
            return o != null && o >= 1 && o <= 8 ? o : 1;
        } catch (Exception e) {
            return 1;
        }
    }
}
