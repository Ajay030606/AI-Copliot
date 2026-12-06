import { ChevronLeft, Download, Redo2, Save, Undo2 } from "lucide-react";
import { useNavigate } from "react-router-dom";
import { Tip } from "@/components/common/Tip";
import { relativeDate } from "@/lib/format";
import type { ExportJob, HistoryStatus, Project, ProjectVersion } from "@/lib/types";

interface Props {
  project: Project;
  latestVersion?: ProjectVersion;
  saving: boolean;
  history: HistoryStatus;
  activeExport?: ExportJob;
  onSave: () => void;
  onUndo: () => void;
  onRedo: () => void;
  onExport: () => void;
}

export default function EditorToolbar({ project, latestVersion, saving, history, activeExport, onSave, onUndo, onRedo, onExport }: Props) {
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
        <Tip label={history.canUndo ? `Undo ${history.undoLabel} (Ctrl+Z)` : "Nothing to undo"}>
          <button data-testid="toolbar-undo-button" className="gs-icon-btn" disabled={!history.canUndo} onClick={onUndo} aria-label="Undo"><Undo2 size={15} /></button>
        </Tip>
        <Tip label={history.canRedo ? `Redo ${history.redoLabel} (Ctrl+Shift+Z)` : "Nothing to redo"}>
          <button data-testid="toolbar-redo-button" className="gs-icon-btn" disabled={!history.canRedo} onClick={onRedo} aria-label="Redo"><Redo2 size={15} /></button>
        </Tip>
        {history.canUndo && <span data-testid="toolbar-history-label" className="ml-2 max-w-[260px] truncate text-[11px] text-gs-faint">Last: {history.undoLabel}</span>}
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
        <button data-testid="toolbar-export-button" className="gs-btn gs-btn-primary min-w-[92px]" onClick={onExport}>
          <Download size={13} /> {activeExport ? `Export ${Math.round(activeExport.progress * 100)}%` : "Export"}
        </button>
      </div>
    </header>
  );
}
