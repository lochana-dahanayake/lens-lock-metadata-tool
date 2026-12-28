package com.lenslock.service;

import com.lenslock.forensics.TagIndex;
import com.lenslock.model.AnalysisReport.Tag;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * Optional second engine. ExifTool decodes far more vendor maker notes and formats than any Java library
 * (shutter counts, internal serials, lens IDs, Sigma / Minolta RAW, JPEG XL). Used automatically when found.
 * One process is kept running, because starting ExifTool costs far more than reading a file with it.
 */
@Service
public class ExifToolService {

    private static final Logger log = LoggerFactory.getLogger(ExifToolService.class);
    /** Groups that describe the container or are calculated, not data someone embedded. */
    private static final Pattern NOT_EMBEDDED = Pattern.compile("File|Composite|ICC.*|Jpeg2000|JXL|JFIF");
    private static final int TIMEOUT_SECONDS = 30;

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final ExecutorService reader = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "exiftool-reader");
        t.setDaemon(true);
        return t;
    });

    @Value("${lenslock.exiftool.path:}")
    private String configured;

    private String executable;
    private String version;
    private Process process;
    private BufferedReader output;

    @PostConstruct
    void detect() {
        List<String> candidates = new ArrayList<>();
        if (configured != null && !configured.isBlank()) {
            candidates.add(configured.trim());
        } else {
            Path bundled = Path.of("tools", "exiftool", "exiftool.exe").toAbsolutePath();
            if (Files.isExecutable(bundled)) candidates.add(bundled.toString());
            candidates.add("exiftool");
        }
        for (String candidate : candidates) {
            try {
                Process p = new ProcessBuilder(candidate, "-ver").redirectErrorStream(true).start();
                p.getOutputStream().close();
                String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
                if (p.waitFor(10, TimeUnit.SECONDS) && p.exitValue() == 0 && out.matches("\\d+\\.\\d+.*")) {
                    executable = candidate;
                    version = out;
                    log.info("ExifTool {} detected ({}) - deep maker-note decoding enabled", version, candidate);
                    return;
                }
            } catch (Exception ignored) {
                // not installed here, try the next place
            }
        }
        log.info("ExifTool not found. Run scripts/get-exiftool.ps1 or set lenslock.exiftool.path for deeper decoding.");
    }

    public boolean available() {
        return version != null;
    }

    public String version() {
        return version;
    }

    /**
     * Adds one group per ExifTool family-1 group to the index. Does nothing when ExifTool is missing or fails.
     *
     * @param primary true when no other engine can read this format, so these tags count as the embedded metadata
     */
    public void enrich(byte[] bytes, String extension, TagIndex index, boolean primary) {
        if (!available()) return;
        Path tmp = null;
        try {
            tmp = Files.createTempFile("lenslock-", "." + extension);
            Files.write(tmp, bytes);
            String json = run("-j", "-G1", "-a", "-s", "-c", "%.7f", "-charset", "UTF8",
                    "-charset", "filename=UTF8", tmp.toString());
            if (json == null || json.isBlank()) return;
            JsonNode root = mapper.readTree(json);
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
            groups.forEach((group, tags) -> index.add("ExifTool · " + group,
                    primary && !NOT_EMBEDDED.matcher(group).matches() ? TagIndex.EMBEDDED : TagIndex.EXIFTOOL, tags));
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

    /** Sends one command to the running process, starting it when needed. */
    private synchronized String run(String... args) throws Exception {
        if (process == null || !process.isAlive()) start();
        try {
            OutputStream in = process.getOutputStream();
            in.write((String.join("\n", args) + "\n-execute\n").getBytes(StandardCharsets.UTF_8));
            in.flush();
            Future<String> reply = reader.submit(this::readReply);
            return reply.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (Exception e) {
            stop(); // the stream may be mid-reply, so the next file needs a fresh process
            throw e;
        }
    }

    private String readReply() throws IOException {
        StringBuilder out = new StringBuilder();
        String line;
        while ((line = output.readLine()) != null) {
            if (line.startsWith("{ready")) return out.toString();
            out.append(line).append('\n');
        }
        throw new IOException("ExifTool stopped unexpectedly");
    }

    private void start() throws IOException {
        process = new ProcessBuilder(executable, "-stay_open", "True", "-@", "-")
                .redirectError(ProcessBuilder.Redirect.DISCARD).start();
        output = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
    }

    @PreDestroy
    synchronized void stop() {
        if (process == null) return;
        // The Windows build is a launcher with a child process; stopping only the launcher would orphan it.
        List<ProcessHandle> children = process.descendants().toList();
        process.destroyForcibly();
        children.forEach(ProcessHandle::destroyForcibly);
        process = null;
    }
}
