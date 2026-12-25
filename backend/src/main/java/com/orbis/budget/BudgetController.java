package com.orbis.budget;

import com.orbis.budget.BudgetService.*;
import jakarta.validation.Valid;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/budgets")
public class BudgetController {
    private final BudgetService service;

    public BudgetController(BudgetService service) { this.service = service; }

    @GetMapping List<BudgetView> list(@RequestParam(required = false) Integer year) {
        return service.list(year == null ? LocalDate.now(ZoneOffset.UTC).getYear() : year);
    }

    @PutMapping BudgetView set(@Valid @RequestBody BudgetRequest r) { return service.set(r); }

    @DeleteMapping("/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) void delete(@PathVariable UUID id) { service.delete(id); }

    @GetMapping("/check") BudgetCheck check(@RequestParam String department, @RequestParam(required = false) LocalDate date,
                                            @RequestParam(required = false) BigDecimal amount) {
        return service.preview(department, date, amount);
    }
}
