import { Trash2, X } from "lucide-react";
import React, { useEffect, useState } from "react";
import { bytes, timecode } from "@/lib/format";
import type { Clip, ClipEffect, EditOperation, Media, Project, Track } from "@/lib/types";

interface Props {
  project: Project;
  clip: Clip | null;
  track: Track | null;
  media: Media | null;
  durationMs: number;
  onDeleteClip: (clipId: string) => void;
  onEdit: (ops: EditOperation[], label?: string) => Promise<unknown>;
}

/** Slider that previews locally and commits one undoable edit when released. */
function CommitSlider({ label, value, min, max, step = 1, unit = "%", testId, disabled, onCommit }: {
  label: string; value: number; min: number; max: number; step?: number; unit?: string; testId: string; disabled?: boolean; onCommit: (v: number) => void;
}) {
  const [v, setV] = useState(value);
  useEffect(() => setV(value), [value]);
  const commit = () => { if (v !== value) onCommit(v); };
  return (
    <label className="flex items-center gap-2 py-[3px]">
      <span className="w-[72px] shrink-0 text-[12px] text-gs-faint">{label}</span>
      <input data-testid={testId} type="range" min={min} max={max} step={step} value={v} disabled={disabled}
        onChange={(e) => setV(Number(e.target.value))} onMouseUp={commit} onTouchEnd={commit} onKeyUp={commit}
        className="h-1 min-w-0 flex-1 cursor-pointer accent-[#B7C7B0] disabled:opacity-40" />
      <span className="w-[42px] text-right font-mono text-[11px] text-gs-text">{v}{unit}</span>
    </label>
  );
}

const OVERLAY_POSITIONS = ["full", "center", "top", "bottom", "left", "right", "top-left", "top-right", "bottom-left", "bottom-right"];

function EffectRow({ e, locked, onEdit }: { e: ClipEffect; locked: boolean; onEdit: Props["onEdit"] }) {
  const isOverlay = e.type.startsWith("overlay.");
  const hasIntensity = e.params.intensity != null;
  const isTiming = e.type.startsWith("transition.") || e.type.startsWith("audio.");
  return (
    <div data-testid={`inspector-effect-${e.kind}`} className="mb-1.5 rounded-[3px] border border-gs-line bg-gs-bg px-2 py-1.5">
      <div className="flex items-center justify-between">
        <span className="text-[12px] text-gs-text">{e.label}</span>
        <button data-testid={`inspector-effect-remove-${e.kind}`} className="gs-icon-btn h-5 w-5" disabled={locked} title="Remove effect"
          onClick={() => onEdit([{ operation: "REMOVE_EFFECT", effect_id: e.id }], `Remove ${e.label}`)}><X size={11} /></button>
      </div>
      {isTiming && <div className="text-[11px] text-gs-faint">{e.params.duration}s</div>}
      {e.params.opacity != null && e.type !== "text.title" && (
        <CommitSlider label="Opacity" testId={`inspector-effect-opacity-${e.kind}`} value={Math.round(Number(e.params.opacity) * 100)} min={0} max={100} disabled={locked}
          onCommit={(v) => onEdit([{ operation: "UPDATE_EFFECT", effect_id: e.id, opacity: v / 100 }], `${e.label} opacity`)} />
      )}
      {hasIntensity && (
        <CommitSlider label="Intensity" testId={`inspector-effect-intensity-${e.kind}`} value={Math.round(Number(e.params.intensity) * 100)} min={0} max={100} disabled={locked}
          onCommit={(v) => onEdit([{ operation: "UPDATE_EFFECT", effect_id: e.id, intensity: v / 100 }], `${e.label} intensity`)} />
      )}
      {isOverlay && (
        <label className="flex items-center justify-between py-[3px]">
          <span className="text-[12px] text-gs-faint">Position</span>
          <select data-testid={`inspector-effect-position-${e.kind}`} value={String(e.params.position ?? "full")} disabled={locked}
            onChange={(ev) => onEdit([{ operation: "UPDATE_EFFECT", effect_id: e.id, position: ev.target.value }], `${e.label} position`)}
            className="h-[22px] rounded-[3px] border border-gs-line bg-gs-panel px-1 text-[11px] text-gs-text">
            {OVERLAY_POSITIONS.map((p) => <option key={p} value={p}>{p}</option>)}
          </select>
        </label>
      )}
    </div>
  );
}

function TextEditor({ clip, e, locked, onEdit }: { clip: Clip; e: ClipEffect; locked: boolean; onEdit: Props["onEdit"] }) {
  const [text, setText] = useState(String(e.params.text ?? ""));
  useEffect(() => setText(String(e.params.text ?? "")), [e.params.text]);
  const upd = (patch: Record<string, string | number>, label: string) => onEdit([{ operation: "UPDATE_TEXT", clip_id: clip.id, ...patch }], label);
  return (
    <Section title="Text">
      <input data-testid="inspector-text-content" className="gs-input mb-1.5 h-[26px] w-full text-[12px]" value={text} disabled={locked} maxLength={200}
        onChange={(ev) => setText(ev.target.value)} onBlur={() => text.trim() && text !== e.params.text && upd({ text }, "Edit text")}
        onKeyDown={(ev) => { if (ev.key === "Enter") (ev.target as HTMLInputElement).blur(); }} />
      <label className="flex items-center justify-between py-[3px]">
        <span className="text-[12px] text-gs-faint">Colour</span>
        <input data-testid="inspector-text-color" type="color" value={String(e.params.color ?? "#ffffff")} disabled={locked}
          onChange={(ev) => upd({ color: ev.target.value }, "Text colour")} className="h-[22px] w-[44px] cursor-pointer rounded-[3px] border border-gs-line bg-transparent" />
      </label>
      <CommitSlider label="Size" testId="inspector-text-size" value={Number(e.params.fontSize ?? 64)} min={12} max={240} unit="px" disabled={locked}
        onCommit={(v) => upd({ font_size: v }, "Text size")} />
      <label className="flex items-center justify-between py-[3px]">
        <span className="text-[12px] text-gs-faint">Position</span>
        <select data-testid="inspector-text-position" value={String(e.params.position ?? "center")} disabled={locked}
          onChange={(ev) => upd({ position: ev.target.value }, "Text position")} className="h-[22px] rounded-[3px] border border-gs-line bg-gs-panel px-1 text-[11px] text-gs-text">
          {["top", "center", "bottom", "lower-third"].map((p) => <option key={p} value={p}>{p}</option>)}
        </select>
      </label>
      <CommitSlider label="Duration" testId="inspector-text-duration" value={Math.round(clip.durationMs / 100) / 10} min={0.5} max={30} step={0.5} unit="s" disabled={locked}
        onCommit={(v) => upd({ duration_sec: v }, "Text duration")} />
    </Section>
  );
}

function Field({ label, value, testId }: { label: string; value: React.ReactNode; testId?: string }) {
  return (
    <div className="flex items-center justify-between py-[5px]">
      <span className="text-[12px] text-gs-faint">{label}</span>
      <span data-testid={testId} className="font-mono text-[11.5px] text-gs-text">{value}</span>
    </div>
  );
}

function Section({ title, children, note }: { title: string; children: React.ReactNode; note?: string }) {
  return (
    <div className="border-b border-gs-line px-3 py-2.5">
      <div className="mb-1 flex items-center justify-between">
        <span className="gs-label">{title}</span>
        {note && <span className="text-[10px] uppercase tracking-wider text-gs-faint">{note}</span>}
      </div>
      {children}
    </div>
  );
}


export default function Inspector({ project, clip, track, media, durationMs, onDeleteClip, onEdit }: Props) {
  const fps = project.frameRate;
  if (!clip) {
    return (
      <div data-testid="inspector-panel" className="h-full overflow-auto">
        <Section title="Sequence">
          <Field label="Resolution" value={`${project.width} × ${project.height}`} testId="inspector-sequence-resolution" />
          <Field label="Frame rate" value={`${project.frameRate} fps`} />
          <Field label="Duration" value={timecode(durationMs, fps)} />
          <Field label="Status" value={project.status} />
        </Section>
        {media && (
          <Section title="Source media">
            <Field label="File" value={<span className="block max-w-[160px] truncate">{media.originalFilename}</span>} />
            <Field label="Type" value={media.contentType} />
            <Field label="Duration" value={media.durationMs != null ? timecode(media.durationMs, fps) : "unknown"} />
            {media.width && <Field label="Frame size" value={`${media.width} × ${media.height}`} />}
            <Field label="Size" value={bytes(media.sizeBytes)} />
          </Section>
        )}
        <p className="px-3 py-3 text-[11.5px] text-gs-faint">Select a clip on the timeline to inspect it.</p>
      </div>
    );
  }
  const locked = !!track?.locked;
  const isVideo = !!clip.videoId && track?.type !== "AUDIO";
  const color = clip.effects.find((e) => e.type === "adjust.color");
  const textFx = clip.effects.find((e) => e.type === "text.title");
  const listed = clip.effects.filter((e) => e.type !== "adjust.color" && e.type !== "text.title");
  return (
    <div data-testid="inspector-panel" className="h-full overflow-auto">
      <Section title="Clip">
        <Field label="Source" value={<span className="block max-w-[160px] truncate">{clip.videoName}</span>} testId="inspector-clip-source" />
        <Field label="Track" value={track?.name ?? "—"} testId="inspector-clip-track" />
        <Field label="Start" value={timecode(clip.startMs, fps)} testId="inspector-clip-start" />
        <Field label="End" value={timecode(clip.startMs + clip.durationMs, fps)} />
        <Field label="Duration" value={timecode(clip.durationMs, fps)} testId="inspector-clip-duration" />
        {clip.videoId && <Field label="Source in / out" value={`${timecode(clip.sourceInMs, fps)} – ${timecode(clip.sourceOutMs, fps)}`} testId="inspector-clip-source-range" />}
        <button data-testid="inspector-delete-clip-button" className="gs-btn gs-btn-danger mt-2 h-[26px] w-full" disabled={track?.locked} onClick={() => onDeleteClip(clip.id)}>
          <Trash2 size={12} /> Remove from timeline
        </button>
      </Section>
      {clip.videoId && (
        <Section title="Playback">
          <label className="flex items-center justify-between py-[3px]">
            <span className="text-[12px] text-gs-faint">Speed</span>
            <select data-testid="inspector-clip-speed" value={clip.speed} disabled={locked}
              onChange={(ev) => onEdit([{ operation: "SET_SPEED", clip_id: clip.id, speed: Number(ev.target.value) }], "Change speed")}
              className="h-[22px] rounded-[3px] border border-gs-line bg-gs-bg px-1 font-mono text-[11px] text-gs-text">
              {Array.from(new Set([0.25, 0.5, 0.75, 1, 1.5, 2, 3, 4, clip.speed])).sort((x, y) => x - y).map((v) => <option key={v} value={v}>{v}×</option>)}
            </select>
          </label>
          <CommitSlider label="Volume" testId="inspector-clip-volume" value={Math.round(clip.volume * 100)} min={0} max={200} disabled={locked}
            onCommit={(v) => onEdit([{ operation: "SET_VOLUME", clip_id: clip.id, volume: v / 100 }], "Change volume")} />
          {isVideo && (
            <label className="flex items-center justify-between py-[3px]">
              <span className="text-[12px] text-gs-faint">Reverse</span>
              <input data-testid="inspector-clip-reverse" type="checkbox" checked={clip.reversed} disabled={locked}
                onChange={(ev) => onEdit([{ operation: "REVERSE_CLIP", clip_id: clip.id, reversed: ev.target.checked }], "Reverse clip")} className="accent-[#B7C7B0]" />
            </label>
          )}
          {clip.reversed && <p className="text-[10.5px] text-gs-faint">Reverse is stored non-destructively; the browser preview plays forwards.</p>}
        </Section>
      )}
      {isVideo && (
        <Section title="Colour">
          {(["brightness", "contrast", "saturation"] as const).map((k) => (
            <CommitSlider key={k} label={k[0].toUpperCase() + k.slice(1)} testId={`inspector-color-${k}`} value={Math.round(Number(color?.params[k] ?? 1) * 100)} min={0} max={200} disabled={locked}
              onCommit={(v) => onEdit([{ operation: "ADJUST_COLOR", clip_id: clip.id, [k]: v / 100 }], `Adjust ${k}`)} />
          ))}
        </Section>
      )}
      {textFx && <TextEditor clip={clip} e={textFx} locked={locked} onEdit={onEdit} />}
      {listed.length > 0 && (
        <Section title={clip.videoId ? "Effects" : "Effect"}>
          {listed.map((e) => <EffectRow key={e.id} e={e} locked={locked} onEdit={onEdit} />)}
        </Section>
      )}
      {clip.videoId && listed.length === 0 && <p className="px-3 py-2 text-[11px] text-gs-faint">No effects. Add one from the Effects tab or ask the AI Copilot.</p>}
    </div>
  );
}
