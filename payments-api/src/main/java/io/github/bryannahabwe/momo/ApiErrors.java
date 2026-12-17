package io.github.bryannahabwe.momo;

import io.github.bryannahabwe.momo.ledger.InsufficientFundsException;
import io.github.bryannahabwe.momo.payment.IdempotencyKeyReusedException;
import io.github.bryannahabwe.momo.payment.PaymentNotFoundException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
class ApiErrors {

    @ExceptionHandler
    ProblemDetail handle(IdempotencyKeyReusedException e) {
        return problem(HttpStatus.UNPROCESSABLE_CONTENT, "Idempotency key reused", e);
    }

    @ExceptionHandler
    ProblemDetail handle(InsufficientFundsException e) {
        return problem(HttpStatus.UNPROCESSABLE_CONTENT, "Insufficient funds", e);
    }

    @ExceptionHandler
    ProblemDetail handle(PaymentNotFoundException e) {
        return problem(HttpStatus.NOT_FOUND, "Payment not found", e);
    }

    private static ProblemDetail problem(HttpStatus status, String title, Exception e) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, e.getMessage());
        problem.setTitle(title);
        return problem;
    }
}
