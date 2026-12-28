package com.lenslock;

import com.lenslock.service.AnalysisService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** What users get without installing anything extra. */
@SpringBootTest(properties = "lenslock.exiftool.path=not-installed")
class BuiltInAccuracyTests {

    @Autowired
    AnalysisService analysis;

    @Test
    void readsRealCameraFiles() throws Exception {
        Accuracy accuracy = Accuracy.measure(analysis);
        System.out.println("Built-in engine: " + accuracy.scores + " misses " + accuracy.misses);
        assertEquals(List.of("CanonRaw.crw", "Minolta.mrw", "Sigma.x3f", "SigmaDP2.x3f"), accuracy.refused);
        accuracy.requireAtLeast(1.0, "gps");
        // Just under what the engine scored when this was written, so any regression fails.
        accuracy.requireAtLeast(0.95, "make", "model");
        accuracy.requireAtLeast(0.93, "date");
        accuracy.requireAtLeast(0.7, "lens", "serial");
    }
}
