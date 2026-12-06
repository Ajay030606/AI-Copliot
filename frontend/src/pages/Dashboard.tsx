import { Film, FolderOpen, Plus, Search, Trash2 } from "lucide-react";
import { useCallback, useEffect, useMemo, useState } from "react";
import { useNavigate } from "react-router-dom";
import { toast } from "sonner";
import NewProjectDialog from "@/components/dashboard/NewProjectDialog";
import SystemStatus from "@/components/dashboard/SystemStatus";
import { api, errorMessage } from "@/lib/api";
import { useAuth } from "@/lib/auth";
import { relativeDate } from "@/lib/format";
import type { Project, ProjectInput } from "@/lib/types";

export default function Dashboard() {
  const { user } = useAuth();
  const navigate = useNavigate();
  const [projects, setProjects] = useState<Project[] | null>(null);
  const [query, setQuery] = useState("");
  const [dialogOpen, setDialogOpen] = useState(false);

  const load = useCallback(() => {
    api.listProjects().then(setProjects).catch((e) => { setProjects([]); toast.error(errorMessage(e, "Could not load projects")); });
  }, []);

  useEffect(() => { load(); }, [load]);

  const filtered = useMemo(
    () => (projects ?? []).filter((p) => p.name.toLowerCase().includes(query.toLowerCase())),
    [projects, query],
  );

  const create = async (input: ProjectInput) => {
    const p = await api.createProject(input);
    setDialogOpen(false);
    toast.success(`Project "${p.name}" created`);
    navigate(`/projects/${p.id}`);
  };

  const remove = async (p: Project) => {
    if (!window.confirm(`Delete "${p.name}"? Its media files, timeline and versions are removed permanently.`)) return;
    try {
      await api.deleteProject(p.id);
      toast.success("Project deleted");
      load();
    } catch (e) {
      toast.error(errorMessage(e, "Delete failed"));
    }
  };

  return (
    <div data-testid="dashboard-page" className="flex h-full flex-col overflow-hidden">
      <header className="flex h-12 shrink-0 items-center gap-3 border-b border-gs-line bg-gs-panel px-5">
        <h1 className="text-[13.5px] font-semibold text-gs-text">Projects</h1>
        <span data-testid="dashboard-project-count" className="font-mono text-[11px] text-gs-faint">{projects?.length ?? "–"}</span>
        <div className="ml-6 flex h-[28px] w-[280px] items-center gap-2 rounded-[4px] border border-gs-line bg-gs-bg px-2.5">
          <Search size={13} className="text-gs-faint" />
          <input data-testid="dashboard-search-input" value={query} onChange={(e) => setQuery(e.target.value)} placeholder="Filter projects" className="h-full flex-1 bg-transparent text-[12.5px] outline-none placeholder:text-gs-faint" />
        </div>
        <div className="ml-auto text-[12px] text-gs-faint">Signed in as <span className="text-gs-muted">{user?.displayName}</span></div>
        <button data-testid="dashboard-new-project-button" className="gs-btn gs-btn-primary" onClick={() => setDialogOpen(true)}>
          <Plus size={14} /> New project
        </button>
      </header>

      <div className="flex min-h-0 flex-1">
        <section className="min-w-0 flex-1 overflow-auto p-5">
          <div className="overflow-hidden rounded-[6px] border border-gs-line bg-gs-panel">
            <div className="grid grid-cols-[minmax(220px,2.2fr)_1fr_70px_70px_70px_120px_96px] items-center border-b border-gs-line px-4 py-2">
              {["Name", "Format", "FPS", "Media", "Clips", "Modified", ""].map((h) => <span key={h} className="gs-label">{h}</span>)}
            </div>
            {projects === null && <div className="px-4 py-6 text-[12px] text-gs-faint">Loading projects…</div>}
            {projects !== null && filtered.length === 0 && (
              <EmptyState hasProjects={projects.length > 0} onNew={() => setDialogOpen(true)} />
            )}
            {filtered.map((p, i) => (
              <div
                key={p.id}
                data-testid={`project-row-${p.id}`}
                onDoubleClick={() => navigate(`/projects/${p.id}`)}
                className="gs-fade-in group grid cursor-default grid-cols-[minmax(220px,2.2fr)_1fr_70px_70px_70px_120px_96px] items-center border-b border-gs-line/70 px-4 py-2.5 last:border-0 hover:bg-gs-raised/60"
                style={{ animationDelay: `${i * 25}ms` }}
              >
                <div className="flex min-w-0 items-center gap-3">
                  <span className="flex h-8 w-12 shrink-0 items-center justify-center rounded-[3px] border border-gs-line bg-gs-bg">
                    <Film size={14} className="text-gs-teal" strokeWidth={1.6} />
                  </span>
                  <div className="min-w-0">
                    <div data-testid={`project-row-name-${p.id}`} className="truncate text-[13px] font-medium text-gs-text">{p.name}</div>
                    <div className="truncate text-[11.5px] text-gs-faint">{p.description || p.status.toLowerCase()}</div>
                  </div>
                </div>
                <span className="font-mono text-[11.5px] text-gs-muted">{p.width} × {p.height}</span>
                <span className="font-mono text-[11.5px] text-gs-muted">{p.frameRate}</span>
                <span className="font-mono text-[11.5px] text-gs-muted">{p.mediaCount}</span>
                <span className="font-mono text-[11.5px] text-gs-muted">{p.clipCount}</span>
                <span className="text-[12px] text-gs-muted">{relativeDate(p.updatedAt)}</span>
                <div className="flex justify-end gap-1">
                  <button data-testid={`project-open-button-${p.id}`} className="gs-btn h-[26px] px-2" onClick={() => navigate(`/projects/${p.id}`)}>
                    <FolderOpen size={13} /> Open
                  </button>
                  <button data-testid={`project-delete-button-${p.id}`} className="gs-icon-btn hover:!text-gs-err" aria-label="Delete project" onClick={() => remove(p)}>
                    <Trash2 size={13} />
                  </button>
                </div>
              </div>
            ))}
          </div>
        </section>
        <SystemStatus />
      </div>

      <NewProjectDialog open={dialogOpen} onOpenChange={setDialogOpen} onCreate={create} />
    </div>
  );
}

function EmptyState({ hasProjects, onNew }: { hasProjects: boolean; onNew: () => void }) {
  return (
    <div data-testid="dashboard-empty-state" className="flex items-center gap-4 px-4 py-8">
      <span className="flex h-10 w-10 items-center justify-center rounded-[4px] border border-dashed border-gs-line text-gs-faint"><Film size={16} /></span>
      <div className="flex-1">
        <div className="text-[13px] text-gs-text">{hasProjects ? "No projects match this filter" : "No projects yet"}</div>
        <div className="text-[12px] text-gs-faint">{hasProjects ? "Try a different name." : "Create a project to import media and start a timeline."}</div>
      </div>
      {!hasProjects && <button data-testid="dashboard-empty-new-button" className="gs-btn" onClick={onNew}><Plus size={13} /> New project</button>}
    </div>
  );
}
