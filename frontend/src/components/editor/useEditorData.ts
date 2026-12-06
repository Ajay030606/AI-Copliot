import { useCallback, useEffect, useRef, useState } from "react";
import { toast } from "sonner";
import { api, errorMessage, eventsSocketUrl, tokenStore } from "@/lib/api";
import { readMediaMetadata } from "@/lib/format";
import type { ClipPatch, EditingCommand, ExportJob, HistoryStatus, Media, Project, ProjectVersion, Timeline } from "@/lib/types";

export interface Upload {
  key: string;
  name: string;
  progress: number;
}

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
  const streamCache = useRef(new Map<string, Promise<string>>());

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
      setUploads((u) => [...u, { key, name: file.name, progress: 0 }]);
      try {
        const meta = await readMediaMetadata(file);
        const form = new FormData();
        form.append("file", file);
        if (meta.durationMs) form.append("durationMs", String(meta.durationMs));
        if (meta.width) form.append("width", String(meta.width));
        if (meta.height) form.append("height", String(meta.height));
        const created = await api.uploadMedia(projectId, form, (pct) =>
          setUploads((u) => u.map((x) => (x.key === key ? { ...x, progress: pct } : x))));
        setMedia((m) => [created, ...m]);
        toast.success(`Imported ${created.originalFilename}`);
      } catch (e) {
        toast.error(`${file.name}: ${errorMessage(e, "upload failed")}`);
      } finally {
        setUploads((u) => u.filter((x) => x.key !== key));
      }
    }
  }, [projectId]);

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

  const sendCommand = useCallback(async (text: string) => {
    const c = await api.sendCommand(projectId, text);
    setCommands((list) => [...list, c]);
    if (c.status === "APPLIED") await reloadTimeline();
  }, [projectId, reloadTimeline]);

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
    streamUrl, uploadFiles, deleteMedia, addClip, updateClip, deleteClip, updateTrack, sendCommand, saveVersion,
    undo: () => undoRedo("undo"), redo: () => undoRedo("redo"), startExport,
  };
}

export type EditorData = ReturnType<typeof useEditorData>;
