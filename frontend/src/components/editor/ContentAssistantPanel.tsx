import { Check, Copy, Instagram, Loader2, RefreshCw, Sparkles, Youtube } from "lucide-react";
import { useEffect, useRef, useState } from "react";
import { toast } from "sonner";
import { api, errorMessage } from "@/lib/api";
import type { ContentPlatform, ContentTone, GeneratedContent } from "@/lib/types";

interface Props {
  projectId: string;
  initialTopic: string;
}

const TONES: { id: ContentTone; label: string }[] = [
  { id: "professional", label: "Professional" },
  { id: "funny", label: "Funny" },
  { id: "motivational", label: "Motivational" },
  { id: "casual", label: "Casual" },
];

export default function ContentAssistantPanel({ projectId, initialTopic }: Props) {
  const [platform, setPlatform] = useState<ContentPlatform>("instagram");
  const [tone, setTone] = useState<ContentTone>("professional");
  const [topic, setTopic] = useState(initialTopic);
  const [result, setResult] = useState<GeneratedContent | null>(null);
  const [hashtagText, setHashtagText] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [copied, setCopied] = useState<string | null>(null);
  const resultsRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (result && !busy) resultsRef.current?.scrollIntoView({ behavior: "smooth", block: "start" });
  }, [result, busy]);

  const generate = async () => {
    if (!topic.trim() || busy) return;
    setBusy(true);
    setError(null);
    try {
      const generated = await api.generateContent(projectId, { platform, tone, topic: topic.trim() });
      setResult(generated);
      setHashtagText(generated.hashtags.join(" "));
    } catch (e) {
      setError(errorMessage(e, "Content generation failed"));
    } finally {
      setBusy(false);
    }
  };

  const copy = async (value: string, key: string) => {
    try {
      await navigator.clipboard.writeText(value);
      setCopied(key);
      window.setTimeout(() => setCopied((current) => current === key ? null : current), 1400);
    } catch {
      toast.error("Could not copy to the clipboard");
    }
  };

  const changeList = (field: "captions" | "titles", index: number, value: string) => {
    setResult((current) => current ? {
      ...current,
      [field]: current[field].map((item, i) => i === index ? value : item),
    } : current);
  };

  const changePlatform = (value: ContentPlatform) => {
    setPlatform(value);
    setResult(null);
    setHashtagText("");
    setError(null);
  };

  const changeTone = (value: ContentTone) => {
    setTone(value);
    setResult(null);
    setHashtagText("");
    setError(null);
  };

  const allText = result ? result.platform === "instagram"
    ? `${result.captions.map((item, i) => `Caption ${i + 1}\n${item}`).join("\n\n")}\n\nHashtags\n${hashtagText}`
    : `${result.titles.map((item, i) => `Title ${i + 1}\n${item}`).join("\n\n")}\n\nDescription\n${result.description}\n\nHashtags\n${hashtagText}`
    : "";

  return (
    <div data-testid="content-assistant-panel" className="h-full overflow-y-auto bg-gs-panel">
      <div className="space-y-2.5 border-b border-gs-line px-3 py-3">
        <div>
          <div className="flex items-center gap-1.5 text-[12px] font-medium text-gs-text"><Sparkles size={13} className="text-gs-sage" /> Social content</div>
          <p className="mt-0.5 text-[10.5px] leading-snug text-gs-faint">Create platform-ready copy from your topic. Nothing here changes the timeline.</p>
        </div>

        <div className="grid grid-cols-2 gap-1 rounded-[4px] border border-gs-line bg-gs-bg p-1">
          <button data-testid="content-platform-instagram" type="button" onClick={() => changePlatform("instagram")} data-active={platform === "instagram"}
            className="flex h-[25px] items-center justify-center gap-1.5 rounded-[3px] text-[11.5px] text-gs-faint transition-colors hover:text-gs-text data-[active=true]:bg-gs-raised data-[active=true]:text-gs-text">
            <Instagram size={12} /> Instagram / Reels
          </button>
          <button data-testid="content-platform-youtube" type="button" onClick={() => changePlatform("youtube")} data-active={platform === "youtube"}
            className="flex h-[25px] items-center justify-center gap-1.5 rounded-[3px] text-[11.5px] text-gs-faint transition-colors hover:text-gs-text data-[active=true]:bg-gs-raised data-[active=true]:text-gs-text">
            <Youtube size={13} /> YouTube
          </button>
        </div>

        <label className="block">
          <span className="gs-label mb-1 block">Tone</span>
          <select data-testid="content-tone-select" className="gs-input h-[28px] text-[12px]" value={tone} onChange={(e) => changeTone(e.target.value as ContentTone)} disabled={busy}>
            {TONES.map((item) => <option key={item.id} value={item.id}>{item.label}</option>)}
          </select>
        </label>

        <label className="block">
          <div className="mb-1 flex items-center justify-between"><span className="gs-label">Topic or video description</span><span className="font-mono text-[9.5px] text-gs-faint">{topic.length}/2000</span></div>
          <textarea data-testid="content-topic-input" value={topic} onChange={(e) => setTopic(e.target.value)} maxLength={2000} rows={3} disabled={busy}
            placeholder="What is the video about? Include the audience, key message or call to action."
            className="gs-input h-auto min-h-[66px] resize-y py-2 text-[12px] leading-snug" />
        </label>

        {error && <div data-testid="content-error" className="rounded-[4px] border border-gs-err/35 bg-gs-err/10 px-2 py-1.5 text-[11px] text-[#e0a29d]">{error}</div>}

        <button data-testid="content-generate-button" type="button" onClick={generate} disabled={busy || !topic.trim()} className="gs-btn gs-btn-primary w-full">
          {busy ? <><Loader2 size={12} className="animate-spin" /> Generating…</> : result ? <><RefreshCw size={12} /> Generate new options</> : <><Sparkles size={12} /> Generate content</>}
        </button>
      </div>

      <div className="px-3 py-3">
        {!result && !busy && (
          <div data-testid="content-empty-state" className="flex h-full min-h-[120px] flex-col items-center justify-center px-4 text-center">
            <Sparkles size={20} className="mb-2 text-gs-faint" />
            <div className="text-[11.5px] text-gs-muted">Your {platform === "instagram" ? "captions and hashtags" : "titles, description and hashtags"} will appear here.</div>
            <div className="mt-1 text-[10.5px] text-gs-faint">Choose a tone, describe the video, then generate.</div>
          </div>
        )}
        {busy && (
          <div data-testid="content-processing" className="flex h-full min-h-[120px] flex-col items-center justify-center text-center">
            <Loader2 size={18} className="mb-2 animate-spin text-gs-sage" />
            <div className="text-[11.5px] text-gs-muted">Writing {tone} {platform === "instagram" ? "Instagram copy" : "YouTube copy"}…</div>
          </div>
        )}
        {result && !busy && (
          <div ref={resultsRef} data-testid="content-results" className="gs-fade-in scroll-mt-3 space-y-3 pb-2">
            <div className="flex items-center justify-between">
              <span className="gs-label">Generated options</span>
              <button data-testid="content-copy-all" type="button" onClick={() => copy(allText, "all")} className="gs-btn h-[23px] px-2 text-[10.5px]">
                {copied === "all" ? <Check size={11} className="text-gs-teal" /> : <Copy size={11} />} {copied === "all" ? "Copied" : "Copy all"}
              </button>
            </div>

            {(result.platform === "instagram" ? result.captions : result.titles).map((value, index) => {
              const field = result.platform === "instagram" ? "captions" : "titles";
              const key = `${field}-${index}`;
              return (
                <label key={key} className="block rounded-[4px] border border-gs-line bg-gs-bg p-2">
                  <span className="mb-1.5 flex items-center justify-between">
                    <span className="gs-label">{result.platform === "instagram" ? "Caption" : "Title"} {index + 1}</span>
                    <button data-testid={`content-copy-${key}`} type="button" onClick={() => copy(value, key)} className="gs-icon-btn h-[21px] w-[21px]" title={`Copy ${field.slice(0, -1)}`}>
                      {copied === key ? <Check size={11} className="text-gs-teal" /> : <Copy size={11} />}
                    </button>
                  </span>
                  <textarea data-testid={`content-${key}`} value={value} onChange={(e) => changeList(field, index, e.target.value)}
                    rows={result.platform === "instagram" ? 4 : 2} maxLength={result.platform === "instagram" ? 2200 : 100}
                    className="block w-full resize-y bg-transparent text-[12px] leading-relaxed text-gs-text outline-none" />
                </label>
              );
            })}

            {result.platform === "youtube" && (
              <label className="block rounded-[4px] border border-gs-line bg-gs-bg p-2">
                <span className="mb-1.5 flex items-center justify-between">
                  <span className="gs-label">Description</span>
                  <button data-testid="content-copy-description" type="button" onClick={() => copy(result.description, "description")} className="gs-icon-btn h-[21px] w-[21px]" title="Copy description">
                    {copied === "description" ? <Check size={11} className="text-gs-teal" /> : <Copy size={11} />}
                  </button>
                </span>
                <textarea data-testid="content-description" value={result.description} onChange={(e) => setResult({ ...result, description: e.target.value })} rows={7} maxLength={5000}
                  className="block w-full resize-y bg-transparent text-[12px] leading-relaxed text-gs-text outline-none" />
              </label>
            )}

            <label className="block rounded-[4px] border border-gs-line bg-gs-bg p-2">
              <span className="mb-1.5 flex items-center justify-between">
                <span className="gs-label">Hashtags</span>
                <button data-testid="content-copy-hashtags" type="button" onClick={() => copy(hashtagText, "hashtags")} className="gs-icon-btn h-[21px] w-[21px]" title="Copy hashtags">
                  {copied === "hashtags" ? <Check size={11} className="text-gs-teal" /> : <Copy size={11} />}
                </button>
              </span>
              <textarea data-testid="content-hashtags" value={hashtagText} onChange={(e) => setHashtagText(e.target.value)} rows={3}
                className="block w-full resize-y bg-transparent font-mono text-[11.5px] leading-relaxed text-gs-sage outline-none" />
            </label>
            <div className="text-right font-mono text-[9.5px] text-gs-faint">Generated with {result.model}</div>
          </div>
        )}
      </div>
    </div>
  );
}
