package com.copilot.video.timeline;

import java.util.Map;
import java.util.Set;

/** Effect type identifiers stored in effects.effect_type. */
public final class EffectNames {
    private EffectNames() {}

    // Overlays: media-less clips on the overlay track (V3)
    public static final String FIRE = "overlay.fire";
    public static final String SMOKE = "overlay.smoke";
    // Filters: attached to a media clip, or a timed adjustment clip on V3
    public static final String GLITCH = "filter.glitch";
    public static final String GLOW = "filter.glow";
    public static final String BLUR = "filter.blur";
    public static final String BW = "filter.bw";
    public static final String COLOR = "adjust.color";
    // Transitions: attached to a media clip
    public static final String FADE_IN = "transition.fade_in";
    public static final String FADE_OUT = "transition.fade_out";
    public static final String DISSOLVE = "transition.dissolve";
    public static final String GLITCH_TRANSITION = "transition.glitch";
    // Text: media-less clips on the text track (T1)
    public static final String TEXT = "text.title";
    // Audio: attached to a clip with audio
    public static final String AUDIO_FADE_IN = "audio.fade_in";
    public static final String AUDIO_FADE_OUT = "audio.fade_out";

    /** Short names used by the AI / API ("fire") mapped to stored types. */
    public static final Map<String, String> KINDS = Map.ofEntries(
            Map.entry("fire", FIRE), Map.entry("smoke", SMOKE), Map.entry("glitch", GLITCH), Map.entry("glow", GLOW),
            Map.entry("blur", BLUR), Map.entry("bw", BW), Map.entry("black_and_white", BW), Map.entry("color", COLOR),
            Map.entry("fade_in", FADE_IN), Map.entry("fade_out", FADE_OUT), Map.entry("cross_dissolve", DISSOLVE),
            Map.entry("dissolve", DISSOLVE), Map.entry("glitch_transition", GLITCH_TRANSITION), Map.entry("text", TEXT),
            Map.entry("audio_fade_in", AUDIO_FADE_IN), Map.entry("audio_fade_out", AUDIO_FADE_OUT));

    public static final Set<String> OVERLAYS = Set.of(FIRE, SMOKE);
    public static final Set<String> FILTERS = Set.of(GLITCH, GLOW, BLUR, BW, COLOR);
    public static final Set<String> TRANSITIONS = Set.of(FADE_IN, FADE_OUT, DISSOLVE, GLITCH_TRANSITION);

    private static final Map<String, String> LABELS = Map.ofEntries(
            Map.entry(FIRE, "Fire Overlay"), Map.entry(SMOKE, "Smoke Overlay"), Map.entry(GLITCH, "Glitch"), Map.entry(GLOW, "Glow"),
            Map.entry(BLUR, "Blur"), Map.entry(BW, "Black & White"), Map.entry(COLOR, "Color Adjust"), Map.entry(FADE_IN, "Fade In"),
            Map.entry(FADE_OUT, "Fade Out"), Map.entry(DISSOLVE, "Cross Dissolve"), Map.entry(GLITCH_TRANSITION, "Glitch Transition"),
            Map.entry(TEXT, "Text"), Map.entry(AUDIO_FADE_IN, "Audio Fade In"), Map.entry(AUDIO_FADE_OUT, "Audio Fade Out"));

    public static String label(String type) {
        return LABELS.getOrDefault(type, type);
    }

    /** Short kind for a stored type ("overlay.fire" -> "fire"). */
    public static String kind(String type) {
        return switch (type) {
            case BW -> "bw";
            case DISSOLVE -> "cross_dissolve";
            case GLITCH_TRANSITION -> "glitch_transition";
            case AUDIO_FADE_IN -> "audio_fade_in";
            case AUDIO_FADE_OUT -> "audio_fade_out";
            case TEXT -> "text";
            default -> type.substring(type.indexOf('.') + 1);
        };
    }
}
