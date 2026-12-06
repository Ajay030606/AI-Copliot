package com.copilot.video.timeline;

import java.util.Map;

public final class EffectNames {
    private EffectNames() {}

    public static final String FIRE = "overlay.fire";

    private static final Map<String, String> LABELS = Map.of(FIRE, "Fire Overlay");

    public static String label(String type) {
        return LABELS.getOrDefault(type, type);
    }
}
