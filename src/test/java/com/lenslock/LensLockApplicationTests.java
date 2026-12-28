package com.lenslock;

import com.lenslock.forensics.Bytes;
import com.lenslock.model.AnalysisReport;
import com.lenslock.service.AnalysisService;
import com.lenslock.service.SanitizeService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
class LensLockApplicationTests {

    @Autowired
    AnalysisService analysis;
    @Autowired
    SanitizeService sanitizer;

    private static final SanitizeService.Options KEEP = new SanitizeService.Options(true, true);

    @Test
    void jpegIsCleanedWithoutTouchingPixelsAndKeepsOrientation() throws Exception {
        byte[] plain = Bytes.encode(picture(), "jpg");
        byte[] dirty = withExifOrientationCommentAndTrailer(plain, 6);

        AnalysisReport before = analysis.analyze("IMG-20240115-WA0007.jpg", dirty);
        assertEquals(6, before.capture().orientation());
        assertTrue(before.hidden().stream().anyMatch(h -> h.type().equals("text") && h.text().contains("secret note")));
        assertTrue(before.hidden().stream().anyMatch(h -> h.type().equals("archive")));
        assertEquals("WhatsApp", before.origin().platform());
        assertEquals("2024-01-15", before.origin().filenameDate());

        SanitizeService.Result result = sanitizer.sanitize("photo.jpg", dirty, KEEP);
        assertTrue(result.lossless());
        AnalysisReport after = analysis.analyze("photo.jpg", result.bytes());
        assertEquals(6, after.capture().orientation(), "orientation must survive so the photo is not rotated");
        assertTrue(after.hidden().isEmpty());
        assertEquals(0, after.riskScore());
        assertArrayEquals(pixels(plain), pixels(result.bytes()), "pixels must be identical");

        byte[] bare = sanitizer.sanitize("photo.jpg", dirty, new SanitizeService.Options(false, false)).bytes();
        assertEquals(0, analysis.analyze("photo.jpg", bare).tagCount());
    }

    @Test
    void pngAiPromptIsFoundAndRemoved() throws Exception {
        byte[] png = withPngText(Bytes.encode(picture(), "png"), "parameters",
                "a castle on a hill\nSteps: 20, Sampler: Euler a, CFG scale: 7, Seed: 12345");

        AnalysisReport report = analysis.analyze("00012-12345.png", png);
        assertTrue(report.origin().verdict().startsWith("AI-generated"));
        AnalysisReport.HiddenItem prompt = report.hidden().stream()
                .filter(h -> h.type().equals("ai-prompt")).findFirst().orElseThrow();
        assertTrue(prompt.text().contains("a castle on a hill"));

        byte[] clean = sanitizer.sanitize("x.png", png, KEEP).bytes();
        assertTrue(analysis.analyze("x.png", clean).hidden().isEmpty());
        assertArrayEquals(pixels(png), pixels(clean));
    }

    @Test
    void cleanImageScoresZeroAndNonImagesAreRejected() throws Exception {
        AnalysisReport report = analysis.analyze("Screenshot_20240301-101500.png", Bytes.encode(picture(), "png"));
        assertTrue(report.riskScore() <= 4, "only the filename date should count");
        assertEquals("Screenshot", report.origin().verdict());
        assertEquals("2024-03-01 10:15:00", report.origin().filenameDate());
        assertNotNull(report.file().sha256());
        assertThrows(IllegalArgumentException.class,
                () -> analysis.analyze("notes.txt", "just some text".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void graphicsAreNotSaidToBeStripped() throws Exception {
        assertEquals("No metadata, so the source cannot be confirmed",
                analysis.analyze("drawing.png", Bytes.encode(picture(), "png")).origin().verdict());
        assertTrue(analysis.analyze("download.jpg", Bytes.encode(picture(), "jpg")).origin().verdict().startsWith("Metadata stripped"));
    }

    @Test
    void locationBlankedByAndroidIsReportedAsRemoved() throws Exception {
        AnalysisReport report = analysis.analyze("photo.jpg", withExif(Bytes.encode(picture(), "jpg"), blankedGps()));
        assertNull(report.location());
        assertTrue(report.locationRemoved());
        assertFalse(analysis.analyze("photo.jpg", Bytes.encode(picture(), "jpg")).locationRemoved());
    }

    // ---- fixtures -------------------------------------------------------------------------------

    private static BufferedImage picture() {
        BufferedImage img = new BufferedImage(160, 96, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        for (int x = 0; x < 160; x += 8) {
            g.setColor(new Color(x, 255 - x, (x * 3) % 255));
            g.fillRect(x, 0, 8, 96);
        }
        g.setColor(Color.WHITE);
        g.fillOval(40, 20, 60, 50);
        g.dispose();
        return img;
    }

    private static int[] pixels(byte[] image) {
        BufferedImage img = Bytes.decode(image, 0);
        return img.getRGB(0, 0, img.getWidth(), img.getHeight(), null, 0, img.getWidth());
    }

    /** Inserts an EXIF block (orientation only), a comment, and appends a fake ZIP after the image. */
    private static byte[] withExifOrientationCommentAndTrailer(byte[] jpeg, int orientation) {
        byte[] tiff = {'M', 'M', 0, 42, 0, 0, 0, 8, 0, 1, 0x01, 0x12, 0, 3, 0, 0, 0, 1, 0, (byte) orientation, 0, 0, 0, 0, 0, 0};
        byte[] comment = "secret note".getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(jpeg, 0, 2);
        out.write(0xFF);
        out.write(0xE1);
        out.write(0);
        out.write(2 + 6 + tiff.length);
        out.writeBytes("Exif\0\0".getBytes(StandardCharsets.ISO_8859_1));
        out.writeBytes(tiff);
        out.write(0xFF);
        out.write(0xFE);
        out.write(0);
        out.write(2 + comment.length);
        out.writeBytes(comment);
        out.write(jpeg, 2, jpeg.length - 2);
        out.writeBytes("PK\u0003\u0004hidden-archive-bytes".getBytes(StandardCharsets.ISO_8859_1));
        return out.toByteArray();
    }

    /** A GPS block whose latitude and longitude are 0/0, the way Android's photo picker leaves them. */
    private static byte[] blankedGps() {
        ByteBuffer b = ByteBuffer.allocate(128);
        b.put(new byte[]{'M', 'M', 0, 42}).putInt(8);
        b.putShort((short) 1).putShort((short) 0x8825).putShort((short) 4).putInt(1).putInt(26).putInt(0);
        b.putShort((short) 4);
        b.putShort((short) 1).putShort((short) 2).putInt(2).put(new byte[]{'N', 0, 0, 0});
        b.putShort((short) 2).putShort((short) 5).putInt(3).putInt(80);
        b.putShort((short) 3).putShort((short) 2).putInt(2).put(new byte[]{'E', 0, 0, 0});
        b.putShort((short) 4).putShort((short) 5).putInt(3).putInt(104);
        return b.array();
    }

    private static byte[] withExif(byte[] jpeg, byte[] tiff) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(jpeg, 0, 2);
        out.writeBytes(new byte[]{(byte) 0xFF, (byte) 0xE1, 0, (byte) (2 + 6 + tiff.length)});
        out.writeBytes("Exif\0\0".getBytes(StandardCharsets.ISO_8859_1));
        out.writeBytes(tiff);
        out.write(jpeg, 2, jpeg.length - 2);
        return out.toByteArray();
    }

    private static byte[] withPngText(byte[] png, String keyword, String text) {
        byte[] type = "tEXt".getBytes(StandardCharsets.ISO_8859_1);
        byte[] data = (keyword + "\0" + text).getBytes(StandardCharsets.ISO_8859_1);
        CRC32 crc = new CRC32();
        crc.update(type);
        crc.update(data);
        int ihdrEnd = 8 + 12 + 13;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(png, 0, ihdrEnd);
        writeInt(out, data.length);
        out.writeBytes(type);
        out.writeBytes(data);
        writeInt(out, (int) crc.getValue());
        out.write(png, ihdrEnd, png.length - ihdrEnd);
        return out.toByteArray();
    }

    private static void writeInt(ByteArrayOutputStream out, int v) {
        out.write(v >>> 24);
        out.write(v >>> 16);
        out.write(v >>> 8);
        out.write(v);
    }
}
