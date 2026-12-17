package io.github.bryannahabwe.momo.reconciliation;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "Reconciliation")
class ReconciliationController {

    private final ReconciliationService service;

    ReconciliationController(ReconciliationService service) {
        this.service = service;
    }

    @PutMapping("/reconciliations/{date}")
    @Operation(summary = "Reconcile a UTC day now",
            description = "Runs every night for the day before. Running a day again replaces its report.")
    Reconciliation run(@PathVariable LocalDate date) {
        return service.reconcile(date);
    }

    @GetMapping("/reconciliations/{date}")
    @Operation(summary = "The latest report for a UTC day")
    ResponseEntity<Reconciliation> get(@PathVariable LocalDate date) {
        return ResponseEntity.of(service.find(date));
    }
}
