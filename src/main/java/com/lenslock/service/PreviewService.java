package com.lenslock.service;

import com.drew.imaging.ImageMetadataReader;
import com.lenslock.forensics.Bytes;
import com.lenslock.forensics.JpegStructure;
import org.springframework.stereotype.Service;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Produces an upright picture of any upload, including RAW files, whose full-size JPEG preview is used. */
@Service
public class PreviewService {

    private static final int MAX_CANDIDATES = 40;

    /** Null when nothing on the server can decode this format (HEIC and AVIF are converted in the browser). */
    public BufferedImage render(String filename, byte[] bytes, int maxSide) {
        BufferedImage img = Bytes.isRaw(Bytes.format(bytes, filename)) ? null : Bytes.decode(bytes, maxSide);
        if (img == null) img = largestEmbeddedJpeg(bytes, maxSide);
        return img == null ? null : Bytes.orient(Bytes.toRgb(img, maxSide), orientation(bytes));
    }

    private static BufferedImage largestEmbeddedJpeg(byte[] b, int maxSide) {
        record Candidate(int start, int length, long pixels) {}
        List<Candidate> found = new ArrayList<>();
        int p = 0;
        for (int tries = 0; tries < MAX_CANDIDATES; tries++) {
            p = Bytes.indexOf(b, "ÿØÿ", p, b.length);
            if (p < 0) break;
            JpegStructure s = JpegStructure.parse(b, p);
            if (s.width > 0 && s.height > 0 && s.scanStart > 0) {
                found.add(new Candidate(p, s.end - p, (long) s.width * s.height));
                p = s.end;
            } else {
                p += 3;
            }
        }
        found.sort(Comparator.comparingLong(Candidate::pixels).reversed());
        for (Candidate c : found) {
            // The sensor data of some RAW files is a JPEG variant ImageIO cannot read; fall through to the preview.
            BufferedImage img = Bytes.decode(b, c.start, c.length, maxSide);
            if (img != null) return img;
        }
        return null;
    }

    static int orientation(byte[] bytes) {
        try {
            Integer o = MetadataService.exifInt(
                    ImageMetadataReader.readMetadata(new ByteArrayInputStream(bytes), bytes.length), 0x0112);
            return o != null && o >= 1 && o <= 8 ? o : 1;
        } catch (Exception | StackOverflowError e) {
            return 1;
        }
    }
}
