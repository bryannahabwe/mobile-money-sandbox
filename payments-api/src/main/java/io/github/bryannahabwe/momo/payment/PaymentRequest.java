package io.github.bryannahabwe.momo.payment;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record PaymentRequest(
        @NotNull @Pattern(regexp = "2567\\d{8}", message = "must be a Ugandan mobile number such as 256770000010")
        @Schema(example = "256770000010") String phoneNumber,

        @Positive @Max(10_000_000)
        @Schema(example = "50000", description = "Whole shillings") long amount,

        @NotNull @Pattern(regexp = "UGX", message = "only UGX is supported")
        @Schema(example = "UGX") String currency,

        @NotBlank @Size(max = 64)
        @Schema(example = "INV-1001", description = "Your own reference") String reference) {
}
