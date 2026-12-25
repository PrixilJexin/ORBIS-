package com.orbis.supplier;

import com.orbis.common.CsvImporter;
import com.orbis.common.PageRequests;
import com.orbis.common.PageResponse;
import com.orbis.supplier.SupplierDtos.*;
import jakarta.validation.Valid;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/suppliers")
public class SupplierController {
    private static final Set<String> SORTABLE = Set.of("legalName", "code", "category", "status", "createdAt");
    private final SupplierService service;
    private final CsvImporter importer;

    public SupplierController(SupplierService service, CsvImporter importer) { this.service = service; this.importer = importer; }

    /** Validates the whole file (dryRun=true, the default) or imports it all-or-nothing. */
    @PostMapping(value = "/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    CsvImporter.Report importCsv(@RequestParam("file") MultipartFile file, @RequestParam(defaultValue = "true") boolean dryRun) {
        service.assertCanWrite();
        return importer.run(file, SupplierRequest.class, dryRun, SupplierRequest::code, service::create);
    }

    @GetMapping("/import-template.csv")
    ResponseEntity<String> importTemplate() {
        return ResponseEntity.ok().contentType(new MediaType("text", "csv", java.nio.charset.StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"suppliers-template.csv\"").body(CsvImporter.template(SupplierRequest.class));
    }

    @GetMapping
    PageResponse<SupplierView> search(@RequestParam(required = false) String q, @RequestParam(required = false) SupplierStatus status,
                                      @RequestParam(required = false) String category, @RequestParam(defaultValue = "0") int page,
                                      @RequestParam(defaultValue = "20") int size, @RequestParam(required = false) String sort,
                                      @RequestParam(required = false) String dir) {
        return PageResponse.of(service.search(q, status, category, PageRequests.of(page, size, sort, dir, SORTABLE, "legalName")));
    }

    @PostMapping @ResponseStatus(HttpStatus.CREATED)
    SupplierView create(@Valid @RequestBody SupplierRequest r) { return service.create(r); }

    @GetMapping("/{id}") SupplierView get(@PathVariable UUID id) { return service.get(id); }

    @PutMapping("/{id}") SupplierView update(@PathVariable UUID id, @Valid @RequestBody SupplierRequest r) { return service.update(id, r); }

    @PutMapping("/{id}/status") SupplierView status(@PathVariable UUID id, @Valid @RequestBody StatusRequest r) { return service.changeStatus(id, r.status()); }

    @PostMapping("/{id}/archive") SupplierView archive(@PathVariable UUID id) { return service.archive(id); }

    @DeleteMapping("/{id}") @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable UUID id) { service.delete(id); }
}
