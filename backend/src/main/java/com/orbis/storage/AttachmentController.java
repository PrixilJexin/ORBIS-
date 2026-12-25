package com.orbis.storage;

import com.orbis.storage.AttachmentService.AttachmentView;
import com.orbis.storage.AttachmentService.Download;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/attachments")
public class AttachmentController {
    private final AttachmentService service;

    public AttachmentController(AttachmentService service) { this.service = service; }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE) @ResponseStatus(HttpStatus.CREATED)
    AttachmentView upload(@RequestParam AttachmentOwner ownerType, @RequestParam UUID ownerId, @RequestPart("file") MultipartFile file) throws IOException {
        return service.upload(ownerType, ownerId, file.getOriginalFilename(), file.getBytes());
    }

    @GetMapping
    List<AttachmentView> list(@RequestParam AttachmentOwner ownerType, @RequestParam UUID ownerId) { return service.list(ownerType, ownerId); }

    @GetMapping("/{id}/download")
    ResponseEntity<byte[]> download(@PathVariable UUID id) {
        Download d = service.download(id);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(d.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(d.filename(), StandardCharsets.UTF_8).build().toString())
                .cacheControl(CacheControl.noStore())
                .body(d.data());
    }

    @DeleteMapping("/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable UUID id) { service.delete(id); }
}
