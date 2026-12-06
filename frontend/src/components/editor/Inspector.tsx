import { Trash2 } from "lucide-react";
import React from "react";
import { bytes, timecode } from "@/lib/format";
import type { Clip, Media, Project, Track } from "@/lib/types";

interface Props {
  project: Project;
  clip: Clip | null;
  track: Track | null;
  media: Media | null;
  durationMs: number;
  onDeleteClip: (clipId: string) => void;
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

function PlannedInput({ label, value }: { label: string; value: string }) {
  return (
    <label className="flex items-center justify-between gap-3 py-[3px]">
      <span className="text-[12px] text-gs-faint">{label}</span>
      <input disabled value={value} readOnly className="gs-input h-[24px] w-[92px] text-right font-mono text-[11.5px]" />
    </label>
  );
}

export default function Inspector({ project, clip, track, media, durationMs, onDeleteClip }: Props) {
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
  return (
    <div data-testid="inspector-panel" className="h-full overflow-auto">
      <Section title="Clip">
        <Field label="Source" value={<span className="block max-w-[160px] truncate">{clip.videoName}</span>} testId="inspector-clip-source" />
        <Field label="Track" value={track?.name ?? "—"} testId="inspector-clip-track" />
        <Field label="Start" value={timecode(clip.startMs, fps)} testId="inspector-clip-start" />
        <Field label="End" value={timecode(clip.startMs + clip.durationMs, fps)} />
        <Field label="Duration" value={timecode(clip.durationMs, fps)} testId="inspector-clip-duration" />
        {!clip.effectType && <Field label="Source in" value={timecode(clip.sourceInMs, fps)} />}
        <button data-testid="inspector-delete-clip-button" className="gs-btn gs-btn-danger mt-2 h-[26px] w-full" disabled={track?.locked} onClick={() => onDeleteClip(clip.id)}>
          <Trash2 size={12} /> Remove from timeline
        </button>
      </Section>
      {clip.effectType && (
        <Section title="Effect">
          <Field label="Type" value={clip.effectType} testId="inspector-effect-type" />
          <Field label="Opacity" value={`${Math.round((clip.opacity ?? 0) * 100)}%`} testId="inspector-effect-opacity" />
          <Field label="Blend" value="screen (luma key)" />
        </Section>
      )}
      {!clip.effectType && <Section title="Transform" note="Planned">
        <PlannedInput label="Position" value="0, 0" />
        <PlannedInput label="Scale" value="100%" />
        <PlannedInput label="Rotation" value="0°" />
        <PlannedInput label="Opacity" value="100%" />
      </Section>}

    </div>
  );
}
