package com.lenslock.service;

import com.lenslock.forensics.Bytes;
import com.lenslock.forensics.JpegStructure;
import com.lenslock.model.AnalysisReport.HiddenItem;
import org.springframework.stereotype.Component;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.InflaterInputStream;

/**
 * Finds payloads a normal viewer never shows: data appended after the image ends, secondary images,
 * motion-photo videos, text chunks, AI generation prompts and provenance manifests.
 */
@Component
public class HiddenDataScanner {

    private static final int MAX_TEXT = 6000;

    public static final class Result {
        public final List<HiddenItem> items = new ArrayList<>();
        public String aiGenerator;
        public boolean c2pa;
        public boolean motionPhoto;
        public long trailingBytes;
    }

    public Result scan(byte[] b, String format, JpegStructure jpeg) {
        Result r = new Result();
        switch (format) {
            case "JPEG" -> scanJpeg(b, jpeg, r);
            case "PNG" -> scanPng(b, r);
            case "WEBP" -> {
                long riffEnd = Bytes.u32le(b, 4) + 8;
                if (riffEnd < b.length) scanTrailing(b, (int) riffEnd, r);
            }
            default -> { }
        }
        if (Bytes.indexOf(b, "trainedAlgorithmicMedia", 0, b.length) >= 0 && r.aiGenerator == null) {
            r.aiGenerator = "Declared AI-generated (IPTC digital source type)";
        }
        if (r.c2pa) {
            r.items.add(new HiddenItem("credentials", "Content Credentials (C2PA) manifest",
                    "A signed provenance record is embedded. It can name the tool or camera that produced the image, "
                            + "list edits, and say whether AI was involved.", 0, null, null));
        }
        return r;
    }

    private void scanJpeg(byte[] b, JpegStructure jpeg, Result r) {
        if (jpeg == null) return;
        for (JpegStructure.Segment s : jpeg.segments) {
            if (s.marker() == 0xFE && s.dataLength() > 0) {
                String text = new String(b, s.dataOffset(), s.dataLength(), StandardCharsets.UTF_8).trim();
                if (!text.isEmpty()) {
                    r.items.add(new HiddenItem("text", "JPEG comment", "Free-text comment segment stored in the file.",
                            s.dataLength(), null, clip(text)));
                }
            }
            if (s.marker() == 0xEB && Bytes.indexOf(b, "c2pa", s.dataOffset(), s.dataOffset() + s.dataLength()) >= 0) {
                r.c2pa = true;
            }
        }
        if (jpeg.end < b.length) scanTrailing(b, jpeg.end, r);
    }

    private void scanPng(byte[] b, Result r) {
        int p = 8;
        while (p + 12 <= b.length) {
            long len = Bytes.u32(b, p);
            String type = new String(b, p + 4, 4, StandardCharsets.ISO_8859_1);
            int data = p + 8;
            if (len < 0 || data + len + 4 > b.length) break;
            int n = (int) len;
            switch (type) {
                case "tEXt", "zTXt", "iTXt" -> readPngText(b, data, n, type, r);
                case "caBX" -> r.c2pa = true;
                default -> { }
            }
            p = data + n + 4;
            if (type.equals("IEND")) {
                if (p < b.length) scanTrailing(b, p, r);
                return;
            }
        }
    }

    private void readPngText(byte[] b, int off, int len, String type, Result r) {
        int nul = off;
        while (nul < off + len && b[nul] != 0) nul++;
        if (nul >= off + len) return;
        String keyword = new String(b, off, nul - off, StandardCharsets.ISO_8859_1);
        int p = nul + 1;
        int end = off + len;
        String text;
        try {
            if (type.equals("tEXt")) {
                text = new String(b, p, end - p, StandardCharsets.ISO_8859_1);
            } else if (type.equals("zTXt")) {
                text = inflate(b, p + 1, end - p - 1);
            } else {
                boolean compressed = b[p] == 1;
                p += 2;
                while (p < end && b[p] != 0) p++; // language tag
                p++;
                while (p < end && b[p] != 0) p++; // translated keyword
                p++;
                if (p > end) return;
                text = compressed ? inflate(b, p, end - p) : new String(b, p, end - p, StandardCharsets.UTF_8);
            }
        } catch (Exception e) {
            return;
        }
        text = text.trim();
        if (text.isEmpty() || keyword.startsWith("XML:com.adobe.xmp") || keyword.startsWith("Raw profile")) return;

        String generator = aiGenerator(keyword, text);
        if (generator != null) {
            if (r.aiGenerator == null) r.aiGenerator = generator;
            r.items.add(new HiddenItem("ai-prompt", "AI generation data (" + keyword + ")",
                    "The prompt and settings used to generate this image with " + generator + " are stored in the file.",
                    len, null, clip(text)));
        } else {
            r.items.add(new HiddenItem("text", "PNG text: " + keyword, "Text chunk stored alongside the pixels.",
                    len, null, clip(text)));
        }
    }

    private static String aiGenerator(String keyword, String text) {
        String k = keyword.toLowerCase(Locale.ROOT);
        String t = text.toLowerCase(Locale.ROOT);
        if (k.equals("parameters") && (t.contains("steps:") || t.contains("sampler"))) return "Stable Diffusion (AUTOMATIC1111 / Forge)";
        if (k.equals("workflow") || (k.equals("prompt") && t.startsWith("{"))) return "ComfyUI";
        if (k.equals("invokeai_metadata") || k.equals("sd-metadata") || k.equals("dream")) return "InvokeAI";
        if (k.equals("comment") && t.contains("\"sampler\"") && t.contains("\"steps\"")) return "NovelAI";
        if (k.equals("software") && t.contains("novelai")) return "NovelAI";
        return null;
    }

    /** Classifies whatever sits after the point where the image officially ends. */
    private void scanTrailing(byte[] b, int start, Result r) {
        int n = b.length;
        int p = start;
        int images = 0;
        while (p < n) {
            while (p < n && b[p] == 0) p++;
            int remaining = n - p;
            if (remaining < 8) break;
            r.trailingBytes += remaining;

            if (JpegStructure.isJpeg(b, p)) {
                JpegStructure e = JpegStructure.parse(b, p);
                int len = e.end - p;
                images++;
                BufferedImage img = Bytes.decode(b, p, len, 360);
                r.items.add(new HiddenItem("image", "Embedded secondary image #" + images,
                        (e.width > 0 ? e.width + " × " + e.height + " px. " : "")
                                + "A second picture stored after the main one. Phones use this for depth maps, HDR gain "
                                + "maps and full-size previews; it can also be an unedited original.",
                        len, img == null ? null : Bytes.jpegDataUrl(img, 360), null));
                r.trailingBytes -= remaining - len;
                p = e.end;
                continue;
            }
            int ftyp = Bytes.indexOf(b, "ftyp", p, n);
            if (ftyp >= p + 4) {
                int videoStart = ftyp - 4;
                r.motionPhoto = true;
                r.items.add(new HiddenItem("video", "Embedded video (motion / live photo)",
                        "A video clip, usually with audio, is hidden inside this still image. It records the moments "
                                + "around the shot and survives most ways of sharing the file as a document.",
                        n - videoStart, null, null));
                break;
            }
            String kind = Bytes.startsWith(b, p, "PK\u0003\u0004") ? "ZIP archive"
                    : Bytes.startsWith(b, p, "%PDF") ? "PDF document"
                    : Bytes.startsWith(b, p, "Rar!") ? "RAR archive"
                    : Bytes.startsWith(b, p, "7z") ? "7-Zip archive"
                    : (b[p] & 0xFF) == 0x89 && Bytes.startsWith(b, p + 1, "PNG") ? "PNG image"
                    : null;
            if (kind != null) {
                r.items.add(new HiddenItem("archive", "Appended " + kind,
                        "A complete " + kind + " is attached after the image data. Viewers ignore it, but anyone "
                                + "who opens the file with the right tool can extract it.", remaining, null, null));
            } else {
                String sample = Bytes.printableSample(b, p, Math.min(n, p + 65536), 1200);
                r.items.add(new HiddenItem("binary", "Unidentified data after end of image",
                        "Bytes that are not part of the picture follow the end-of-image marker. This is where "
                                + "steganography tools, vendor trailers and appended payloads live.",
                        remaining, null, sample.isEmpty() ? null : sample));
            }
            break;
        }
    }

    private static String inflate(byte[] b, int off, int len) throws Exception {
        try (InflaterInputStream in = new InflaterInputStream(new ByteArrayInputStream(b, off, len))) {
            return new String(in.readNBytes(200_000), StandardCharsets.UTF_8);
        }
    }

    private static String clip(String s) {
        return s.length() > MAX_TEXT ? s.substring(0, MAX_TEXT) + "… (" + s.length() + " chars total)" : s;
    }
}
