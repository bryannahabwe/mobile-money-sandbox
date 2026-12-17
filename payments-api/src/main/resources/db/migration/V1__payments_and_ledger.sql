-- The payment id doubles as the reference we send to the provider, so a payment
-- can be looked up at the provider even when we never saw the answer to our write.
create table payments (
    id                    uuid        primary key,
    idempotency_key       text        not null unique,
    direction             text        not null check (direction in ('COLLECTION', 'DISBURSEMENT')),
    phone_number          text        not null,
    amount                bigint      not null check (amount > 0),
    currency              char(3)     not null,
    reference             text        not null,
    status                text        not null check (status in ('PENDING', 'SUCCEEDED', 'FAILED')),
    failure_reason        text,
    created_at            timestamptz not null default now(),
    provider_completed_at timestamptz,
    status_checks         int         not null default 0,
    next_check_at         timestamptz not null
);

create index payments_due_for_check on payments (next_check_at) where status = 'PENDING';
create index payments_by_completion on payments (provider_completed_at) where status = 'SUCCEEDED';

-- What happened to a payment and who said so. Never used to make decisions.
create table payment_history (
    id         bigint      generated always as identity primary key,
    payment_id uuid        not null references payments,
    at         timestamptz not null default now(),
    source     text        not null,
    note       text        not null
);

create index payment_history_by_payment on payment_history (payment_id, id);

-- One row per webhook event we have acted on. The primary key is the duplicate check.
create table webhook_events (
    event_id    text        primary key,
    payment_id  uuid        not null,
    status      text        not null,
    received_at timestamptz not null default now()
);

-- Balances are positive on the account's normal side. The check is the last line of
-- defence against an overdraft if the application logic is ever wrong.
create table ledger_accounts (
    code        text   primary key,
    normal_side text   not null check (normal_side in ('DEBIT', 'CREDIT')),
    balance     bigint not null default 0 check (balance >= 0),
    description text   not null
);

insert into ledger_accounts (code, normal_side, description) values
    ('PROVIDER_FLOAT',   'DEBIT',  'Money held for us by the mobile-money provider'),
    ('MERCHANT_BALANCE', 'CREDIT', 'Money we owe the merchant and they may pay out'),
    ('PAYOUTS_IN_FLIGHT','CREDIT', 'Money reserved for payouts with no final answer yet');

create table ledger_entries (
    entry_id   uuid        primary key,
    payment_id uuid        not null references payments,
    type       text        not null,
    created_at timestamptz not null default now(),
    -- A payment can be reserved, settled or released once, whatever the application does.
    unique (payment_id, type)
);

create table ledger_lines (
    entry_id     uuid   not null references ledger_entries,
    account_code text   not null references ledger_accounts,
    side         text   not null check (side in ('DEBIT', 'CREDIT')),
    amount       bigint not null check (amount > 0),
    primary key (entry_id, account_code)
);

-- Checked at commit, once all the lines of the entry are in.
create function require_balanced_entry() returns trigger language plpgsql as $$
declare
    debits  bigint;
    credits bigint;
begin
    select coalesce(sum(amount) filter (where side = 'DEBIT'), 0),
           coalesce(sum(amount) filter (where side = 'CREDIT'), 0)
      into debits, credits
      from ledger_lines where entry_id = new.entry_id;

    if debits = 0 or debits <> credits then
        raise exception 'ledger entry % is not balanced: debits %, credits %', new.entry_id, debits, credits;
    end if;
    return null;
end $$;

create constraint trigger ledger_entry_balanced after insert on ledger_entries
    deferrable initially deferred for each row execute function require_balanced_entry();
create constraint trigger ledger_line_balanced after insert on ledger_lines
    deferrable initially deferred for each row execute function require_balanced_entry();

-- History is corrected with a new entry, never by editing an old one.
create function reject_ledger_change() returns trigger language plpgsql as $$
begin
    raise exception 'the ledger is append-only';
end $$;

create trigger ledger_entries_append_only before update or delete on ledger_entries
    for each row execute function reject_ledger_change();
create trigger ledger_lines_append_only before update or delete on ledger_lines
    for each row execute function reject_ledger_change();
