export interface User {
  id: string;
  email: string;
  displayName: string;
}

export interface AuthResponse {
  token: string;
  user: User;
}

export type ProjectStatus = "DRAFT" | "ACTIVE" | "ARCHIVED";

export interface Project {
  id: string;
  name: string;
  description: string | null;
  width: number;
  height: number;
  frameRate: number;
  status: ProjectStatus;
  mediaCount: number;
  clipCount: number;
  createdAt: string;
  updatedAt: string;
}

export interface ProjectInput {
  name: string;
  description?: string;
  width: number;
  height: number;
  frameRate: number;
}

export interface Media {
  id: string;
  projectId: string;
  originalFilename: string;
  contentType: string;
  sizeBytes: number;
  durationMs: number | null;
  width: number | null;
  height: number | null;
  videoCodec: string | null;
  status: string;
  hasThumbnail: boolean;
  createdAt: string;
}

export type TrackType = "VIDEO" | "AUDIO" | "TEXT" | "OVERLAY";

export interface Clip {
  id: string;
  projectId: string;
  trackId: string;
  videoId: string | null;
  videoName: string | null;
  startMs: number;
  durationMs: number;
  sourceInMs: number;
  sourceOutMs: number;
  layer: number;
  effectType: string | null;
  opacity: number | null;
  speed: number;
  reversed: boolean;
  volume: number;
  effects: ClipEffect[];
}

export interface ClipEffect {
  id: string;
  type: string;
  kind: string;
  label: string;
  params: Record<string, any>;
  startMs: number;
  endMs: number | null;
}

/** Structured editing operation (snake_case, mirrors the Java EditOperation DTO). */
export type EditOperation = { operation: string } & Record<string, string | number | boolean | string[] | null | undefined>;

export interface EditResult {
  messages: string[];
  clipTargets: string[];
  effectTargets: string[];
  timeline: Timeline;
}

export interface AiModel { id: string; label: string; note: string }

export type ContentPlatform = "instagram" | "youtube";
export type ContentTone = "professional" | "funny" | "motivational" | "casual";
export interface GeneratedContent {
  platform: ContentPlatform;
  tone: ContentTone;
  captions: string[];
  titles: string[];
  description: string;
  hashtags: string[];
  model: string;
}

export interface VoiceCommandTranscript {
  text: string;
  detectedLanguage: string | null;
  detectedLanguageName: string | null;
  supportedLanguage: boolean;
  model: string;
}

export interface Track {
  id: string;
  name: string;
  label: string | null;
  type: TrackType;
  position: number;
  muted: boolean;
  locked: boolean;
  clips: Clip[];
}

export interface Timeline {
  projectId: string;
  durationMs: number;
  tracks: Track[];
}

export type CommandStatus = "RECEIVED" | "PROCESSING" | "PROPOSED" | "NEEDS_CLARIFICATION" | "APPLIED" | "REJECTED" | "UNSUPPORTED" | "FAILED";

export interface EditingCommand {
  id: string;
  text: string;
  status: CommandStatus;
  statusMessage: string | null;
  createdAt: string;
  engine: string | null;
  operations: { operation: string; description: string | null }[];
  proposal: EditOperation[] | null;
  targets: { clips: string[]; effects: string[] };
}

export interface EffectDefinition {
  type: string;
  name: string;
  category: string;
  description: string;
  available: boolean;
}

export interface ProjectVersion {
  id: string;
  versionNumber: number;
  note: string | null;
  createdAt: string;
}

export interface Health {
  status: "UP" | "DOWN";
  service: string;
  springBootVersion: string;
  javaVersion: string;
  database: { status: string; engine?: string; version?: string; appliedMigrations?: number };
  mediaStorage: { status: string; maxUploadBytes?: number };
  aiEngine: { status: string; model?: string };
  renderEngine: { status: string; version?: string; fireAsset?: string };
  timestamp: string;
}

export interface HistoryStatus {
  canUndo: boolean;
  canRedo: boolean;
  undoLabel: string | null;
  redoLabel: string | null;
}

export type ExportStatus = "QUEUED" | "RUNNING" | "COMPLETED" | "FAILED";

export interface ExportJob {
  id: string;
  projectId: string;
  status: ExportStatus;
  progress: number;
  durationMs: number;
  sizeBytes: number | null;
  error: string | null;
  createdAt: string;
}

export interface ClipPatch {
  trackId?: string;
  startMs?: number;
  durationMs?: number;
  sourceInMs?: number;
}

export interface TranscriptSegment { id: string; start: number; end: number; text: string; edited: boolean }
export interface Transcript {
  mediaId: string;
  status: "NONE" | "PROCESSING" | "READY" | "FAILED";
  requestedLanguage: string | null;
  detectedLanguage: string | null;
  detectedLanguageName: string | null;
  supportedLanguage: boolean;
  segments: TranscriptSegment[];
  error: string | null;
  model: string | null;
  updatedAt: string | null;
}
