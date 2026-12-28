package com.lenslock.service;

import com.lenslock.forensics.TagIndex;
import com.lenslock.model.AnalysisReport.Tag;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Optional second engine. ExifTool decodes far more vendor maker notes than any Java library
 * (shutter counts, internal serials, face regions, lens IDs). Used automatically when the binary is found.
 */
@Service
public class ExifToolService {

    private static final Logger log = LoggerFactory.getLogger(ExifToolService.class);
    private final JsonMapper mapper = JsonMapper.builder().build();

    @Value("${lenslock.exiftool.path:exiftool}")
    private String executable;

    private String version;

    @PostConstruct
    void detect() {
        try {
            Process p = new ProcessBuilder(executable, "-ver").redirectErrorStream(true).start();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
            if (p.waitFor(10, TimeUnit.SECONDS) && p.exitValue() == 0 && out.matches("\\d+\\.\\d+.*")) {
                version = out;
                log.info("ExifTool {} detected - deep maker-note decoding enabled", version);
                return;
            }
        } catch (Exception ignored) {
            // not installed
        }
        log.info("ExifTool not found ({}). Install it or set lenslock.exiftool.path for deeper maker-note decoding.", executable);
    }

    public boolean available() {
        return version != null;
    }

    public String version() {
        return version;
    }

    /** Adds one group per ExifTool family-1 group to the index. Silently does nothing on failure. */
    public void enrich(byte[] bytes, String extension, TagIndex index) {
        if (!available()) return;
        Path tmp = null;
        try {
            tmp = Files.createTempFile("lenslock-", "." + extension);
            Files.write(tmp, bytes);
            Process p = new ProcessBuilder(executable, "-j", "-G1", "-a", "-u", "-s", "-c", "%.7f",
                    "-charset", "UTF8", tmp.toString()).redirectError(ProcessBuilder.Redirect.DISCARD).start();
            byte[] out = p.getInputStream().readAllBytes();
            if (!p.waitFor(30, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return;
            }
            JsonNode root = mapper.readTree(out);
            if (!root.isArray() || root.isEmpty()) return;

            Map<String, List<Tag>> groups = new LinkedHashMap<>();
            for (Map.Entry<String, JsonNode> e : root.get(0).properties()) {
                int colon = e.getKey().indexOf(':');
                if (colon < 0) continue;
                String group = e.getKey().substring(0, colon);
                String name = e.getKey().substring(colon + 1);
                // System/ExifTool describe our temp file, not the upload.
                if (group.equals("System") || group.equals("ExifTool")) continue;
                JsonNode v = e.getValue();
                String value = v.isValueNode() ? v.asString() : v.toString();
                if (value.isBlank() || value.startsWith("(Binary data")) continue;
                if (value.length() > 2000) value = value.substring(0, 2000) + "…";
                groups.computeIfAbsent(group, k -> new ArrayList<>()).add(new Tag(name, value));
            }
            groups.forEach((group, tags) -> index.add("ExifTool · " + group, TagIndex.EXIFTOOL, tags));
        } catch (Exception e) {
            log.warn("ExifTool pass failed: {}", e.toString());
        } finally {
            if (tmp != null) {
                try {
                    Files.deleteIfExists(tmp);
                } catch (Exception ignored) {
                    // temp dir cleanup is best effort
                }
            }
        }
    }
}
