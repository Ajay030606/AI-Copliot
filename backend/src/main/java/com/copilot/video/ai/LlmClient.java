package com.copilot.video.ai;

import com.copilot.video.config.AppProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;

/** Minimal OpenAI-compatible chat-completions client (JSON mode). */
@Slf4j
@Service
@RequiredArgsConstructor
public class LlmClient {
    private final AppProperties props;
    private final ObjectMapper mapper;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    public static class LlmException extends RuntimeException {
        public LlmException(String message) { super(message); }
    }

    public boolean isConfigured() {
        String key = props.llm().apiKey();
        return key != null && !key.isBlank();
    }

    public String model() {
        return props.llm().model();
    }

    /** Models selectable in the assistant (all served through the Emergent LLM proxy). */
    public static final List<String> MODELS = List.of("claude-opus-5-5", "claude-sonnet-5-5", "gpt-6-luna");

    public JsonNode completeJson(String system, String user) {
        return completeJson(system, user, props.llm().model());
    }

    public JsonNode completeJson(String system, String user, String model) {
        if (!isConfigured()) throw new LlmException("AI engine is not configured");
        try {
            String body = mapper.writeValueAsString(Map.of(
                    "model", model,
                    "messages", List.of(Map.of("role", "system", "content", system), Map.of("role", "user", "content", user)),
                    "response_format", Map.of("type", "json_object")));
            HttpRequest req = HttpRequest.newBuilder(URI.create(props.llm().baseUrl() + "/chat/completions"))
                    .timeout(Duration.ofSeconds(90))
                    .header("Authorization", "Bearer " + props.llm().apiKey())
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body)).build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() / 100 != 2) {
                log.warn("LLM call failed with HTTP {}: {}", res.statusCode(), res.body().substring(0, Math.min(300, res.body().length())));
                throw new LlmException(res.statusCode() == 402 || res.body().contains("budget")
                        ? "AI credits exhausted — add balance to the Universal Key" : "AI engine returned HTTP " + res.statusCode());
            }
            String content = mapper.readTree(res.body()).path("choices").path(0).path("message").path("content").asText();
            int a = content.indexOf('{'), b = content.lastIndexOf('}');
            if (a < 0 || b <= a) throw new LlmException("AI returned no structured edit");
            return mapper.readTree(content.substring(a, b + 1));
        } catch (LlmException e) {
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LlmException("AI request interrupted");
        } catch (Exception e) {
            log.warn("LLM call error", e);
            throw new LlmException("AI engine could not be reached");
        }
    }
}
