package io.github.bryannahabwe.momo.ledger;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
public class Ledger {

    public record AccountBalance(String code, String normalSide, long balance, String description) {
    }

    private final JdbcClient db;

    Ledger(JdbcClient db) {
        this.db = db;
    }

    /**
     * Writes one balanced entry and moves both account balances. It must join the caller's transaction,
     * so a payment can never change status without its ledger entry, or the other way round.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void post(UUID paymentId, EntryType type, long amount) {
        lockAccounts(type);
        if (type == EntryType.PAYOUT_RESERVED && balanceOf(Account.MERCHANT_BALANCE) < amount) {
            throw new InsufficientFundsException();
        }

        UUID entryId = UUID.randomUUID();
        db.sql("insert into ledger_entries (entry_id, payment_id, type) values (?, ?, ?)")
                .params(entryId, paymentId, type.name())
                .update();
        addLine(entryId, type.debit, "DEBIT", amount);
        addLine(entryId, type.credit, "CREDIT", amount);
    }

    /** Always locks in the same order, so two entries over the same accounts cannot deadlock. */
    private void lockAccounts(EntryType type) {
        db.sql("select code from ledger_accounts where code in (?, ?) order by code for update")
                .params(type.debit.name(), type.credit.name())
                .query(String.class)
                .list();
    }

    private void addLine(UUID entryId, Account account, String side, long amount) {
        db.sql("insert into ledger_lines (entry_id, account_code, side, amount) values (?, ?, ?, ?)")
                .params(entryId, account.name(), side, amount)
                .update();
        db.sql("""
                update ledger_accounts
                   set balance = balance + case when normal_side = :side then :amount else -:amount end
                 where code = :code""")
                .param("side", side)
                .param("amount", amount)
                .param("code", account.name())
                .update();
    }

    public long balanceOf(Account account) {
        return db.sql("select balance from ledger_accounts where code = ?")
                .param(account.name())
                .query(Long.class)
                .single();
    }

    public List<AccountBalance> balances() {
        return db.sql("select code, normal_side, balance, description from ledger_accounts order by code")
                .query(AccountBalance.class)
                .list();
    }

    /** What the books say moved at the provider for this payment, if anything did. */
    public Optional<Long> amountMovedAtProvider(UUID paymentId) {
        return db.sql("""
                select l.amount
                  from ledger_entries e join ledger_lines l using (entry_id)
                 where e.payment_id = ? and l.account_code = 'PROVIDER_FLOAT'""")
                .param(paymentId)
                .query(Long.class)
                .optional();
    }
}
