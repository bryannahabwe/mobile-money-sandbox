package io.github.bryannahabwe.momo.simulator;

/**
 * How the simulated provider misbehaves, chosen by the last two digits of the phone number.
 * Any other number works normally.
 */
public enum Scenario {

    NORMAL(""),

    /** Accepted, then the customer declines. */
    DECLINED("01"),

    /** Refused outright with a 400. No transaction is created. */
    REFUSED("02"),

    /** The money moves, but the answer comes too late and no webhook is ever sent. */
    ANSWER_LOST("03"),

    /** The same webhook event is delivered three times. */
    DUPLICATE_WEBHOOK("04"),

    /** The SUCCEEDED webhook arrives before the PENDING one. */
    OUT_OF_ORDER_WEBHOOKS("05"),

    /** A 503 is returned and nothing was recorded. */
    REQUEST_LOST("06"),

    /** Everything looks normal, but the daily statement shows a different amount. */
    WRONG_STATEMENT("07");

    private final String suffix;

    Scenario(String suffix) {
        this.suffix = suffix;
    }

    static Scenario forPhoneNumber(String phoneNumber) {
        for (Scenario scenario : values()) {
            if (scenario != NORMAL && phoneNumber.endsWith(scenario.suffix)) {
                return scenario;
            }
        }
        return NORMAL;
    }
}
