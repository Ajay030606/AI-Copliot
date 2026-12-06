import { Blend, Flame, Palette, Plus, Search, Type } from "lucide-react";
import React, { useEffect, useMemo, useState } from "react";
import { api } from "@/lib/api";
import type { EffectDefinition } from "@/lib/types";

const ICONS: Record<string, React.ReactElement> = {
  Overlays: <Flame size={13} strokeWidth={1.6} />,
  Transitions: <Blend size={13} strokeWidth={1.6} />,
  Filters: <Palette size={13} strokeWidth={1.6} />,
  Text: <Type size={13} strokeWidth={1.6} />,
};

interface Props {
  onAdd: (kind: string) => void;
  targetLabel: string | null;
}

export default function EffectsPanel({ onAdd, targetLabel }: Props) {
  const [catalog, setCatalog] = useState<EffectDefinition[] | null>(null);
  const [q, setQ] = useState("");

  useEffect(() => { api.effectCatalog().then(setCatalog).catch(() => setCatalog([])); }, []);

  const groups = useMemo(() => {
    const out = new Map<string, EffectDefinition[]>();
    (catalog ?? []).filter((e) => e.name.toLowerCase().includes(q.toLowerCase())).forEach((e) => {
      out.set(e.category, [...(out.get(e.category) ?? []), e]);
    });
    return Array.from(out.entries());
  }, [catalog, q]);

  return (
    <div data-testid="effects-library-panel" className="flex h-full flex-col">
      <div className="px-3 py-2">
        <div className="flex h-[26px] items-center gap-2 rounded-[4px] border border-gs-line bg-gs-bg px-2">
          <Search size={12} className="text-gs-faint" />
          <input data-testid="effects-search-input" value={q} onChange={(e) => setQ(e.target.value)} placeholder="Search effects" className="h-full flex-1 bg-transparent text-[12px] outline-none placeholder:text-gs-faint" />
        </div>
      </div>
      <div className="min-h-0 flex-1 overflow-auto px-1.5 pb-3">
        {catalog === null && <div className="px-2 text-[12px] text-gs-faint">Loading…</div>}
        {groups.map(([cat, items]) => (
          <div key={cat} className="mb-2">
            <div className="gs-label px-2 pb-1 pt-2">{cat}</div>
            {items.map((e) => (
              <div key={e.type} data-testid={`effect-item-${e.type}`} title={e.description} className="flex items-center gap-2.5 rounded-[4px] px-2 py-1.5 text-gs-muted hover:bg-gs-raised/50">
                <span className="flex h-6 w-6 shrink-0 items-center justify-center rounded-[3px] border border-gs-line bg-gs-bg text-gs-faint">{ICONS[cat]}</span>
                <div className="min-w-0 flex-1">
                  <div className="truncate text-[12.5px] text-gs-muted">{e.name}</div>
                  <div className="truncate text-[10.5px] text-gs-faint">{e.description}</div>
                </div>
                {e.available ? (
                  <button data-testid={`effect-add-${e.type}`} onClick={() => onAdd(e.type)} title="Add to timeline" className="gs-icon-btn h-6 w-6 border border-gs-line"><Plus size={12} /></button>
                ) : <span className="rounded-[3px] border border-gs-line px-1.5 py-[1px] text-[9.5px] uppercase tracking-wider text-gs-faint">Planned</span>}
              </div>
            ))}
          </div>
        ))}
      </div>
      <div className="border-t border-gs-line px-3 py-2 text-[11px] leading-snug text-gs-faint">
        {targetLabel ? <>Filters and transitions go on <span className="text-gs-muted">{targetLabel}</span>; overlays cover its range.</> : "Select a video clip to apply filters/transitions to it. Otherwise overlays and filters are placed on V3 at the playhead (5 s)."} Also available through the AI Copilot.
      </div>
    </div>
  );
}
