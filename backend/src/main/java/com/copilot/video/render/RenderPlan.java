package com.copilot.video.render;

import com.copilot.video.timeline.EffectNames;
import com.copilot.video.timeline.TimelineDtos.ClipResponse;
import com.copilot.video.timeline.TimelineDtos.TimelineResponse;
import com.copilot.video.timeline.TimelineDtos.TrackResponse;
import com.copilot.video.timeline.TrackType;

import java.nio.file.Path;
import java.util.*;
import java.util.function.Function;
import java.util.function.Predicate;

/** Turns a timeline into one FFmpeg command: black base, video layers bottom-up, fire overlays, mixed audio. */
public final class RenderPlan {
    private RenderPlan() {}

    public record Source(Path path, boolean hasAudio) {}

    public static List<String> build(String ffmpeg, TimelineResponse tl, int width, int height, double fps,
                                     Function<UUID, Source> sources, Path fireAsset, Path output) {
        long durMs = Math.max(1000, tl.durationMs());
        String d = sec(durMs);
        String size = width + "x" + height;
        List<String> args = new ArrayList<>(List.of(ffmpeg, "-y", "-hide_banner", "-nostats", "-progress", "pipe:1",
                "-f", "lavfi", "-i", "color=c=black:s=" + size + ":r=" + fps + ":d=" + d));
        StringBuilder fg = new StringBuilder();
        List<String> audio = new ArrayList<>();
        String cur = "0:v";
        int input = 1;
        int layer = 0;

        List<TrackResponse> visual = new ArrayList<>(tl.tracks().stream()
                .filter(t -> (t.type() == TrackType.VIDEO || t.type() == TrackType.OVERLAY) && !t.muted()).toList());
        Collections.reverse(visual);
        Predicate<TrackResponse> audible = t -> !t.muted() && (t.type() == TrackType.AUDIO || t.type() == TrackType.VIDEO);

        for (TrackResponse t : tl.tracks()) {
            if (t.type() != TrackType.AUDIO || !audible.test(t)) continue;
            for (ClipResponse c : t.clips()) {
                Source s = c.videoId() != null ? sources.apply(c.videoId()) : null;
                if (s == null || !s.hasAudio()) continue;
                addTrimmedInput(args, c, s.path());
                audio.add(audioChain(fg, input++, c, audio.size()));
            }
        }
        for (TrackResponse t : visual) {
            for (ClipResponse c : t.clips()) {
                String out = "l" + layer++;
                String start = sec(c.startMs());
                if (EffectNames.FIRE.equals(c.effectType())) {
                    args.addAll(List.of("-stream_loop", "-1", "-t", sec(c.durationMs()), "-i", fireAsset.toString()));
                    double op = c.opacity() != null ? c.opacity() : 0.85;
                    fg.append(String.format(Locale.ROOT, "[%d:v]scale=%d:%d,fps=%s,format=gbrp,split[fc%d][fa%d];[fa%d]extractplanes=r[fm%d];"
                                    + "[fc%d][fm%d]alphamerge,colorchannelmixer=aa=%.3f,setpts=PTS-STARTPTS+%s/TB[v%d];",
                            input, width, height, fps, layer, layer, layer, layer, layer, layer, op, start, layer));
                } else {
                    Source s = c.videoId() != null ? sources.apply(c.videoId()) : null;
                    if (s == null) continue;
                    addTrimmedInput(args, c, s.path());
                    fg.append(String.format(Locale.ROOT, "[%d:v]scale=%d:%d:force_original_aspect_ratio=decrease,pad=%d:%d:(ow-iw)/2:(oh-ih)/2:color=black,"
                                    + "setsar=1,fps=%s,format=yuva420p,setpts=PTS-STARTPTS+%s/TB[v%d];",
                            input, width, height, width, height, fps, start, layer));
                    if (t.type() == TrackType.VIDEO && s.hasAudio()) audio.add(audioChain(fg, input, c, audio.size()));
                }
                fg.append(String.format(Locale.ROOT, "[%s][v%d]overlay=eof_action=pass:enable='between(t,%s,%s)'[%s];",
                        cur, layer, start, sec(c.startMs() + c.durationMs()), out));
                cur = out;
                input++;
            }
        }
        fg.append("[").append(cur).append("]format=yuv420p[vout];");
        if (audio.isEmpty()) {
            args.addAll(List.of("-f", "lavfi", "-t", d, "-i", "anullsrc=r=48000:cl=stereo"));
            fg.append("[").append(input).append(":a]anull[aout]");
        } else {
            audio.forEach(a -> fg.append("[").append(a).append("]"));
            fg.append("amix=inputs=").append(audio.size()).append(":normalize=0:duration=longest,apad,atrim=0:").append(d).append("[aout]");
        }
        args.addAll(List.of("-filter_complex", fg.toString(), "-map", "[vout]", "-map", "[aout]",
                "-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-pix_fmt", "yuv420p", "-r", String.valueOf(fps),
                "-c:a", "aac", "-b:a", "192k", "-t", d, "-movflags", "+faststart", output.toString()));
        return args;
    }

    private static void addTrimmedInput(List<String> args, ClipResponse c, Path path) {
        args.addAll(List.of("-ss", sec(c.sourceInMs()), "-t", sec(c.durationMs()), "-i", path.toString()));
    }

    private static String audioChain(StringBuilder fg, int input, ClipResponse c, int n) {
        String label = "a" + n;
        fg.append(String.format(Locale.ROOT, "[%d:a]aresample=48000,aformat=channel_layouts=stereo,asetpts=PTS-STARTPTS,adelay=%d:all=1[%s];",
                input, c.startMs(), label));
        return label;
    }

    private static String sec(long ms) {
        return String.format(Locale.ROOT, "%.3f", ms / 1000.0);
    }
}
