package com.copilot.video.media;

import com.copilot.video.common.ApiException;
import com.copilot.video.config.AppProperties;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.UUID;

/** Local-disk media storage; swap for object storage later behind the same methods. */
@Slf4j
@Service
@RequiredArgsConstructor
public class StorageService {
    private final AppProperties props;
    private Path root;

    @PostConstruct
    void init() throws IOException {
        root = Path.of(props.media().storageDir()).toAbsolutePath().normalize();
        Files.createDirectories(root);
    }

    public String store(MultipartFile file) {
        String key = UUID.randomUUID() + extension(file.getOriginalFilename());
        try {
            file.transferTo(resolve(key));
        } catch (IOException e) {
            log.error("Failed to store upload", e);
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "Could not store the uploaded file");
        }
        return key;
    }

    public Path resolve(String key) {
        Path p = root.resolve(key).normalize();
        if (!p.startsWith(root)) throw ApiException.badRequest("Invalid storage key");
        return p;
    }

    public void delete(String key) {
        try {
            Files.deleteIfExists(resolve(key));
        } catch (IOException e) {
            log.warn("Could not delete media file {}", key, e);
        }
    }

    private static String extension(String name) {
        if (name == null) return "";
        int dot = name.lastIndexOf('.');
        if (dot < 0 || name.length() - dot > 6) return "";
        return name.substring(dot).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9.]", "");
    }
}
