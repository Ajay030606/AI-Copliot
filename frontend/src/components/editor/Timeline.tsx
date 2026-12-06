import { Eye, EyeOff, Lock, LockOpen, Magnet, MousePointer2, Scissors, Trash2, Volume2, VolumeX, ZoomIn, ZoomOut } from "lucide-react";
import React, { memo, useCallback, useMemo, useRef, useState } from "react";
import { toast } from "sonner";
import { Tip } from "@/components/common/Tip";
import { MEDIA_DRAG_TYPE } from "@/components/editor/MediaPanel";
import { shortTime, timecode } from "@/lib/format";
import type { Clip, ClipPatch, Media, Timeline as TimelineData, Track } from "@/lib/types";

const HEADER_W = 196;
const TRACK_H: Record<Track["type"], number> = { TEXT: 30, OVERLAY: 38, VIDEO: 46, AUDIO: 34 };

interface Props {
  timeline: TimelineData;
  media: Media[];
  fps: number;
  playheadMs: number;
  selectedClipId: string | null;
  onSeek: (ms: number) => void;
  onSelectClip: (clip: Clip | null) => void;
  onDropMedia: (trackId: string, mediaId: string, startMs: number) => void;
  onUpdateTrack: (trackId: string, body: { muted?: boolean; locked?: boolean }) => void;
  onUpdateClip: (clipId: string, patch: ClipPatch) => Promise<void>;
  onSplit: () => void;
  onDeleteSelected: () => void;
  playing?: boolean;
}

interface Ghost { trackId: string; startMs: number; durationMs: number }

export function acceptsMedia(track: Track, m: Media): boolean {
  if (track.type === "TEXT") return false;
  if (track.type === "AUDIO") return true;
  return m.contentType.startsWith("video/");
}

function rulerStep(pxPerSec: number) {
  return [1, 2, 5, 10, 15, 30, 60, 120].find((s) => s * pxPerSec >= 70) ?? 300;
}

export default function Timeline({ timeline, media, fps, playheadMs, selectedClipId, onSeek, onSelectClip, onDropMedia, onUpdateTrack, onUpdateClip, onSplit, onDeleteSelected, playing }: Props) {
  const [ghost, setGhost] = useState<Ghost | null>(null);
  const [pxPerSec, setPxPerSec] = useState(40);
  const scrollRef = useRef<HTMLDivElement>(null);
  const totalSec = Math.max(120, timeline.durationMs / 1000 + 30);
  const width = totalSec * pxPerSec;
  const step = rulerStep(pxPerSec);
  const ticks = useMemo(() => Array.from({ length: Math.floor(totalSec / step) + 1 }, (_, i) => i * step), [totalSec, step]);
  const mediaById = useMemo(() => new Map(media.map((m) => [m.id, m])), [media]);
  const edges = useMemo(() => timeline.tracks.flatMap((t) => t.clips.flatMap((c) => [{ id: c.id, ms: c.startMs }, { id: c.id, ms: c.startMs + c.durationMs }])), [timeline]);
  const snapFor = (clipId: string) => [0, playheadMs, ...edges.filter((e) => e.id !== clipId).map((e) => e.ms)];
  const canDrop = (c: Clip, trackId: string) => {
    const t = timeline.tracks.find((x) => x.id === trackId);
    if (!t || t.locked) return false;
    if (!c.videoId) return t.type === (c.effectType === "text.title" ? "TEXT" : "OVERLAY");
    const m = c.videoId ? mediaById.get(c.videoId) : undefined;
    if (!m) return false;
    return m.contentType.startsWith("audio/") ? t.type === "AUDIO" : t.type === "VIDEO" || t.type === "OVERLAY";
  };
  const commit = (c: Clip, d: Draft) => {
    setGhost(null);
    const patch: ClipPatch = {};
    if (d.trackId !== c.trackId) patch.trackId = d.trackId;
    if (d.startMs !== c.startMs) patch.startMs = d.startMs;
    if (d.durationMs !== c.durationMs) patch.durationMs = d.durationMs;
    if (d.sourceInMs !== c.sourceInMs) patch.sourceInMs = d.sourceInMs;
    return Object.keys(patch).length ? onUpdateClip(c.id, patch) : Promise.resolve();
  };

  // Stable callbacks so memoized ClipBlocks don't re-render on every playhead tick.
  const live = useRef({ snapFor, commit, canDrop, onSelectClip });
  live.current = { snapFor, commit, canDrop, onSelectClip };
  const getSnap = useCallback((id: string) => live.current.snapFor(id), []);
  const commitStable = useCallback((c: Clip, d: Draft) => live.current.commit(c, d), []);
  const canDropStable = useCallback((c: Clip, tid: string) => live.current.canDrop(c, tid), []);
  const selectStable = useCallback((c: Clip | null) => live.current.onSelectClip(c), []);

  const msFromEvent = (e: React.MouseEvent | React.DragEvent, el: HTMLElement) =>
    Math.max(0, ((e.clientX - el.getBoundingClientRect().left) / pxPerSec) * 1000);

  const handleDrop = (e: React.DragEvent<HTMLDivElement>, track: Track) => {
    const id = e.dataTransfer.getData(MEDIA_DRAG_TYPE);
    if (!id) return;
    e.preventDefault();
    const m = mediaById.get(id);
    if (!m) return;
    if (track.locked) { toast.error(`Track ${track.name} is locked`); return; }
    if (!acceptsMedia(track, m)) { toast.error(track.type === "TEXT" ? "Text tracks hold titles — add one from Effects › Title or the AI Copilot" : `${track.name} only accepts video`); return; }
    onDropMedia(track.id, id, msFromEvent(e, e.currentTarget));
  };

  return (
    <div data-testid="timeline-panel" className="flex h-full select-none flex-col bg-gs-panel">
      <div className="flex h-9 shrink-0 items-center gap-1 border-b border-gs-line px-2">
        <Tip label="Selection tool"><button data-testid="timeline-tool-select" className="gs-icon-btn" data-active="true"><MousePointer2 size={14} /></button></Tip>
        <Tip label="Split at playhead (S) — selected clip, or every clip under the playhead"><button data-testid="timeline-split-button" className="gs-icon-btn" onClick={onSplit}><Scissors size={14} /></button></Tip>
        <Tip label="Delete selected clip (Del)"><button data-testid="timeline-delete-button" className="gs-icon-btn" disabled={!selectedClipId} onClick={onDeleteSelected}><Trash2 size={14} /></button></Tip>
        <Tip label="Snapping to clip edges and playhead is on"><button data-testid="timeline-tool-snap" className="gs-icon-btn" data-active="true"><Magnet size={14} /></button></Tip>
        <div className="mx-2 h-4 w-px bg-gs-line" />
        <span data-testid="timeline-playhead-timecode" className="font-mono text-[12px] text-gs-sage">{timecode(playheadMs, fps)}</span>
        <span className="ml-2 font-mono text-[11px] text-gs-faint">/ {timecode(timeline.durationMs, fps)}</span>
        <div className="ml-auto flex items-center gap-1.5">
          <button data-testid="timeline-zoom-out" className="gs-icon-btn" onClick={() => setPxPerSec((z) => Math.max(8, z / 1.5))}><ZoomOut size={14} /></button>
          <input data-testid="timeline-zoom-slider" type="range" min={8} max={240} value={pxPerSec} onChange={(e) => setPxPerSec(Number(e.target.value))} className="w-28 accent-[#B7C7B0]" />
          <button data-testid="timeline-zoom-in" className="gs-icon-btn" onClick={() => setPxPerSec((z) => Math.min(240, z * 1.5))}><ZoomIn size={14} /></button>
        </div>
      </div>

      <div ref={scrollRef} className="relative min-h-0 flex-1 overflow-auto" onClick={(e) => { if (e.target === e.currentTarget) onSelectClip(null); }}>
        <div style={{ width: width + HEADER_W }} className="relative min-h-full">
          <div className="sticky top-0 z-20 flex h-7 border-b border-gs-line bg-gs-panel">
            <div className="sticky left-0 z-30 shrink-0 border-r border-gs-line bg-gs-panel" style={{ width: HEADER_W }} />
            <div data-testid="timeline-ruler" className="relative h-full cursor-text" style={{ width }} onMouseDown={(e) => onSeek(msFromEvent(e, e.currentTarget))}>
              {ticks.map((t) => (
                <div key={t} className="absolute top-0 h-full" style={{ left: t * pxPerSec }}>
                  <span className="gs-ruler-tick h-2" />
                  <span className="absolute left-1 top-1 font-mono text-[10px] text-gs-faint">{shortTime(t * 1000)}</span>
                </div>
              ))}
            </div>
          </div>

          {timeline.tracks.map((track) => (
            <div key={track.id} data-testid={`timeline-track-${track.name}`} className="flex border-b border-gs-line/80" style={{ height: TRACK_H[track.type] }}>
              <TrackHeader track={track} onUpdate={onUpdateTrack} />
              <div
                data-testid={`timeline-lane-${track.name}`}
                data-lane-track-id={track.id}
                className={`relative ${track.locked ? "bg-[repeating-linear-gradient(135deg,transparent_0_6px,rgba(255,255,255,0.02)_6px_12px)]" : ""}`}
                style={{ width }}
                onDragOver={(e) => { if (e.dataTransfer.types.includes(MEDIA_DRAG_TYPE)) { e.preventDefault(); e.dataTransfer.dropEffect = "copy"; } }}
                onDrop={(e) => handleDrop(e, track)}
                onMouseDown={(e) => { if (e.target === e.currentTarget) { onSelectClip(null); onSeek(msFromEvent(e, e.currentTarget)); } }}
              >
                {ghost?.trackId === track.id && (
                  <div data-testid="timeline-drop-ghost" className="pointer-events-none absolute bottom-[3px] top-[3px] rounded-[3px] border border-dashed border-gs-sage/80 bg-gs-sage/10"
                    style={{ left: (ghost.startMs / 1000) * pxPerSec, width: (ghost.durationMs / 1000) * pxPerSec }} />
                )}
                {track.clips.map((c) => (
                  <ClipBlock
                    key={c.id}
                    clip={c}
                    track={track}
                    pxPerSec={pxPerSec}
                    selected={c.id === selectedClipId}
                    sourceMs={c.videoId ? mediaById.get(c.videoId)?.durationMs ?? null : null}
                    getSnap={getSnap}
                    onSelect={selectStable}
                    onCommit={commitStable}
                    canDrop={canDropStable}
                    onGhost={setGhost}
                  />
                ))}
              </div>
            </div>
          ))}

          <div className="pointer-events-none absolute bottom-0 top-0 z-10 will-change-transform" style={{ left: HEADER_W, transform: `translate3d(${(playheadMs / 1000) * pxPerSec}px,0,0)`, transition: playing ? "transform 70ms linear" : "none" }}>
            <div data-testid="timeline-playhead" className="absolute bottom-0 top-0 w-px bg-gs-sage shadow-[0_0_6px_1px_rgba(183,199,176,0.55)]" />
            <div className="absolute -left-[5px] top-[18px] h-0 w-0 border-x-[5px] border-t-[7px] border-x-transparent border-t-gs-sage" />
          </div>
        </div>
      </div>
    </div>
  );
}

function TrackHeader({ track, onUpdate }: { track: Track; onUpdate: Props["onUpdateTrack"] }) {
  const isAudio = track.type === "AUDIO";
  return (
    <div className="sticky left-0 z-[15] flex shrink-0 items-center gap-1 border-r border-gs-line bg-gs-panel px-2" style={{ width: HEADER_W }}>
      <span className={`flex h-5 w-7 items-center justify-center rounded-[3px] font-mono text-[10.5px] font-medium ${track.clips.length ? "bg-gs-tealdeep text-[#a9cfca]" : "bg-gs-raised text-gs-muted"}`}>{track.name}</span>
      <span data-testid={`track-label-${track.name}`} className="ml-1 truncate text-[10.5px] text-gs-faint">{track.label ?? track.type.toLowerCase()}</span>
      <div className="ml-auto flex">
        <button data-testid={`track-mute-${track.name}`} className="gs-icon-btn h-6 w-6" data-active={track.muted} title={isAudio ? "Mute track" : "Hide track"} onClick={() => onUpdate(track.id, { muted: !track.muted })}>
          {isAudio ? (track.muted ? <VolumeX size={12} /> : <Volume2 size={12} />) : track.muted ? <EyeOff size={12} /> : <Eye size={12} />}
        </button>
        <button data-testid={`track-lock-${track.name}`} className="gs-icon-btn h-6 w-6" data-active={track.locked} title="Lock track" onClick={() => onUpdate(track.id, { locked: !track.locked })}>
          {track.locked ? <Lock size={12} /> : <LockOpen size={12} />}
        </button>
      </div>
    </div>
  );
}

interface Draft { startMs: number; durationMs: number; sourceInMs: number; trackId: string }
type DragMode = "move" | "trim-l" | "trim-r";

interface ClipBlockProps {
  clip: Clip;
  track: Track;
  pxPerSec: number;
  selected: boolean;
  sourceMs: number | null;
  getSnap: (clipId: string) => number[];
  onSelect: (c: Clip) => void;
  onCommit: (c: Clip, d: Draft) => Promise<void>;
  canDrop: (c: Clip, trackId: string) => boolean;
  onGhost: (g: Ghost | null) => void;
}

const MIN_MS = 100;

const ClipBlock = memo(function ClipBlock({ clip, track, pxPerSec, selected, sourceMs, getSnap, onSelect, onCommit, canDrop, onGhost }: ClipBlockProps) {
  const [draft, setDraft] = useState<Draft | null>(null);
  const isAudio = track.type === "AUDIO";
  const isEffect = clip.effectType != null;
  const view = draft ?? clip;

  const snap = (ms: number) => {
    const tol = (8 / pxPerSec) * 1000;
    let best = ms;
    let dist = tol;
    for (const p of getSnap(clip.id)) if (Math.abs(p - ms) < dist) { dist = Math.abs(p - ms); best = p; }
    return best;
  };

  const begin = (e: React.MouseEvent, mode: DragMode) => {
    e.stopPropagation();
    e.preventDefault();
    if (e.button !== 0) return;
    onSelect(clip);
    if (track.locked) return;
    const x0 = e.clientX;
    let moved = false;
    let latest: Draft = { startMs: clip.startMs, durationMs: clip.durationMs, sourceInMs: clip.sourceInMs, trackId: clip.trackId };
    const onMove = (ev: MouseEvent) => {
      if (!moved && Math.abs(ev.clientX - x0) < 3) return;
      moved = true;
      const d = ((ev.clientX - x0) / pxPerSec) * 1000;
      if (mode === "move") {
        let start = Math.max(0, clip.startMs + d);
        const snappedStart = snap(start);
        const snappedEnd = snap(start + clip.durationMs) - clip.durationMs;
        start = snappedStart !== start ? snappedStart : snappedEnd !== start ? Math.max(0, snappedEnd) : start;
        const lane = document.elementFromPoint(ev.clientX, ev.clientY)?.closest("[data-lane-track-id]") as HTMLElement | null;
        const tid = lane?.dataset.laneTrackId;
        const trackId = tid && tid !== clip.trackId && canDrop(clip, tid) ? tid : clip.trackId;
        latest = { ...latest, startMs: Math.round(start), trackId };
        onGhost(trackId !== clip.trackId ? { trackId, startMs: latest.startMs, durationMs: clip.durationMs } : null);
      } else if (mode === "trim-l") {
        const minD = isEffect ? -clip.startMs : Math.max(-clip.sourceInMs / clip.speed, -clip.startMs);
        const newStart = snap(clip.startMs + Math.min(clip.durationMs - MIN_MS, Math.max(minD, d)));
        const delta = Math.min(clip.durationMs - MIN_MS, Math.max(minD, newStart - clip.startMs));
        latest = { ...latest, startMs: Math.round(clip.startMs + delta), durationMs: Math.round(clip.durationMs - delta),
          sourceInMs: isEffect ? 0 : Math.max(0, Math.round(clip.sourceInMs + delta * clip.speed)) };
      } else {
        const max = sourceMs != null ? (sourceMs - clip.sourceInMs) / clip.speed : Number.MAX_SAFE_INTEGER;
        const end = snap(clip.startMs + clip.durationMs + d);
        latest = { ...latest, durationMs: Math.round(Math.min(max, Math.max(MIN_MS, end - clip.startMs))) };
      }
      setDraft(latest);
    };
    const onUp = () => {
      window.removeEventListener("mousemove", onMove);
      window.removeEventListener("mouseup", onUp);
      if (moved) onCommit(clip, latest).finally(() => setDraft(null));
      else setDraft(null);
    };
    window.addEventListener("mousemove", onMove);
    window.addEventListener("mouseup", onUp);
  };

  const isText = clip.effectType === "text.title";
  const isSmoke = clip.effectType === "overlay.smoke";
  const isAdjust = isEffect && !isText && !clip.effectType?.startsWith("overlay.");
  const fxBadges = clip.effects.filter((e) => clip.videoId || e !== clip.effects[0]);
  const hasFade = (k: string) => clip.effects.some((e) => e.type === k);
  const tone = isText ? "bg-[#353247] border-[#8b84b8]/80 text-[#d6d2ef]"
    : isSmoke ? "bg-[#33373c] border-[#8a929b]/80 text-[#d3d8dd]"
    : isAdjust ? "bg-[#2d3a33] border-[#8fae98]/80 text-[#cfe0d4]"
    : isEffect ? "bg-[#4a2e1f] border-[#c98a4b]/80 text-[#f0c9a2]"
    : isAudio ? "bg-[#26323a] border-[#3d5560] text-[#9fb6bd]"
    : track.type === "OVERLAY" ? "bg-[#2f4a47] border-[#6aa59f]/70 text-[#c3dcd8]" : "bg-gs-tealdeep border-gs-teal/80 text-[#c3dcd8]";
  return (
    <div
      data-testid={`timeline-clip-${clip.id}`}
      onMouseDown={(e) => begin(e, "move")}
      className={`group absolute bottom-[3px] top-[3px] overflow-hidden rounded-[3px] border ${track.locked ? "cursor-not-allowed" : "cursor-grab active:cursor-grabbing"} ${tone} ${
        selected ? "!border-gs-sage shadow-[0_0_0_1px_#B7C7B0]" : ""
      } ${track.muted ? "opacity-45" : ""} ${draft ? "z-10 opacity-90" : ""}`}
      style={{ left: (view.startMs / 1000) * pxPerSec, width: Math.max(4, (view.durationMs / 1000) * pxPerSec) }}
    >
      {isAudio && <div className="absolute inset-x-0 bottom-0 top-3 opacity-40 [background:repeating-linear-gradient(90deg,#5e9a94_0_1px,transparent_1px_3px)] [mask-image:linear-gradient(to_bottom,transparent,black_30%,black_70%,transparent)]" />}
      {isEffect && !isText && <div className={`absolute inset-x-0 bottom-0 h-1/2 bg-gradient-to-t ${isSmoke ? "from-[#8a929b]/30" : isAdjust ? "from-[#8fae98]/30" : "from-[#c98a4b]/35"} to-transparent`} />}
      {(hasFade("transition.fade_in") || hasFade("transition.dissolve") || hasFade("transition.glitch")) && <div data-testid={`clip-transition-in-${clip.id}`} className="pointer-events-none absolute bottom-0 left-0 top-0 w-4 bg-gradient-to-r from-[#B7C7B0]/45 to-transparent" />}
      {hasFade("transition.fade_out") && <div data-testid={`clip-transition-out-${clip.id}`} className="pointer-events-none absolute bottom-0 right-0 top-0 w-4 bg-gradient-to-l from-[#B7C7B0]/45 to-transparent" />}
      <div className="pointer-events-none relative truncate px-2 pt-[3px] text-[10.5px] font-medium">
        {isText ? `T · ${clip.videoName ?? "Text"}` : clip.videoName ?? "Clip"}{isEffect && !isText && clip.opacity != null && clip.effectType?.startsWith("overlay.") ? ` · ${Math.round(clip.opacity * 100)}%` : ""}
        <span className="ml-1.5 font-mono text-[9.5px] opacity-70">{(view.durationMs / 1000).toFixed(1)}s</span>
        {clip.speed !== 1 && <span data-testid={`clip-speed-${clip.id}`} className="ml-1.5 rounded-[2px] bg-black/30 px-1 font-mono text-[9px]">{clip.speed}×</span>}
        {clip.reversed && <span className="ml-1 rounded-[2px] bg-black/30 px-1 font-mono text-[9px]">◀ rev</span>}
        {clip.videoId && clip.volume !== 1 && <span data-testid={`clip-volume-${clip.id}`} className="ml-1 rounded-[2px] bg-black/30 px-1 font-mono text-[9px]">{clip.volume === 0 ? "muted" : `vol ${Math.round(clip.volume * 100)}%`}</span>}
        {fxBadges.length > 0 && <span data-testid={`clip-fx-${clip.id}`} className="ml-1 rounded-[2px] bg-black/30 px-1 font-mono text-[9px]">fx {fxBadges.map((e) => e.kind.replace("_", " ")).join(", ")}</span>}
      </div>
      {draft && <div className="pointer-events-none absolute bottom-0.5 left-2 font-mono text-[9.5px] opacity-80">{shortTime(draft.startMs)} · {(draft.durationMs / 1000).toFixed(2)}s</div>}
      {!track.locked && (
        <>
          <span data-testid={`clip-trim-left-${clip.id}`} onMouseDown={(e) => begin(e, "trim-l")} className="absolute bottom-0 left-0 top-0 w-[6px] cursor-ew-resize bg-white/0 hover:bg-white/25" />
          <span data-testid={`clip-trim-right-${clip.id}`} onMouseDown={(e) => begin(e, "trim-r")} className="absolute bottom-0 right-0 top-0 w-[6px] cursor-ew-resize bg-white/0 hover:bg-white/25" />
        </>
      )}
    </div>
  );
});
