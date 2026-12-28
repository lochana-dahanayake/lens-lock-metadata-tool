package com.lenslock.forensics;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Walks the marker segments of one JPEG stream without decoding pixels. */
public final class JpegStructure {

    public record Segment(int marker, int offset, int totalLength, int dataOffset, int dataLength) {}

    private static final int[] STD_LUMA = {
            16, 11, 10, 16, 24, 40, 51, 61, 12, 12, 14, 19, 26, 58, 60, 55,
            14, 13, 16, 24, 40, 57, 69, 56, 14, 17, 22, 29, 51, 87, 80, 62,
            18, 22, 37, 56, 68, 109, 103, 77, 24, 35, 55, 64, 81, 104, 113, 92,
            49, 64, 78, 87, 103, 121, 120, 101, 72, 92, 95, 98, 112, 100, 103, 99};

    public final List<Segment> segments = new ArrayList<>();
    public final Map<Integer, int[]> quantTables = new HashMap<>();
    /** Offset of the first start-of-scan marker, or -1. */
    public int scanStart = -1;
    /** Offset just past this image's end-of-image marker (file length if truncated). */
    public int end = -1;
    public int width;
    public int height;
    public boolean progressive;

    public static boolean isJpeg(byte[] b, int off) {
        return off + 2 < b.length && (b[off] & 0xFF) == 0xFF && (b[off + 1] & 0xFF) == 0xD8
                && (b[off + 2] & 0xFF) == 0xFF;
    }

    public static JpegStructure parse(byte[] b, int start) {
        JpegStructure s = new JpegStructure();
        int n = b.length;
        int pos = start + 2;
        while (pos + 1 < n) {
            if ((b[pos] & 0xFF) != 0xFF) { pos++; continue; }
            int m = b[pos + 1] & 0xFF;
            if (m == 0xFF) { pos++; continue; }
            if (m == 0xD9) { s.end = pos + 2; break; }
            if (m == 0x00 || m == 0x01 || (m >= 0xD0 && m <= 0xD8)) { pos += 2; continue; }
            if (pos + 3 >= n) break;
            int len = Bytes.u16(b, pos + 2);
            if (len < 2 || pos + 2 + len > n) break;
            Segment seg = new Segment(m, pos, 2 + len, pos + 4, len - 2);
            s.segments.add(seg);
            if (m == 0xDB) s.readQuantTables(b, seg);
            boolean sof = m >= 0xC0 && m <= 0xCF && m != 0xC4 && m != 0xC8 && m != 0xCC;
            if (sof && seg.dataLength() >= 5 && s.width == 0) {
                s.height = Bytes.u16(b, seg.dataOffset() + 1);
                s.width = Bytes.u16(b, seg.dataOffset() + 3);
                s.progressive = m == 0xC2;
            }
            pos += 2 + len;
            if (m == 0xDA) {
                if (s.scanStart < 0) s.scanStart = seg.offset();
                // Entropy-coded data runs until a real marker (not a stuffed 00 or a restart).
                while (pos + 1 < n) {
                    if ((b[pos] & 0xFF) == 0xFF) {
                        int x = b[pos + 1] & 0xFF;
                        if (x != 0x00 && x != 0xFF && !(x >= 0xD0 && x <= 0xD7)) break;
                    }
                    pos++;
                }
            }
        }
        if (s.end < 0) s.end = n;
        return s;
    }

    private void readQuantTables(byte[] b, Segment seg) {
        int p = seg.dataOffset();
        int stop = p + seg.dataLength();
        while (p < stop) {
            int precision = (b[p] & 0xFF) >> 4;
            int id = b[p] & 0x0F;
            p++;
            int need = precision == 0 ? 64 : 128;
            if (p + need > stop) return;
            int[] t = new int[64];
            for (int i = 0; i < 64; i++) {
                if (precision == 0) {
                    t[i] = b[p++] & 0xFF;
                } else {
                    t[i] = Bytes.u16(b, p);
                    p += 2;
                }
            }
            quantTables.putIfAbsent(id, t);
        }
    }

    /** Approximate IJG quality (1-100) the file was last saved at, or null. */
    public Integer estimateQuality() {
        int[] q = quantTables.get(0);
        if (q == null) return null;
        double sum = 0, std = 0;
        for (int i = 0; i < 64; i++) {
            sum += q[i];
            std += STD_LUMA[i];
        }
        double scale = 100.0 * sum / std;
        double quality = scale <= 100 ? (200 - scale) / 2 : 5000 / scale;
        return (int) Math.max(1, Math.min(100, Math.round(quality)));
    }

    public Segment firstSegment(byte[] b, int marker, String prefix) {
        for (Segment s : segments) {
            if (s.marker() == marker && Bytes.startsWith(b, s.dataOffset(), prefix)) return s;
        }
        return null;
    }
}
