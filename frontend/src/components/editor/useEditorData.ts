import { useCallback, useEffect, useRef, useState } from "react";
import { toast } from "sonner";
import { api, errorMessage, eventsSocketUrl, tokenStore } from "@/lib/api";
import type { ClipPatch, EditOperation, EditingCommand, ExportJob, HistoryStatus, Media, Project, ProjectVersion, Timeline } from "@/lib/types";

export interface Upload {
  key: string;
  name: string;
  sizeBytes: number;
  progress: number;
  state: "uploading" | "processing" | "failed";
  error?: string;
}

export interface StreamInfo { url: string; thumbnailUrl: string | null }

export const ACCEPTED_EXT = ["mp4", "m4v", "mov", "webm", "mp3", "wav", "m4a", "aac", "ogg"];
export const MAX_UPLOAD_BYTES = 1024 * 1024 * 1024;

export function useEditorData(projectId: string) {
  const [project, setProject] = useState<Project | null>(null);
  const [media, setMedia] = useState<Media[]>([]);
  const [timeline, setTimeline] = useState<Timeline | null>(null);
  const [commands, setCommands] = useState<EditingCommand[]>([]);
  const [versions, setVersions] = useState<ProjectVersion[]>([]);
  const [uploads, setUploads] = useState<Upload[]>([]);
  const [notFound, setNotFound] = useState(false);
  const [history, setHistory] = useState<HistoryStatus>({ canUndo: false, canRedo: false, undoLabel: null, redoLabel: null });
  const [exportsList, setExports] = useState<ExportJob[]>([]);
  const [socketOpen, setSocketOpen] = useState(false);
  const streamCache = useRef(new Map<string, Promise<StreamInfo>>());

  const reloadTimeline = useCallback(
    () => Promise.all([api.getTimeline(projectId), api.history(projectId)]).then(([t, h]) => { setTimeline(t); setHistory(h); }),
    [projectId],
  );

  const upsertExport = useCallback((job: ExportJob) => {
    setExports((list) => [job, ...list.filter((j) => j.id !== job.id)].sort((a, b) => b.createdAt.localeCompare(a.createdAt)));
  }, []);

  useEffect(() => {
    let ws: WebSocket | null = null;
    let retry: ReturnType<typeof setTimeout> | undefined;
    let closed = false;
    const connect = () => {
      const token = tokenStore.get();
      if (!token || closed) return;
      ws = new WebSocket(eventsSocketUrl(token));
      ws.onopen = () => setSocketOpen(true);
      ws.onmessage = (ev) => {
        const msg = JSON.parse(ev.data);
        if (msg.type === "export" && msg.job.projectId === projectId) upsertExport(msg.job);
      };
      ws.onclose = () => { setSocketOpen(false); if (!closed) retry = setTimeout(connect, 3000); };
    };
    connect();
    return () => { closed = true; clearTimeout(retry); ws?.close(); };
  }, [projectId, upsertExport]);

  const running = exportsList.some((j) => j.status === "QUEUED" || j.status === "RUNNING");
  useEffect(() => {
    if (!running || socketOpen) return;
    const id = setInterval(() => api.listExports(projectId).then(setExports).catch(() => {}), 2000);
    return () => clearInterval(id);
  }, [running, socketOpen, projectId]);

  useEffect(() => {
    streamCache.current.clear();
    Promise.all([
      api.getProject(projectId), api.listMedia(projectId), api.getTimeline(projectId),
      api.listCommands(projectId), api.listVersions(projectId), api.history(projectId), api.listExports(projectId),
    ])
      .then(([p, m, t, c, v, h, x]) => { setProject(p); setMedia(m); setTimeline(t); setCommands(c); setVersions(v); setHistory(h); setExports(x); })
      .catch((e) => { if (e?.response?.status === 404) setNotFound(true); else toast.error(errorMessage(e, "Could not load project")); });
  }, [projectId]);

  const streamUrl = useCallback((mediaId: string) => {
    let p = streamCache.current.get(mediaId);
    if (!p) {
      p = api.streamUrl(projectId, mediaId);
      p.catch(() => streamCache.current.delete(mediaId));
      streamCache.current.set(mediaId, p);
    }
    return p;
  }, [projectId]);

  const uploadFiles = useCallback(async (files: File[]) => {
    for (const file of files) {
      const key = `${file.name}-${Date.now()}-${Math.random()}`;
      const patch = (p: Partial<Upload>) => setUploads((u) => u.map((x) => (x.key === key ? { ...x, ...p } : x)));
      setUploads((u) => [...u, { key, name: file.name, sizeBytes: file.size, progress: 0, state: "uploading" }]);
      const ext = file.name.split(".").pop()?.toLowerCase() ?? "";
      if (!ACCEPTED_EXT.includes(ext)) { patch({ state: "failed", error: "Unsupported type — use MP4, MOV or WebM (or MP3/WAV/M4A/AAC/OGG audio)" }); continue; }
      if (file.size > MAX_UPLOAD_BYTES) { patch({ state: "failed", error: "File is larger than the 1 GB limit" }); continue; }
      try {
        const form = new FormData();
        form.append("file", file);
        const created = await api.uploadMedia(projectId, form, (pct) => patch(pct >= 100 ? { progress: 100, state: "processing" } : { progress: pct }));
        setMedia((m) => [created, ...m]);
        setUploads((u) => u.filter((x) => x.key !== key));
        toast.success(`Imported ${created.originalFilename}`);
      } catch (e) {
        patch({ state: "failed", error: errorMessage(e, "Upload failed") });
      }
    }
  }, [projectId]);

  const dismissUpload = useCallback((key: string) => setUploads((u) => u.filter((x) => x.key !== key)), []);

  const splitClip = useCallback(async (clipId: string, atMs: number) => {
    try {
      await api.splitClip(projectId, clipId, Math.round(atMs));
      await reloadTimeline();
      return true;
    } catch (e) {
      toast.error(errorMessage(e, "Could not split clip"));
      return false;
    }
  }, [projectId, reloadTimeline]);

  const deleteMedia = useCallback(async (m: Media) => {
    try {
      await api.deleteMedia(projectId, m.id);
      setMedia((list) => list.filter((x) => x.id !== m.id));
      streamCache.current.delete(m.id);
      await reloadTimeline();
      toast.success(`Removed ${m.originalFilename}`);
    } catch (e) {
      toast.error(errorMessage(e, "Could not remove media"));
    }
  }, [projectId, reloadTimeline]);

  const addClip = useCallback(async (trackId: string, videoId: string, startMs?: number) => {
    try {
      await api.addClip(projectId, { trackId, videoId, startMs: startMs != null ? Math.round(startMs) : undefined });
      await reloadTimeline();
    } catch (e) {
      toast.error(errorMessage(e, "Could not add clip"));
    }
  }, [projectId, reloadTimeline]);

  const updateClip = useCallback(async (clipId: string, patch: ClipPatch) => {
    try {
      await api.updateClip(projectId, clipId, patch);
    } catch (e) {
      toast.error(errorMessage(e, "Could not update clip"));
    }
    await reloadTimeline();
  }, [projectId, reloadTimeline]);

  const undoRedo = useCallback(async (kind: "undo" | "redo") => {
    try {
      const h = await (kind === "undo" ? api.undo(projectId) : api.redo(projectId));
      setHistory(h);
      await reloadTimeline();
    } catch (e) {
      toast.error(errorMessage(e, `Could not ${kind}`));
    }
  }, [projectId, reloadTimeline]);

  const startExport = useCallback(async () => {
    try {
      upsertExport(await api.startExport(projectId));
    } catch (e) {
      toast.error(errorMessage(e, "Could not start export"));
    }
  }, [projectId, upsertExport]);

  const deleteClip = useCallback(async (clipId: string) => {
    try {
      await api.deleteClip(projectId, clipId);
      await reloadTimeline();
    } catch (e) {
      toast.error(errorMessage(e, "Could not delete clip"));
    }
  }, [projectId, reloadTimeline]);

  const updateTrack = useCallback(async (trackId: string, body: { muted?: boolean; locked?: boolean }) => {
    try {
      await api.updateTrack(projectId, trackId, body);
      await reloadTimeline();
    } catch (e) {
      toast.error(errorMessage(e, "Could not update track"));
    }
  }, [projectId, reloadTimeline]);

  const sendCommand = useCallback(async (text: string, selectedClipId: string | null, model: string | null) => {
    const c = await api.sendCommand(projectId, { text, selectedClipId, model });
    setCommands((list) => [...list, c]);
    return c;
  }, [projectId]);

  const decideCommand = useCallback(async (id: string, approve: boolean) => {
    try {
      const c = await (approve ? api.approveCommand(projectId, id) : api.rejectCommand(projectId, id));
      setCommands((list) => list.map((x) => (x.id === id ? c : x)));
      if (c.status === "APPLIED") await reloadTimeline();
      else if (c.status === "FAILED") toast.error(c.statusMessage ?? "Edit could not be applied");
      return c;
    } catch (e) {
      toast.error(errorMessage(e, "Could not update the proposal"));
      return null;
    }
  }, [projectId, reloadTimeline]);

  /** Manual edits (effects library, inspector) through the same validated operation engine. */
  const applyEdits = useCallback(async (operations: EditOperation[], label?: string) => {
    try {
      const r = await api.applyEdits(projectId, operations, label);
      setTimeline(r.timeline);
      setHistory(await api.history(projectId));
      return r;
    } catch (e) {
      toast.error(errorMessage(e, "Edit failed"));
      return null;
    }
  }, [projectId]);

  const saveVersion = useCallback(async () => {
    try {
      const v = await api.saveVersion(projectId);
      setVersions((list) => [v, ...list]);
      toast.success(`Saved version ${v.versionNumber}`);
    } catch (e) {
      toast.error(errorMessage(e, "Save failed"));
    }
  }, [projectId]);

  return {
    project, media, timeline, commands, versions, uploads, notFound, history, exports: exportsList, socketOpen,
    streamUrl, uploadFiles, dismissUpload, splitClip, deleteMedia, addClip, updateClip, deleteClip, updateTrack, sendCommand, decideCommand, applyEdits, saveVersion,
    undo: () => undoRedo("undo"), redo: () => undoRedo("redo"), startExport,
  };
}

export type EditorData = ReturnType<typeof useEditorData>;
