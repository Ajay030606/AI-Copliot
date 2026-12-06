import type { CSSProperties } from "react";
import type { Clip, ClipEffect, Timeline } from "@/lib/types";

/** Browser approximation of the edit at the playhead (the full mix is rendered at export). */
export interface OverlayLayer { id: string; kind: string; opacity: number; position: string; x?: number; y?: number; scale?: number }
export interface TextLayer { id: string; text: string; color: string; fontSize: number; position: string; opacity: number }
export interface ProgramLook {
  bw: boolean;
  blur: number;
  glow: number;
  glitch: number;
  brightness: number;
  contrast: number;
  saturate: number;
  opacity: number;
  overlays: OverlayLayer[];
  texts: TextLayer[];
  volume: number;
  speed: number;
  reversed: boolean;
}

export const EMPTY_LOOK: ProgramLook = {
  bw: false, blur: 0, glow: 0, glitch: 0, brightness: 1, contrast: 1, saturate: 1, opacity: 1, overlays: [], texts: [], volume: 1, speed: 1, reversed: false,
};

const num = (v: unknown, d: number) => (typeof v === "number" && Number.isFinite(v) ? v : d);
const inside = (c: Clip, ms: number) => ms >= c.startMs && ms < c.startMs + c.durationMs;
const find = (c: Clip, type: string) => c.effects.find((e) => e.type === type);

/** 0..1 envelope for fades at the clip edges. */
export function edgeGain(c: Clip, ms: number, inType: string, outType: string) {
  let g = 1;
  const fi = find(c, inType);
  const fo = find(c, outType);
  if (fi) { const d = num(fi.params.duration, 1) * 1000; if (ms - c.startMs < d) g = Math.min(g, Math.max(0, (ms - c.startMs) / d)); }
  if (fo) { const d = num(fo.params.duration, 1) * 1000; const left = c.startMs + c.durationMs - ms; if (left < d) g = Math.min(g, Math.max(0, left / d)); }
  return g;
}

/** Short default envelope keeps generated overlays and titles from snapping on/off. */
function softEdge(c: Clip, ms: number, durationMs = 180) {
  const fromStart = ms - c.startMs;
  const toEnd = c.startMs + c.durationMs - ms;
  return Math.max(0, Math.min(1, fromStart / durationMs, toEnd / durationMs));
}

function applyFilter(look: ProgramLook, e: ClipEffect) {
  const strength = num(e.params.opacity, 1);
  const i = num(e.params.intensity, 0.5) * strength;
  switch (e.type) {
    case "filter.bw": look.bw = true; break;
    case "filter.blur": look.blur = Math.max(look.blur, i); break;
    case "filter.glow": look.glow = Math.max(look.glow, i); break;
    case "filter.glitch": look.glitch = Math.max(look.glitch, i); break;
    case "adjust.color":
      look.brightness *= num(e.params.brightness, 1);
      look.contrast *= num(e.params.contrast, 1);
      look.saturate *= num(e.params.saturation, 1);
      break;
    default:
  }
}

export function programLook(timeline: Timeline, ms: number, video: Clip | null): ProgramLook {
  const look: ProgramLook = { ...EMPTY_LOOK, overlays: [], texts: [] };
  const all = timeline.tracks.flatMap((t) => t.clips);
  if (video) {
    video.effects.forEach((e) => applyFilter(look, e));
    look.opacity = edgeGain(video, ms, "transition.fade_in", "transition.fade_out");
    const t = ms - video.startMs;
    const dis = find(video, "transition.dissolve");
    if (dis) { const d = num(dis.params.duration, 1) * 1000; if (t < d) look.opacity = Math.min(look.opacity, Math.max(0, t / d)); }
    const gt = find(video, "transition.glitch");
    if (gt && t < num(gt.params.duration, 1) * 1000) look.glitch = Math.max(look.glitch, 0.9);
    // outgoing side of a dissolve / glitch cut into the next clip
    const left = video.startMs + video.durationMs - ms;
    all.forEach((n) => n.effects.forEach((e) => {
      if (e.params.fromClipId !== video.id) return;
      const d = num(e.params.duration, 1) * 1000;
      if (left < d / 2 && e.type === "transition.glitch") look.glitch = Math.max(look.glitch, 0.9);
    }));
    look.volume = video.volume * edgeGain(video, ms, "audio.fade_in", "audio.fade_out");
    look.speed = video.speed;
    look.reversed = video.reversed;
  }
  for (const track of timeline.tracks) {
    if (track.muted) continue;
    for (const c of track.clips) {
      if (c.videoId || !inside(c, ms)) continue;
      const main = c.effects[0];
      if (!main) continue;
      if (track.type === "TEXT" && main.type === "text.title") {
        look.texts.push({ id: c.id, text: String(main.params.text ?? ""), color: String(main.params.color ?? "#ffffff"), fontSize: num(main.params.fontSize, 64),
          position: String(main.params.position ?? "center"), opacity: num(main.params.opacity, 1) * softEdge(c, ms) * edgeGain(c, ms, "transition.fade_in", "transition.fade_out") });
      } else if (main.type === "overlay.fire" || main.type === "overlay.smoke") {
        look.overlays.push({ id: c.id, kind: main.kind, opacity: num(main.params.opacity, 0.85) * softEdge(c, ms) * edgeGain(c, ms, "transition.fade_in", "transition.fade_out"),
          position: String(main.params.position ?? "full"), x: main.params.x, y: main.params.y, scale: main.params.scale });
      } else {
        applyFilter(look, main);
      }
    }
  }
  return look;
}

/** Absolute placement for an overlay layer inside the frame. */
export function overlayBox(o: OverlayLayer): CSSProperties {
  if (o.scale != null || o.x != null || o.y != null) {
    const s = (o.scale ?? 0.5) * 100;
    return { width: `${s}%`, height: `${s}%`, left: `${(o.x ?? 50) - s / 2}%`, top: `${(o.y ?? 50) - s / 2}%` };
  }
  const half = { width: "50%", height: "50%" };
  switch (o.position) {
    case "center": return { ...half, left: "25%", top: "25%" };
    case "top": return { left: 0, top: 0, width: "100%", height: "50%" };
    case "bottom": return { left: 0, bottom: 0, width: "100%", height: "50%" };
    case "left": return { left: 0, top: 0, width: "50%", height: "100%" };
    case "right": return { right: 0, top: 0, width: "50%", height: "100%" };
    case "top-left": return { ...half, left: 0, top: 0 };
    case "top-right": return { ...half, right: 0, top: 0 };
    case "bottom-left": return { ...half, left: 0, bottom: 0 };
    case "bottom-right": return { ...half, right: 0, bottom: 0 };
    default: return { inset: 0, width: "100%", height: "100%" };
  }
}

export function textBox(position: string): CSSProperties {
  switch (position) {
    case "top": return { top: "7%", left: 0, right: 0, textAlign: "center" };
    case "bottom": return { bottom: "7%", left: 0, right: 0, textAlign: "center" };
    case "lower-third": return { bottom: "16%", left: "6%", right: "30%", textAlign: "left" };
    default: return { top: "50%", left: 0, right: 0, transform: "translateY(-50%)", textAlign: "center" };
  }
}
