package com.lenslock.service;

import com.drew.imaging.ImageMetadataReader;
import com.drew.metadata.Directory;
import com.drew.metadata.Metadata;
import com.drew.metadata.exif.ExifDirectoryBase;
import com.drew.metadata.xmp.XmpDirectory;
import com.lenslock.forensics.TagIndex;
import com.lenslock.model.AnalysisReport.Tag;
import org.springframework.stereotype.Service;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Reads every metadata directory (EXIF, maker notes, XMP, IPTC, ICC, PNG text…) into a {@link TagIndex}. */
@Service
public class MetadataService {

    private static final Pattern STRUCTURAL = Pattern.compile(
            "(?i)^(file type|file|jpeg|huffman|jfif|jfxx|adobe jpeg|webp|heif|quicktime.*|mp4.*|bmp header|ducky|"
                    + "gif (header|control|image|animation)|png-(ihdr|plte|srgb|gama|chrm|phys|sbit|trns|bkgd|iccp))$");
    private static final int MAX_VALUE = 2000;

    public record Result(Metadata metadata, TagIndex index) {}

    public Result read(byte[] bytes) {
        TagIndex index = new TagIndex();
        Metadata metadata = null;
        try {
            metadata = ImageMetadataReader.readMetadata(new ByteArrayInputStream(bytes), bytes.length);
        } catch (Exception | StackOverflowError ignored) {
            // Unknown or damaged container: the byte-level passes still run.
        }
        if (metadata == null) return new Result(null, index);

        Map<String, Integer> seen = new HashMap<>();
        for (Directory dir : metadata.getDirectories()) {
            List<Tag> tags = new ArrayList<>();
            for (com.drew.metadata.Tag t : dir.getTags()) {
                String value;
                try {
                    value = t.getDescription();
                } catch (Exception e) {
                    value = null;
                }
                if (value != null && !value.isBlank()) tags.add(new Tag(t.getTagName(), clip(value)));
            }
            if (dir instanceof XmpDirectory xmp) {
                for (Map.Entry<String, String> e : xmp.getXmpProperties().entrySet()) {
                    if (e.getValue() != null && !e.getValue().isBlank() && tags.size() < 600) {
                        tags.add(new Tag(e.getKey(), clip(e.getValue())));
                    }
                }
            }
            if (tags.isEmpty()) continue;
            String name = dir.getName();
            int n = seen.merge(name, 1, Integer::sum);
            String source = STRUCTURAL.matcher(name).matches() ? TagIndex.STRUCTURE
                    : name.equalsIgnoreCase("ICC Profile") ? TagIndex.COLOR : TagIndex.EMBEDDED;
            index.add(n > 1 ? name + " #" + n : name, source, tags);
        }
        return new Result(metadata, index);
    }

    /** First non-blank value of an EXIF tag across IFD0 / SubIFD / IFD1. */
    public static String exif(Metadata md, int tag) {
        if (md == null) return null;
        for (ExifDirectoryBase d : md.getDirectoriesOfType(ExifDirectoryBase.class)) {
            if (!d.containsTag(tag)) continue;
            String v = null;
            try {
                v = d.getDescription(tag);
            } catch (Exception ignored) {
                // fall through to the raw value
            }
            if (v == null) v = d.getString(tag);
            if (v != null && !v.isBlank()) return v.trim();
        }
        return null;
    }

    public static Integer exifInt(Metadata md, int tag) {
        if (md == null) return null;
        for (ExifDirectoryBase d : md.getDirectoriesOfType(ExifDirectoryBase.class)) {
            Integer v = d.getInteger(tag);
            if (v != null) return v;
        }
        return null;
    }

    private static String clip(String v) {
        v = v.trim();
        return v.length() > MAX_VALUE ? v.substring(0, MAX_VALUE) + "… (" + v.length() + " chars)" : v;
    }
}
