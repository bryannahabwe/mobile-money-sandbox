package io.github.bryannahabwe.momo.ledger;

/** Every way money can move in the books. Each one debits one account and credits another. */
public enum EntryType {

    /** A customer paid in: the provider holds more for us, and we owe the merchant more. */
    COLLECTION_SETTLED(Account.PROVIDER_FLOAT, Account.MERCHANT_BALANCE),

    /** A payout was requested: set the money aside before asking the provider to send it. */
    PAYOUT_RESERVED(Account.MERCHANT_BALANCE, Account.PAYOUTS_IN_FLIGHT),

    /** The payout went out: the provider holds less for us. */
    PAYOUT_SETTLED(Account.PAYOUTS_IN_FLIGHT, Account.PROVIDER_FLOAT),

    /** The payout failed: give the reserved money back to the merchant. */
    PAYOUT_RELEASED(Account.PAYOUTS_IN_FLIGHT, Account.MERCHANT_BALANCE);

    final Account debit;
    final Account credit;

    EntryType(Account debit, Account credit) {
        this.debit = debit;
        this.credit = credit;
    }
}
