import { CheckCircle2, Download, Film, Loader2, PlayCircle, XCircle } from "lucide-react";
import { useEffect, useRef, useState } from "react";
import { toast } from "sonner";
import Modal from "@/components/common/Modal";
import { api, errorMessage } from "@/lib/api";
import { bytes, relativeDate, timecode } from "@/lib/format";
import type { ExportJob, Project } from "@/lib/types";

interface Props {
  open: boolean;
  onOpenChange: (o: boolean) => void;
  project: Project;
  timelineMs: number;
  jobs: ExportJob[];
  live: boolean;
  onStart: () => Promise<void>;
}

function JobRow({ job, projectId }: { job: ExportJob; projectId: string }) {
  const pct = Math.round(job.progress * 100);
  const [previewUrl, setPreviewUrl] = useState<string | null>(null);
  const playerRef = useRef<HTMLVideoElement>(null);
  useEffect(() => { if (previewUrl) playerRef.current?.scrollIntoView({ block: "nearest", behavior: "smooth" }); }, [previewUrl]);
  const download = async () => {
    try {
      window.location.href = await api.exportDownloadUrl(projectId, job.id);
    } catch (e) {
      toast.error(errorMessage(e, "Download unavailable"));
    }
  };
  const preview = async () => {
    if (previewUrl) { setPreviewUrl(null); return; }
    try {
      setPreviewUrl(await api.exportDownloadUrl(projectId, job.id));
    } catch (e) {
      toast.error(errorMessage(e, "Preview unavailable"));
    }
  };
  return (
    <div data-testid={`export-job-${job.id}`} className="rounded-[4px] border border-gs-line bg-gs-bg px-3 py-2.5">
      <div className="flex items-center gap-2">
        {job.status === "COMPLETED" ? <CheckCircle2 size={14} className="text-gs-teal" />
          : job.status === "FAILED" ? <XCircle size={14} className="text-gs-err" />
          : <Loader2 size={14} className="animate-spin text-gs-sage" />}
        <span data-testid={`export-job-status-${job.id}`} className="text-[12px] font-medium text-gs-text">{job.status.toLowerCase()}</span>
        <span className="font-mono text-[11px] text-gs-faint">{timecode(job.durationMs)}{job.sizeBytes ? ` · ${bytes(job.sizeBytes)}` : ""}</span>
        <span className="ml-auto text-[11px] text-gs-faint">{relativeDate(job.createdAt)}</span>
      </div>
      {(job.status === "RUNNING" || job.status === "QUEUED") && (
        <div className="mt-2 flex items-center gap-2">
          <div className="h-[5px] flex-1 overflow-hidden rounded bg-gs-line"><div data-testid={`export-job-progress-${job.id}`} className="gs-progress-shimmer h-full rounded transition-[width] duration-300" style={{ width: `${Math.max(pct, 3)}%` }} /></div>
          <span className="w-9 text-right font-mono text-[11px] text-gs-muted">{pct}%</span>
        </div>
      )}
      {job.status === "FAILED" && job.error && <div className="mt-1.5 max-h-16 overflow-auto font-mono text-[10.5px] text-[#e0a29d]">{job.error}</div>}
      {job.status === "COMPLETED" && (
        <>
          <div className="mt-2 flex gap-1.5">
            <button data-testid={`export-job-preview-${job.id}`} className="gs-btn h-[26px]" onClick={preview}><PlayCircle size={12} /> {previewUrl ? "Hide preview" : "Preview"}</button>
            <button data-testid={`export-job-download-${job.id}`} className="gs-btn gs-btn-primary h-[26px]" onClick={download}><Download size={12} /> Download MP4</button>
          </div>
          {previewUrl && (
            <video data-testid={`export-job-player-${job.id}`} src={previewUrl} controls autoPlay playsInline
              ref={playerRef}
              className="gs-fade-in mt-2 aspect-video w-full rounded-[3px] border border-gs-line bg-black" />
          )}
        </>
      )}
    </div>
  );
}

export default function ExportDialog({ open, onOpenChange, project, timelineMs, jobs, live, onStart }: Props) {
  const [busy, setBusy] = useState(false);
  const running = jobs.some((j) => j.status === "QUEUED" || j.status === "RUNNING");
  const start = async () => { setBusy(true); await onStart(); setBusy(false); };
  return (
    <Modal open={open} onOpenChange={onOpenChange} title="Export" description="Renders the timeline on the server with FFmpeg." testId="export-dialog">
      <div className="mb-3 grid grid-cols-2 gap-x-4 gap-y-1 rounded-[4px] border border-gs-line bg-gs-bg px-3 py-2 font-mono text-[11.5px]">
        <span className="text-gs-faint">Format</span><span className="text-right text-gs-text">MP4 · H.264 · AAC</span>
        <span className="text-gs-faint">Frame</span><span className="text-right text-gs-text">{project.width}×{project.height} · {project.frameRate} fps</span>
        <span className="text-gs-faint">Duration</span><span data-testid="export-duration" className="text-right text-gs-text">{timecode(timelineMs, project.frameRate)}</span>
      </div>
      <button data-testid="export-start-button" className="gs-btn gs-btn-primary w-full" disabled={busy || running || timelineMs <= 0} onClick={start}>
        {running ? "Rendering…" : timelineMs <= 0 ? "Timeline is empty" : "Start export"}
      </button>
      <div className="mt-1.5 text-right text-[10.5px] text-gs-faint" data-testid="export-live-indicator">{live ? "Live progress connected" : "Live channel offline · polling"}</div>
      <details data-testid="export-coverage" className="mt-3 rounded-[4px] border border-gs-line bg-gs-bg px-3 py-2 text-[11px] text-gs-muted">
        <summary className="flex cursor-pointer items-center gap-1.5 text-[11.5px] text-gs-text"><Film size={12} className="text-gs-sage" /> What the render includes</summary>
        <p className="mt-1.5 leading-relaxed">Trims, splits, clip order and gaps · speed · clip volume and muted tracks · fade in/out · true cross dissolve · titles (font, colour, size, position) · fire and smoke overlays
          (opacity, position) · glitch (clip, V3 range, transition) · black &amp; white · blur · brightness/contrast/saturation · background music with fades.</p>
        <p className="mt-1 leading-relaxed text-gs-faint">Not rendered yet: glow and reverse.</p>
      </details>
      <div className="mt-3 max-h-[min(60vh,560px)] space-y-2 overflow-auto">
        {jobs.map((j) => <JobRow key={j.id} job={j} projectId={project.id} />)}
      </div>
    </Modal>
  );
}
