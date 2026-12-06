import { CheckCircle2, Download, Loader2, XCircle } from "lucide-react";
import { useState } from "react";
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
  const download = async () => {
    try {
      window.location.href = await api.exportDownloadUrl(projectId, job.id);
    } catch (e) {
      toast.error(errorMessage(e, "Download unavailable"));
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
          <div className="h-[4px] flex-1 rounded bg-gs-line"><div data-testid={`export-job-progress-${job.id}`} className="h-full rounded bg-gs-sage transition-[width] duration-300" style={{ width: `${pct}%` }} /></div>
          <span className="w-9 text-right font-mono text-[11px] text-gs-muted">{pct}%</span>
        </div>
      )}
      {job.status === "FAILED" && job.error && <div className="mt-1.5 max-h-16 overflow-auto font-mono text-[10.5px] text-[#e0a29d]">{job.error}</div>}
      {job.status === "COMPLETED" && (
        <button data-testid={`export-job-download-${job.id}`} className="gs-btn mt-2 h-[26px]" onClick={download}><Download size={12} /> Download MP4</button>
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
      <div className="mt-3 max-h-[300px] space-y-2 overflow-auto">
        {jobs.map((j) => <JobRow key={j.id} job={j} projectId={project.id} />)}
      </div>
    </Modal>
  );
}
