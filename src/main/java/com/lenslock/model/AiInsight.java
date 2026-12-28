package com.lenslock.model;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;

import java.util.List;

/** What a stranger could work out from the pixels alone. Filled in by the vision model. */
public record AiInsight(
        @JsonPropertyDescription("Two or three sentences describing the scene.")
        String sceneSummary,
        @JsonPropertyDescription("Kind of place, e.g. 'home interior', 'city street', 'office', 'beach'.")
        String settingType,
        LocationEstimate locationEstimate,
        @JsonPropertyDescription("Each visual clue that narrows down where this was taken.")
        List<Clue> locationClues,
        @JsonPropertyDescription("Time of day / season / era estimate with the evidence, or 'Not determinable'.")
        String timeEstimate,
        @JsonPropertyDescription("Legible text in the image, transcribed exactly: signs, screens, documents, plates, labels.")
        List<String> visibleText,
        @JsonPropertyDescription("Things in frame that expose personal information.")
        List<SensitiveItem> sensitiveItems,
        @JsonPropertyDescription("Number of people visible. Never identify them.")
        int peopleCount,
        @JsonPropertyDescription("LOW, MEDIUM or HIGH: how much the visible content alone exposes.")
        String exposureLevel,
        @JsonPropertyDescription("Concrete steps to make this image safer to share, e.g. what to crop or blur.")
        List<String> recommendations) {

    public record LocationEstimate(
            @JsonPropertyDescription("Most specific place the evidence supports, e.g. 'Colombo, Sri Lanka' or 'Unknown'.")
            String bestGuess,
            @JsonPropertyDescription("NONE, LOW, MEDIUM or HIGH")
            String confidence,
            @JsonPropertyDescription("One sentence on why.")
            String reasoning) {}

    public record Clue(String clue, String inference) {}

    public record SensitiveItem(
            String item,
            @JsonPropertyDescription("LOW, MEDIUM or HIGH")
            String risk,
            String why) {}
}
