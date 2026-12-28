package com.lenslock.model;

import java.util.List;

/** Everything Lens-Lock could learn about one uploaded image. */
public record AnalysisReport(
        FileInfo file,
        int riskScore,
        String riskLevel,
        String summary,
        List<Finding> findings,
        Location location,
        /* The GPS fields are present but blanked, which is how Android removes a location. */
        boolean locationRemoved,
        Device device,
        Capture capture,
        Origin origin,
        List<TimelineEvent> timeline,
        List<HiddenItem> hidden,
        Thumbnail thumbnail,
        List<MetadataGroup> metadataGroups,
        int tagCount,
        Engines engines) {

    public record FileInfo(String name, long size, String format, String mimeType,
                           Integer width, Integer height, String sha256) {}

    /** severity: CRITICAL | HIGH | MEDIUM | LOW | INFO */
    public record Finding(String severity, String category, String title, String detail, int points) {}

    public record Location(double latitude, double longitude, Double altitude, Double direction,
                           String speed, Double accuracyMeters, String gpsTimestampUtc, String source) {}

    public record Device(String make, String model, String lens, String software, String serialNumber,
                         String lensSerialNumber, String owner, String artist, String copyright,
                         String hostComputer) {}

    /** takenAtSource names the tag the date came from, e.g. "EXIF" or "IPTC". */
    public record Capture(String takenAt, String takenAtSource, String timezone, String exposure, String aperture, String iso,
                          String focalLength, String focalLength35mm, String flash, Integer orientation) {}

    public record Signal(String label, String detail) {}

    /** Where the file most likely came from, inferred even when metadata is gone. */
    public record Origin(String verdict, String confidence, String platform, List<Signal> signals,
                         Integer jpegQuality, Boolean progressive, String filenameDate) {}

    public record TimelineEvent(String when, String label, String source) {}

    /** type: image | video | archive | text | ai-prompt | tracking | credentials | binary */
    public record HiddenItem(String type, String title, String detail, long sizeBytes,
                             String previewDataUrl, String text) {}

    public record Thumbnail(String dataUrl, int width, int height, long sizeBytes, boolean differsFromImage) {}

    public record Tag(String name, String value) {}

    public record MetadataGroup(String name, String source, List<Tag> tags) {}

    public record Engines(boolean exiftool, String exiftoolVersion, int maxUploadMb) {}
}
