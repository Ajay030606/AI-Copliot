package com.copilot.video.render;

import com.copilot.video.config.AppProperties;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** FFmpeg binary access, media probing and the built-in generated fire asset. */
@Slf4j
@Service
@RequiredArgsConstructor
public class FfmpegService {
    private static final String W = "(2*PI/6)";
    private static final String I = "clip((pow(Y/H,1.6))*(1.15+0.28*(sin(X/9+3*" + W + "*T)+sin(X/17-2*" + W + "*T)+sin((X+Y)/12+5*" + W
            + "*T)+sin(Y/6+12*" + W + "*T)))*(0.75+0.25*sin(X/29+" + W + "*T))-0.32,0,1)";

    private final AppProperties props;
    private volatile String version;

    @PostConstruct
    void init() throws Exception {
        Files.createDirectories(Path.of(props.render().assetsDir()));
        Files.createDirectories(Path.of(props.render().exportsDir()));
        version = run(List.of(props.render().ffmpegPath(), "-hide_banner", "-version"), 15).lines().findFirst()
                .map(l -> l.replace("ffmpeg version ", "").split(" ")[0]).orElse(null);
        if (version != null && !Files.exists(fireAsset())) {
            Thread.ofVirtual().start(this::generateFire);
        }
    }

    public String version() {
        return version;
    }

    public String ffmpeg() {
        return props.render().ffmpegPath();
    }

    public Path fireAsset() {
        return Path.of(props.render().assetsDir(), "fire.mp4");
    }

    public boolean hasAudio(Path file) {
        String out = run(List.of(props.render().ffprobePath(), "-v", "error", "-select_streams", "a",
                "-show_entries", "stream=index", "-of", "csv=p=0", file.toString()), 30);
        return out != null && !out.isBlank();
    }

    private void generateFire() {
        Path tmp = fireAsset().resolveSibling("fire.tmp.mp4");
        String filter = "color=black:s=320x180:r=30:d=6,format=gbrp,geq=r='255*clip(1.7*" + I + ",0,1)':g='255*clip(1.5*" + I
                + "-0.45,0,1)':b='255*clip(2.2*" + I + "-1.5,0,1)',gblur=sigma=2.2,scale=1280:720:flags=bicubic,format=yuv420p";
        run(List.of(ffmpeg(), "-y", "-loglevel", "error", "-f", "lavfi", "-i", filter, "-c:v", "libx264", "-crf", "22",
                "-preset", "veryfast", tmp.toString()), 600);
        try {
            Files.move(tmp, fireAsset());
            log.info("Generated fire overlay asset");
        } catch (Exception e) {
            log.error("Fire asset generation failed", e);
        }
    }

    private String run(List<String> cmd, int timeoutSec) {
        try {
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            String out;
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                out = String.join("\n", r.lines().toList());
            }
            if (!p.waitFor(timeoutSec, TimeUnit.SECONDS)) p.destroyForcibly();
            return p.exitValue() == 0 ? out : null;
        } catch (Exception e) {
            log.warn("Command failed: {}", cmd.get(0), e);
            return null;
        }
    }
}
