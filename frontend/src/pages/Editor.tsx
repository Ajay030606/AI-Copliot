import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { Panel, PanelGroup, PanelResizeHandle } from "react-resizable-panels";
import { Link, useParams } from "react-router-dom";
import { toast } from "sonner";
import AssistantPanel from "@/components/editor/AssistantPanel";
import EditorToolbar from "@/components/editor/EditorToolbar";
import ExportDialog from "@/components/editor/ExportDialog";
import { useHealth } from "@/lib/useHealth";
import EffectsPanel from "@/components/editor/EffectsPanel";
import Inspector from "@/components/editor/Inspector";
import MediaPanel from "@/components/editor/MediaPanel";
import PreviewMonitor, { PreviewHandle } from "@/components/editor/PreviewMonitor";
import Timeline, { acceptsMedia } from "@/components/editor/Timeline";
import { useEditorData } from "@/components/editor/useEditorData";
import { LAST_PROJECT_KEY } from "@/components/layout/AppShell";
import type { Clip, Media } from "@/lib/types";

interface PreviewState {
  mediaId: string | null;
  mode: "source" | "timeline" | null;
  offsetMs: number;
  title: string | null;
  endMs: number;
  seek: { sec: number; nonce: number; play?: boolean } | null;
}

function PanelHeader({ tabs, active, onChange }: { tabs: { id: string; label: string }[]; active: string; onChange: (id: string) => void }) {
  return (
    <div className="flex h-[31px] shrink-0 items-end gap-1 border-b border-gs-line px-2">
      {tabs.map((t) => (
        <button key={t.id} data-testid={`panel-tab-${t.id}`} className="gs-tab" data-active={active === t.id} onClick={() => onChange(t.id)}>{t.label}</button>
      ))}
    </div>
  );
}

const Handle = ({ dir }: { dir: "h" | "v" }) => <PanelResizeHandle className={`gs-resize-handle ${dir === "h" ? "w-[3px]" : "h-[3px]"}`} />;

export default function Editor() {
  const { projectId = "" } = useParams();
  const data = useEditorData(projectId);
  const { project, media, timeline, commands, versions, uploads } = data;
  const [leftTab, setLeftTab] = useState("media");
  const [selectedClipId, setSelectedClipId] = useState<string | null>(null);
  const [selectedMedia, setSelectedMedia] = useState<Media | null>(null);
  const [playheadMs, setPlayheadMs] = useState(0);
  const [preview, setPreview] = useState<PreviewState>({ mediaId: null, mode: null, offsetMs: 0, title: null, endMs: 0, seek: null });
  const [previewSrc, setPreviewSrc] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);
  const [exportOpen, setExportOpen] = useState(false);
  const { health } = useHealth(60000);
  const previewRef = useRef<PreviewHandle>(null);

  useEffect(() => { localStorage.setItem(LAST_PROJECT_KEY, projectId); }, [projectId]);

  useEffect(() => {
    if (!preview.mediaId) { setPreviewSrc(null); return; }
    let alive = true;
    data.streamUrl(preview.mediaId).then((s) => alive && setPreviewSrc(s.url)).catch(() => alive && setPreviewSrc(null));
    return () => { alive = false; };
  }, [preview.mediaId, data.streamUrl]);

  const fireOpacity = useMemo(() => {
    if (!timeline) return null;
    const hits = timeline.tracks.filter((t) => t.type === "OVERLAY" && !t.muted).flatMap((t) => t.clips)
      .filter((c) => c.effectType === "overlay.fire" && playheadMs >= c.startMs && playheadMs < c.startMs + c.durationMs);
    return hits.length ? Math.max(...hits.map((c) => c.opacity ?? 0.85)) : null;
  }, [timeline, playheadMs]);

  const selectedClip = useMemo(
    () => timeline?.tracks.flatMap((t) => t.clips).find((c) => c.id === selectedClipId) ?? null,
    [timeline, selectedClipId],
  );
  const clipTrack = useMemo(
    () => (selectedClip && timeline ? timeline.tracks.find((t) => t.id === selectedClip.trackId) ?? null : null),
    [selectedClip, timeline],
  );

  const loadTimelineAt = useCallback((ms: number, play = false) => {
    setPlayheadMs(ms);
    if (!timeline) return;
    const hit = timeline.tracks
      .filter((t) => (t.type === "VIDEO" || t.type === "OVERLAY") && !t.muted)
      .flatMap((t) => t.clips)
      .find((c) => c.videoId && ms >= c.startMs && ms < c.startMs + c.durationMs);
    if (!hit || !hit.videoId) {
      setPreview({ mediaId: null, mode: "timeline", offsetMs: ms, title: "Gap — no clip at playhead", endMs: 0, seek: null });
      return;
    }
    const offsetMs = hit.startMs - hit.sourceInMs;
    setPreview({ mediaId: hit.videoId, mode: "timeline", offsetMs, title: hit.videoName, endMs: hit.startMs + hit.durationMs,
      seek: { sec: (ms - offsetMs) / 1000, nonce: Date.now(), play } });
  }, [timeline]);

  const startedRef = useRef(false);
  useEffect(() => {
    if (timeline && !startedRef.current) { startedRef.current = true; loadTimelineAt(0); }
  }, [timeline, loadTimelineAt]);

  const playFromGap = () => {
    if (!timeline) return;
    const next = timeline.tracks.filter((t) => (t.type === "VIDEO" || t.type === "OVERLAY") && !t.muted)
      .flatMap((t) => t.clips).filter((c) => c.videoId && c.startMs >= playheadMs)
      .sort((a, b) => a.startMs - b.startMs)[0];
    if (next) loadTimelineAt(next.startMs, true); else toast.message("No video after the playhead");
  };

  const selectMedia = (m: Media) => {
    setSelectedMedia(m);
    setSelectedClipId(null);
    setPreview({ mediaId: m.id, mode: "source", offsetMs: 0, title: m.originalFilename, endMs: 0, seek: { sec: 0, nonce: Date.now() } });
  };

  const selectClip = (c: Clip | null) => {
    setSelectedClipId(c?.id ?? null);
    if (c) loadTimelineAt(playheadMs >= c.startMs && playheadMs < c.startMs + c.durationMs ? playheadMs : c.startMs);
  };

  const splitAtPlayhead = async () => {
    if (!timeline) return;
    const inside = (c: Clip) => playheadMs > c.startMs && playheadMs < c.startMs + c.durationMs;
    const targets = selectedClip ? (inside(selectedClip) ? [selectedClip] : [])
      : timeline.tracks.filter((t) => !t.locked).flatMap((t) => t.clips).filter(inside);
    if (!targets.length) { toast.error(selectedClip ? "Move the playhead inside the selected clip to split it" : "No clip under the playhead"); return; }
    for (const c of targets) await data.splitClip(c.id, playheadMs);
  };

  const addToTimeline = (m: Media) => {
    const track = timeline?.tracks.find((t) => t.name === (m.contentType.startsWith("audio/") ? "A1" : "V1"));
    if (track && acceptsMedia(track, m)) data.addClip(track.id, m.id);
  };

  const save = useCallback(async () => {
    setSaving(true);
    await data.saveVersion();
    setSaving(false);
  }, [data]);

  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      const tag = (e.target as HTMLElement).tagName;
      if (["INPUT", "TEXTAREA", "SELECT"].includes(tag)) return;
      const mod = e.ctrlKey || e.metaKey;
      const key = e.key.toLowerCase();
      if (mod && key === "s") { e.preventDefault(); save(); }
      else if (mod && ((key === "z" && e.shiftKey) || key === "y")) { e.preventDefault(); if (data.history.canRedo) data.redo(); }
      else if (mod && key === "z") { e.preventDefault(); if (data.history.canUndo) data.undo(); }
      else if (!mod && key === "s") { e.preventDefault(); splitAtPlayhead(); }
      else if (e.code === "Space") { e.preventDefault(); previewRef.current?.toggle(); }
      else if ((e.key === "Delete" || e.key === "Backspace") && selectedClip) { e.preventDefault(); data.deleteClip(selectedClip.id); }
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [save, selectedClip, data]);

  if (data.notFound) {
    return (
      <div data-testid="editor-not-found" className="flex h-full flex-col items-center justify-center gap-2">
        <span className="text-[13px] text-gs-text">Project not found</span>
        <Link to="/" className="text-[12px] text-gs-sage hover:underline">Back to projects</Link>
      </div>
    );
  }
  if (!project || !timeline) return <div className="gs-boot" data-testid="editor-loading">Loading project…</div>;

  return (
    <div data-testid="editor-page" className="flex h-full flex-col">
      <EditorToolbar
        project={project}
        latestVersion={versions[0]}
        saving={saving}
        history={data.history}
        activeExport={data.exports.find((j) => j.status === "QUEUED" || j.status === "RUNNING")}
        onSave={save}
        onUndo={data.undo}
        onRedo={data.redo}
        onExport={() => setExportOpen(true)}
      />
      <ExportDialog open={exportOpen} onOpenChange={setExportOpen} project={project} timelineMs={timeline.durationMs} jobs={data.exports} live={data.socketOpen} onStart={data.startExport} />
      <PanelGroup direction="vertical" className="min-h-0 flex-1">
        <Panel defaultSize={60} minSize={30}>
          <PanelGroup direction="horizontal">
            <Panel defaultSize={21} minSize={14} className="flex flex-col bg-gs-panel">
              <PanelHeader tabs={[{ id: "media", label: "Media" }, { id: "effects", label: "Effects" }]} active={leftTab} onChange={setLeftTab} />
              <div className="min-h-0 flex-1">
                {leftTab === "media" ? (
                  <MediaPanel
                    media={media}
                    uploads={uploads}
                    selectedId={selectedMedia?.id ?? null}
                    streamUrl={data.streamUrl}
                    onSelect={selectMedia}
                    onUpload={data.uploadFiles}
                    onDismissUpload={data.dismissUpload}
                    onAddToTimeline={addToTimeline}
                    onDelete={(m) => { if (selectedMedia?.id === m.id) setSelectedMedia(null); if (preview.mediaId === m.id) setPreview((p) => ({ ...p, mediaId: null })); data.deleteMedia(m); }}
                  />
                ) : <EffectsPanel />}
              </div>
            </Panel>
            <Handle dir="h" />
            <Panel defaultSize={53} minSize={30}>
              <PreviewMonitor
                ref={previewRef}
                src={previewSrc}
                title={preview.title}
                mode={preview.mode}
                aspect={project.width / project.height}
                programMs={timeline.durationMs}
                playheadMs={playheadMs}
                onProgramSeek={(ms) => loadTimelineAt(ms)}
                onPlayGap={playFromGap}
                fps={project.frameRate}
                seek={preview.seek}
                offsetMs={preview.offsetMs}
                fireOpacity={fireOpacity}
                onTime={(sec, playing) => {
                  if (preview.mode !== "timeline" || !preview.mediaId) return;
                  const ms = preview.offsetMs + sec * 1000;
                  if (ms >= preview.endMs - 15) loadTimelineAt(preview.endMs, playing);
                  else setPlayheadMs(ms);
                }}
              />
            </Panel>
            <Handle dir="h" />
            <Panel defaultSize={26} minSize={18}>
              <PanelGroup direction="vertical">
                <Panel defaultSize={52} minSize={20} className="flex flex-col bg-gs-panel">
                  <PanelHeader tabs={[{ id: "inspector", label: "Inspector" }]} active="inspector" onChange={() => {}} />
                  <div className="min-h-0 flex-1">
                    <Inspector project={project} clip={selectedClip} track={clipTrack} media={selectedMedia} durationMs={timeline.durationMs} onDeleteClip={data.deleteClip} />
                  </div>
                </Panel>
                <Handle dir="v" />
                <Panel defaultSize={48} minSize={25} className="flex flex-col bg-gs-panel">
                  <PanelHeader tabs={[{ id: "copilot", label: "AI Copilot" }]} active="copilot" onChange={() => {}} />
                  <div className="min-h-0 flex-1">
                    <AssistantPanel commands={commands} onSend={data.sendCommand} engineModel={health?.aiEngine.status === "CONFIGURED" ? health.aiEngine.model ?? "AI" : null} />
                  </div>
                </Panel>
              </PanelGroup>
            </Panel>
          </PanelGroup>
        </Panel>
        <Handle dir="v" />
        <Panel defaultSize={40} minSize={22}>
          <Timeline
            timeline={timeline}
            media={media}
            fps={project.frameRate}
            playheadMs={playheadMs}
            selectedClipId={selectedClip?.id ?? null}
            onSeek={loadTimelineAt}
            onSelectClip={selectClip}
            onDropMedia={(trackId, mediaId, startMs) => data.addClip(trackId, mediaId, startMs)}
            onUpdateTrack={data.updateTrack}
            onUpdateClip={data.updateClip}
            onSplit={splitAtPlayhead}
            onDeleteSelected={() => selectedClip && data.deleteClip(selectedClip.id)}
          />
        </Panel>
      </PanelGroup>
    </div>
  );
}
