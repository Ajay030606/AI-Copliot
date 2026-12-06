package com.copilot.video.history;

import com.copilot.video.common.ApiException;
import com.copilot.video.history.TimelineState.*;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

/** Snapshot-based undo/redo for every timeline mutation, persisted per project. */
@Service
@RequiredArgsConstructor
public class HistoryService {
    private static final int MAX_OPERATIONS = 200;

    private final JdbcTemplate jdbc;
    private final EntityManager em;
    private final ObjectMapper mapper;

    public record HistoryStatus(boolean canUndo, boolean canRedo, String undoLabel, String redoLabel) {}

    public TimelineState capture(UUID projectId) {
        em.flush();
        List<TrackState> tracks = jdbc.query(
                "SELECT id, muted, locked FROM timeline_tracks WHERE project_id = ? ORDER BY position",
                (rs, i) -> new TrackState(rs.getObject("id", UUID.class), rs.getBoolean("muted"), rs.getBoolean("locked")), projectId);
        Map<UUID, List<EffectState>> effects = jdbc.query(
                "SELECT e.id, e.clip_id, e.effect_type, e.parameters::text AS p, e.start_ms, e.end_ms FROM effects e "
                        + "JOIN timeline_clips c ON c.id = e.clip_id JOIN timeline_tracks t ON t.id = c.track_id WHERE t.project_id = ?",
                (rs, i) -> Map.entry(rs.getObject("clip_id", UUID.class), new EffectState(rs.getObject("id", UUID.class),
                        rs.getString("effect_type"), rs.getString("p"), rs.getLong("start_ms"), (Long) rs.getObject("end_ms"))),
                projectId).stream().collect(Collectors.groupingBy(Map.Entry::getKey, Collectors.mapping(Map.Entry::getValue, Collectors.toList())));
        List<ClipState> clips = jdbc.query(
                "SELECT c.id, c.track_id, c.video_id, c.start_ms, c.duration_ms, c.source_in_ms, c.speed, c.reversed, c.volume FROM timeline_clips c "
                        + "JOIN timeline_tracks t ON t.id = c.track_id WHERE t.project_id = ? ORDER BY c.start_ms",
                (rs, i) -> {
                    UUID id = rs.getObject("id", UUID.class);
                    return new ClipState(id, rs.getObject("track_id", UUID.class), rs.getObject("video_id", UUID.class),
                            rs.getLong("start_ms"), rs.getLong("duration_ms"), rs.getLong("source_in_ms"),
                            effects.getOrDefault(id, List.of()), rs.getDouble("speed"), rs.getBoolean("reversed"), rs.getDouble("volume"));
                }, projectId);
        return new TimelineState(tracks, clips);
    }

    public void record(UUID projectId, String label, TimelineState before) {
        TimelineState after = capture(projectId);
        if (before.equals(after)) return;
        jdbc.update("DELETE FROM timeline_operations WHERE project_id = ? AND undone = TRUE", projectId);
        Long max = jdbc.queryForObject("SELECT COALESCE(MAX(seq), 0) FROM timeline_operations WHERE project_id = ?", Long.class, projectId);
        Timestamp now = Timestamp.from(Instant.now());
        jdbc.update("INSERT INTO timeline_operations (id, project_id, seq, label, before_state, after_state, undone, created_at, updated_at) "
                + "VALUES (?, ?, ?, ?, ?::jsonb, ?::jsonb, FALSE, ?, ?)", UUID.randomUUID(), projectId, max + 1, label,
                json(before), json(after), now, now);
        jdbc.update("DELETE FROM timeline_operations WHERE project_id = ? AND seq <= ?", projectId, max + 1 - MAX_OPERATIONS);
    }

    @Transactional
    public HistoryStatus undo(UUID projectId) {
        var op = jdbc.queryForList("SELECT id, before_state::text AS s FROM timeline_operations WHERE project_id = ? AND undone = FALSE "
                + "ORDER BY seq DESC LIMIT 1", projectId);
        if (op.isEmpty()) throw new ApiException(HttpStatus.CONFLICT, "Nothing to undo");
        restore(projectId, parse((String) op.get(0).get("s")));
        jdbc.update("UPDATE timeline_operations SET undone = TRUE, updated_at = now() WHERE id = ?", op.get(0).get("id"));
        return status(projectId);
    }

    @Transactional
    public HistoryStatus redo(UUID projectId) {
        var op = jdbc.queryForList("SELECT id, after_state::text AS s FROM timeline_operations WHERE project_id = ? AND undone = TRUE "
                + "ORDER BY seq ASC LIMIT 1", projectId);
        if (op.isEmpty()) throw new ApiException(HttpStatus.CONFLICT, "Nothing to redo");
        restore(projectId, parse((String) op.get(0).get("s")));
        jdbc.update("UPDATE timeline_operations SET undone = FALSE, updated_at = now() WHERE id = ?", op.get(0).get("id"));
        return status(projectId);
    }

    public HistoryStatus status(UUID projectId) {
        List<String> undo = jdbc.queryForList("SELECT label FROM timeline_operations WHERE project_id = ? AND undone = FALSE ORDER BY seq DESC LIMIT 1", String.class, projectId);
        List<String> redo = jdbc.queryForList("SELECT label FROM timeline_operations WHERE project_id = ? AND undone = TRUE ORDER BY seq ASC LIMIT 1", String.class, projectId);
        return new HistoryStatus(!undo.isEmpty(), !redo.isEmpty(), undo.isEmpty() ? null : undo.get(0), redo.isEmpty() ? null : redo.get(0));
    }

    public void restore(UUID projectId, TimelineState state) {
        em.flush();
        String clipIds = "SELECT c.id FROM timeline_clips c JOIN timeline_tracks t ON t.id = c.track_id WHERE t.project_id = ?";
        jdbc.update("DELETE FROM effects WHERE clip_id IN (" + clipIds + ")", projectId);
        jdbc.update("DELETE FROM timeline_clips WHERE id IN (" + clipIds + ")", projectId);
        Set<UUID> videos = new HashSet<>(jdbc.queryForList("SELECT id FROM videos WHERE project_id = ?", UUID.class, projectId));
        Set<UUID> tracks = new HashSet<>(jdbc.queryForList("SELECT id FROM timeline_tracks WHERE project_id = ?", UUID.class, projectId));
        Timestamp now = Timestamp.from(Instant.now());
        for (TrackState t : state.tracks()) {
            jdbc.update("UPDATE timeline_tracks SET muted = ?, locked = ?, updated_at = ? WHERE id = ? AND project_id = ?",
                    t.muted(), t.locked(), now, t.id(), projectId);
        }
        for (ClipState c : state.clips()) {
            if (!tracks.contains(c.trackId()) || (c.videoId() != null && !videos.contains(c.videoId()))) continue;
            jdbc.update("INSERT INTO timeline_clips (id, track_id, video_id, start_ms, duration_ms, source_in_ms, speed, reversed, volume, created_at, updated_at) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)", c.id(), c.trackId(), c.videoId(), c.startMs(), c.durationMs(), c.sourceInMs(),
                    c.speedOr1(), c.reversedOrFalse(), c.volumeOr1(), now, now);
            for (EffectState e : c.effects()) {
                jdbc.update("INSERT INTO effects (id, project_id, clip_id, effect_type, parameters, start_ms, end_ms, created_at, updated_at) "
                        + "VALUES (?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?)", e.id(), projectId, c.id(), e.type(), e.parameters(), e.startMs(), e.endMs(), now, now);
            }
        }
        em.clear();
    }

    private String json(TimelineState s) {
        try {
            return mapper.writeValueAsString(s);
        } catch (JsonProcessingException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Could not serialize timeline state");
        }
    }

    private TimelineState parse(String s) {
        try {
            return mapper.readValue(s, TimelineState.class);
        } catch (JsonProcessingException e) {
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Corrupt history entry");
        }
    }
}
