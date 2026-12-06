import type React from "react";
import { Clapperboard, LayoutGrid, LogOut } from "lucide-react";
import { NavLink, Outlet, useLocation, useNavigate } from "react-router-dom";
import BrandMark from "@/components/common/BrandMark";
import { Tip, TipProvider } from "@/components/common/Tip";
import { useAuth } from "@/lib/auth";
import { useHealth } from "@/lib/useHealth";

export const LAST_PROJECT_KEY = "avc_last_project";

function NavItem({ to, label, icon, testId, disabled }: { to: string; label: string; icon: React.ReactElement; testId: string; disabled?: boolean }) {
  return (
    <Tip label={disabled ? `${label} — open a project first` : label} side="right">
      <NavLink
        to={disabled ? "#" : to}
        end
        data-testid={testId}
        onClick={(e) => disabled && e.preventDefault()}
        className={({ isActive }) =>
          `relative flex h-9 w-9 items-center justify-center rounded-[5px] transition-colors duration-150 ${
            disabled ? "cursor-not-allowed text-gs-faint/50" : isActive && to !== "#" ? "bg-gs-raised text-gs-sage" : "text-gs-muted hover:bg-gs-raised hover:text-gs-text"
          }`
        }
      >
        {icon}
      </NavLink>
    </Tip>
  );
}

function HealthDot() {
  const { health, reachable } = useHealth();
  const ok = reachable && health?.status === "UP";
  const label = reachable === null
    ? "Checking backend…"
    : ok
      ? `Backend UP · Spring Boot ${health?.springBootVersion} · PostgreSQL ${health?.database.version}`
      : reachable === false && !health ? "Backend unreachable" : "Backend degraded: database DOWN";
  return (
    <Tip label={label} side="right">
      <span data-testid="sidebar-health-indicator" data-status={ok ? "up" : "down"} className="flex h-9 w-9 items-center justify-center">
        <span className={`h-2 w-2 rounded-full ${reachable === null ? "bg-gs-faint" : ok ? "bg-gs-teal" : "bg-gs-err"}`} />
      </span>
    </Tip>
  );
}

export default function AppShell() {
  const { user, logout } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const lastProject = localStorage.getItem(LAST_PROJECT_KEY);
  const editorPath = location.pathname.startsWith("/projects/") ? location.pathname : lastProject ? `/projects/${lastProject}` : "#";
  const initials = (user?.displayName ?? "?").split(" ").map((p) => p[0]).join("").slice(0, 2).toUpperCase();

  return (
    <TipProvider>
      <div className="flex h-full w-full bg-gs-bg">
        <aside data-testid="app-sidebar" className="flex w-[52px] shrink-0 flex-col items-center border-r border-gs-line bg-gs-panel py-2.5">
          <button data-testid="sidebar-brand" onClick={() => navigate("/")} className="mb-4 mt-0.5" aria-label="Home">
            <BrandMark />
          </button>
          <nav className="flex flex-col gap-1">
            <NavItem to="/" label="Projects" testId="sidebar-nav-projects" icon={<LayoutGrid size={17} strokeWidth={1.6} />} />
            <NavItem to={editorPath} label="Editor" testId="sidebar-nav-editor" disabled={editorPath === "#"} icon={<Clapperboard size={17} strokeWidth={1.6} />} />
          </nav>
          <div className="mt-auto flex flex-col items-center gap-1">
            <HealthDot />
            <Tip label={`${user?.displayName} · ${user?.email}`} side="right">
              <span data-testid="sidebar-user-avatar" className="flex h-7 w-7 items-center justify-center rounded-[4px] bg-gs-raised text-[10.5px] font-semibold text-gs-muted">
                {initials}
              </span>
            </Tip>
            <Tip label="Sign out" side="right">
              <button data-testid="sidebar-logout-button" className="gs-icon-btn mt-1" onClick={() => { logout(); navigate("/login"); }}>
                <LogOut size={15} strokeWidth={1.6} />
              </button>
            </Tip>
          </div>
        </aside>
        <main className="min-w-0 flex-1">
          <Outlet />
        </main>
      </div>
    </TipProvider>
  );
}
