package com.copilot.video.command;

import com.copilot.video.common.ApiException;
import com.copilot.video.project.ProjectService;
import com.copilot.video.security.AuthUser;
import com.copilot.video.transcript.GroqWhisperClient;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Transcribes short microphone recordings into editable AI command text. Audio is never persisted. */
@RestController
@RequestMapping("/api/projects/{projectId}/voice-commands")
@RequiredArgsConstructor
public class VoiceCommandController {
    private static final long MAX_AUDIO_BYTES = 5L * 1024 * 1024;
    private static final Map<String, String> FILES = Map.of(
            "audio/webm", "command.webm",
            "audio/ogg", "command.ogg"
    );
    private static final Map<String, String> LANGUAGE_CODES = Map.of(
            "english", "en", "en", "en",
            "hindi", "hi", "hi", "hi",
            "marathi", "mr", "mr", "mr"
    );
    private static final Map<String, String> LANGUAGE_NAMES = Map.of(
            "en", "English", "hi", "Hindi", "mr", "Marathi"
    );
    private static final Set<String> SUPPORTED_LANGUAGES = Set.of("en", "hi", "mr");

    private final ProjectService projects;
    private final GroqWhisperClient whisper;

    public record VoiceCommandResponse(String text, String detectedLanguage, String detectedLanguageName,
                                       boolean supportedLanguage, String model) {}

    @PostMapping(value = "/transcribe", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public VoiceCommandResponse transcribe(@org.springframework.web.bind.annotation.PathVariable UUID projectId,
                                           @RequestPart("audio") MultipartFile audio,
                                           @AuthenticationPrincipal AuthUser user) {
        projects.getOwned(projectId, user.id());
        if (!whisper.configured()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Voice commands are not configured");
        }
        if (audio == null || audio.isEmpty()) throw ApiException.badRequest("The recording is empty");
        if (audio.getSize() > MAX_AUDIO_BYTES) {
            throw new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "The recording is too large; keep voice commands under 30 seconds");
        }

        String contentType = baseContentType(audio.getContentType());
        String filename = FILES.get(contentType);
        if (filename == null) {
            throw new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "This browser audio format is not supported; use WebM or Ogg");
        }

        try {
            JsonNode result = whisper.transcribeVoice(audio.getBytes(), filename, contentType);
            String text = result.path("text").asText("").trim();
            if (text.isBlank()) throw ApiException.badRequest("No speech was recognized; try speaking closer to the microphone");
            String detected = languageCode(result.path("language").asText(null));
            return new VoiceCommandResponse(text, detected, detected == null ? null : LANGUAGE_NAMES.getOrDefault(detected, detected),
                    detected == null || SUPPORTED_LANGUAGES.contains(detected), GroqWhisperClient.VOICE_MODEL);
        } catch (GroqWhisperClient.WhisperException e) {
            throw providerError(e.status);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Voice recognition was interrupted; please try again");
        } catch (IOException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "Voice recognition is temporarily unavailable; please try again");
        }
    }

    private static String baseContentType(String value) {
        if (value == null) return "";
        return value.toLowerCase(Locale.ROOT).split(";", 2)[0].trim();
    }

    private static String languageCode(String value) {
        if (value == null || value.isBlank()) return null;
        String normalized = value.toLowerCase(Locale.ROOT).trim();
        return LANGUAGE_CODES.getOrDefault(normalized, normalized);
    }

    private static ApiException providerError(int status) {
        return switch (status) {
            case 401, 403 -> new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Voice recognition is not configured correctly");
            case 413 -> new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "The recording is too large for voice recognition");
            case 429 -> new ApiException(HttpStatus.TOO_MANY_REQUESTS, "Voice recognition is busy; wait a moment and try again");
            default -> new ApiException(HttpStatus.BAD_GATEWAY, "Voice recognition is temporarily unavailable; please try again");
        };
    }
}
