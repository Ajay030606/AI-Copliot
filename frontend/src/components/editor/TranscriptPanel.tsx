import { AlertCircle, AudioLines, Loader2, RefreshCw } from "lucide-react";
import { useCallback, useEffect, useRef, useState } from "react";
import { api, errorMessage } from "@/lib/api";
import type { Media, Transcript, TranscriptSegment } from "@/lib/types";

const LANGS = [
  { id: "auto", label: "Auto-detect" },
  { id: "en", label: "English" },
  { id: "hi", label: "Hindi" },
  { id: "mr", label: "Marathi" },
];

/** 00:02.07 — Whisper timestamps are seconds. */
const ts = (sec: number) => {
  const m = Math.floor(sec / 60);
  const s = sec - m * 60;
  return `${String(m).padStart(2, "0")}:${s.toFixed(2).padStart(5, "0")}`;
};

interface Props {
  projectId: string;
  media: Media[];
  selected: Media | null;
  onSelectMedia: (m: Media) => void;
  onSeek: (m: Media, sec: number) => void;
}

export default function TranscriptPanel({ projectId, media, selected, onSelectMedia, onSeek }: Props) {
  const target = selected ?? null;
  const [t, setT] = useState<Transcript | null>(null);
  const [lang, setLang] = useState("auto");
  const [error, setError] = useState<string | null>(null);
  const [starting, setStarting] = useState(false);
  const poll = useRef<number | undefined>(undefined);
  const current = useRef<string | null>(null);
  current.current = target?.id ?? null;

  const load = useCallback(async (mid: string) => {
    try {
      const r = await api.getTranscript(projectId, mid);
      if (current.current === mid) setT(r);
      return r;
    } catch (e) {
      setError(errorMessage(e, "Could not load the transcript"));
      return null;
    }
  }, [projectId]);

  useEffect(() => {
    setT(null); setError(null);
    if (target) load(target.id);
  }, [target?.id, load]); // eslint-disable-line react-hooks/exhaustive-deps

  // Poll while the backend is extracting audio / running Whisper.
  useEffect(() => {
    window.clearTimeout(poll.current);
    if (!target || t?.status !== "PROCESSING" || t.mediaId !== target.id) return;
    poll.current = window.setTimeout(() => { load(target.id); }, 1500);
    return () => window.clearTimeout(poll.current);
  }, [t, target, load]);

  const start = async () => {
    if (!target) return;
    setStarting(true); setError(null);
    try { const r = await api.startTranscript(projectId, target.id, lang); if (current.current === r.mediaId) setT(r); }
    catch (e) { setError(errorMessage(e, "Could not start transcription")); }
    finally { setStarting(false); }
  };

  const busy = starting || t?.status === "PROCESSING";
  const has = t?.status === "READY" && t.segments.length > 0;

  return (
    <div data-testid="transcript-panel" className="flex h-full flex-col">
      <div className="space-y-2 border-b border-gs-line px-3 py-2">
        <select data-testid="transcript-media-select" className="gs-input h-[26px] w-full text-[12px]" value={target?.id ?? ""}
          onChange={(e) => { const m = media.find((x) => x.id === e.target.value); if (m) onSelectMedia(m); }}>
          <option value="" disabled>Choose a media file…</option>
          {media.map((m) => <option key={m.id} value={m.id}>{m.originalFilename}</option>)}
        </select>
        <div className="flex items-center gap-2">
          <select data-testid="transcript-language-select" className="gs-input h-[26px] flex-1 text-[12px]" value={lang} onChange={(e) => setLang(e.target.value)} disabled={busy}>
            {LANGS.map((l) => <option key={l.id} value={l.id}>{l.label}</option>)}
          </select>
          <button data-testid="transcript-start-button" className={`gs-btn h-[26px] text-[12px] ${has ? "" : "gs-btn-primary"}`} disabled={!target || busy} onClick={start}>
            {busy ? <Loader2 size={12} className="animate-spin" /> : has ? <RefreshCw size={12} /> : <AudioLines size={12} />}
            {busy ? "Transcribing" : has || t?.status === "FAILED" ? "Regenerate" : "Transcribe"}
          </button>
        </div>
        {t && t.status !== "NONE" && (
          <div data-testid="transcript-status" data-status={t.status} className="flex flex-wrap items-center gap-x-2 gap-y-1 text-[11px] text-gs-faint">
            <span className={t.status === "READY" ? "text-gs-sage" : t.status === "FAILED" ? "text-gs-warn" : "text-gs-muted"}>
              {t.status === "PROCESSING" ? "Extracting audio & recognising speech…" : t.status === "READY" ? "Ready" : "Failed"}
            </span>
            {t.status === "READY" && t.detectedLanguageName && (
              <span data-testid="transcript-detected-language" data-lang={t.detectedLanguage ?? ""}>
                · {t.requestedLanguage ? "Language" : "Detected"}: <span className="text-gs-muted">{t.detectedLanguageName}</span>
              </span>
            )}
            {t.status === "READY" && <span>· {t.segments.length} segments</span>}
          </div>
        )}
        {t?.status === "READY" && !t.supportedLanguage && (
          <div className="text-[11px] text-gs-warn">Detected language isn't English, Hindi or Marathi — pick the language and regenerate.</div>
        )}
        {(error || (t?.status === "FAILED" && t.error)) && (
          <div data-testid="transcript-error" className="flex items-start gap-1.5 rounded-[4px] border border-gs-warn/30 bg-gs-warn/10 px-2 py-1.5 text-[11.5px] text-gs-warn">
            <AlertCircle size={12} className="mt-[2px] shrink-0" /> <span>{error ?? t?.error}</span>
          </div>
        )}
      </div>
      <div className="min-h-0 flex-1 overflow-auto px-1.5 py-1.5">
        {!target && <Empty text="Select a media file to transcribe its speech." />}
        {target && t?.status === "NONE" && <Empty text="No transcript yet. Choose a language (or auto-detect) and press Transcribe." />}
        {target && t?.status === "READY" && t.segments.length === 0 && <Empty text="No speech was recognised." />}
        {target && t?.status === "READY" && t.segments.map((s) => (
          <SegmentRow key={`${t.updatedAt}-${s.id}`} seg={s}
            onSeek={() => onSeek(target, s.start)}
            onSave={async (text) => { const r = await api.editTranscriptSegment(projectId, target.id, s.id, text); setT(r); }} />
        ))}
      </div>
      <div className="border-t border-gs-line px-3 py-2 text-[10.5px] leading-snug text-gs-faint">
        Whisper large-v3 · edits change text only, timestamps are kept
      </div>
    </div>
  );
}

function Empty({ text }: { text: string }) {
  return <div className="px-2 py-3 text-[12px] leading-snug text-gs-faint">{text}</div>;
}

function SegmentRow({ seg, onSeek, onSave }: { seg: TranscriptSegment; onSeek: () => void; onSave: (text: string) => Promise<void> }) {
  const [draft, setDraft] = useState(seg.text);
  const [state, setState] = useState<"idle" | "saving" | "error">("idle");
  const [msg, setMsg] = useState<string | null>(null);
  const dirty = draft.trim() !== seg.text;
  const commit = async () => {
    if (!dirty) return;
    if (!draft.trim()) { setState("error"); setMsg("Text cannot be empty"); return; }
    setState("saving"); setMsg(null);
    try { await onSave(draft.trim()); setState("idle"); }
    catch (e) { setState("error"); setMsg(errorMessage(e, "Could not save")); }
  };
  return (
    <div data-testid={`transcript-segment-${seg.id}`} className="group mb-1 rounded-[4px] px-2 py-1.5 hover:bg-gs-raised/40">
      <div className="mb-1 flex items-center gap-2">
        <button data-testid={`transcript-segment-time-${seg.id}`} onClick={onSeek} title="Play from here in the source monitor"
          className="rounded-[3px] border border-gs-line bg-gs-bg px-1.5 py-[1px] font-mono text-[10.5px] text-gs-sage hover:border-gs-sage/50">
          {ts(seg.start)} – {ts(seg.end)}
        </button>
        {seg.edited && <span data-testid={`transcript-segment-edited-${seg.id}`} className="text-[9.5px] uppercase tracking-wider text-gs-faint">edited</span>}
        {state === "saving" && <Loader2 size={11} className="animate-spin text-gs-faint" />}
        {dirty && state === "idle" && <span className="text-[9.5px] uppercase tracking-wider text-gs-muted">unsaved</span>}
      </div>
      <textarea data-testid={`transcript-segment-text-${seg.id}`} value={draft} rows={Math.min(4, Math.max(1, Math.ceil(draft.length / 38)))}
        onChange={(e) => setDraft(e.target.value)} onBlur={commit}
        onKeyDown={(e) => { if (e.key === "Enter" && !e.shiftKey) { e.preventDefault(); (e.target as HTMLTextAreaElement).blur(); } if (e.key === "Escape") setDraft(seg.text); }}
        className="w-full resize-none rounded-[3px] border border-transparent bg-transparent px-1 py-0.5 text-[12.5px] leading-snug text-gs-text outline-none focus:border-gs-line focus:bg-gs-bg" />
      {msg && <div className="px-1 text-[11px] text-gs-warn">{msg}</div>}
    </div>
  );
}
