import { Check, CornerDownLeft, HelpCircle, X } from "lucide-react";
import React, { useEffect, useRef, useState } from "react";
import { toast } from "sonner";
import { api, errorMessage } from "@/lib/api";
import type { AiModel, EditingCommand } from "@/lib/types";

const EXAMPLES = [
  "Trim this clip from 5 to 20 seconds",
  "Split the selected clip at 12 seconds",
  "Add fire from 10 to 15 seconds",
  "Change the fire opacity to 40%",
  "Add the title CINEMATIC INTRO at the beginning",
  "Reduce background music volume to 30%",
];

interface Props {
  commands: EditingCommand[];
  selectedLabel: string | null;
  onSend: (text: string, model: string | null) => Promise<EditingCommand>;
  onDecide: (id: string, approve: boolean) => Promise<EditingCommand | null>;
}

const STATUS_STYLE: Record<string, string> = {
  APPLIED: "text-gs-teal",
  PROPOSED: "text-gs-sage",
  NEEDS_CLARIFICATION: "text-gs-warn",
  REJECTED: "text-gs-faint",
  UNSUPPORTED: "text-gs-warn",
  FAILED: "text-gs-err",
  RECEIVED: "text-gs-faint",
  PROCESSING: "text-gs-muted",
};

const STATUS_LABEL: Record<string, string> = { NEEDS_CLARIFICATION: "Needs detail", PROPOSED: "Proposed edit" };

const MODEL_KEY = "avc_ai_model";

function engineLabel(engine: string | null) {
  if (!engine) return null;
  if (engine.startsWith("rules")) return engine.includes("unavailable") ? "Rule-based fallback (AI unavailable)" : "Rule-based";
  return engine;
}

function AssistantPanel({ commands, selectedLabel, onSend, onDecide }: Props) {
  const [text, setText] = useState("");
  const [busy, setBusy] = useState(false);
  const [deciding, setDeciding] = useState<string | null>(null);
  const [pending, setPending] = useState<string | null>(null);
  const [models, setModels] = useState<AiModel[]>([]);
  const [model, setModel] = useState<string>(() => localStorage.getItem(MODEL_KEY) ?? "");
  const listRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    api.aiModels().then((r) => {
      setModels(r.models);
      setModel((m) => (m && r.models.some((x) => x.id === m) ? m : r.default));
    }).catch(() => setModels([]));
  }, []);
  useEffect(() => { if (model) localStorage.setItem(MODEL_KEY, model); }, [model]);
  useEffect(() => { listRef.current?.scrollTo({ top: listRef.current.scrollHeight }); }, [commands, pending]);

  const submit = async (value = text) => {
    const v = value.trim();
    if (!v || busy) return;
    setBusy(true);
    setPending(v);
    setText("");
    try {
      await onSend(v, model || null);
    } catch (e) {
      toast.error(errorMessage(e, "Command not sent"));
      setText(v);
    } finally {
      setBusy(false);
      setPending(null);
    }
  };

  const decide = async (id: string, approve: boolean) => {
    setDeciding(id);
    await onDecide(id, approve);
    setDeciding(null);
  };

  const isRules = model === "rules";

  return (
    <div data-testid="ai-assistant-panel" className="flex h-full flex-col">
      <div className="flex items-center gap-2 border-b border-gs-line px-3 py-1.5">
        <span className="text-[12px] text-gs-muted">Interpreter</span>
        <select
          data-testid="ai-model-select"
          value={model}
          onChange={(e) => setModel(e.target.value)}
          className="ml-auto h-[22px] max-w-[170px] rounded-[3px] border border-gs-line bg-gs-bg px-1 text-[11px] text-gs-text outline-none focus:border-[#5b6570]"
        >
          {models.map((m) => <option key={m.id} value={m.id}>{m.label} · {m.note}</option>)}
        </select>
        <span data-testid="ai-engine-status" className={`flex items-center gap-1.5 rounded-[3px] border px-1.5 py-[1px] text-[10.5px] ${isRules ? "border-gs-warn/40 bg-gs-warn/10 text-[#d9a876]" : "border-gs-teal/40 bg-gs-teal/10 text-[#a9cfca]"}`}>
          <span className={`h-1.5 w-1.5 rounded-full ${isRules ? "bg-gs-warn" : "bg-gs-teal"}`} /> {isRules ? "Rules" : "AI"}
        </span>
      </div>

      <div ref={listRef} data-testid="ai-command-log" className="min-h-0 flex-1 space-y-2 overflow-auto px-3 py-2.5">
        {commands.length === 0 && (
          <div className="text-[11.5px] leading-relaxed text-gs-faint">
            Describe an edit in plain language. Every command becomes a proposed edit that you approve before the timeline changes — undo works as usual.
            <div className="mt-3 flex flex-col items-start gap-1">
              {EXAMPLES.map((ex, i) => (
                <button key={ex} data-testid={`ai-example-${i}`} onClick={() => setText(ex)} className="rounded-[3px] border border-gs-line bg-gs-bg px-2 py-1 text-left text-[11.5px] text-gs-muted transition-colors hover:border-[#454c55] hover:text-gs-text">
                  {ex}
                </button>
              ))}
            </div>
          </div>
        )}
        {commands.map((c) => (
          <div key={c.id} data-testid={`ai-command-${c.id}`} className={`gs-fade-in rounded-[4px] border bg-gs-bg px-2.5 py-2 ${c.status === "PROPOSED" ? "border-gs-sage/50" : "border-gs-line"}`}>
            <div className="flex items-center gap-2">
              <span className="font-mono text-[10px] text-gs-faint">{new Date(c.createdAt).toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" })}</span>
              {engineLabel(c.engine) && <span data-testid={`ai-command-engine-${c.id}`} className="truncate text-[9.5px] text-gs-faint">{engineLabel(c.engine)}</span>}
              <span data-testid={`ai-command-status-${c.id}`} className={`ml-auto shrink-0 text-[9.5px] font-medium uppercase tracking-wider ${STATUS_STYLE[c.status]}`}>{STATUS_LABEL[c.status] ?? c.status}</span>
            </div>
            <div className="mt-1 text-[12.5px] text-gs-text">{c.text}</div>
            {c.status === "NEEDS_CLARIFICATION" ? (
              <div data-testid={`ai-command-question-${c.id}`} className="mt-1.5 flex gap-1.5 rounded-[3px] border border-gs-warn/30 bg-gs-warn/5 px-2 py-1.5 text-[11.5px] leading-snug text-[#e0b98f]">
                <HelpCircle size={12} className="mt-[2px] shrink-0" /> {c.statusMessage}
              </div>
            ) : c.status === "PROPOSED" ? (
              <div className="mt-1.5">
                <ul data-testid={`ai-command-operations-${c.id}`} className="space-y-1">
                  {c.operations.map((o, i) => (
                    <li key={i} className="rounded-[3px] border border-gs-line bg-gs-panel px-2 py-1">
                      <span className="font-mono text-[9.5px] uppercase tracking-wider text-gs-sage">{o.operation.replace(/_/g, " ")}</span>
                      {o.description && <div className="text-[11.5px] leading-snug text-gs-muted">{o.description}</div>}
                    </li>
                  ))}
                </ul>
                <div className="mt-2 flex gap-1.5">
                  <button data-testid={`ai-command-approve-${c.id}`} disabled={deciding === c.id} onClick={() => decide(c.id, true)} className="gs-btn gs-btn-primary h-[24px] flex-1 px-2 text-[11.5px]">
                    <Check size={12} /> Apply edit
                  </button>
                  <button data-testid={`ai-command-reject-${c.id}`} disabled={deciding === c.id} onClick={() => decide(c.id, false)} className="gs-btn h-[24px] px-2 text-[11.5px]">
                    <X size={12} /> Discard
                  </button>
                </div>
              </div>
            ) : (
              c.statusMessage && <div data-testid={`ai-command-message-${c.id}`} className="mt-1 text-[11px] leading-snug text-gs-faint">{c.statusMessage}</div>
            )}
          </div>
        ))}
        {pending && (
          <div data-testid="ai-command-pending" className="rounded-[4px] border border-dashed border-gs-line px-2.5 py-2">
            <div className="text-[12.5px] text-gs-muted">{pending}</div>
            <div className="mt-1 text-[11px] text-gs-faint">Interpreting and validating…</div>
          </div>
        )}
      </div>

      <form className="border-t border-gs-line p-2" onSubmit={(e: React.FormEvent) => { e.preventDefault(); submit(); }}>
        <div className="rounded-[4px] border border-gs-line bg-gs-bg focus-within:border-[#5b6570]">
          <textarea
            data-testid="ai-command-input"
            value={text}
            onChange={(e) => setText(e.target.value)}
            onKeyDown={(e) => { if (e.key === "Enter" && !e.shiftKey) { e.preventDefault(); submit(); } }}
            rows={2}
            maxLength={2000}
            placeholder="Describe an edit, e.g. “Make this clip twice as fast”"
            className="block w-full resize-none bg-transparent px-2.5 py-2 text-[12.5px] text-gs-text outline-none placeholder:text-gs-faint"
          />
          <div className="flex items-center justify-between gap-2 px-2 pb-1.5">
            <span data-testid="ai-selected-target" className="truncate text-[10.5px] text-gs-faint">{selectedLabel ? <>Target: <span className="text-gs-muted">{selectedLabel}</span></> : "No clip selected"}</span>
            <button data-testid="ai-command-send-button" type="submit" disabled={busy || !text.trim()} className="gs-btn gs-btn-primary h-[24px] shrink-0 px-2 text-[11.5px]">
              Send <CornerDownLeft size={11} />
            </button>
          </div>
        </div>
      </form>
    </div>
  );
}

export default React.memo(AssistantPanel);
