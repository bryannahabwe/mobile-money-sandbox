-- One report per statement day. Running a day again replaces its report.
create table reconciliations (
    statement_date   date        primary key,
    ran_at           timestamptz not null,
    statement_lines  int         not null,
    matched          int         not null,
    settled_late     int         not null
);

create table reconciliation_mismatches (
    statement_date  date   not null references reconciliations,
    payment_id      text   not null,
    kind            text   not null,
    provider_amount bigint,
    our_amount      bigint,
    primary key (statement_date, payment_id)
);
