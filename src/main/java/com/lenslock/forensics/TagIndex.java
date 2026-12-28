package com.lenslock.forensics;

import com.lenslock.model.AnalysisReport.MetadataGroup;
import com.lenslock.model.AnalysisReport.Tag;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** All tags from every engine, searchable by a normalised tag name ("Lens Serial Number" == "LensSerialNumber"). */
public final class TagIndex {

    /** Sources that describe the container rather than data someone embedded. */
    public static final String STRUCTURE = "structure";
    public static final String COLOR = "color";
    public static final String EMBEDDED = "embedded";
    public static final String EXIFTOOL = "exiftool";

    private record Entry(String group, String name, String norm, String value) {}

    private final List<MetadataGroup> groups = new ArrayList<>();
    private final List<Entry> entries = new ArrayList<>();

    public static String norm(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    public void add(String group, String source, List<Tag> tags) {
        groups.add(new MetadataGroup(group, source, tags));
        for (Tag t : tags) entries.add(new Entry(group, t.name(), norm(t.name()), t.value()));
    }

    public List<MetadataGroup> groups() {
        return groups;
    }

    /** Value of the first tag whose normalised name equals one of the given names, in argument order. */
    public String first(String... names) {
        for (String n : names) {
            String want = norm(n);
            for (Entry e : entries) {
                if (e.norm.equals(want)) return e.value;
            }
        }
        return null;
    }

    public String firstIn(String groupContains, String name) {
        String want = norm(name);
        for (Entry e : entries) {
            if (e.norm.equals(want) && e.group.toLowerCase(Locale.ROOT).contains(groupContains.toLowerCase(Locale.ROOT))) {
                return e.value;
            }
        }
        return null;
    }

    /** Tags whose normalised name matches the pattern, labelled "Group › Name". */
    public List<Tag> matching(Pattern normalisedName) {
        List<Tag> out = new ArrayList<>();
        for (Entry e : entries) {
            if (normalisedName.matcher(e.norm).find()) out.add(new Tag(e.group + " › " + e.name, e.value));
        }
        return out;
    }

    /** Number of tags that were embedded in the file (excludes container structure and colour profile). */
    public int embeddedCount() {
        int n = 0;
        for (MetadataGroup g : groups) {
            if (EMBEDDED.equals(g.source())) n += g.tags().size();
        }
        return n;
    }
}
