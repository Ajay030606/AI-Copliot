# AI Video Editing Copilot — Foundation (Milestone 1)

React + TypeScript frontend · Java 21 / Spring Boot 3.5.3 backend · PostgreSQL 16 · REST.

## Folder structure

```
/app
├── backend/                         Java Spring Boot module (Maven)
│   ├── pom.xml                      Spring Boot 3.5.3, Java 21, JPA, Security, Flyway, PostgreSQL, JJWT
│   ├── .env.example                 required environment variables
│   └── src/main/
│       ├── java/com/copilot/video/
│       │   ├── VideoCopilotApplication.java
│       │   ├── config/              AppProperties, SecurityConfig (JWT, CORS), InheritedSocketConfig
│       │   ├── security/            JwtService, JwtAuthFilter, LoginAttemptService, AuthUser
│       │   ├── common/              BaseEntity (UUID + timestamps), ApiException, GlobalExceptionHandler
│       │   ├── auth/                register / login / me
│       │   ├── user/                User entity + repository
│       │   ├── project/             Project controller / service / repository / DTOs
│       │   ├── media/               Video entity, upload, streaming (HTTP Range), StorageService (local disk)
│       │   ├── timeline/            TimelineTrack, TimelineClip, TimelineService + controller
│       │   ├── command/             EditingCommand (stored only; no AI processing yet)
│       │   ├── effect/              Effect entity, planned effects catalog
│       │   ├── version/             ProjectVersion snapshots (Save)
│       │   └── health/              GET /api/health
│       └── resources/
│           ├── application.yml      every value comes from environment variables
│           └── db/migration/V1__initial_schema.sql   Flyway schema (8 tables, FKs, indexes)
├── frontend/                        React 19 + TypeScript (CRA/craco, Tailwind)
│   └── src/
│       ├── App.tsx, index.tsx
│       ├── lib/                     api.ts (REST client), auth.tsx, types.ts, format.ts, useHealth.ts
│       ├── pages/                   AuthPage, Dashboard, Editor
│       └── components/
│           ├── layout/AppShell.tsx  application sidebar
│           ├── dashboard/           NewProjectDialog, SystemStatus
│           ├── editor/              EditorToolbar, MediaPanel, EffectsPanel, PreviewMonitor,
│           │                        Timeline, Inspector, AssistantPanel, useEditorData
│           └── common/              Modal, Tip, BrandMark
├── scripts/                         start-postgres.sh, start-backend.sh (hosted preview launchers)
└── tests/                           api/test_copilot_api.py (black-box API tests), fixtures/
```

## REST API (all under `/api`, JSON, Bearer JWT except where noted)

| Method | Path | Notes |
|---|---|---|
| GET | /health | public · DB status, PostgreSQL version, migrations, storage |
| POST | /auth/register | public · email, password (≥8), displayName |
| POST | /auth/login | public · 5 failures → 15 min lockout (429) |
| GET | /auth/me | current user |
| GET / POST | /projects | list / create (creates T1, V2, V1, A1, A2 tracks) |
| GET / PUT / DELETE | /projects/{id} | owner only (others get 404) |
| GET / POST | /projects/{id}/media | list / multipart upload: MP4, MOV, WebM (+ MP3/WAV/M4A/AAC/OGG audio), ≤1 GB; server ffprobe metadata + thumbnail; 415 bad type, 400 unreadable |
| GET | /projects/{id}/media/{mediaId} | media metadata (duration, size, codec, status) |
| GET | /media/{mediaId}/thumbnail?st=… | signed thumbnail JPEG |
| DELETE | /projects/{id}/media/{mediaId} | 409 if used on a locked track |
| GET | /projects/{id}/media/{mediaId}/stream-url | short-lived signed stream URL |
| GET | /media/{mediaId}/stream?st=… | public w/ signed token · supports HTTP Range |
| GET / PUT | /projects/{id}/timeline | get / save full timeline state (validated, undoable) |
| POST | /projects/{id}/timeline/clips/{clipId}/split | {atMs} non-destructive split |
| POST | /projects/{id}/timeline/clips | trackId, videoId, startMs? (appends if omitted) |
| DELETE | /projects/{id}/timeline/clips/{clipId} | 409 on locked track |
| PATCH | /projects/{id}/timeline/tracks/{trackId} | muted, locked |
| GET / POST | /projects/{id}/commands | {text, selectedClipId?, model?} → AI (Claude Opus 5.5 / Sonnet 5.5 / GPT 6 Luna via Emergent LLM proxy, or `rules`) → validated proposal: PROPOSED / NEEDS_CLARIFICATION / UNSUPPORTED / FAILED. Timeline unchanged. |
| POST | /projects/{id}/commands/{cid}/approve · /reject | approve = re-validate + apply as one undo step (APPLIED, or FAILED with reason); reject = REJECTED |
| POST | /projects/{id}/edits | {operations:[EditOperation…], label?} manual edits (effects library / inspector), applied immediately |
| GET | /ai/models | selectable interpreters + default |
| GET | /assets/smoke | public · built-in generated smoke loop |
| GET | /projects/{id}/effects | applied effects (none can be created yet) |
| GET | /effects/catalog | planned effects (all `available: false`) |
| GET / POST | /projects/{id}/versions | Save = new version snapshot (JSONB) |
| PATCH | /projects/{id}/timeline/clips/{clipId} | move / trim: startMs, durationMs, sourceInMs, trackId (409 on overlap) |
| GET | /projects/{id}/history | canUndo/canRedo + labels |
| POST | /projects/{id}/history/undo · /redo | snapshot-based, persisted per project (200 steps) |
| POST / GET | /projects/{id}/exports | start FFmpeg render / list jobs |
| GET | /projects/{id}/exports/{jobId}/download-url | signed URL → GET /exports/{jobId}/download?st=… |
| GET | /assets/fire | public · built-in generated fire loop (preview) |
| WS | /ws/events?token=JWT | live export progress `{type:"export", job}` |

Errors use one shape: `{timestamp, status, error, message, path}`.

## AI editing commands (Contributor 1)

Workflow: command → AI interpretation (JSON only, never executed) → `EditOperation` DTOs (`ai/EditOperation.java`, `OperationType.java`)
→ alias resolution (`c#`/`m#`/`e#`/`selected` → UUIDs) → validation by dry run in a rolled-back transaction (`EditEngine.dryRun`)
→ proposal card → user approval → `EditEngine.apply` (one history step) → PostgreSQL. If the AI is unreachable, `RuleBasedParser`
handles fixed phrasings (labelled “Rule-based fallback”). Ambiguous commands return a clarification question.

Operations: TRIM_START, TRIM_END, TRIM_CLIP, SPLIT_CLIP, MERGE_CLIPS, DELETE_CLIP, DUPLICATE_CLIP, MOVE_CLIP, SET_SPEED, REVERSE_CLIP,
ADD_EFFECT, UPDATE_EFFECT, REMOVE_EFFECT, ADJUST_COLOR, ADD_TRANSITION, ADD_TEXT, UPDATE_TEXT, ADD_AUDIO, SET_VOLUME, MUTE_ORIGINAL_AUDIO, AUDIO_FADE.

Data model (V5 migration): `timeline_clips.speed / reversed / volume`; effects rows per clip (`effects.effect_type` e.g. `overlay.fire`,
`overlay.smoke`, `filter.glitch|glow|blur|bw`, `adjust.color`, `transition.fade_in|fade_out|dissolve|glitch`, `text.title`, `audio.fade_in|fade_out`,
params JSONB). Overlays, timed adjustment layers (V3) and titles (T1) are media-less clips carrying one effect. `editing_commands.proposal / engine`.
Original uploads are never modified. Browser preview approximates filters/overlays/text/speed/volume; reverse and true dissolve mixing are
stored for the export renderer (Contributor 2).

## Export (FFmpeg) coverage

`render/RenderPlan.java` builds one FFmpeg command from the timeline. Rendered: trims, splits, clip order and gaps, speed
(video setpts + audio atempo), clip volume, muted tracks, fade in/out, cross dissolve (as a dip from black), glitch (RGB split +
grain bursts; clip, V3 range, transition), black & white, blur, brightness/contrast/saturation, fire and smoke overlays
(opacity, position) and audio fades. Not rendered: text titles, glow, reverse. `tests/export_render_test.py` checks A/V sync on a
trimmed + split + reordered + 2× timeline (flash/beep fixture) and renders an effects timeline.

## Functional vs placeholder

Milestone 2 adds: AI commands (fire overlay with time range, fire opacity), FFmpeg export with live WebSocket progress, clip drag/trim with snapping, persistent undo/redo (Ctrl+Z / Ctrl+Shift+Z).

Functional: email/password auth, dashboard, project CRUD, media upload + thumbnail + playback, timeline display/zoom/playhead/seek, add clip (button or drag & drop), delete clip, mute/lock tracks, Save versions, AI command history (stored), health/status.

Placeholder (honestly labelled in UI): effects other than Fire Overlay, Transform/effect properties in Inspector, razor tool, full multi-layer compositing in the browser preview (Export renders the full mix).

## Run locally

Prerequisites: JDK 21, Maven 3.9+, PostgreSQL 14+, FFmpeg 6+ (with libx264), Node 20+, Yarn 1.x. Set EMERGENT_LLM_KEY / LLM_* for AI commands.

```bash
# 1. Database
createuser -P copilot            # choose a password
createdb -O copilot video_copilot

# 2. Backend (port 8001) — Flyway creates the schema on first start
cd backend
cp .env.example .env             # set DB_PASSWORD, JWT_SECRET, CORS_ORIGINS=http://localhost:3000
set -a; source .env; set +a
mvn spring-boot:run              # or: mvn package && java -jar target/video-copilot-backend.jar
curl http://localhost:8001/api/health

# 3. Frontend (port 3000)
cd ../frontend
echo "REACT_APP_BACKEND_URL=http://localhost:8001" > .env.local
yarn install && yarn start
```

## Hosted preview environment notes

The hosted preview's process manager is fixed to start `backend/server.py` on port 8001. That file is only a
boot hook: it hands the already-bound port to `scripts/start-backend.sh`, which starts PostgreSQL (bundled
binaries in `/root/tools`), builds the jar if sources changed, and runs Spring Boot. No application logic is in Python.
After editing Java code in preview: `sudo supervisorctl restart backend` (rebuild is automatic, ~20 s).
