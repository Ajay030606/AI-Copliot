package com.copilot.video.render;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Pushes export job updates to the owning user's open WebSocket sessions. */
@Slf4j
@Component
@RequiredArgsConstructor
public class ExportEvents extends TextWebSocketHandler {
    public static final String USER_ATTR = "userId";

    private final ObjectMapper mapper;
    private final Map<UUID, Set<WebSocketSession>> sessions = new ConcurrentHashMap<>();

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        sessions.computeIfAbsent(userOf(session), k -> ConcurrentHashMap.newKeySet()).add(session);
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        Set<WebSocketSession> set = sessions.get(userOf(session));
        if (set != null) set.remove(session);
    }

    public void publish(UUID userId, ExportService.ExportResponse update) {
        Set<WebSocketSession> set = sessions.get(userId);
        if (set == null || set.isEmpty()) return;
        try {
            TextMessage msg = new TextMessage(mapper.writeValueAsString(Map.of("type", "export", "job", update)));
            for (WebSocketSession s : set) {
                try {
                    synchronized (s) {
                        if (s.isOpen()) s.sendMessage(msg);
                    }
                } catch (Exception e) {
                    log.debug("WebSocket push to one session failed", e);
                }
            }
        } catch (Exception e) {
            log.debug("WebSocket push failed", e);
        }
    }

    private static UUID userOf(WebSocketSession s) {
        return (UUID) s.getAttributes().get(USER_ATTR);
    }
}
