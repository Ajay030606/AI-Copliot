package com.copilot.video.config;

import com.copilot.video.render.ExportEvents;
import com.copilot.video.security.JwtService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.HandshakeInterceptor;
import org.springframework.web.util.UriComponentsBuilder;

import java.util.Arrays;
import java.util.Map;

@Configuration
@EnableWebSocket
@RequiredArgsConstructor
public class WebSocketConfig implements WebSocketConfigurer {
    private final ExportEvents exportEvents;
    private final JwtService jwt;
    private final AppProperties props;

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        registry.addHandler(exportEvents, "/api/ws/events")
                .addInterceptors(new TokenInterceptor())
                .setAllowedOriginPatterns(Arrays.stream(props.cors().allowedOrigins().split(",")).map(String::trim).toArray(String[]::new));
    }

    private class TokenInterceptor implements HandshakeInterceptor {
        @Override
        public boolean beforeHandshake(ServerHttpRequest req, ServerHttpResponse res, WebSocketHandler h, Map<String, Object> attrs) {
            String token = UriComponentsBuilder.fromUri(req.getURI()).build().getQueryParams().getFirst("token");
            boolean ok = token != null && jwt.parseAccessToken(token).map(u -> attrs.put(ExportEvents.USER_ATTR, u.id()) == null).orElse(false);
            if (!ok) res.setStatusCode(org.springframework.http.HttpStatus.UNAUTHORIZED);
            return ok;
        }

        @Override
        public void afterHandshake(ServerHttpRequest req, ServerHttpResponse res, WebSocketHandler h, Exception ex) {}
    }
}
