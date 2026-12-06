import { Eye, EyeOff, Lock, LockOpen, Magnet, MousePointer2, Scissors, Volume2, VolumeX, ZoomIn, ZoomOut } from "lucide-react";
import React, { useMemo, useRef, useState } from "react";
import { toast } from "sonner";
import { Tip } from "@/components/common/Tip";
import { MEDIA_DRAG_TYPE } from "@/components/editor/MediaPanel";
import { shortTime, timecode } from "@/lib/format";
import type { Clip, Media, Timeline as TimelineData, Track } from "@/lib/types";

const HEADER_W = 160;
const TRACK_H: Record<Track["type"], number> = { TEXT: 30, OVERLAY: 40, VIDEO: 48, AUDIO: 36 };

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
}

export function acceptsMedia(track: Track, m: Media): boolean {
  if (track.type === "TEXT") return false;
  if (track.type === "AUDIO") return true;
  return m.contentType.startsWith("video/");
}

function rulerStep(pxPerSec: number) {
  return [1, 2, 5, 10, 15, 30, 60, 120].find((s) => s * pxPerSec >= 70) ?? 300;
}

export default function Timeline({ timeline, media, fps, playheadMs, selectedClipId, onSeek, onSelectClip, onDropMedia, onUpdateTrack }: Props) {
  const [pxPerSec, setPxPerSec] = useState(40);
  const scrollRef = useRef<HTMLDivElement>(null);
  const totalSec = Math.max(120, timeline.durationMs / 1000 + 30);
  const width = totalSec * pxPerSec;
  const step = rulerStep(pxPerSec);
  const ticks = useMemo(() => Array.from({ length: Math.floor(totalSec / step) + 1 }, (_, i) => i * step), [totalSec, step]);
  const mediaById = useMemo(() => new Map(media.map((m) => [m.id, m])), [media]);

  const msFromEvent = (e: React.MouseEvent | React.DragEvent, el: HTMLElement) =>
    Math.max(0, ((e.clientX - el.getBoundingClientRect().left) / pxPerSec) * 1000);

  const handleDrop = (e: React.DragEvent<HTMLDivElement>, track: Track) => {
    const id = e.dataTransfer.getData(MEDIA_DRAG_TYPE);
    if (!id) return;
    e.preventDefault();
    const m = mediaById.get(id);
    if (!m) return;
    if (track.locked) { toast.error(`Track ${track.name} is locked`); return; }
    if (!acceptsMedia(track, m)) { toast.error(track.type === "TEXT" ? "Text tracks hold titles — not available yet" : `${track.name} only accepts video`); return; }
    onDropMedia(track.id, id, msFromEvent(e, e.currentTarget));
  };

  return (
    <div data-testid="timeline-panel" className="flex h-full flex-col bg-gs-panel">
      <div className="flex h-9 shrink-0 items-center gap-1 border-b border-gs-line px-2">
        <Tip label="Selection tool"><button data-testid="timeline-tool-select" className="gs-icon-btn" data-active="true"><MousePointer2 size={14} /></button></Tip>
        <Tip label="Razor — not implemented yet"><button data-testid="timeline-tool-razor" className="gs-icon-btn" disabled><Scissors size={14} /></button></Tip>
        <Tip label="Snapping — not implemented yet"><button data-testid="timeline-tool-snap" className="gs-icon-btn" disabled><Magnet size={14} /></button></Tip>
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
                className={`relative ${track.locked ? "bg-[repeating-linear-gradient(135deg,transparent_0_6px,rgba(255,255,255,0.02)_6px_12px)]" : ""}`}
                style={{ width }}
                onDragOver={(e) => { if (e.dataTransfer.types.includes(MEDIA_DRAG_TYPE)) { e.preventDefault(); e.dataTransfer.dropEffect = "copy"; } }}
                onDrop={(e) => handleDrop(e, track)}
                onMouseDown={(e) => { if (e.target === e.currentTarget) { onSelectClip(null); onSeek(msFromEvent(e, e.currentTarget)); } }}
              >
                {track.clips.map((c) => (
                  <ClipBlock key={c.id} clip={c} track={track} pxPerSec={pxPerSec} selected={c.id === selectedClipId} onSelect={onSelectClip} />
                ))}
              </div>
            </div>
          ))}

          <div className="pointer-events-none absolute bottom-0 top-0 z-10" style={{ left: HEADER_W + (playheadMs / 1000) * pxPerSec }}>
            <div data-testid="timeline-playhead" className="absolute bottom-0 top-0 w-px bg-gs-sage" />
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
      <span className="ml-1 truncate text-[10.5px] uppercase tracking-wider text-gs-faint">{track.type.toLowerCase()}</span>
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

function ClipBlock({ clip, track, pxPerSec, selected, onSelect }: { clip: Clip; track: Track; pxPerSec: number; selected: boolean; onSelect: (c: Clip) => void }) {
  const isAudio = track.type === "AUDIO";
  const tone = isAudio
    ? "bg-[#26323a] border-[#3d5560] text-[#9fb6bd]"
    : track.type === "OVERLAY" ? "bg-[#2f4a47] border-[#6aa59f]/70 text-[#c3dcd8]" : "bg-gs-tealdeep border-gs-teal/80 text-[#c3dcd8]";
  return (
    <div
      data-testid={`timeline-clip-${clip.id}`}
      onMouseDown={(e) => { e.stopPropagation(); onSelect(clip); }}
      className={`absolute bottom-[3px] top-[3px] cursor-pointer overflow-hidden rounded-[3px] border transition-[box-shadow,border-color] duration-100 ${tone} ${
        selected ? "!border-gs-sage shadow-[0_0_0_1px_#B7C7B0]" : ""
      } ${track.muted ? "opacity-45" : ""}`}
      style={{ left: (clip.startMs / 1000) * pxPerSec, width: Math.max(4, (clip.durationMs / 1000) * pxPerSec) }}
    >
      {isAudio && <div className="absolute inset-x-0 bottom-0 top-3 opacity-40 [background:repeating-linear-gradient(90deg,#5e9a94_0_1px,transparent_1px_3px)] [mask-image:linear-gradient(to_bottom,transparent,black_30%,black_70%,transparent)]" />}
      <div className="relative truncate px-1.5 pt-[3px] text-[10.5px] font-medium">{clip.videoName ?? "Clip"}</div>
    </div>
  );
}
