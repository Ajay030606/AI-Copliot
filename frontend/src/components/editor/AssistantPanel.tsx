import { CornerDownLeft } from "lucide-react";
import React, { useEffect, useRef, useState } from "react";
import { toast } from "sonner";
import { errorMessage } from "@/lib/api";
import type { EditingCommand } from "@/lib/types";

const EXAMPLES = [
  "Add a fire overlay from 10 to 15 seconds",
  "Add a glitch transition",
  "Make the video cinematic",
  "Add glowing text",
  "Reduce the opacity of the fire effect",
];

interface Props {
  commands: EditingCommand[];
  onSend: (text: string) => Promise<void>;
}

export default function AssistantPanel({ commands, onSend }: Props) {
  const [text, setText] = useState("");
  const [busy, setBusy] = useState(false);
  const listRef = useRef<HTMLDivElement>(null);

  useEffect(() => { listRef.current?.scrollTo({ top: listRef.current.scrollHeight }); }, [commands.length]);

  const submit = async (value = text) => {
    const v = value.trim();
    if (!v || busy) return;
    setBusy(true);
    try {
      await onSend(v);
      setText("");
    } catch (e) {
      toast.error(errorMessage(e, "Command not sent"));
    } finally {
      setBusy(false);
    }
  };

  return (
    <div data-testid="ai-assistant-panel" className="flex h-full flex-col">
      <div className="flex items-center gap-2 border-b border-gs-line px-3 py-1.5">
        <span className="text-[12px] text-gs-muted">Command engine</span>
        <span data-testid="ai-engine-status" className="ml-auto flex items-center gap-1.5 rounded-[3px] border border-gs-warn/40 bg-gs-warn/10 px-1.5 py-[1px] text-[10.5px] text-[#d9a876]">
          <span className="h-1.5 w-1.5 rounded-full bg-gs-warn" /> Not connected
        </span>
      </div>

      <div ref={listRef} data-testid="ai-command-log" className="min-h-0 flex-1 space-y-2 overflow-auto px-3 py-2.5">
        {commands.length === 0 && (
          <div className="text-[11.5px] leading-relaxed text-gs-faint">
            Commands are saved to the project history. Interpreting them into edits arrives with the AI engine; nothing is applied automatically yet.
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
          <div key={c.id} data-testid={`ai-command-${c.id}`} className="gs-fade-in rounded-[4px] border border-gs-line bg-gs-bg px-2.5 py-2">
            <div className="flex items-center gap-2">
              <span className="font-mono text-[10px] text-gs-faint">{new Date(c.createdAt).toLocaleTimeString([], { hour: "2-digit", minute: "2-digit" })}</span>
              <span data-testid={`ai-command-status-${c.id}`} className="ml-auto text-[9.5px] font-medium uppercase tracking-wider text-gs-warn">{c.status}</span>
            </div>
            <div className="mt-1 text-[12.5px] text-gs-text">{c.text}</div>
            {c.statusMessage && <div className="mt-1 text-[11px] leading-snug text-gs-faint">{c.statusMessage}</div>}
          </div>
        ))}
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
            placeholder="Describe an edit, e.g. “Add a glitch transition”"
            className="block w-full resize-none bg-transparent px-2.5 py-2 text-[12.5px] text-gs-text outline-none placeholder:text-gs-faint"
          />
          <div className="flex items-center justify-between px-2 pb-1.5">
            <span className="text-[10.5px] text-gs-faint">Enter to send · Shift+Enter for new line</span>
            <button data-testid="ai-command-send-button" type="submit" disabled={busy || !text.trim()} className="gs-btn gs-btn-primary h-[24px] px-2 text-[11.5px]">
              Send <CornerDownLeft size={11} />
            </button>
          </div>
        </div>
      </form>
    </div>
  );
}
