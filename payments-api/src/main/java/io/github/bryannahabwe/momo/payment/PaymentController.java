package io.github.bryannahabwe.momo.payment;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

@RestController
@Tag(name = "Payments")
class PaymentController {

    record PaymentDetails(Payment payment, List<PaymentStore.HistoryLine> history) {
    }

    private final PaymentService service;
    private final PaymentStore payments;

    PaymentController(PaymentService service, PaymentStore payments) {
        this.service = service;
        this.payments = payments;
    }

    @PostMapping("/collections")
    @Operation(summary = "Collect money from a customer",
            description = "201 for a new payment, 200 with the existing one if the key was used before. "
                    + "The outcome usually arrives later, so expect PENDING.")
    ResponseEntity<Payment> collect(@RequestHeader("Idempotency-Key") @NotBlank @Size(max = 100) String key,
                                    @Valid @RequestBody PaymentRequest request) {
        return respond(service.create(Direction.COLLECTION, request, key));
    }

    @PostMapping("/disbursements")
    @Operation(summary = "Pay money out to a customer",
            description = "Reserves the amount from the merchant balance first. Answers like a collection.")
    ResponseEntity<Payment> disburse(@RequestHeader("Idempotency-Key") @NotBlank @Size(max = 100) String key,
                                     @Valid @RequestBody PaymentRequest request) {
        return respond(service.create(Direction.DISBURSEMENT, request, key));
    }

    @GetMapping("/payments/{id}")
    @Operation(summary = "A payment and everything that happened to it")
    PaymentDetails get(@PathVariable UUID id) {
        return new PaymentDetails(service.get(id), payments.history(id));
    }

    private static ResponseEntity<Payment> respond(PaymentService.Result result) {
        return result.replayed()
                ? ResponseEntity.ok(result.payment())
                : ResponseEntity.created(URI.create("/payments/" + result.payment().id())).body(result.payment());
    }
}
