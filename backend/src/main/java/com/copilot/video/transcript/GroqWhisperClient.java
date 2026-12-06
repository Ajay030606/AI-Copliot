package com.copilot.video.transcript;

import com.copilot.video.config.AppProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;

/** Groq-hosted OpenAI Whisper (OpenAI-compatible /audio/transcriptions, verbose_json with segment timestamps). */
@Component
@RequiredArgsConstructor
public class GroqWhisperClient {
    public static final String MODEL = "whisper-large-v3";
    public static final String VOICE_MODEL = "whisper-large-v3-turbo";
    private static final String ENDPOINT = "https://api.groq.com/openai/v1/audio/transcriptions";

    private final AppProperties props;
    private final ObjectMapper mapper;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();

    public boolean configured() {
        return props.stt() != null && props.stt().apiKey() != null && !props.stt().apiKey().isBlank();
    }

    /** language: ISO-639-1 code, or null for automatic detection. */
    public JsonNode transcribe(Path audio, String language) throws IOException, InterruptedException {
        return transcribe(Files.readAllBytes(audio), "audio.ogg", "audio/ogg", MODEL, language, true);
    }

    /** Short microphone command transcription; language is intentionally omitted for automatic detection. */
    public JsonNode transcribeVoice(byte[] audio, String filename, String contentType) throws IOException, InterruptedException {
        return transcribe(audio, filename, contentType, VOICE_MODEL, null, false);
    }

    private JsonNode transcribe(byte[] audio, String filename, String contentType, String model, String language,
                                boolean includeSegments) throws IOException, InterruptedException {
        String boundary = "----copilot" + UUID.randomUUID();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        field(body, boundary, "model", model);
        field(body, boundary, "response_format", "verbose_json");
        if (includeSegments) field(body, boundary, "timestamp_granularities[]", "segment");
        field(body, boundary, "temperature", "0");
        if (language != null) field(body, boundary, "language", language);
        body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + filename + "\"\r\n"
                + "Content-Type: " + contentType + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(audio);
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));

        HttpRequest req = HttpRequest.newBuilder(URI.create(ENDPOINT))
                .timeout(Duration.ofMinutes(includeSegments ? 5 : 1))
                .header("Authorization", "Bearer " + props.stt().apiKey())
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()))
                .build();
        HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (res.statusCode() / 100 != 2) throw new WhisperException(res.statusCode(), message(res.body()));
        return mapper.readTree(res.body());
    }

    private String message(String body) {
        try {
            String m = mapper.readTree(body).path("error").path("message").asText("");
            return m.isBlank() ? body : m;
        } catch (Exception e) {
            return body;
        }
    }

    private static void field(ByteArrayOutputStream out, String boundary, String name, String value) throws IOException {
        out.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name + "\"\r\n\r\n" + value + "\r\n")
                .getBytes(StandardCharsets.UTF_8));
    }

    public static class WhisperException extends IOException {
        public final int status;

        WhisperException(int status, String msg) {
            super(msg);
            this.status = status;
        }
    }
}
