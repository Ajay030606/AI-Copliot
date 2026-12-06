import { ChevronLeft, Download, Redo2, Save, Undo2 } from "lucide-react";
import { useNavigate } from "react-router-dom";
import { Tip } from "@/components/common/Tip";
import { relativeDate } from "@/lib/format";
import type { Project, ProjectVersion } from "@/lib/types";

interface Props {
  project: Project;
  latestVersion?: ProjectVersion;
  saving: boolean;
  onSave: () => void;
}

export default function EditorToolbar({ project, latestVersion, saving, onSave }: Props) {
  const navigate = useNavigate();
  return (
    <header data-testid="editor-toolbar" className="flex h-11 shrink-0 items-center border-b border-gs-line bg-gs-panel px-2">
      <Tip label="Back to projects">
        <button data-testid="toolbar-back-button" className="gs-icon-btn" onClick={() => navigate("/")}>
          <ChevronLeft size={16} />
        </button>
      </Tip>
      <div className="ml-1.5 flex min-w-0 items-baseline gap-2.5">
        <span data-testid="toolbar-project-name" className="truncate text-[13px] font-semibold text-gs-text">{project.name}</span>
        <span className="font-mono text-[11px] text-gs-faint">{project.width}×{project.height} · {project.frameRate} fps</span>
      </div>

      <div className="mx-4 h-5 w-px bg-gs-line" />
      <div className="flex items-center gap-0.5">
        <Tip label="Undo — edit history is not implemented yet">
          <button data-testid="toolbar-undo-button" className="gs-icon-btn" disabled aria-label="Undo"><Undo2 size={15} /></button>
        </Tip>
        <Tip label="Redo — edit history is not implemented yet">
          <button data-testid="toolbar-redo-button" className="gs-icon-btn" disabled aria-label="Redo"><Redo2 size={15} /></button>
        </Tip>
      </div>

      <div className="ml-auto flex items-center gap-2">
        <span data-testid="toolbar-save-status" className="text-[11.5px] text-gs-faint">
          {latestVersion ? `Version ${latestVersion.versionNumber} · ${relativeDate(latestVersion.createdAt)}` : "Not saved yet"}
        </span>
        <Tip label="Save a version snapshot (Ctrl+S)">
          <button data-testid="toolbar-save-button" className="gs-btn" onClick={onSave} disabled={saving}>
            <Save size={13} /> {saving ? "Saving…" : "Save"}
          </button>
        </Tip>
        <Tip label="Export needs the FFmpeg render pipeline, which is not built yet">
          <button data-testid="toolbar-export-button" className="gs-btn gs-btn-primary" disabled>
            <Download size={13} /> Export
          </button>
        </Tip>
      </div>
    </header>
  );
}
