import { useHealth } from "@/lib/useHealth";

function Row({ label, value, state, testId }: { label: string; value: string; state: "ok" | "off" | "err"; testId: string }) {
  const color = state === "ok" ? "bg-gs-teal" : state === "err" ? "bg-gs-err" : "bg-gs-warn";
  return (
    <div className="flex items-center justify-between border-b border-gs-line/70 py-2 last:border-0">
      <span className="text-[12px] text-gs-muted">{label}</span>
      <span data-testid={testId} className="flex items-center gap-2 font-mono text-[11px] text-gs-text">
        {value}
        <span className={`h-1.5 w-1.5 rounded-full ${color}`} />
      </span>
    </div>
  );
}

export default function SystemStatus() {
  const { health, reachable } = useHealth(15000);
  const db = health?.database;
  return (
    <aside data-testid="system-status-panel" className="w-[300px] shrink-0 overflow-auto border-l border-gs-line bg-gs-panel p-4">
      <div className="gs-label mb-3">System status</div>
      <Row testId="status-backend" label="Backend API" value={reachable === null ? "checking" : reachable ? "UP" : health ? "DEGRADED" : "UNREACHABLE"} state={reachable ? "ok" : "err"} />
      <Row testId="status-spring" label="Spring Boot" value={health?.springBootVersion ?? "—"} state={health ? "ok" : "err"} />
      <Row testId="status-java" label="Java runtime" value={health?.javaVersion ?? "—"} state={health ? "ok" : "err"} />
      <Row testId="status-database" label="PostgreSQL" value={db?.status === "UP" ? `${db.version}` : db?.status ?? "—"} state={db?.status === "UP" ? "ok" : "err"} />
      <Row testId="status-migrations" label="Schema migrations" value={db?.appliedMigrations != null ? String(db.appliedMigrations) : "—"} state={db?.status === "UP" ? "ok" : "err"} />
      <Row testId="status-storage" label="Media storage" value={health?.mediaStorage.status ?? "—"} state={health?.mediaStorage.status === "UP" ? "ok" : "err"} />
      <Row testId="status-ai-engine" label="AI command engine" value={health?.aiEngine.status === "CONFIGURED" ? health.aiEngine.model ?? "configured" : "not configured"} state={health?.aiEngine.status === "CONFIGURED" ? "ok" : "off"} />
      <Row testId="status-render-engine" label="Render / export (FFmpeg)" value={health?.renderEngine.status === "UP" ? `FFmpeg ${health.renderEngine.version}` : "unavailable"} state={health?.renderEngine.status === "UP" ? "ok" : "err"} />
      <p className="mt-4 text-[11.5px] leading-relaxed text-gs-faint">
        Live values from <span className="font-mono text-gs-muted">GET /api/health</span>. AI commands use the Emergent LLM proxy; exports render with FFmpeg on the server.
      </p>
    </aside>
  );
}
