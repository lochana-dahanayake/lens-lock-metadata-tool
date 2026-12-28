package com.lenslock.service;

import com.lenslock.forensics.JpegStructure;
import com.lenslock.forensics.TagIndex;
import com.lenslock.model.AnalysisReport.Origin;
import com.lenslock.model.AnalysisReport.Signal;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Works out where a file has been when its metadata no longer says: filename conventions, platform
 * fingerprints, compression settings and resize caps all survive metadata stripping.
 */
@Component
public class OriginAnalyzer {

    private static final Pattern EDITORS = Pattern.compile(
            "(?i)photoshop|lightroom|gimp|snapseed|picasa|affinity|pixelmator|canva|capture one|darktable|luminar|"
                    + "paint\\.net|picsart|vsco|facetune|remini|inshot|photoscape|acdsee|polarr");

    private static final Set<String> SCREEN_SIZES = Set.of(
            "1920x1080", "2560x1440", "3840x2160", "1366x768", "1440x900", "1536x864", "1600x900", "2560x1600",
            "2880x1800", "3024x1964", "3456x2234", "1280x720", "750x1334", "828x1792", "1080x1920", "1125x2436",
            "1170x2532", "1179x2556", "1206x2622", "1284x2778", "1290x2796", "1320x2868", "1080x2340", "1080x2400",
            "1080x2408", "1440x3088", "1440x3120", "1440x3200", "1668x2388", "2048x2732", "1620x2160");

    /** Formats cameras do not write, so missing metadata does not mean it was removed. */
    private static final Set<String> GRAPHIC_FORMATS = Set.of("PNG", "GIF", "BMP", "WEBP");

    private record NameRule(Pattern pattern, String platform, String label, boolean strips, String dateKind) {}

    private static final List<NameRule> NAME_RULES = List.of(
            rule("^(IMG|VID)-(\\d{8})-WA\\d+", "WhatsApp", "WhatsApp media filename", true, "ymd2"),
            rule("^WhatsApp (Image|Video) (\\d{4}-\\d{2}-\\d{2}) at (\\d{1,2}\\.\\d{2}\\.\\d{2})", "WhatsApp", "WhatsApp Web / Desktop filename", true, "dash2time3"),
            rule("^FB_IMG_(\\d{10,13})", "Facebook", "Saved from the Facebook app", true, "epoch1"),
            rule("^\\d{6,}_\\d{8,}_\\d{6,}_[a-z]\\b", "Facebook / Instagram", "Facebook / Instagram CDN filename", true, null),
            rule("^signal-(\\d{4}-\\d{2}-\\d{2})-(\\d{2})-?(\\d{2})-?(\\d{2})", "Signal", "Signal attachment filename", true, "dash1hms"),
            rule("^photo_(\\d{4}-\\d{2}-\\d{2})_(\\d{2})-(\\d{2})-(\\d{2})", "Telegram", "Telegram filename", true, "dash1hms"),
            rule("^photo_\\d+@(\\d{2})-(\\d{2})-(\\d{4})_(\\d{2})-(\\d{2})-(\\d{2})", "Telegram", "Telegram Desktop filename", true, "dmy"),
            rule("^Snapchat-\\d+", "Snapchat", "Snapchat export filename", true, null),
            rule("^Screenshot[ _-]?(\\d{4})-?(\\d{2})-?(\\d{2})[ _-]?(?:at )?(\\d{1,2})[.\\-:]?(\\d{2})[.\\-:]?(\\d{2})", "Screenshot", "Screenshot filename", false, "ymdhms"),
            rule("^(Screenshot|Screen Shot|Capture|Snip)", "Screenshot", "Screenshot filename", false, null),
            rule("^PXL_(\\d{4})(\\d{2})(\\d{2})_(\\d{2})(\\d{2})(\\d{2})", "Google Pixel camera", "Pixel camera filename (UTC time)", false, "ymdhms"),
            rule("^(?:IMG|VID|PANO|MVIMG)_(\\d{4})(\\d{2})(\\d{2})_(\\d{2})(\\d{2})(\\d{2})", "Android camera", "Android camera filename", false, "ymdhms"),
            rule("^(\\d{4})(\\d{2})(\\d{2})_(\\d{2})(\\d{2})(\\d{2})", "Samsung / Android camera", "Timestamp camera filename", false, "ymdhms"),
            rule("^IMG_E?\\d{4}\\b", "Apple / Canon camera", "Sequential camera filename (iPhone or Canon)", false, null),
            rule("^(DSC_?|DSCN|_DSC)\\d{4}", "Sony / Nikon camera", "Sequential camera filename", false, null),
            rule("^DSCF\\d{4}", "Fujifilm camera", "Sequential camera filename", false, null),
            rule("^(GOPR|GX|GH)\\d{4,}", "GoPro", "GoPro filename", false, null),
            rule("^DJI_\\d{4}", "DJI drone", "DJI filename", false, null));

    private static NameRule rule(String regex, String platform, String label, boolean strips, String dateKind) {
        return new NameRule(Pattern.compile(regex, Pattern.CASE_INSENSITIVE), platform, label, strips, dateKind);
    }

    public Origin analyze(String filename, String format, Integer width, Integer height, JpegStructure jpeg,
                          TagIndex index, String make, String model, String software, String takenAt,
                          boolean modifiedAfterCapture, HiddenDataScanner.Result hidden) {
        List<Signal> signals = new ArrayList<>();
        String name = filename == null ? "" : filename;
        String platform = null;
        boolean platformStrips = false;
        String filenameDate = null;

        for (NameRule rule : NAME_RULES) {
            Matcher m = rule.pattern.matcher(name);
            if (!m.find()) continue;
            platform = rule.platform;
            platformStrips = rule.strips;
            filenameDate = extractDate(m, rule.dateKind);
            signals.add(new Signal("Filename", rule.label
                    + (filenameDate != null ? ", reveals the date " + filenameDate : "")));
            break;
        }

        String special = index.first("Special Instructions");
        if (special != null && special.startsWith("FBMD")) {
            platform = "Facebook / Instagram";
            platformStrips = true;
            signals.add(new Signal("Platform fingerprint",
                    "Contains an FBMD tracking tag that Facebook and Instagram write into every image they serve."));
        }

        Integer quality = jpeg == null ? null : jpeg.estimateQuality();
        Boolean progressive = jpeg == null ? null : jpeg.progressive;
        if (quality != null) {
            signals.add(new Signal("Compression", "Last saved at about JPEG quality " + quality
                    + (quality >= 93 ? ", typical of a camera original or a high-quality export."
                    : quality >= 82 ? ", typical of a phone camera or a light re-save."
                    : ", typical of a messenger or social-media re-encode.")
                    + (Boolean.TRUE.equals(progressive) ? " Progressive encoding, which cameras almost never use." : "")));
        }

        boolean hasCamera = make != null || model != null;
        int embedded = index.embeddedCount();
        if (width != null && height != null) {
            int longest = Math.max(width, height);
            String cap = longest == 1600 ? "1600 px (WhatsApp standard quality)"
                    : longest == 2048 ? "2048 px (Facebook, WhatsApp HD)"
                    : longest == 1280 ? "1280 px (Telegram, Messenger)"
                    : longest == 1080 || (width == 1080 && height <= 1350) ? "1080 px (Instagram)"
                    : longest == 4096 ? "4096 px (X / Twitter)" : null;
            if (cap != null && !hasCamera) {
                signals.add(new Signal("Dimensions", "Longest side is exactly " + cap + ". Many websites use the same size, so this is only a hint."));
            }
        }

        boolean screenshotMeta = containsIgnoreCase(index.first("User Comment"), "screenshot")
                || containsIgnoreCase(software, "screenshot");
        boolean screenSize = width != null && height != null && !hasCamera
                && (SCREEN_SIZES.contains(width + "x" + height) || SCREEN_SIZES.contains(height + "x" + width));
        if (screenshotMeta) signals.add(new Signal("Metadata", "The file labels itself as a screenshot."));
        if (screenSize) signals.add(new Signal("Dimensions", width + " × " + height + " matches a common screen resolution."));

        String editor = null;
        for (String candidate : new String[]{software, index.first("xmp:CreatorTool"), index.first("Creator Tool"),
                index.first("History Software Agent")}) {
            if (candidate != null && EDITORS.matcher(candidate).find()) {
                editor = candidate;
                break;
            }
        }
        if (editor != null) signals.add(new Signal("Editing software", "Processed with " + editor + "."));
        if (hasCamera) signals.add(new Signal("Camera data", "Capture device is recorded: " + AnalysisService.deviceName(make, model) + "."));
        if (embedded == 0 && !hidden.c2pa) {
            signals.add(new Signal("Metadata", GRAPHIC_FORMATS.contains(format)
                    ? "No embedded metadata at all. That is normal for " + format + " images, which are usually made or "
                    + "converted on a computer."
                    : "No embedded metadata at all. Cameras always write some, so it was removed by a platform, an "
                    + "export setting or a cleaning tool."));
        }
        if (hidden.motionPhoto) signals.add(new Signal("Motion photo", "Contains an embedded video, so this is an unprocessed phone original."));

        String verdict;
        String confidence;
        if (hidden.aiGenerator != null) {
            verdict = "AI-generated image, " + hidden.aiGenerator;
            confidence = "HIGH";
            platform = "AI generator";
        } else if ("Screenshot".equals(platform) || screenshotMeta) {
            verdict = "Screenshot";
            confidence = "HIGH";
            platform = "Screenshot";
        } else if (platform != null && platformStrips) {
            verdict = "Passed through " + platform + (embedded == 0 || !hasCamera
                    ? ", the platform stripped the original metadata" : "");
            confidence = "HIGH";
        } else if (editor != null) {
            verdict = "Edited and re-saved with " + editor;
            confidence = "HIGH";
        } else if (hasCamera && takenAt != null) {
            verdict = modifiedAfterCapture ? "Camera photo, modified after capture" : "Original camera file";
            confidence = modifiedAfterCapture ? "MEDIUM" : "HIGH";
            platform = AnalysisService.deviceName(make, model); // the recorded device beats a guess from the filename
        } else if (screenSize && "PNG".equals(format)) {
            verdict = "Probably a screenshot";
            confidence = "MEDIUM";
            platform = "Screenshot";
        } else if (hidden.c2pa) {
            verdict = "Signed with Content Credentials";
            confidence = "MEDIUM";
        } else if (embedded == 0 && GRAPHIC_FORMATS.contains(format)) {
            verdict = "No metadata, so the source cannot be confirmed";
            confidence = "LOW";
        } else if (embedded == 0) {
            verdict = (quality != null && quality < 82) || Boolean.TRUE.equals(progressive)
                    ? "Metadata stripped, re-encoded by a website, messenger or social app"
                    : "Metadata stripped, source cannot be confirmed";
            confidence = "LOW";
        } else {
            verdict = platform != null ? "Likely from " + platform : "Source not determined";
            confidence = platform != null ? "MEDIUM" : "LOW";
        }
        return new Origin(verdict, confidence, platform, signals, quality, progressive, filenameDate);
    }

    private static String extractDate(Matcher m, String kind) {
        if (kind == null) return null;
        try {
            return switch (kind) {
                case "ymd2" -> m.group(2).substring(0, 4) + "-" + m.group(2).substring(4, 6) + "-" + m.group(2).substring(6);
                case "dash2time3" -> m.group(2) + " " + m.group(3).replace('.', ':');
                case "epoch1" -> {
                    long v = Long.parseLong(m.group(1));
                    if (m.group(1).length() <= 10) v *= 1000;
                    yield DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneOffset.UTC)
                            .format(Instant.ofEpochMilli(v)) + " UTC";
                }
                case "dash1hms" -> m.group(1) + " " + m.group(2) + ":" + m.group(3) + ":" + m.group(4);
                case "dmy" -> m.group(3) + "-" + m.group(2) + "-" + m.group(1) + " " + m.group(4) + ":" + m.group(5) + ":" + m.group(6);
                case "ymdhms" -> m.group(1) + "-" + m.group(2) + "-" + m.group(3) + " "
                        + (m.group(4).length() == 1 ? "0" : "") + m.group(4) + ":" + m.group(5) + ":" + m.group(6);
                default -> null;
            };
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean containsIgnoreCase(String s, String needle) {
        return s != null && s.toLowerCase().contains(needle);
    }
}
