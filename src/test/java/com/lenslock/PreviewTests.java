package com.lenslock;

import com.lenslock.forensics.Bytes;
import com.lenslock.service.SanitizeService;
import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PreviewTests {

    @Test
    void orientationTurnsPicturesUpright() {
        BufferedImage img = new BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB);
        img.setRGB(0, 0, 0xFF0000);
        // Where the stored top-left pixel must end up for each EXIF orientation.
        int[][] corner = {{0, 0}, {2, 0}, {2, 1}, {0, 1}, {0, 0}, {1, 0}, {1, 2}, {0, 2}};
        for (int o = 1; o <= 8; o++) {
            BufferedImage up = Bytes.orient(img, o);
            assertEquals(o >= 5 ? 2 : 3, up.getWidth());
            assertEquals(0xFFFF0000, up.getRGB(corner[o - 1][0], corner[o - 1][1]), "orientation " + o);
        }
    }

    @Test
    void shrinkingHandlesEverySize() {
        for (int w = 1; w < 40; w++) {
            for (int max = 1; max < 12; max++) {
                BufferedImage out = Bytes.toRgb(new BufferedImage(w, 7, BufferedImage.TYPE_INT_RGB), max);
                assertEquals(Math.min(max, Math.max(w, 7)), Math.max(out.getWidth(), out.getHeight()));
            }
        }
    }

    @Test
    void rawFilesAreNeverCleanedToTheirThumbnail() throws Exception {
        byte[] nef = Files.readAllBytes(Path.of("src", "test", "resources", "samples", "Nikon.nef"));
        assertThrows(UnsupportedOperationException.class, () -> new SanitizeService()
                .sanitize("Nikon.nef", nef, new SanitizeService.Options(true, true)));
    }
}
