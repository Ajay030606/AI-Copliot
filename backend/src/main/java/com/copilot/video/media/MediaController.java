package com.copilot.video.media;

import com.copilot.video.media.MediaService.MediaResponse;
import com.copilot.video.media.MediaService.StreamUrlResponse;
import com.copilot.video.security.AuthUser;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class MediaController {
    private final MediaService service;
    private final StorageService storage;

    @GetMapping("/projects/{projectId}/media")
    public List<MediaResponse> list(@PathVariable UUID projectId, @AuthenticationPrincipal AuthUser user) {
        return service.list(projectId, user.id());
    }

    @PostMapping(value = "/projects/{projectId}/media", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public MediaResponse upload(@PathVariable UUID projectId,
                                @RequestPart("file") MultipartFile file,
                                @AuthenticationPrincipal AuthUser user) {
        return service.upload(projectId, user.id(), file);
    }

    @GetMapping("/projects/{projectId}/media/{mediaId}")
    public MediaResponse get(@PathVariable UUID projectId, @PathVariable UUID mediaId, @AuthenticationPrincipal AuthUser user) {
        return service.get(projectId, mediaId, user.id());
    }

    @GetMapping("/media/{mediaId}/thumbnail")
    public ResponseEntity<Resource> thumbnail(@PathVariable UUID mediaId, @RequestParam(name = "st", required = false) String st) {
        Video v = service.getForStream(mediaId, st);
        if (v.getThumbnailKey() == null) throw com.copilot.video.common.ApiException.notFound("Thumbnail");
        return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG)
                .header(HttpHeaders.CACHE_CONTROL, "private, max-age=3600")
                .body(new FileSystemResource(storage.resolve(v.getThumbnailKey())));
    }

    @DeleteMapping("/projects/{projectId}/media/{mediaId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID projectId, @PathVariable UUID mediaId, @AuthenticationPrincipal AuthUser user) {
        service.delete(projectId, mediaId, user.id());
    }

    @GetMapping("/projects/{projectId}/media/{mediaId}/stream-url")
    public StreamUrlResponse streamUrl(@PathVariable UUID projectId, @PathVariable UUID mediaId,
                                       @AuthenticationPrincipal AuthUser user) {
        return service.streamUrl(projectId, mediaId, user.id());
    }

    @GetMapping("/media/{mediaId}/stream")
    public ResponseEntity<Resource> stream(@PathVariable UUID mediaId, @RequestParam(name = "st", required = false) String st) {
        Video v = service.getForStream(mediaId, st);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(v.getContentType()))
                .header(HttpHeaders.ACCEPT_RANGES, "bytes")
                .header(HttpHeaders.CACHE_CONTROL, "private, max-age=3600")
                .body(new FileSystemResource(storage.resolve(v.getStorageKey())));
    }
}
