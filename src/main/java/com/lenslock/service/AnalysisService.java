package com.lenslock.service;

import com.drew.lang.GeoLocation;
import com.drew.lang.Rational;
import com.drew.metadata.Metadata;
import com.drew.metadata.exif.ExifThumbnailDirectory;
import com.drew.metadata.exif.GpsDirectory;
import com.lenslock.forensics.Bytes;
import com.lenslock.forensics.JpegStructure;
import com.lenslock.forensics.TagIndex;
import com.lenslock.model.AnalysisReport;
import com.lenslock.model.AnalysisReport.Capture;
import com.lenslock.model.AnalysisReport.Device;
import com.lenslock.model.AnalysisReport.Engines;
import com.lenslock.model.AnalysisReport.FileInfo;
import com.lenslock.model.AnalysisReport.Finding;
import com.lenslock.model.AnalysisReport.HiddenItem;
import com.lenslock.model.AnalysisReport.Location;
import com.lenslock.model.AnalysisReport.Origin;
import com.lenslock.model.AnalysisReport.Tag;
import com.lenslock.model.AnalysisReport.Thumbnail;
import com.lenslock.model.AnalysisReport.TimelineEvent;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Runs every pass over an upload and turns the results into a scored privacy report. */
@Service
public class AnalysisService {

    private static final Set<String> EXIFTOOL_ONLY = Set.of("CRW", "MRW", "X3F", "JXL", "JP2");
    private static final Pattern ANY_DATE = Pattern.compile(
            "^(\\d{4})[:-]?(\\d{2})[:-]?(\\d{2})(?:[ T]+(\\d{2}:\\d{2})(:\\d{2})?(?:\\.\\d+)?\\s*(Z|[+-]\\d{2}:?\\d{2})?)?.*");
    private static final Pattern PHONE_MAKERS = Pattern.compile(
            "(?i)apple|samsung|google|xiaomi|huawei|honor|oneplus|oppo|vivo|realme|motorola|nokia|hmd|nothing");
    private static final Pattern SERIAL = Pattern.compile("serialnumber|cameraserial|internalserial|bodyserial");
    private static final Pattern LENS_SERIAL = Pattern.compile("lensserial");
    private static final Pattern UNIQUE_ID = Pattern.compile("^(imageuniqueid|xmpmmdocumentid|xmpmmoriginaldocumentid|xmpmminstanceid|documentid|originaldocumentid)$");
    private static final Pattern FACES = Pattern.compile("face(sdetected|detect|position|recognition|name|info)|regionname|personinimage");
    private static final Pattern EXIF_DATE = Pattern.compile("^(\\d{4}):(\\d{2}):(\\d{2})[ T](\\d{2}:\\d{2}:\\d{2}).*");
    private static final Pattern DECIMAL_REF = Pattern.compile("^(-?\\d+(?:\\.\\d+)?)\\s*([NSEW])?$");
    private static final Pattern XMP_DM = Pattern.compile("^(\\d+),(\\d+(?:\\.\\d+)?)(?:,(\\d+(?:\\.\\d+)?))?([NSEW])$");

    private final MetadataService metadataService;
    private final ExifToolService exifTool;
    private final HiddenDataScanner hiddenScanner;
    private final OriginAnalyzer originAnalyzer;
    private final int maxUploadMb;

    public AnalysisService(MetadataService metadataService, ExifToolService exifTool, HiddenDataScanner hiddenScanner,
                           OriginAnalyzer originAnalyzer, @Value("${lenslock.max-upload-mb}") int maxUploadMb) {
        this.metadataService = metadataService;
        this.exifTool = exifTool;
        this.hiddenScanner = hiddenScanner;
        this.originAnalyzer = originAnalyzer;
        this.maxUploadMb = maxUploadMb;
    }

    public Engines engines() {
        return new Engines(exifTool.available(), exifTool.version(), maxUploadMb);
    }

    public AnalysisReport analyze(String filename, byte[] bytes) {
        String format = Bytes.format(bytes, filename);
        if (format.equals("UNKNOWN")) {
            throw new IllegalArgumentException("This file is not an image format Lens-Lock understands.");
        }
        boolean exifToolOnly = EXIFTOOL_ONLY.contains(format);
        if (exifToolOnly && !exifTool.available()) {
            // Without ExifTool the report would say "nothing found", which is not the same as "cannot read this".
            throw new IllegalArgumentException(format + " files can only be read with ExifTool installed. "
                    + "Run scripts/get-exiftool.ps1 and restart the server.");
        }
        MetadataService.Result meta = metadataService.read(bytes);
        Metadata md = meta.metadata();
        TagIndex index = meta.index();
        exifTool.enrich(bytes, format.toLowerCase(Locale.ROOT), index, exifToolOnly);

        JpegStructure jpeg = format.equals("JPEG") ? JpegStructure.parse(bytes, 0) : null;
        HiddenDataScanner.Result hidden = hiddenScanner.scan(bytes, format, jpeg);
        List<Finding> findings = new ArrayList<>();

        // ---- dimensions -------------------------------------------------------------------
        Integer width = jpeg != null && jpeg.width > 0 ? jpeg.width : null;
        Integer height = jpeg != null && jpeg.height > 0 ? jpeg.height : null;
        String rawSize = Bytes.isRaw(format) ? index.firstIn("Composite", "ImageSize") : null;
        if (rawSize != null && rawSize.matches("\\d+x\\d+")) {
            // ImageIO would report the size of the thumbnail inside a RAW file.
            width = Integer.valueOf(rawSize.substring(0, rawSize.indexOf('x')));
            height = Integer.valueOf(rawSize.substring(rawSize.indexOf('x') + 1));
        }
        if (width == null) {
            int[] dims = dimensions(bytes);
            if (dims != null) {
                width = dims[0];
                height = dims[1];
            } else {
                width = leadingInt(index.first("Image Width", "ImageWidth"));
                height = leadingInt(index.first("Image Height", "ImageHeight"));
            }
        }

        // ---- device -----------------------------------------------------------------------
        String make = MetadataService.exif(md, 0x010F);
        String model = MetadataService.exif(md, 0x0110);
        if (make == null) make = index.firstIn("ExifTool", "Make");
        if (model == null) model = index.firstIn("ExifTool", "Model");
        String software = or(MetadataService.exif(md, 0x0131), index.first("xmp:CreatorTool", "Software"));
        String lens = or(join(MetadataService.exif(md, 0xA433), MetadataService.exif(md, 0xA434)),
                index.first("Lens Model", "LensModel", "Lens", "LensID", "Lens Type"));
        String serial = or(MetadataService.exif(md, 0xA431), firstValue(index.matching(SERIAL), LENS_SERIAL));
        String lensSerial = or(MetadataService.exif(md, 0xA435), firstValue(index.matching(LENS_SERIAL), null));
        String owner = or(MetadataService.exif(md, 0xA430), index.first("Owner Name", "OwnerName", "Camera Owner Name"));
        String artist = or(MetadataService.exif(md, 0x013B), index.first("dc:creator[1]", "By-line", "Creator", "Author"));
        String copyright = or(MetadataService.exif(md, 0x8298), index.first("dc:rights[1]", "Copyright Notice"));
        String host = MetadataService.exif(md, 0x013C);
        Device device = new Device(make, model, lens, software, serial, lensSerial, owner, artist, copyright, host);

        // ---- location ---------------------------------------------------------------------
        Location location = readLocation(md, index);
        if (location != null) {
            findings.add(new Finding("CRITICAL", "Location", "Exact GPS coordinates are embedded",
                    String.format("%.6f, %.6f", location.latitude(), location.longitude())
                            + (location.altitude() != null ? String.format(" at %.0f m altitude", location.altitude()) : "")
                            + (location.direction() != null ? String.format(", camera facing %.0f°", location.direction()) : "")
                            + ". Anyone who receives this file can see where it was taken, usually to within a few metres.", 45));
        }
        boolean locationRemoved = location == null && gpsBlanked(md);
        String iptcPlace = join(index.first("Sub-location", "Iptc4xmpCore:Location"),
                join(index.first("City", "photoshop:City"), index.first("Country/Primary Location Name", "photoshop:Country")));
        if (iptcPlace != null) {
            findings.add(new Finding("HIGH", "Location", "A place name is written into the file",
                    "Caption metadata names the location: " + iptcPlace + ".", 20));
        }

        // ---- capture & timeline -----------------------------------------------------------
        String original = exifDate(MetadataService.exif(md, 0x9003));
        String digitized = exifDate(MetadataService.exif(md, 0x9004));
        String modified = exifDate(MetadataService.exif(md, 0x0132));
        String tz = or(MetadataService.exif(md, 0x9011), MetadataService.exif(md, 0x9010));
        // A modification date is never offered as the capture date: it only says when the file was last saved.
        String[][] dates = {
                {original, "EXIF"},
                {index.first("exif:DateTimeOriginal"), "XMP"},
                {digitized, "EXIF digitised"},
                {index.firstIn("ExifTool", "DateTimeOriginal"), "ExifTool"},
                {index.first("photoshop:DateCreated"), "XMP Photoshop"},
                {joinTime(index.firstIn("IPTC", "Date Created"), index.firstIn("IPTC", "Time Created")), "IPTC"},
                {index.first("xmp:CreateDate"), "XMP created"},
                {index.firstIn("ExifTool", "CreateDate"), "ExifTool created"}};
        String takenAt = null, takenAtSource = null;
        for (String[] d : dates) {
            Matcher m = d[0] == null ? null : ANY_DATE.matcher(d[0].trim());
            if (m == null || !m.matches() || m.group(1).equals("0000")) continue;
            takenAt = m.group(1) + "-" + m.group(2) + "-" + m.group(3)
                    + (m.group(4) == null ? "" : " " + m.group(4) + (m.group(5) == null ? ":00" : m.group(5)));
            takenAtSource = d[1];
            if (tz == null && m.group(6) != null) tz = m.group(6).equals("Z") ? "+00:00" : m.group(6);
            break;
        }
        boolean modifiedAfter = original != null && modified != null && !original.equals(modified);

        List<TimelineEvent> timeline = new ArrayList<>();
        addEvent(timeline, original, "Photo taken", "EXIF DateTimeOriginal");
        if (digitized != null && !digitized.equals(original)) addEvent(timeline, digitized, "Digitised", "EXIF DateTimeDigitized");
        if (takenAtSource != null && takenAtSource.matches("ExifTool|IPTC")) {
            addEvent(timeline, takenAt, "Photo taken", takenAtSource);
        }
        if (modified != null && !modified.equals(original)) addEvent(timeline, modified, "File modified", "EXIF DateTime");
        if (location != null) addEvent(timeline, location.gpsTimestampUtc(), "GPS satellite fix (UTC)", "EXIF GPS");
        addEvent(timeline, isoDate(index.first("xmp:CreateDate")), "Created", "XMP");
        addEvent(timeline, isoDate(index.first("xmp:ModifyDate")), "Edited", "XMP");
        addEvent(timeline, isoDate(index.first("xmp:MetadataDate")), "Metadata rewritten", "XMP");
        addEvent(timeline, isoDate(index.first("photoshop:DateCreated")), "Created", "XMP Photoshop");
        addEvent(timeline, index.first("Last Modification Time"), "Last modified", "PNG tIME chunk");

        Capture capture = new Capture(takenAt, takenAtSource, tz,
                MetadataService.exif(md, 0x829A), MetadataService.exif(md, 0x829D), MetadataService.exif(md, 0x8827),
                MetadataService.exif(md, 0x920A), MetadataService.exif(md, 0xA405), MetadataService.exif(md, 0x9209),
                MetadataService.exifInt(md, 0x0112));

        // ---- origin -----------------------------------------------------------------------
        Origin origin = originAnalyzer.analyze(filename, format, width, height, jpeg, index, make, model, software,
                takenAt, modifiedAfter, hidden);
        addEvent(timeline, origin.filenameDate(), "Date in filename", "Filename");
        timeline.sort(Comparator.comparing(TimelineEvent::when));

        // ---- findings ---------------------------------------------------------------------
        if (serial != null || lensSerial != null) {
            findings.add(new Finding("HIGH", "Device", "Hardware serial number",
                    "Serial " + or(serial, lensSerial) + " uniquely identifies this exact camera. Every photo it takes "
                            + "carries the same number, so separate images can be linked to one owner.", 18));
        }
        if (owner != null || artist != null) {
            findings.add(new Finding("HIGH", "Identity", "A person's name is embedded",
                    "Owner / author field: " + or(owner, artist) + ".", 18));
        }
        if (make != null || model != null) {
            findings.add(new Finding("MEDIUM", "Device", "Capture device identified",
                    deviceName(make, model) + (lens != null ? " with " + lens : "") + ".", 8));
        }
        if (takenAt != null) {
            findings.add(new Finding("MEDIUM", "Time", "Capture time recorded",
                    "Taken " + takenAt + (tz != null ? " (UTC" + tz + ")" : "") + ". Combined with a location this "
                            + "places a person at a specific spot at a specific moment.", 8));
        } else if (origin.filenameDate() != null) {
            findings.add(new Finding("LOW", "Time", "Date leaked by the filename",
                    "The metadata is gone, but the filename still says " + origin.filenameDate() + ".", 4));
        }
        if (modifiedAfter) {
            findings.add(new Finding("LOW", "History", "Modified after capture",
                    "Taken " + original + " but rewritten " + modified + (software != null ? " by " + software : "") + ".", 3));
        }
        if (software != null) {
            findings.add(new Finding("LOW", "Software", "Software version recorded",
                    software + (make != null && PHONE_MAKERS.matcher(make).find() ? ". On phones this is the OS build, which narrows down the device and its patch level."
                            : ". Shows which program last wrote this file."), 3));
        }
        // iPhones write their own model name here, which says nothing new.
        if (host != null && !host.equalsIgnoreCase(model)) {
            findings.add(new Finding("MEDIUM", "Device", "Computer name recorded", "Host computer: " + host + ".", 8));
        }
        List<Tag> ids = index.matching(UNIQUE_ID);
        if (!ids.isEmpty()) {
            findings.add(new Finding("LOW", "Tracking", "Unique document identifiers",
                    ids.size() + " ID(s) such as " + ids.get(0).value() + " let copies of this image be matched to each other.", 4));
        }
        String fbmd = index.first("Special Instructions");
        if (fbmd != null && fbmd.startsWith("FBMD")) {
            findings.add(new Finding("MEDIUM", "Tracking", "Facebook / Instagram tracking tag",
                    "An FBMD identifier was written by Meta when this image was downloaded. It lets Meta recognise "
                            + "the file if it is uploaded again.", 10));
            hidden.items.add(0, new HiddenItem("tracking", "Meta tracking identifier (FBMD)",
                    "Written into the IPTC block of every image served by Facebook and Instagram.", fbmd.length(), null, fbmd));
        }
        List<Tag> faces = index.matching(FACES).stream()
                .filter(t -> !t.value().matches("(?i)^(off|no|none|0|not detected|n/a).*")).toList();
        if (!faces.isEmpty()) {
            findings.add(new Finding("LOW", "Content", "Face-detection data recorded",
                    "The camera or an editor saved face-detection or person-tag data (" + faces.get(0).name() + ").", 3));
        }
        String caption = index.first("Caption/Abstract", "dc:description[1]", "Image Description", "User Comment");
        String keywords = index.first("Keywords", "dc:subject[1]");
        if (caption != null || keywords != null) {
            findings.add(new Finding("LOW", "Content", "Caption or keywords embedded",
                    or(caption, keywords).length() > 160 ? or(caption, keywords).substring(0, 160) + "…" : or(caption, keywords), 4));
        }

        // ---- embedded thumbnail -----------------------------------------------------------
        Thumbnail thumbnail = readThumbnail(bytes, md, jpeg);
        if (thumbnail != null) {
            if (thumbnail.differsFromImage()) {
                findings.add(new Finding("HIGH", "Hidden data", "Embedded preview does not match the image",
                        "The file carries a small preview that looks different from the main picture. That happens when "
                                + "an image is cropped or edited by software that forgets to update the preview, and the "
                                + "preview still shows the original.", 20));
            } else {
                findings.add(new Finding("INFO", "Hidden data", "Embedded preview thumbnail",
                        "A " + thumbnail.width() + " × " + thumbnail.height() + " copy of the picture is stored inside the metadata.", 1));
            }
        }

        for (HiddenItem item : hidden.items) {
            switch (item.type()) {
                case "video" -> findings.add(new Finding("HIGH", "Hidden data", item.title(),
                        Bytes.humanSize(item.sizeBytes()) + " of video and audio travel with this still image.", 18));
                case "archive", "binary" -> findings.add(new Finding("HIGH", "Hidden data", item.title(),
                        Bytes.humanSize(item.sizeBytes()) + " of non-image data is attached to the end of the file.", 18));
                case "image" -> findings.add(new Finding("LOW", "Hidden data", item.title(),
                        "A second image (" + Bytes.humanSize(item.sizeBytes()) + ") is stored after the main one.", 3));
                case "ai-prompt" -> findings.add(new Finding("MEDIUM", "Hidden data", "AI prompt and settings embedded",
                        "The full generation prompt is readable by anyone with the file.", 8));
                case "text" -> findings.add(new Finding("LOW", "Hidden data", item.title(), "Free text is stored in the file.", 3));
                case "credentials" -> findings.add(new Finding("INFO", "Provenance", item.title(),
                        "Signed provenance data is present.", 1));
                default -> { }
            }
        }

        // ---- score ------------------------------------------------------------------------
        findings.sort(Comparator.comparingInt((Finding f) -> severityRank(f.severity())).thenComparing(f -> -f.points()));
        int score = Math.min(100, findings.stream().mapToInt(Finding::points).sum());
        String level = score >= 70 ? "CRITICAL" : score >= 40 ? "HIGH" : score >= 15 ? "MEDIUM" : score > 0 ? "LOW" : "CLEAN";

        FileInfo file = new FileInfo(filename, bytes.length, format, Bytes.mime(format), width, height, sha256(bytes));
        return new AnalysisReport(file, score, level, summarise(findings, location),
                findings, location, locationRemoved, device, capture, origin, timeline, hidden.items, thumbnail,
                index.groups(), index.embeddedCount(), engines());
    }

    // ------------------------------------------------------------------------------------------

    /** Android's photo picker keeps the GPS fields but overwrites the position with zeros. */
    private static boolean gpsBlanked(Metadata md) {
        if (md == null) return false;
        for (GpsDirectory gps : md.getDirectoriesOfType(GpsDirectory.class)) {
            Rational[] lat = gps.getRationalArray(GpsDirectory.TAG_LATITUDE);
            Rational[] lon = gps.getRationalArray(GpsDirectory.TAG_LONGITUDE);
            if (lat != null && lon != null && allZero(lat) && allZero(lon)) return true;
        }
        return false;
    }

    private static boolean allZero(Rational[] values) {
        for (Rational r : values) if (r.getNumerator() != 0) return false;
        return true;
    }

    private Location readLocation(Metadata md, TagIndex index) {
        if (md != null) {
            for (GpsDirectory gps : md.getDirectoriesOfType(GpsDirectory.class)) {
                GeoLocation g = gps.getGeoLocation();
                if (g == null || g.isZero()) continue;
                Double altitude = null;
                Rational alt = gps.getRational(GpsDirectory.TAG_ALTITUDE);
                if (alt != null) {
                    Integer ref = gps.getInteger(GpsDirectory.TAG_ALTITUDE_REF);
                    altitude = alt.doubleValue() * (ref != null && ref == 1 ? -1 : 1);
                }
                Date fix = gps.getGpsDate();
                String fixUtc = null;
                if (fix != null) {
                    SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss");
                    f.setTimeZone(TimeZone.getTimeZone("UTC"));
                    fixUtc = f.format(fix);
                }
                return new Location(g.getLatitude(), g.getLongitude(), altitude,
                        gps.getDoubleObject(GpsDirectory.TAG_IMG_DIRECTION), gps.getDescription(GpsDirectory.TAG_SPEED),
                        gps.getDoubleObject(GpsDirectory.TAG_H_POSITIONING_ERROR), fixUtc, "EXIF GPS");
            }
        }
        Double lat = coordinate(index.first("exif:GPSLatitude"));
        Double lon = coordinate(index.first("exif:GPSLongitude"));
        String source = "XMP";
        if (lat == null || lon == null) {
            lat = coordinate(index.firstIn("Composite", "GPSLatitude"));
            lon = coordinate(index.firstIn("Composite", "GPSLongitude"));
            source = "ExifTool";
        }
        if (lat == null || lon == null || (lat == 0 && lon == 0)) return null;
        return new Location(lat, lon, null, null, null, null, null, source);
    }

    /** Parses "6,55.626N" (XMP) and "6.9271000 N" (ExifTool). */
    private static Double coordinate(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        Matcher m = XMP_DM.matcher(s);
        if (m.matches()) {
            double v = Double.parseDouble(m.group(1)) + Double.parseDouble(m.group(2)) / 60
                    + (m.group(3) != null ? Double.parseDouble(m.group(3)) / 3600 : 0);
            return "SW".contains(m.group(4)) ? -v : v;
        }
        m = DECIMAL_REF.matcher(s);
        if (m.matches()) {
            double v = Double.parseDouble(m.group(1));
            return m.group(2) != null && "SW".contains(m.group(2)) ? -Math.abs(v) : v;
        }
        return null;
    }

    private Thumbnail readThumbnail(byte[] bytes, Metadata md, JpegStructure jpeg) {
        if (jpeg == null || md == null) return null;
        JpegStructure.Segment exif = jpeg.firstSegment(bytes, 0xE1, "Exif\0\0");
        ExifThumbnailDirectory dir = md.getFirstDirectoryOfType(ExifThumbnailDirectory.class);
        if (exif == null || dir == null) return null;
        Integer offset = dir.getAdjustedThumbnailOffset();
        Integer length = dir.getInteger(ExifThumbnailDirectory.TAG_THUMBNAIL_LENGTH);
        if (offset == null || length == null || length < 64) return null;
        int start = exif.dataOffset() + offset;
        int segmentEnd = exif.dataOffset() + exif.dataLength();
        if (start + length > segmentEnd || !JpegStructure.isJpeg(bytes, start)) {
            start = Bytes.indexOf(bytes, "ÿØÿ", exif.dataOffset() + 12, segmentEnd);
            if (start < 0) return null;
            length = segmentEnd - start;
        }
        BufferedImage thumb = Bytes.decode(bytes, start, length, 0);
        if (thumb == null) return null;
        BufferedImage main = Bytes.decode(bytes, 256);
        boolean differs = main != null && differs(main, thumb);
        Integer orientation = MetadataService.exifInt(md, 0x0112);
        BufferedImage upright = Bytes.orient(Bytes.toRgb(thumb, 0), orientation == null ? 1 : orientation);
        return new Thumbnail(Bytes.jpegDataUrl(upright, 0), thumb.getWidth(), thumb.getHeight(), length, differs);
    }

    /** Structural comparison on 24×24 greyscale grids; tolerant of letterboxing and recompression. */
    private static boolean differs(BufferedImage main, BufferedImage thumb) {
        double a = (double) main.getWidth() / main.getHeight();
        double b = (double) thumb.getWidth() / thumb.getHeight();
        double[] t = grey(trimBars(thumb));
        double[] m = grey(main);
        double corr = correlation(m, t);
        // Rotated originals keep an unrotated thumbnail; compare aspect only when content also disagrees.
        return corr < 0.72 && (Math.abs(a - b) / a > 0.02 || corr < 0.5);
    }

    private static BufferedImage trimBars(BufferedImage img) {
        int w = img.getWidth(), h = img.getHeight();
        int top = 0, bottom = h - 1;
        while (top < h / 3 && rowDark(img, top)) top++;
        while (bottom > h * 2 / 3 && rowDark(img, bottom)) bottom--;
        return top == 0 && bottom == h - 1 ? img : img.getSubimage(0, top, w, bottom - top + 1);
    }

    private static boolean rowDark(BufferedImage img, int y) {
        long sum = 0;
        for (int x = 0; x < img.getWidth(); x++) {
            int rgb = img.getRGB(x, y);
            sum += ((rgb >> 16) & 0xFF) + ((rgb >> 8) & 0xFF) + (rgb & 0xFF);
        }
        return sum / (3.0 * img.getWidth()) < 10;
    }

    private static double[] grey(BufferedImage img) {
        BufferedImage small = new BufferedImage(24, 24, BufferedImage.TYPE_INT_RGB);
        java.awt.Graphics2D g = small.createGraphics();
        g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.drawImage(Bytes.toRgb(img, 96), 0, 0, 24, 24, null);
        g.dispose();
        double[] out = new double[576];
        for (int i = 0; i < 576; i++) {
            int rgb = small.getRGB(i % 24, i / 24);
            out[i] = 0.299 * ((rgb >> 16) & 0xFF) + 0.587 * ((rgb >> 8) & 0xFF) + 0.114 * (rgb & 0xFF);
        }
        return out;
    }

    private static double correlation(double[] a, double[] b) {
        double ma = 0, mb = 0;
        for (int i = 0; i < a.length; i++) {
            ma += a[i];
            mb += b[i];
        }
        ma /= a.length;
        mb /= b.length;
        double num = 0, da = 0, db = 0;
        for (int i = 0; i < a.length; i++) {
            num += (a[i] - ma) * (b[i] - mb);
            da += (a[i] - ma) * (a[i] - ma);
            db += (b[i] - mb) * (b[i] - mb);
        }
        // Flat images (a blank wall) have no structure to compare.
        return da < 1 || db < 1 ? 1 : num / Math.sqrt(da * db);
    }

    private static String summarise(List<Finding> findings, Location location) {
        if (findings.stream().mapToInt(Finding::points).sum() == 0) {
            return "This file holds no personal data.";
        }
        Set<String> exposed = new LinkedHashSet<>();
        if (location != null) exposed.add("the exact place it was taken");
        for (Finding f : findings) {
            switch (f.category()) {
                case "Identity" -> exposed.add("a person's identity");
                case "Device" -> exposed.add("the device that took it");
                case "Time" -> exposed.add("when it was taken");
                case "Hidden data" -> { if (f.points() >= 8) exposed.add("hidden content a viewer never shows"); }
                case "Tracking" -> exposed.add("identifiers that link copies together");
                default -> { }
            }
        }
        String list = String.join(", ", exposed);
        int last = list.lastIndexOf(", ");
        if (last > 0) list = list.substring(0, last) + " and" + list.substring(last + 1);
        return "This file reveals " + (list.isEmpty() ? "some minor details" : list) + ".";
    }

    private static int severityRank(String s) {
        return switch (s) {
            case "CRITICAL" -> 0;
            case "HIGH" -> 1;
            case "MEDIUM" -> 2;
            case "LOW" -> 3;
            default -> 4;
        };
    }

    private static void addEvent(List<TimelineEvent> timeline, String when, String label, String source) {
        if (when == null || when.isBlank()) return;
        for (TimelineEvent e : timeline) {
            if (e.when().equals(when) && e.label().equals(label)) return;
        }
        timeline.add(new TimelineEvent(when, label, source));
    }

    /** "2024:01:15 12:34:56" -> "2024-01-15 12:34:56"; null for empty or zeroed dates. */
    private static String exifDate(String raw) {
        if (raw == null) return null;
        Matcher m = EXIF_DATE.matcher(raw.trim());
        if (!m.matches() || m.group(1).equals("0000")) return null;
        return m.group(1) + "-" + m.group(2) + "-" + m.group(3) + " " + m.group(4);
    }

    private static String isoDate(String raw) {
        if (raw == null || raw.length() < 10) return null;
        String s = raw.trim().replace('T', ' ');
        return s.length() > 19 ? s.substring(0, 19) + " (" + s.substring(19).trim() + ")" : s;
    }

    private static int[] dimensions(byte[] bytes) {
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(in);
            if (!readers.hasNext()) return null;
            ImageReader reader = readers.next();
            try {
                reader.setInput(in, true, true);
                return new int[]{reader.getWidth(0), reader.getHeight(0)};
            } finally {
                reader.dispose();
            }
        } catch (Exception e) {
            return null;
        }
    }

    private static Integer leadingInt(String s) {
        if (s == null) return null;
        Matcher m = Pattern.compile("^(\\d+)").matcher(s.trim());
        return m.find() ? Integer.valueOf(m.group(1)) : null;
    }

    private static String firstValue(List<Tag> tags, Pattern excludeName) {
        for (Tag t : tags) {
            if (excludeName != null && excludeName.matcher(TagIndex.norm(t.name())).find()) continue;
            if (!t.value().isBlank() && !t.value().matches("0+|[Uu]nknown.*")) return t.value();
        }
        return null;
    }

    private static String or(String a, String b) {
        return a != null && !a.isBlank() ? a : (b != null && !b.isBlank() ? b : null);
    }

    /** "NIKON D3S" rather than "NIKON CORPORATION NIKON D3S". */
    static String deviceName(String make, String model) {
        if (make == null || model == null) return make == null ? model : make;
        String brand = make.trim().split("\\s+")[0];
        return model.toLowerCase(Locale.ROOT).startsWith(brand.toLowerCase(Locale.ROOT)) ? model : make + " " + model;
    }

    private static String joinTime(String date, String time) {
        return date == null || time == null ? date : date + " " + time;
    }

    private static String join(String a, String b) {
        if (a == null) return b;
        if (b == null) return a;
        return b.toLowerCase().startsWith(a.toLowerCase()) ? b : a + " " + b;
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (Exception e) {
            return null;
        }
    }
}
