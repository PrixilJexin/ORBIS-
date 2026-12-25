package com.orbis.fx;

import com.orbis.fx.ExchangeRateService.*;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/exchange-rates")
public class ExchangeRateController {
    private final ExchangeRateService service;

    public ExchangeRateController(ExchangeRateService service) { this.service = service; }

    @GetMapping List<RateView> list() { return service.list(); }

    @PutMapping RateView set(@Valid @RequestBody RateRequest r) { return service.set(r); }

    @DeleteMapping("/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) void delete(@PathVariable UUID id) { service.delete(id); }

    @PostMapping("/import-ecb") ImportResult importEcb() { return service.importEcb(); }
}
