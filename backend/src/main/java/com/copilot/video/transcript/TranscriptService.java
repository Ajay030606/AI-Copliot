package com.copilot.video.transcript;

import com.copilot.video.common.ApiException;
import com.copilot.video.media.StorageService;
import com.copilot.video.media.Video;
import com.copilot.video.media.VideoRepository;
import com.copilot.video.project.ProjectService;
import com.copilot.video.render.FfmpegService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class TranscriptService {
    /** Supported languages (ISO-639-1). null / "auto" = automatic detection. */
    static final Map<String, String> LANGS = Map.of("en", "English", "hi", "Hindi", "mr", "Marathi");
    /** Whisper reports the detected language by name; map the supported ones back to codes. */
    private static final Map<String, String> NAME_TO_CODE = Map.of("english", "en", "hindi", "hi", "marathi", "mr", "en", "en", "hi", "hi", "mr", "mr");
    private static final long MAX_AUDIO_BYTES = 24L * 1024 * 1024;

    private final TranscriptRepository transcripts;
    private final VideoRepository videos;
    private final ProjectService projects;
    private final StorageService storage;
    private final FfmpegService ffmpeg;
    private final GroqWhisperClient whisper;
    private final ObjectMapper mapper;

    public record Segment(String id, double start, double end, String text, boolean edited) {}

    public record TranscriptResponse(UUID mediaId, String status, String requestedLanguage, String detectedLanguage,
                                     String detectedLanguageName, boolean supportedLanguage, List<Segment> segments,
                                     String error, String model, OffsetDateTime updatedAt) {}

    private Video owned(UUID projectId, UUID mediaId, UUID userId) {
        projects.getOwned(projectId, userId);
        return videos.findByIdAndProject_Id(mediaId, projectId).orElseThrow(() -> ApiException.notFound("Media"));
    }

    public TranscriptResponse get(UUID projectId, UUID mediaId, UUID userId) {
        owned(projectId, mediaId, userId);
        return transcripts.findByVideoId(mediaId).map(t -> toResponse(mediaId, t))
                .orElse(new TranscriptResponse(mediaId, "NONE", null, null, null, true, List.of(), null, null, null));
    }

    /** Starts (or regenerates) transcription in the background; poll GET for the result. */
    public TranscriptResponse start(UUID projectId, UUID mediaId, UUID userId, String language) {
        Video v = owned(projectId, mediaId, userId);
        String lang = language == null || language.isBlank() || "auto".equalsIgnoreCase(language) ? null : language.toLowerCase(Locale.ROOT);
        if (lang != null && !LANGS.containsKey(lang)) throw ApiException.badRequest("Language must be auto, en (English), hi (Hindi) or mr (Marathi)");
        if (!whisper.configured()) throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Speech recognition is not configured (GROQ_API_KEY missing)");
        Path source = storage.resolve(v.getStorageKey());
        if (!ffmpeg.hasAudio(source)) throw ApiException.badRequest("This file has no audio track to transcribe");

        Transcript t = transcripts.findByVideoId(mediaId).orElseGet(Transcript::new);
        if ("PROCESSING".equals(t.getStatus()) && t.getUpdatedAt() != null && t.getUpdatedAt().isAfter(OffsetDateTime.now().minusMinutes(6))) {
            throw new ApiException(HttpStatus.CONFLICT, "Transcription is already running for this file");
        }
        t.setVideoId(mediaId);
        t.setStatus("PROCESSING");
        t.setRequestedLanguage(lang);
        t.setError(null);
        t.setModel(GroqWhisperClient.MODEL);
        t = transcripts.saveAndFlush(t);
        UUID id = t.getId();
        Thread.ofVirtual().start(() -> run(id, source, lang));
        return toResponse(mediaId, t);
    }

    private void run(UUID id, Path source, String lang) {
        Path audio = null;
        String error = null;
        String detected = null;
        String segments = null;
        try {
            audio = Files.createTempFile("stt-", ".ogg");
            if (!ffmpeg.extractSpeechAudio(source, audio) || Files.size(audio) == 0) {
                error = "Could not extract audio from this file";
            } else if (Files.size(audio) > MAX_AUDIO_BYTES) {
                error = "Audio is too long to transcribe in one pass (limit is about 2 hours)";
            } else {
                JsonNode r = whisper.transcribe(audio, lang);
                detected = lang != null ? lang : code(r.path("language").asText(null));
                List<double[]> silent = ffmpeg.silences(audio);
                ArrayNode out = mapper.createArrayNode();
                int i = 0;
                for (JsonNode s : r.path("segments")) {
                    String text = s.path("text").asText("").trim();
                    if (text.isEmpty()) continue;
                    double start = s.path("start").asDouble(), end = s.path("end").asDouble();
                    // Whisper folds leading/trailing silence into segments: snap edges that fall inside silence to the speech.
                    for (double[] q : silent) {
                        if (start >= q[0] - 0.05 && start < q[1] && q[1] < end - 0.2) start = q[1];
                        if (end > q[0] && end <= q[1] + 0.05 && q[0] > start + 0.2) end = q[0];
                    }
                    ObjectNode o = out.addObject();
                    o.put("id", "s" + (i++));
                    o.put("start", Math.round(start * 1000) / 1000.0);
                    o.put("end", Math.round(end * 1000) / 1000.0);
                    o.put("text", text);
                    o.put("originalText", text);
                }
                segments = mapper.writeValueAsString(out);
                if (out.isEmpty()) error = "No speech was recognised in this file";
            }
        } catch (GroqWhisperClient.WhisperException e) {
            log.warn("Whisper request failed: HTTP {} {}", e.status, e.getMessage());
            error = switch (e.status) {
                case 401, 403 -> "Speech service rejected the API key";
                case 413 -> "Audio file is too large for the speech service";
                case 429 -> "Speech service rate limit reached; try again in a minute";
                default -> "Speech service error (" + e.status + "): " + e.getMessage();
            };
        } catch (Exception e) {
            log.warn("Transcription failed", e);
            error = "Transcription failed: " + e.getMessage();
        } finally {
            if (audio != null) try { Files.deleteIfExists(audio); } catch (Exception ignored) { }
        }
        String fError = error, fDetected = detected, fSegments = segments;
        transcripts.findById(id).ifPresent(t -> {
            t.setStatus(fError == null ? "READY" : "FAILED");
            t.setError(fError);
            if (fError == null) {
                t.setDetectedLanguage(fDetected);
                t.setSegments(fSegments);
            }
            transcripts.save(t);
        });
    }

    /** Edits segment text only; start/end timestamps are never changed by an edit. */
    public TranscriptResponse editSegment(UUID projectId, UUID mediaId, UUID userId, String segmentId, String text) {
        owned(projectId, mediaId, userId);
        if (text == null || text.isBlank()) throw ApiException.badRequest("Segment text cannot be empty");
        if (text.length() > 2000) throw ApiException.badRequest("Segment text is too long (max 2000 characters)");
        Transcript t = transcripts.findByVideoId(mediaId).orElseThrow(() -> ApiException.notFound("Transcript"));
        if (!"READY".equals(t.getStatus()) || t.getSegments() == null) throw new ApiException(HttpStatus.CONFLICT, "Transcript is not ready");
        try {
            ArrayNode arr = (ArrayNode) mapper.readTree(t.getSegments());
            boolean found = false;
            for (JsonNode s : arr) {
                if (segmentId.equals(s.path("id").asText())) {
                    ((ObjectNode) s).put("text", text.trim());
                    found = true;
                }
            }
            if (!found) throw ApiException.notFound("Segment");
            t.setSegments(mapper.writeValueAsString(arr));
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw ApiException.badRequest("Transcript data is unreadable");
        }
        return toResponse(mediaId, transcripts.saveAndFlush(t));
    }

    private static String code(String name) {
        if (name == null || name.isBlank()) return null;
        String n = name.toLowerCase(Locale.ROOT).trim();
        return NAME_TO_CODE.getOrDefault(n, n);
    }

    private TranscriptResponse toResponse(UUID mediaId, Transcript t) {
        List<Segment> segs = List.of();
        if (t.getSegments() != null) {
            try {
                segs = new java.util.ArrayList<>();
                for (JsonNode s : mapper.readTree(t.getSegments())) {
                    String text = s.path("text").asText();
                    segs.add(new Segment(s.path("id").asText(), s.path("start").asDouble(), s.path("end").asDouble(), text,
                            !text.equals(s.path("originalText").asText(text))));
                }
            } catch (Exception ignored) { }
        }
        String d = t.getDetectedLanguage();
        String name = d == null ? null : LANGS.getOrDefault(d, d.substring(0, 1).toUpperCase(Locale.ROOT) + d.substring(1));
        return new TranscriptResponse(mediaId, t.getStatus(), t.getRequestedLanguage(), d, name, d == null || LANGS.containsKey(d),
                segs, t.getError(), t.getModel(), t.getUpdatedAt());
    }
}
