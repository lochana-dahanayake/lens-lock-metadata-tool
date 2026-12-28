package com.lenslock;

import com.lenslock.service.AnalysisService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Skipped when ExifTool is not installed. */
@SpringBootTest
class ExifToolAccuracyTests {

    @Autowired
    AnalysisService analysis;

    @Test
    void findsEverythingExifToolFinds() throws Exception {
        assumeTrue(analysis.engines().exiftool(), "ExifTool is not installed");
        Accuracy accuracy = Accuracy.measure(analysis);
        System.out.println("With ExifTool: " + accuracy.scores + " misses " + accuracy.misses);
        assertTrue(accuracy.refused.isEmpty(), "refused " + accuracy.refused);
        accuracy.requireAtLeast(1.0, "gps", "lens", "serial");
        accuracy.requireAtLeast(0.95, "make", "model", "date");
    }
}
