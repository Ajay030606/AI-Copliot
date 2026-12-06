package com.copilot.video.command;

import com.copilot.video.common.ApiException;
import com.copilot.video.common.GlobalExceptionHandler;
import com.copilot.video.config.AppProperties;
import com.copilot.video.project.ProjectService;
import com.copilot.video.security.AuthUser;
import com.copilot.video.transcript.GroqWhisperClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.core.MethodParameter;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import org.springframework.security.core.annotation.AuthenticationPrincipal;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

public class VoiceCommandControllerTest {
    static final UUID OWNER = UUID.fromString("11111111-1111-1111-1111-111111111111");
    static final UUID MY_PROJECT = UUID.fromString("22222222-2222-2222-2222-222222222222");
    static final UUID OTHERS_PROJECT = UUID.fromString("33333333-3333-3333-3333-333333333333");
    static final Path AUD = Path.of("/tmp/aud");

    final ObjectMapper om = new ObjectMapper();

    MockMvc mvc(GroqWhisperClient w) {
        ProjectService ps = mock(ProjectService.class);
        when(ps.getOwned(eq(OTHERS_PROJECT), any())).thenThrow(ApiException.notFound("Project"));
        VoiceCommandController c = new VoiceCommandController(ps, w);
        HandlerMethodArgumentResolver r = new HandlerMethodArgumentResolver() {
            public boolean supportsParameter(MethodParameter p) { return p.hasParameterAnnotation(AuthenticationPrincipal.class); }
            public Object resolveArgument(MethodParameter p, ModelAndViewContainer m, NativeWebRequest n, WebDataBinderFactory b) {
                return new AuthUser(OWNER, "demo@copilot.dev");
            }
        };
        return MockMvcBuilders.standaloneSetup(c).setControllerAdvice(new GlobalExceptionHandler()).setCustomArgumentResolvers(r).build();
    }

    GroqWhisperClient real() {
        return new GroqWhisperClient(new AppProperties(null, null, null, null, null, new AppProperties.Stt(System.getenv("GROQ_API_KEY"))), om);
    }

    void call(MockMvc m, String label, UUID proj, MockMultipartFile f) throws Exception {
        var rb = MockMvcRequestBuilders.multipart("/api/projects/" + proj + "/voice-commands/transcribe");
        if (f != null) rb.file(f);
        MvcResult res = m.perform(rb).andReturn();
        System.out.println("RESULT|" + label + "|" + res.getResponse().getStatus() + "|" + res.getResponse().getContentAsString());
    }

    MockMultipartFile file(String name, String ct, byte[] b) { return new MockMultipartFile("audio", name, ct, b); }

    @Test
    void all() throws Exception {
        // ---- mocked whisper: validation, ownership, error mapping ----
        GroqWhisperClient mockW = mock(GroqWhisperClient.class);
        when(mockW.configured()).thenReturn(true);
        MockMvc m = mvc(mockW);
        byte[] small = {1, 2, 3, 4};
        call(m, "missing_part", MY_PROJECT, null);
        call(m, "empty_audio", MY_PROJECT, file("a.webm", "audio/webm", new byte[0]));
        call(m, "wrong_mime_wav", MY_PROJECT, file("a.wav", "audio/wav", small));
        call(m, "wrong_mime_mp3", MY_PROJECT, file("a.mp3", "audio/mpeg", small));
        call(m, "null_mime", MY_PROJECT, file("a.webm", null, small));
        call(m, "other_users_project", OTHERS_PROJECT, file("a.webm", "audio/webm", small));
        call(m, "too_large_5MB+1", MY_PROJECT, file("a.webm", "audio/webm", new byte[5 * 1024 * 1024 + 1]));
        verify(mockW, never()).transcribeVoice(any(), any(), any());

        when(mockW.transcribeVoice(any(), any(), any())).thenReturn(om.readTree("{\"text\":\"  set speed 2x \",\"language\":\"english\"}"));
        call(m, "mime_with_codecs_webm", MY_PROJECT, file("a.webm", "audio/webm;codecs=opus", small));
        call(m, "mime_upper_ogg", MY_PROJECT, file("a.ogg", "Audio/OGG; codecs=opus", small));
        call(m, "exactly_5MB", MY_PROJECT, file("a.webm", "audio/webm", new byte[5 * 1024 * 1024]));
        when(mockW.transcribeVoice(any(), any(), any())).thenReturn(om.readTree("{\"text\":\"bonjour\",\"language\":\"french\"}"));
        call(m, "unsupported_language_french", MY_PROJECT, file("a.webm", "audio/webm", small));
        when(mockW.transcribeVoice(any(), any(), any())).thenReturn(om.readTree("{\"text\":\"हिंदी\",\"language\":\"hindi\"}"));
        call(m, "lang_hindi", MY_PROJECT, file("a.webm", "audio/webm", small));
        when(mockW.transcribeVoice(any(), any(), any())).thenReturn(om.readTree("{\"text\":\"   \",\"language\":\"english\"}"));
        call(m, "blank_transcript", MY_PROJECT, file("a.webm", "audio/webm", small));
        when(mockW.transcribeVoice(any(), any(), any())).thenReturn(om.readTree("{\"text\":\"x\"}"));
        call(m, "no_language_field", MY_PROJECT, file("a.webm", "audio/webm", small));
        for (int s : new int[]{401, 403, 413, 429, 500, 503}) {
            reset(mockW);
            when(mockW.configured()).thenReturn(true);
            when(mockW.transcribeVoice(any(), any(), any())).thenAnswer(i -> { throw newWhisperEx(s); });
            call(m, "provider_" + s, MY_PROJECT, file("a.webm", "audio/webm", small));
        }
        reset(mockW);
        when(mockW.configured()).thenReturn(true);
        when(mockW.transcribeVoice(any(), any(), any())).thenThrow(new java.io.IOException("socket secret-host"));
        call(m, "provider_ioexception", MY_PROJECT, file("a.webm", "audio/webm", small));
        reset(mockW);
        when(mockW.configured()).thenReturn(false);
        call(m, "not_configured", MY_PROJECT, file("a.webm", "audio/webm", small));
        call(m, "not_configured_other_project", OTHERS_PROJECT, file("a.webm", "audio/webm", small));

        // ---- real Groq ----
        if (System.getenv("GROQ_API_KEY") == null || System.getenv("GROQ_API_KEY").isBlank()) {
            System.out.println("RESULT|real_groq_skipped|0|no key");
            return;
        }
        MockMvc rm = mvc(real());
        for (String n : new String[]{"en.webm", "en.ogg", "hi.webm", "hi.ogg", "mr.ogg", "fr.webm"}) {
            String ct = n.endsWith("webm") ? "audio/webm;codecs=opus" : "audio/ogg";
            call(rm, "REAL_" + n, MY_PROJECT, file(n, ct, Files.readAllBytes(AUD.resolve(n))));
        }
        call(rm, "REAL_silence", MY_PROJECT, file("silence.ogg", "audio/ogg", Files.readAllBytes(AUD.resolve("silence.ogg"))));
        call(rm, "REAL_garbage_bytes", MY_PROJECT, file("g.webm", "audio/webm", new byte[]{9, 9, 9, 9, 9, 9, 9, 9}));
        // bad key -> mapped safely
        GroqWhisperClient bad = new GroqWhisperClient(new AppProperties(null, null, null, null, null, new AppProperties.Stt("gsk_invalid_key")), om);
        call(mvc(bad), "REAL_bad_key", MY_PROJECT, file("en.webm", "audio/webm", Files.readAllBytes(AUD.resolve("en.webm"))));
        // existing media transcription call path (Path overload) against real Groq
        var node = real().transcribe(AUD.resolve("en.ogg"), "en");
        System.out.println("RESULT|REAL_media_transcribe_method|200|segments=" + node.path("segments").size() + " text=" + node.path("text").asText());
    }

    static GroqWhisperClient.WhisperException newWhisperEx(int status) throws Exception {
        var ctor = GroqWhisperClient.WhisperException.class.getDeclaredConstructor(int.class, String.class);
        ctor.setAccessible(true);
        return ctor.newInstance(status, "upstream detail gsk_secret");
    }
}
