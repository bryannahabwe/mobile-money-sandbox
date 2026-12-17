package io.github.bryannahabwe.momo.ledger;

public class InsufficientFundsException extends RuntimeException {

    InsufficientFundsException() {
        super("The merchant balance does not cover this payout. Nothing was recorded or sent.");
    }
}
