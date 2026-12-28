package com.lenslock;

import com.lenslock.model.AnalysisReport;
import com.lenslock.service.AnalysisService;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Compares Lens-Lock with ExifTool's own answers for real camera files from 25+ vendors. */
final class Accuracy {

    private static final Path SAMPLES = Path.of("src", "test", "resources", "samples");

    /** Share of expected values found, per field. */
    final Map<String, Double> scores = new LinkedHashMap<>();
    final List<String> misses = new ArrayList<>();
    /** Files refused with a clear message because their format needs ExifTool. Not counted as misses. */
    final List<String> refused = new ArrayList<>();

    static Accuracy measure(AnalysisService analysis) throws Exception {
        Accuracy result = new Accuracy();
        Map<String, int[]> tally = new LinkedHashMap<>();
        for (String line : Files.readAllLines(SAMPLES.resolve("expected.tsv"))) {
            if (line.startsWith("#") || line.isBlank()) continue;
            String[] want = line.split("\t", -1);
            AnalysisReport r;
            try {
                r = analysis.analyze(want[0], Files.readAllBytes(SAMPLES.resolve(want[0])));
            } catch (IllegalArgumentException e) {
                result.refused.add(want[0]);
                continue;
            }
            String location = r.location() == null ? null
                    : Math.abs(r.location().latitude() - number(want[6])) < 1e-4
                    && Math.abs(r.location().longitude() - number(want[7])) < 1e-4 ? "ok" : "wrong place";
            result.check(tally, want[0], "make", want[1], r.device().make(), true);
            result.check(tally, want[0], "model", want[2], r.device().model(), true);
            result.check(tally, want[0], "lens", want[3], r.device().lens(), false);
            result.check(tally, want[0], "serial", want[4], r.device().serialNumber(), false);
            result.check(tally, want[0], "date", want[5], r.capture().takenAt() == null ? null
                    : r.capture().takenAt().substring(0, 10), true);
            result.check(tally, want[0], "gps", want[6].isEmpty() ? "" : "ok", location, true);
        }
        tally.forEach((field, t) -> result.scores.put(field, (double) t[0] / t[1]));
        return result;
    }

    private void check(Map<String, int[]> tally, String file, String field, String want, String got, boolean exact) {
        if (want.isEmpty()) return;
        int[] t = tally.computeIfAbsent(field, k -> new int[2]);
        t[1]++;
        if (got != null && !got.isBlank() && (!exact || got.trim().equals(want))) t[0]++;
        else misses.add(file + " " + field + ": expected " + want + ", got " + got);
    }

    private static double number(String s) {
        return s.isEmpty() ? Double.NaN : Double.parseDouble(s);
    }

    void requireAtLeast(double minimum, String... fields) {
        for (String field : fields) {
            if (scores.get(field) < minimum) {
                throw new AssertionError(field + " accuracy " + scores.get(field) + " is below " + minimum + ". Misses: " + misses);
            }
        }
    }
}
