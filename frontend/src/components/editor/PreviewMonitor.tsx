import { ChevronFirst, Pause, Play, StepBack, StepForward, Volume2, VolumeX } from "lucide-react";
import { forwardRef, useEffect, useImperativeHandle, useLayoutEffect, useRef, useState } from "react";
import { Tip } from "@/components/common/Tip";
import { FIRE_ASSET_URL } from "@/lib/api";
import { timecode } from "@/lib/format";

export interface PreviewHandle { toggle: () => void }

interface Props {
  src: string | null;
  title: string | null;
  mode: "source" | "timeline" | null;
  aspect: number;
  fps: number;
  seek: { sec: number; nonce: number; play?: boolean } | null;
  playheadMs: number;
  onProgramSeek: (ms: number) => void;
  onPlayGap: () => void;
  offsetMs: number;
  fireOpacity: number | null;
  programMs: number;
  onTime: (sec: number, playing: boolean) => void;
}

function useFit(aspect: number) {
  const ref = useRef<HTMLDivElement>(null);
  const [size, setSize] = useState({ w: 0, h: 0 });
  useLayoutEffect(() => {
    const el = ref.current;
    if (!el) return;
    const ro = new ResizeObserver(([entry]) => {
      const { width, height } = entry.contentRect;
      const w = Math.min(width, height * aspect);
      setSize({ w: Math.floor(w), h: Math.floor(w / aspect) });
    });
    ro.observe(el);
    return () => ro.disconnect();
  }, [aspect]);
  return { ref, size };
}

const PreviewMonitor = forwardRef<PreviewHandle, Props>(function PreviewMonitor({ src, title, mode, aspect, fps, seek, offsetMs, fireOpacity, programMs, playheadMs, onProgramSeek, onPlayGap, onTime }, handle) {
  const video = useRef<HTMLVideoElement>(null);
  const { ref, size } = useFit(aspect);
  const [playing, setPlaying] = useState(false);
  const [muted, setMuted] = useState(false);
  const [current, setCurrent] = useState(0);
  const [duration, setDuration] = useState(0);
  const playIntent = useRef(false);
  const timelineMode = mode === "timeline";

  const toggle = () => {
    const v = video.current;
    if (!v || !src) { if (timelineMode) onPlayGap(); return; }
    if (v.paused) v.play().catch(() => {}); else v.pause();
  };
  useImperativeHandle(handle, () => ({ toggle }));

  useEffect(() => {
    const v = video.current;
    if (v && seek && Number.isFinite(seek.sec)) {
      const apply = () => { v.currentTime = Math.max(0, seek.sec); if (seek.play) v.play().catch(() => {}); };
      if (v.readyState >= 1) apply(); else v.addEventListener("loadedmetadata", apply, { once: true });
    }
  }, [seek, src]);

  const step = (frames: number) => {
    if (timelineMode) { video.current?.pause(); onProgramSeek(Math.max(0, Math.min(programMs, playheadMs + (frames * 1000) / fps))); return; }
    const v = video.current;
    if (!v) return;
    v.pause();
    v.currentTime = Math.max(0, Math.min(v.duration || 0, v.currentTime + frames / fps));
  };

  return (
    <div data-testid="preview-monitor" className="flex h-full flex-col bg-gs-panel">
      <div className="flex h-8 shrink-0 items-center gap-2 border-b border-gs-line px-3">
        <span className="gs-label">{mode === "timeline" ? "Program" : "Source"}</span>
        <span data-testid="preview-title" className="truncate text-[12px] text-gs-muted">{title ?? "No media loaded"}</span>
        {mode === "timeline" && <span className="ml-auto text-[10.5px] text-gs-faint">Live preview: top video clip + overlays · full mix in Export</span>}
      </div>
      <div ref={ref} className="relative flex min-h-0 flex-1 items-center justify-center bg-gs-bg p-3">
        <div className="relative bg-black shadow-[0_0_0_1px_#30363D]" style={{ width: size.w - 24, height: size.h - 24 }}>
          {src ? (
            <video
              ref={video}
              data-testid="preview-video"
              src={src}
              muted={muted}
              playsInline
              preload="auto"
              className="h-full w-full object-contain"
              onPlay={() => { setPlaying(true); playIntent.current = true; }}
              onPause={(e) => { setPlaying(false); if (!e.currentTarget.ended) playIntent.current = false; }}
              onLoadedMetadata={(e) => setDuration(e.currentTarget.duration || 0)}
              onTimeUpdate={(e) => { setCurrent(e.currentTarget.currentTime); onTime(e.currentTarget.currentTime, playIntent.current); }}
              onClick={toggle}
            />
          ) : fireOpacity != null ? null : (
            <div data-testid="preview-empty" className="flex h-full w-full flex-col items-center justify-center gap-1 text-center">
              <span className="text-[12.5px] text-gs-muted">Nothing to preview</span>
              <span className="text-[11px] text-gs-faint">Select media in the library or a clip on the timeline</span>
            </div>
          )}
          {fireOpacity != null && (
            <video
              data-testid="preview-fire-overlay"
              src={FIRE_ASSET_URL}
              autoPlay
              loop
              muted
              playsInline
              className="pointer-events-none absolute inset-0 h-full w-full object-cover mix-blend-screen"
              style={{ opacity: fireOpacity }}
            />
          )}
        </div>
      </div>
      <div className="shrink-0 border-t border-gs-line px-3 pt-2">
        <input
          data-testid="preview-seek-bar"
          type="range"
          min={0}
          max={Math.max(1, mode === "timeline" ? programMs : duration * 1000)}
          step={10}
          value={mode === "timeline" ? playheadMs : current * 1000}
          disabled={mode === "timeline" ? programMs <= 0 : !src}
          onChange={(e) => {
            const ms = Number(e.target.value);
            if (mode === "timeline") onProgramSeek(ms);
            else if (video.current) video.current.currentTime = ms / 1000;
          }}
          className="h-1 w-full cursor-pointer accent-[#B7C7B0] disabled:cursor-not-allowed disabled:opacity-40"
        />
      </div>
      <div className="flex h-10 shrink-0 items-center gap-1 px-3">
        <span data-testid="preview-timecode" className="w-[96px] font-mono text-[12px] text-gs-sage">{timecode(mode === "timeline" ? playheadMs : current * 1000, fps)}</span>
        <div className="mx-auto flex items-center gap-0.5">
          <Tip label="Go to start"><button data-testid="preview-start-button" className="gs-icon-btn" disabled={!src && !timelineMode} onClick={() => { if (timelineMode) { video.current?.pause(); onProgramSeek(0); } else if (video.current) video.current.currentTime = 0; }}><ChevronFirst size={15} /></button></Tip>
          <Tip label="Previous frame"><button data-testid="preview-prev-frame-button" className="gs-icon-btn" disabled={!src && !timelineMode} onClick={() => step(-1)}><StepBack size={14} /></button></Tip>
          <Tip label="Play / pause (Space)">
            <button data-testid="preview-play-button" className="gs-icon-btn mx-1 h-8 w-8 border border-gs-line bg-gs-raised" disabled={!src && !(timelineMode && programMs > 0)} onClick={toggle} data-playing={playing}>
              {playing ? <Pause size={14} /> : <Play size={14} className="translate-x-[1px]" />}
            </button>
          </Tip>
          <Tip label="Next frame"><button data-testid="preview-next-frame-button" className="gs-icon-btn" disabled={!src && !timelineMode} onClick={() => step(1)}><StepForward size={14} /></button></Tip>
          <Tip label={muted ? "Unmute" : "Mute"}><button data-testid="preview-mute-button" className="gs-icon-btn" disabled={!src} onClick={() => setMuted((m) => !m)}>{muted ? <VolumeX size={14} /> : <Volume2 size={14} />}</button></Tip>
        </div>
        <span data-testid="preview-duration" className="w-[96px] text-right font-mono text-[12px] text-gs-faint">{timecode(mode === "timeline" ? programMs : duration * 1000, fps)}</span>
      </div>
    </div>
  );
});

export default PreviewMonitor;
