import axios, { AxiosError } from "axios";
import type {
  AiModel, AuthResponse, Clip, ContentPlatform, ContentTone, EditOperation, EditResult, ClipPatch, EditingCommand, ExportJob, GeneratedContent, HistoryStatus, EffectDefinition, Health, Media, Project, ProjectInput,
  ProjectVersion, Timeline, Track, Transcript, User, VoiceCommandTranscript,
} from "@/lib/types";

export const BACKEND_URL = process.env.REACT_APP_BACKEND_URL as string;
const TOKEN_KEY = "avc_token";

export const FIRE_ASSET_URL = `${BACKEND_URL}/api/assets/fire`;
export const SMOKE_ASSET_URL = `${BACKEND_URL}/api/assets/smoke`;
export const TITLE_FONT_URL = `${BACKEND_URL}/api/assets/title-font`;
/** Lightweight 480p loops for the browser preview (export uses the full-size assets). */
export const FIRE_PREVIEW_URL = `${FIRE_ASSET_URL}?variant=webp`;
export const SMOKE_PREVIEW_URL = `${SMOKE_ASSET_URL}?variant=preview`;
export const eventsSocketUrl = (token: string) =>
  `${BACKEND_URL.replace(/^http/, "ws")}/api/ws/events?token=${encodeURIComponent(token)}`;

export const tokenStore = {
  get: () => localStorage.getItem(TOKEN_KEY),
  set: (t: string) => localStorage.setItem(TOKEN_KEY, t),
  clear: () => localStorage.removeItem(TOKEN_KEY),
};

export const http = axios.create({ baseURL: `${BACKEND_URL}/api` });

http.interceptors.request.use((config) => {
  const token = tokenStore.get();
  if (token) config.headers.Authorization = `Bearer ${token}`;
  return config;
});

let onUnauthorized: () => void = () => {};
export const setUnauthorizedHandler = (fn: () => void) => { onUnauthorized = fn; };

http.interceptors.response.use(undefined, (error: AxiosError) => {
  const url = error.config?.url ?? "";
  if (error.response?.status === 401 && !url.startsWith("/auth/login")) onUnauthorized();
  return Promise.reject(error);
});

export function errorMessage(e: unknown, fallback = "Something went wrong"): string {
  if (axios.isAxiosError(e)) {
    const data = e.response?.data as { message?: string } | undefined;
    if (data?.message) return data.message;
    if (!e.response) return "Cannot reach the backend service";
    if ([502, 503, 504].includes(e.response.status)) return "The server is starting up — please try again in a minute";
  }
  return fallback;
}

const d = <T,>(p: Promise<{ data: T }>) => p.then((r) => r.data);

export const api = {
  health: () => d<Health>(http.get("/health")),
  register: (body: { email: string; password: string; displayName: string }) => d<AuthResponse>(http.post("/auth/register", body)),
  login: (body: { email: string; password: string }) => d<AuthResponse>(http.post("/auth/login", body)),
  me: () => d<User>(http.get("/auth/me")),

  listProjects: () => d<Project[]>(http.get("/projects")),
  getProject: (id: string) => d<Project>(http.get(`/projects/${id}`)),
  createProject: (body: ProjectInput) => d<Project>(http.post("/projects", body)),
  deleteProject: (id: string) => http.delete(`/projects/${id}`),

  listMedia: (pid: string) => d<Media[]>(http.get(`/projects/${pid}/media`)),
  uploadMedia: (pid: string, form: FormData, onProgress: (pct: number) => void) =>
    d<Media>(http.post(`/projects/${pid}/media`, form, {
      onUploadProgress: (e) => onProgress(e.total ? Math.round((e.loaded / e.total) * 100) : 0),
    })),
  deleteMedia: (pid: string, mid: string) => http.delete(`/projects/${pid}/media/${mid}`),
  streamUrl: (pid: string, mid: string) =>
    d<{ url: string; thumbnailUrl: string | null }>(http.get(`/projects/${pid}/media/${mid}/stream-url`))
      .then((r) => ({ url: `${BACKEND_URL}${r.url}`, thumbnailUrl: r.thumbnailUrl ? `${BACKEND_URL}${r.thumbnailUrl}` : null })),
  getTranscript: (pid: string, mid: string) => d<Transcript>(http.get(`/projects/${pid}/media/${mid}/transcript`)),
  startTranscript: (pid: string, mid: string, language: string) => d<Transcript>(http.post(`/projects/${pid}/media/${mid}/transcript`, { language })),
  editTranscriptSegment: (pid: string, mid: string, segId: string, text: string) =>
    d<Transcript>(http.patch(`/projects/${pid}/media/${mid}/transcript/segments/${segId}`, { text })),
  splitClip: (pid: string, cid: string, atMs: number) => d<Clip[]>(http.post(`/projects/${pid}/timeline/clips/${cid}/split`, { atMs })),

  getTimeline: (pid: string) => d<Timeline>(http.get(`/projects/${pid}/timeline`)),
  addClip: (pid: string, body: { trackId: string; videoId: string; startMs?: number }) =>
    d<Clip>(http.post(`/projects/${pid}/timeline/clips`, body)),
  updateClip: (pid: string, cid: string, body: ClipPatch) => d<Clip>(http.patch(`/projects/${pid}/timeline/clips/${cid}`, body)),
  history: (pid: string) => d<HistoryStatus>(http.get(`/projects/${pid}/history`)),
  undo: (pid: string) => d<HistoryStatus>(http.post(`/projects/${pid}/history/undo`)),
  redo: (pid: string) => d<HistoryStatus>(http.post(`/projects/${pid}/history/redo`)),
  listExports: (pid: string) => d<ExportJob[]>(http.get(`/projects/${pid}/exports`)),
  startExport: (pid: string) => d<ExportJob>(http.post(`/projects/${pid}/exports`)),
  exportDownloadUrl: (pid: string, jid: string) =>
    d<{ url: string }>(http.get(`/projects/${pid}/exports/${jid}/download-url`)).then((r) => `${BACKEND_URL}${r.url}`),
  deleteClip: (pid: string, cid: string) => http.delete(`/projects/${pid}/timeline/clips/${cid}`),
  updateTrack: (pid: string, tid: string, body: { muted?: boolean; locked?: boolean }) =>
    d<Track>(http.patch(`/projects/${pid}/timeline/tracks/${tid}`, body)),

  listCommands: (pid: string) => d<EditingCommand[]>(http.get(`/projects/${pid}/commands`)),
  generateContent: (pid: string, body: { platform: ContentPlatform; tone: ContentTone; topic: string }) =>
    d<GeneratedContent>(http.post(`/projects/${pid}/content/generate`, body)),
  transcribeVoiceCommand: (pid: string, audio: Blob, filename: string) => {
    const form = new FormData();
    form.append("audio", audio, filename);
    return d<VoiceCommandTranscript>(http.post(`/projects/${pid}/voice-commands/transcribe`, form));
  },
  sendCommand: (pid: string, body: { text: string; selectedClipId?: string | null; model?: string | null }) =>
    d<EditingCommand>(http.post(`/projects/${pid}/commands`, body)),
  approveCommand: (pid: string, cid: string) => d<EditingCommand>(http.post(`/projects/${pid}/commands/${cid}/approve`)),
  rejectCommand: (pid: string, cid: string) => d<EditingCommand>(http.post(`/projects/${pid}/commands/${cid}/reject`)),
  applyEdits: (pid: string, operations: EditOperation[], label?: string) => d<EditResult>(http.post(`/projects/${pid}/edits`, { operations, label })),
  aiModels: () => d<{ default: string; models: AiModel[] }>(http.get("/ai/models")),

  effectCatalog: () => d<EffectDefinition[]>(http.get("/effects/catalog")),

  listVersions: (pid: string) => d<ProjectVersion[]>(http.get(`/projects/${pid}/versions`)),
  saveVersion: (pid: string) => d<ProjectVersion>(http.post(`/projects/${pid}/versions`, {})),
};
