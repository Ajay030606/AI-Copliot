package com.copilot.video.render;

import com.copilot.video.timeline.EffectNames;
import com.copilot.video.timeline.TimelineDtos.ClipResponse;
import com.copilot.video.timeline.TimelineDtos.EffectView;
import com.copilot.video.timeline.TimelineDtos.TimelineResponse;
import com.copilot.video.timeline.TrackType;
import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Writes title clips as a temporary ASS subtitle file rendered by FFmpeg/libass. */
final class AssTitleFile {
    private AssTitleFile() {}

    static Path write(TimelineResponse timeline, int width, int height, Path output) throws IOException {
        List<ClipResponse> titles = timeline.tracks().stream()
                .filter(t -> t.type() == TrackType.TEXT && !t.muted())
                .flatMap(t -> t.clips().stream())
                .filter(c -> textEffect(c) != null)
                .toList();
        if (titles.isEmpty()) return null;

        int playResX = 1920;
        int playResY = Math.max(1, (int) Math.round(playResX * (height / (double) width)));
        List<String> styles = new ArrayList<>();
        List<String> events = new ArrayList<>();
        for (int i = 0; i < titles.size(); i++) {
            ClipResponse clip = titles.get(i);
            JsonNode p = textEffect(clip).params();
            Position pos = position(p.path("position").asText("center"), playResX, playResY);
            int cssSize = Math.max(12, Math.min(240, p.path("fontSize").asInt(64)));
            // ASS sizes are typographic points while the browser uses CSS pixels (96 dpi): 1 px = 0.75 pt.
            // ScaleX compensates DejaVu/libass's wider point metrics; spacing mirrors Tailwind tracking-wide.
            int size = (int) Math.round(cssSize * 4.0 / 3.0);
            double spacing = cssSize * 0.025;
            String color = assColor(p.path("color").asText("#ffffff"), p.path("opacity").asDouble(1));
            String style = "Title" + i;
            styles.add(String.format(Locale.ROOT,
                    "Style: %s,DejaVu Sans,%d,%s,%s,&H80000000,&H80000000,-1,0,0,0,90,100,%.2f,0,1,0,2,%d,%d,%d,%d,1",
                    style, size, color, color, spacing, pos.alignment(), pos.left(), pos.right(), pos.vertical()));
            long fadeMs = Math.min(180, Math.max(0, clip.durationMs() / 3));
            String text = escape(p.path("text").asText(""));
            events.add(String.format(Locale.ROOT, "Dialogue: 0,%s,%s,%s,,0,0,0,,{\\fad(%d,%d)}%s",
                    time(clip.startMs()), time(clip.startMs() + clip.durationMs()), style, fadeMs, fadeMs, text));
        }

        String ass = "[Script Info]\nScriptType: v4.00+\nPlayResX: " + playResX + "\nPlayResY: " + playResY
                + "\nScaledBorderAndShadow: yes\nWrapStyle: 0\n\n[V4+ Styles]\n"
                + "Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding\n"
                + String.join("\n", styles)
                + "\n\n[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n"
                + String.join("\n", events) + "\n";
        Path file = output.resolveSibling(output.getFileName() + ".titles.ass");
        Files.writeString(file, ass, StandardCharsets.UTF_8);
        return file;
    }

    private static EffectView textEffect(ClipResponse c) {
        return c.effects().stream().filter(e -> EffectNames.TEXT.equals(e.type())).findFirst().orElse(null);
    }

    private record Position(int alignment, int left, int right, int vertical) {}

    private static Position position(String value, int w, int h) {
        return switch (value) {
            case "top" -> new Position(8, 0, 0, pct(h, 0.07));
            case "bottom" -> new Position(2, 0, 0, pct(h, 0.07));
            case "lower-third" -> new Position(1, pct(w, 0.10), pct(w, 0.34), pct(h, 0.16));
            default -> new Position(5, 0, 0, 0);
        };
    }

    private static int pct(int value, double ratio) {
        return (int) Math.round(value * ratio);
    }

    private static String assColor(String value, double opacity) {
        String hex = value != null && value.matches("#[0-9a-fA-F]{6}") ? value.substring(1) : "ffffff";
        int alpha = (int) Math.round((1 - Math.max(0, Math.min(1, opacity))) * 255);
        return String.format(Locale.ROOT, "&H%02X%s%s%s", alpha, hex.substring(4, 6), hex.substring(2, 4), hex.substring(0, 2)).toUpperCase(Locale.ROOT);
    }

    private static String escape(String text) {
        return text.replace("\\", "\\\\").replace("{", "\\{").replace("}", "\\}")
                .replace("\r\n", "\\N").replace("\n", "\\N").replace("\r", "\\N");
    }

    private static String time(long ms) {
        long cs = Math.max(0, Math.round(ms / 10.0));
        return String.format(Locale.ROOT, "%d:%02d:%02d.%02d", cs / 360000, (cs / 6000) % 60, (cs / 100) % 60, cs % 100);
    }
}