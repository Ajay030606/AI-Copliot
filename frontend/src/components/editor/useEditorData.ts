import { useCallback, useEffect, useRef, useState } from "react";
import { toast } from "sonner";
import { api, errorMessage } from "@/lib/api";
import { readMediaMetadata } from "@/lib/format";
import type { EditingCommand, Media, Project, ProjectVersion, Timeline } from "@/lib/types";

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
  const streamCache = useRef(new Map<string, Promise<string>>());

  const reloadTimeline = useCallback(() => api.getTimeline(projectId).then(setTimeline), [projectId]);

  useEffect(() => {
    streamCache.current.clear();
    Promise.all([
      api.getProject(projectId), api.listMedia(projectId), api.getTimeline(projectId),
      api.listCommands(projectId), api.listVersions(projectId),
    ])
      .then(([p, m, t, c, v]) => { setProject(p); setMedia(m); setTimeline(t); setCommands(c); setVersions(v); })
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
    project, media, timeline, commands, versions, uploads, notFound,
    streamUrl, uploadFiles, deleteMedia, addClip, deleteClip, updateTrack, sendCommand, saveVersion,
  };
}

export type EditorData = ReturnType<typeof useEditorData>;
