package com.copilot.video.ai;

/** Every structured editing operation the engine accepts (from the AI, the rule-based fallback or manual UI edits). */
public enum OperationType {
    // clip editing
    TRIM_START, TRIM_END, TRIM_CLIP, SPLIT_CLIP, MERGE_CLIPS, DELETE_CLIP, DUPLICATE_CLIP, MOVE_CLIP, SET_SPEED, REVERSE_CLIP,
    // visual effects
    ADD_EFFECT, UPDATE_EFFECT, REMOVE_EFFECT, ADJUST_COLOR,
    // transitions
    ADD_TRANSITION,
    // text
    ADD_TEXT, UPDATE_TEXT,
    // audio
    ADD_AUDIO, SET_VOLUME, MUTE_ORIGINAL_AUDIO, AUDIO_FADE
}
