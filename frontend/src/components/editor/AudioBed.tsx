import { useEffect, useRef, useState } from "react";
import { edgeGain } from "@/components/editor/programLook";
import type { Clip } from "@/lib/types";

interface Props {
  clips: Clip[];
  playheadMs: number;
  playing: boolean;
  streamUrl: (mediaId: string) => Promise<{ url: string }>;
}

/** Plays audio-track clips (music, sound effects) in sync with program playback, with volume, speed and fades. */
export default function AudioBed({ clips, playheadMs, playing, streamUrl }: Props) {
  return (
    <>
      {clips.map((c) => <AudioVoice key={c.id} clip={c} playheadMs={playheadMs} playing={playing} streamUrl={streamUrl} />)}
    </>
  );
}

function AudioVoice({ clip, playheadMs, playing, streamUrl }: { clip: Clip; playheadMs: number; playing: boolean; streamUrl: Props["streamUrl"] }) {
  const ref = useRef<HTMLAudioElement>(null);
  const [src, setSrc] = useState<string | null>(null);

  useEffect(() => {
    let alive = true;
    if (clip.videoId) streamUrl(clip.videoId).then((s) => alive && setSrc(s.url)).catch(() => {});
    return () => { alive = false; };
  }, [clip.videoId, streamUrl]);

  useEffect(() => {
    const a = ref.current;
    if (!a || !src) return;
    const target = (clip.sourceInMs + (playheadMs - clip.startMs) * clip.speed) / 1000;
    a.playbackRate = clip.speed;
    a.volume = Math.max(0, Math.min(1, clip.volume * edgeGain(clip, playheadMs, "audio.fade_in", "audio.fade_out")));
    if (Math.abs(a.currentTime - target) > 0.35) a.currentTime = Math.max(0, target);
    if (playing && a.paused) a.play().catch(() => {});
    if (!playing && !a.paused) a.pause();
  }, [src, playheadMs, playing, clip]);

  useEffect(() => () => ref.current?.pause(), []);

  return src ? <audio ref={ref} data-testid={`preview-audio-${clip.id}`} src={src} preload="auto" /> : null;
}
