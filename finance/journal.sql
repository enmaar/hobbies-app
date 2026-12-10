-- P4-09b: the durable financial journal (D131-D138, design master-kit/reports/P4-09a_design.md).
-- One append-only, hash-chained ledger is the only state. Everything else (attempt, intent, approval and account
-- state, balances) is a VIEW derived from it, so there is nothing that can drift ("caches" of D136 with zero drift).
-- Every write takes the single journal lock first (D134), runs only at READ COMMITTED, and goes through a
-- SECURITY DEFINER function owned by the no-login role fin_owner. Login roles get EXECUTE on their own functions only.
-- Amounts: whole euro cents, gross. Money arithmetic: exact numeric, rounded up once.
-- Installed by finance/install.mjs (never by hand); test mode is fixed at install time and can never be switched on later.

create schema fin authorization fin_owner;
set role fin_owner;
set search_path = fin, pg_catalog;

-- ---------------------------------------------------------------------------------------------------------------------
-- Tables (only fin_owner can touch them).

create table fin.config (
  id smallint primary key check (id = 1),
  test_mode boolean not null,
  lease_seconds integer not null default 120,         -- reservation lease (design §5 step 1)
  sending_hold_seconds integer not null default 600,  -- SENDING older than this -> HELD (design §5)
  fx_max_age_days integer not null default 4          -- ECB rate older than this is refused (D134)
);

create table fin.head (
  id smallint primary key check (id = 1),
  seq bigint not null,
  hash text not null,
  importing boolean not null default false
);

create table fin.ledger (
  seq bigint primary key,
  type text not null check (type in (
    'GENESIS','APPROVE','REVOKE','TRANSFER','RAISE','OPERATIONAL_START','MONTH_OPEN','FREEZE','UNFREEZE',
    'INTENT','INTENT_STATUS','RESERVE','MARK_SENDING','RECEIVED','LATE_ANSWER','HOLD','RELEASE','SETTLE','DISPOSE',
    'ADJUST','UNMATCHED_CHARGE','RECON_OPEN','RECON','RESOLVE','CONTRADICTION')),
  account text,
  approval text,
  intent text,
  attempt text,
  recon text,
  amount bigint not null default 0,
  win text,                                   -- money window: 'INITIAL' or a Brussels month 'yyyy-mm'
  actor text not null,
  at timestamptz not null,
  payload jsonb not null default '{}'::jsonb,
  prev_hash text not null,
  hash text not null
);
-- Duplicate protection lives in the chain itself (precondition 2: rebuildable from the ledger).
create unique index ledger_one_intent_per_key on fin.ledger ((payload->>'logical_key')) where type = 'INTENT';
create unique index ledger_one_answer_per_request on fin.ledger ((payload->>'provider_account'), (payload->>'provider_request_id')) where type = 'RECEIVED';
create unique index ledger_one_late_answer on fin.ledger (attempt) where type = 'LATE_ANSWER';
create unique index ledger_one_idem_key on fin.ledger ((payload->>'idem_key')) where type = 'MARK_SENDING';
-- Every provider invoice/usage line is booked exactly once (provider account + the provider's own line reference).
create unique index ledger_one_booking_per_line on fin.ledger ((payload->>'provider_account'), (payload->>'line_ref'))
  where type in ('SETTLE', 'ADJUST', 'UNMATCHED_CHARGE') and payload ? 'line_ref';
create index ledger_attempt on fin.ledger (attempt) where attempt is not null;
create index ledger_intent on fin.ledger (intent) where intent is not null;
create index ledger_type on fin.ledger (type);

-- Diagnostics that move no money (refused callbacks, refusals). Not chained, never read for a money decision.
create table fin.event_log (
  id bigserial primary key,
  at timestamptz not null default clock_timestamp(),
  kind text not null,
  detail jsonb not null default '{}'::jsonb
);

-- ---------------------------------------------------------------------------------------------------------------------
-- Clock, windows, hashing.

create function fin._now() returns timestamptz language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
declare o text;
begin
  -- Test mode only (fixed at install): a per-session clock offset, so tests can cross a Brussels midnight or a
  -- daylight-saving day with a real lock wait. On a real install this setting is ignored.
  if (select test_mode from fin.config where id = 1) then
    o := current_setting('fin.clock_offset', true);
    if o is not null and o <> '' then return clock_timestamp() + o::interval; end if;
  end if;
  return clock_timestamp();
end $$;

create function fin.brussels_month(ts timestamptz) returns text language sql immutable as $$
  select to_char(ts at time zone 'Europe/Brussels', 'YYYY-MM')
$$;

-- Unambiguous canonical form (review round 1): a JSON array where every field keeps its place and NULL stays null
-- (never ''), so no value can be moved across a field border or turned from NULL into '' without changing the hash.
create function fin.canon(l fin.ledger) returns text language sql immutable as $$
  select jsonb_build_array(l.seq::text, l.type, l.account, l.approval, l.intent, l.attempt, l.recon, l.amount::text, l.win,
    l.actor, to_char(l.at at time zone 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'), l.payload, l.prev_hash)::text
$$;

create function fin.entry_hash(l fin.ledger) returns text language sql immutable as $$
  select encode(sha256(convert_to(fin.canon(l), 'UTF8')), 'hex')
$$;

-- 32 hex digits from two random UUIDs (244 random bits) through SHA-256: no fixed version digits.
create function fin._mint(kind text) returns text language sql volatile as $$
  select kind || '_' || substr(encode(sha256(convert_to(gen_random_uuid()::text || gen_random_uuid()::text, 'UTF8')), 'hex'), 1, 32)
$$;

-- ---------------------------------------------------------------------------------------------------------------------
-- The one lock (D134). Every write function calls this first.

create function fin._lock() returns void language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
declare h fin.head; last fin.ledger;
begin
  if current_setting('transaction_isolation') <> 'read committed' then
    raise exception 'fin: journal writes run only at READ COMMITTED (found %)', current_setting('transaction_isolation')
      using errcode = 'P0001';
  end if;
  select * into h from fin.head where id = 1 for update;
  if not found then raise exception 'fin: journal not installed'; end if;
  -- Fail closed on a broken chain tip (the full check is fin.verify_chain, run by the gateway at start).
  if h.seq > 0 and not h.importing then
    select * into last from fin.ledger where seq = h.seq;
    if not found or last.hash <> h.hash or fin.entry_hash(last) <> last.hash then
      raise exception 'fin: hash chain broken at the head (seq %); nothing is written or sent', h.seq;
    end if;
  end if;
end $$;

-- Ledger guard: every insert must sit exactly on the head, and its hash is computed here.
create function fin._ledger_insert() returns trigger language plpgsql security definer set search_path = fin, pg_catalog as $$
declare h fin.head;
begin
  select * into h from fin.head where id = 1 for update;
  if NEW.seq is distinct from h.seq + 1 then
    raise exception 'fin: ledger row % is not at head + 1 (%)', NEW.seq, h.seq + 1;
  end if;
  if NEW.prev_hash is distinct from h.hash then
    raise exception 'fin: ledger row % does not chain to the head hash', NEW.seq;
  end if;
  if h.importing then
    -- Recovery import: keep the exported time and actor, and the exported hash must be the computed one.
    if NEW.hash is distinct from fin.entry_hash(NEW) then
      raise exception 'fin: imported row % has a wrong hash', NEW.seq;
    end if;
  else
    NEW.at := fin._now();
    NEW.actor := session_user;
    NEW.hash := fin.entry_hash(NEW);
  end if;
  update fin.head set seq = NEW.seq, hash = NEW.hash where id = 1;
  return NEW;
end $$;
create trigger ledger_insert before insert on fin.ledger for each row execute function fin._ledger_insert();

create function fin._refuse_change() returns trigger language plpgsql as $$
begin
  raise exception 'fin: % on % is not allowed (append-only)', TG_OP, TG_TABLE_NAME;
end $$;
create trigger ledger_no_update before update or delete on fin.ledger for each row execute function fin._refuse_change();
create trigger ledger_no_truncate before truncate on fin.ledger for each statement execute function fin._refuse_change();
create trigger head_no_delete before delete on fin.head for each row execute function fin._refuse_change();
create trigger head_no_truncate before truncate on fin.head for each statement execute function fin._refuse_change();

create function fin._config_guard() returns trigger language plpgsql as $$
begin
  if TG_OP = 'DELETE' or NEW.test_mode is distinct from OLD.test_mode then
    raise exception 'fin: test mode is fixed at install';
  end if;
  if not OLD.test_mode and (NEW.lease_seconds, NEW.sending_hold_seconds, NEW.fx_max_age_days)
       is distinct from (OLD.lease_seconds, OLD.sending_hold_seconds, OLD.fx_max_age_days) then
    raise exception 'fin: timings are fixed on a real journal';
  end if;
  return NEW;
end $$;
create trigger config_guard before update or delete on fin.config for each row execute function fin._config_guard();
create trigger config_no_truncate before truncate on fin.config for each statement execute function fin._refuse_change();

-- Append one event. Caller already holds the lock.
create function fin._append(p_type text, p_account text, p_approval text, p_intent text, p_attempt text, p_recon text,
                            p_amount bigint, p_win text, p_payload jsonb) returns bigint
language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
declare h fin.head;
begin
  select * into h from fin.head where id = 1 for update;
  insert into fin.ledger (seq, type, account, approval, intent, attempt, recon, amount, win, actor, at, payload, prev_hash, hash)
  values (h.seq + 1, p_type, p_account, p_approval, p_intent, p_attempt, p_recon, coalesce(p_amount, 0), p_win,
          session_user, clock_timestamp(), coalesce(p_payload, '{}'::jsonb), h.hash, '');
  return h.seq + 1;
end $$;

-- ---------------------------------------------------------------------------------------------------------------------
-- Derived state (views over the ledger only).

create view fin.v_attempt as
with ev as (
  select l.*, row_number() over (partition by l.attempt order by l.seq desc) as rn
  from fin.ledger l
  where l.attempt is not null and l.type in ('RESERVE','MARK_SENDING','RECEIVED','HOLD','RELEASE','SETTLE','DISPOSE')
)
select r.attempt as id, r.intent, r.account, r.win, r.approval,
       (r.payload->>'n')::int as n,
       r.amount as worst_cents,
       r.payload->>'lease_owner' as lease_owner,
       (r.payload->>'lease_until')::timestamptz as lease_until,
       r.at as reserved_at,
       case last.type when 'RESERVE' then 'RESERVED' when 'MARK_SENDING' then 'SENDING' when 'RECEIVED' then 'RECEIVED'
                      when 'HOLD' then 'HELD' when 'RELEASE' then 'RELEASED' when 'SETTLE' then 'SETTLED'
                      when 'DISPOSE' then 'DISPOSED' end as state,
       ms.at as sending_at, r.payload->>'idem_key' as idem_key,
       rc.payload->>'provider_request_id' as provider_request_id, rc.payload->'usage' as usage,
       rc.payload->>'output_sha256' as output_sha256,
       h.amount as held_cents,
       la.payload as late_answer
from fin.ledger r
join ev last on last.attempt = r.attempt and last.rn = 1
left join fin.ledger ms on ms.attempt = r.attempt and ms.type = 'MARK_SENDING'
left join fin.ledger rc on rc.attempt = r.attempt and rc.type = 'RECEIVED'
left join fin.ledger h on h.attempt = r.attempt and h.type = 'HOLD'
left join fin.ledger la on la.attempt = r.attempt and la.type = 'LATE_ANSWER'
where r.type = 'RESERVE';

create view fin.v_intent as
select i.intent as id, i.payload->>'logical_key' as logical_key, i.account, i.approval,
       i.payload->>'category' as category, i.payload->>'provider_account' as provider_account, i.payload->>'model' as model,
       i.payload->>'quote_version' as quote_version, (i.payload->>'quote_date')::date as quote_date,
       i.payload->'dims' as dims, (i.payload->>'fee')::numeric as fee,
       (i.payload->>'fx_rate')::numeric as fx_rate, (i.payload->>'fx_date')::date as fx_date,
       i.amount as worst_cents, i.payload->>'privacy_class' as privacy_class,
       i.payload->>'entitlement_ref' as entitlement_ref, i.at as created_at,
       coalesce((select s.payload->>'status' from fin.ledger s where s.type = 'INTENT_STATUS' and s.intent = i.intent
                 order by s.seq desc limit 1), 'ACTIVE') as status
from fin.ledger i where i.type = 'INTENT';

create view fin.v_approval as
select a.approval as id, a.account, a.amount as amount_cents,
       a.payload->>'provider_account' as provider_account, a.payload->>'model' as model,
       array(select jsonb_array_elements_text(a.payload->'categories')) as categories,
       (a.payload->>'max_request_cents')::bigint as max_request_cents, (a.payload->>'max_requests')::int as max_requests,
       (a.payload->>'max_attempts')::int as max_attempts,
       (a.payload->>'valid_from')::timestamptz as valid_from, (a.payload->>'valid_until')::timestamptz as valid_until,
       coalesce((a.payload->>'standing')::boolean, false) as standing,
       a.payload->>'owner_words' as owner_words, a.payload->>'source' as source,
       exists (select 1 from fin.ledger r where r.type = 'REVOKE' and r.approval = a.approval) as revoked
from fin.ledger a where a.type = 'APPROVE';

-- The gateway's view of approvals: limits only, never the owner's own words or their source (external review closeout).
create view fin.v_approval_limits as
select id, account, amount_cents, provider_account, model, categories, max_request_cents, max_requests, max_attempts,
       valid_from, valid_until, standing, revoked
from fin.v_approval;

-- Per attempt: what it still holds as a reservation, as a hold, and what it has spent.
-- A pending (not yet final) invoice line counts at once: an attempt in flight or held never counts less than the
-- charges its pending lines already show (verification round 2: a pending overcharge is counted and freezes).
create view fin.v_money as
select a.id as attempt, a.intent, a.account, a.win, a.approval,
       case when a.state in ('RESERVED','SENDING','RECEIVED') then greatest(a.worst_cents, p.pending) else 0 end as reserved_cents,
       case when a.state = 'HELD' then greatest(a.held_cents, p.pending) else 0 end as held_cents,
       coalesce((select sum(l.amount) from fin.ledger l where l.attempt = a.id and l.type in ('SETTLE','DISPOSE','ADJUST')), 0) as spent_cents
from fin.v_attempt a
cross join lateral (select coalesce(sum(greatest((l.payload->>'line_gross_cents')::bigint, 0)), 0) as pending
                    from fin.ledger l where l.attempt = a.id and l.type = 'ADJUST'
                      and coalesce((l.payload->>'pending')::boolean, false)) p;

create function fin.ceiling_of(p_account text) returns bigint language sql stable security definer set search_path = fin, pg_catalog as $$
  select case
    when p_account like 'OPERATIONAL/%' then
      (select l.amount from fin.ledger l where l.account = p_account and l.type in ('MONTH_OPEN','RAISE') order by l.seq desc limit 1)
    else
      (select l.amount from fin.ledger l where l.account = p_account and l.type = 'GENESIS' order by l.seq limit 1)
      + coalesce((select sum(l.amount) from fin.ledger l where l.type = 'TRANSFER' and l.account = p_account), 0)
      - coalesce((select sum(l.amount) from fin.ledger l where l.type = 'TRANSFER' and l.payload->>'from' = p_account), 0)
  end
$$;

-- Spent + reserved + held for an account and everything under it ('INITIAL' covers 'INITIAL/LAB' etc.).
create function fin.committed_of(p_account text) returns bigint language sql stable security definer set search_path = fin, pg_catalog as $$
  select coalesce((select sum(m.reserved_cents + m.held_cents + m.spent_cents) from fin.v_money m
                   where m.account = p_account or m.account like p_account || '/%'), 0)
       + coalesce((select sum(l.amount) from fin.ledger l
                   where l.type in ('ADJUST','UNMATCHED_CHARGE') and l.attempt is null
                     and (l.account = p_account or l.account like p_account || '/%')), 0)
       -- A resolved unidentified charge MOVES from the account it was booked on to its approval's account: counted once.
       + coalesce((select sum(l.amount) from fin.ledger l where l.type = 'RESOLVE'
                     and (l.account = p_account or l.account like p_account || '/%')), 0)
       - coalesce((select sum(l.amount) from fin.ledger l where l.type = 'RESOLVE'
                     and (l.payload->>'from_account' = p_account or l.payload->>'from_account' like p_account || '/%')), 0)
$$;

-- Reconciliation runs opened (RECON_OPEN, committed on its own) and never closed or aborted (RECON).
create function fin.open_recon_runs() returns int language sql stable security definer set search_path = fin, pg_catalog as $$
  select count(*)::int from fin.ledger o
  where o.type = 'RECON_OPEN' and not exists (select 1 from fin.ledger c where c.type = 'RECON' and c.recon = o.recon)
$$;

-- A worker's lease secret is never stored or shown: only its hash (review round 1 of the closeout: a second gateway
-- session that reads lease_owner from v_attempt can't act for the worker that reserved the attempt).
create function fin._lease(p_secret text) returns text language sql immutable as $$
  select encode(sha256(convert_to('fin-lease#' || coalesce(p_secret, ''), 'UTF8')), 'hex')
$$;

-- Idempotency key of one attempt number of a logical job (deterministic: also after a recovery rebuilt the intent).
create function fin._idem(p_logical_key text, p_n int) returns text language sql immutable as $$
  select 'idem_' || substr(encode(sha256(convert_to(p_logical_key || '#attempt' || p_n, 'UTF8')), 'hex'), 1, 32)
$$;

-- A run is bound to the database session that opened it: recon_open keeps a random token in that session only
-- (a session setting) and chains only its hash. Once that session is gone, no other session can continue or close the
-- run: only the owner ends it (fin.recon_abort).
create function fin._run_token_hash() returns text language sql stable as $$
  select case when coalesce(current_setting('fin.recon_token', true), '') = '' then null
              else fin._lease(current_setting('fin.recon_token', true)) end
$$;

create function fin.margin_of(p_ceiling bigint) returns bigint language sql immutable as $$
  select greatest(100::bigint, ceil(p_ceiling * 0.05)::bigint)
$$;

-- Frozen: the journal (FREEZE with no account) or the account or any ancestor, by its last FREEZE/UNFREEZE.
create function fin.frozen_of(p_account text) returns boolean language sql stable security definer set search_path = fin, pg_catalog as $$
  select fin.open_recon_runs() > 0 or exists (
    select 1 from (
      select distinct on (coalesce(l.account, '')) l.type
      from fin.ledger l
      where l.type in ('FREEZE','UNFREEZE')
        and (l.account is null or l.account = p_account or p_account like l.account || '/%')
      order by coalesce(l.account, ''), l.seq desc
    ) x where x.type = 'FREEZE')
$$;

create view fin.v_balance as
select acc as account, fin.ceiling_of(acc) as ceiling_cents, fin.committed_of(acc) as committed_cents,
       coalesce((select sum(m.reserved_cents) from fin.v_money m where m.account = acc or m.account like acc || '/%'), 0) as reserved_cents,
       coalesce((select sum(m.held_cents) from fin.v_money m where m.account = acc or m.account like acc || '/%'), 0) as held_cents,
       fin.frozen_of(acc) as frozen
from (select distinct l.account as acc from fin.ledger l where l.type in ('GENESIS','MONTH_OPEN')) a;

-- ---------------------------------------------------------------------------------------------------------------------
-- Money arithmetic (D134). dims: [{"name":..,"price":"0.04","max":"1"}], prices in provider currency per unit,
-- fx = provider currency per 1 EUR (ECB). Worst case in cents, rounded up once at the end.

create function fin.worst_case(p_dims jsonb, p_fee numeric, p_fx numeric) returns bigint
language plpgsql immutable set search_path = fin, pg_catalog as $$
declare d jsonb; total numeric := 0; price numeric; mx numeric;
begin
  if p_fx is null or p_fx <= 0 then raise exception 'fin: no usable exchange rate'; end if;
  if p_dims is null or jsonb_typeof(p_dims) <> 'array' or jsonb_array_length(p_dims) = 0 then
    raise exception 'fin: no billable dimensions declared';
  end if;
  for d in select * from jsonb_array_elements(p_dims) loop
    if d->>'price' is null then raise exception 'fin: unpriced billable dimension %', coalesce(d->>'name', '?'); end if;
    if d->>'max' is null then raise exception 'fin: unbounded billable dimension %', coalesce(d->>'name', '?'); end if;
    price := (d->>'price')::numeric; mx := (d->>'max')::numeric;
    if price < 0 or mx < 0 then raise exception 'fin: negative price or maximum in %', coalesce(d->>'name', '?'); end if;
    total := total + price * mx;
  end loop;
  if coalesce(p_fee, 0) < 0 then raise exception 'fin: negative per-request fee'; end if;
  -- Sanity band for the ECB rate (provider currency per 1 EUR): USD/GBP/CHF-class currencies. Anything else needs an
  -- owner-approved change here, never a silent tiny worst case.
  if p_fx < 0.2 or p_fx > 5 then raise exception 'fin: exchange rate % is outside the sane band 0.2-5', p_fx; end if;
  total := total + coalesce(p_fee, 0);
  -- Multiply first, divide last: one exact division, then one rounding up.
  return ceil(total * 1.05 * 1.21 * 100 / p_fx)::bigint;
end $$;

-- Real gross of an answer from its usage cost (provider currency): VAT added, no safety margin. Reconciliation corrects it.
create function fin.gross_from_cost(p_cost numeric, p_fx numeric) returns bigint language sql immutable as $$
  select ceil(p_cost * 1.21 * 100 / p_fx)::bigint
$$;

-- ---------------------------------------------------------------------------------------------------------------------
-- Internal checks.

create function fin._log(p_kind text, p_detail jsonb) returns void language sql volatile security definer set search_path = fin, pg_catalog as $$
  insert into fin.event_log (kind, detail) values (p_kind, p_detail)
$$;

create function fin._freeze(p_account text, p_reason text) returns void language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
begin
  perform fin._append('FREEZE', p_account, null, null, null, null, 0, null, jsonb_build_object('reason', p_reason));
end $$;

create function fin._known_account(p_account text) returns boolean language sql immutable as $$
  select p_account in ('INITIAL', 'INITIAL/LAB', 'INITIAL/CREATION', 'OPERATIONAL') or p_account ~ '^OPERATIONAL/[0-9]{4}-(0[1-9]|1[0-2])$'
$$;

create function fin.is_test_mode() returns boolean language sql stable security definer set search_path = fin, pg_catalog as $$
  select test_mode from fin.config where id = 1
$$;

create function fin._fx_ok(p_fx_date date) returns boolean language sql volatile security definer set search_path = fin, pg_catalog as $$
  select p_fx_date is not null
     and p_fx_date >= ((fin._now() at time zone 'Europe/Brussels')::date - (select fx_max_age_days from fin.config where id = 1))
     and p_fx_date <= (fin._now() at time zone 'Europe/Brussels')::date
$$;

-- ---------------------------------------------------------------------------------------------------------------------
-- Owner admin (fin_owner_admin, GitHub environment lab-admin).

create function fin.genesis() returns void language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
begin
  perform fin._lock();
  if exists (select 1 from fin.ledger where type = 'GENESIS') then raise exception 'fin: genesis already written'; end if;
  perform fin._append('GENESIS', 'INITIAL', null, null, null, null, 14000, 'INITIAL', '{"source":"BUD-01 / D132"}');
  perform fin._append('GENESIS', 'INITIAL/LAB', null, null, null, null, 4000, 'INITIAL', '{"source":"BUD-01 / D132"}');
  perform fin._append('GENESIS', 'INITIAL/CREATION', null, null, null, null, 10000, 'INITIAL', '{"source":"BUD-01 / D132"}');
end $$;

create function fin.approve(p_account text, p_amount bigint, p_provider_account text, p_model text, p_categories text[],
                            p_max_request_cents bigint, p_max_requests int, p_max_attempts int,
                            p_valid_from timestamptz, p_valid_until timestamptz, p_owner_words text, p_source text,
                            p_standing boolean default false) returns text
language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
declare id text := fin._mint('apr'); avail bigint; c bigint;
begin
  perform fin._lock();
  if p_owner_words is null or length(trim(p_owner_words)) = 0 or p_source is null then
    raise exception 'fin: an approval needs the owner''s exact words and their source';
  end if;
  if p_amount is null or p_max_request_cents is null or p_max_requests is null or p_max_attempts is null
     or p_valid_from is null or p_valid_until is null then
    raise exception 'fin: every approval limit and both validity times must be given';
  end if;
  if p_amount <= 0 or p_max_request_cents <= 0 or p_max_requests <= 0 or p_max_attempts <= 0 then
    raise exception 'fin: approval amounts and limits must be positive';
  end if;
  if p_max_request_cents > p_amount then raise exception 'fin: per-request maximum above the approval amount'; end if;
  if p_max_attempts > 10 then raise exception 'fin: at most 10 attempts per request'; end if;
  if p_categories is null or cardinality(p_categories) = 0 or array_position(p_categories, null) is not null then
    raise exception 'fin: an approval needs at least one category';
  end if;
  if p_provider_account is null or p_model is null then raise exception 'fin: an approval names one provider account and model'; end if;
  if p_valid_until <= p_valid_from then raise exception 'fin: approval expires before it starts'; end if;
  if p_account in ('INITIAL/LAB', 'INITIAL/CREATION') then
    if p_standing then raise exception 'fin: a standing monthly approval belongs to OPERATIONAL'; end if;
    if exists (select 1 from fin.ledger where type = 'OPERATIONAL_START') then
      raise exception 'fin: the creation phase has ended (operational transition): no new INITIAL approvals';
    end if;
    c := fin.ceiling_of(p_account);
    avail := c - fin.committed_of(p_account) - fin.margin_of(c);
    if p_amount > avail then raise exception 'fin: approval % exceeds what is left in % (%)', p_amount, p_account, avail; end if;
  elsif p_account = 'OPERATIONAL' then
    if not exists (select 1 from fin.ledger where type = 'OPERATIONAL_START') then
      raise exception 'fin: no operational approval before the owner''s operational transition';
    end if;
    if p_amount > 2000 then raise exception 'fin: a month can never exceed 20.00 EUR'; end if;
  else
    raise exception 'fin: unknown account %', p_account;
  end if;
  perform fin._append('APPROVE', p_account, id, null, null, null, p_amount, null, jsonb_build_object(
    'provider_account', p_provider_account, 'model', p_model, 'categories', to_jsonb(p_categories),
    'max_request_cents', p_max_request_cents, 'max_requests', p_max_requests, 'max_attempts', p_max_attempts,
    'valid_from', p_valid_from, 'valid_until', p_valid_until, 'standing', p_standing,
    'owner_words', p_owner_words, 'source', p_source));
  return id;
end $$;

create function fin.revoke(p_approval text, p_reason text) returns void language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
begin
  perform fin._lock();
  if not exists (select 1 from fin.v_approval where id = p_approval and not revoked) then
    raise exception 'fin: no live approval %', p_approval;
  end if;
  perform fin._append('REVOKE', (select account from fin.v_approval where id = p_approval), p_approval, null, null, null, 0, null,
                      jsonb_build_object('reason', p_reason));
end $$;

create function fin.transfer(p_from text, p_to text, p_amount bigint, p_owner_words text) returns void
language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
begin
  perform fin._lock();
  if not ((p_from = 'INITIAL/LAB' and p_to = 'INITIAL/CREATION') or (p_from = 'INITIAL/CREATION' and p_to = 'INITIAL/LAB')) then
    raise exception 'fin: transfers only between INITIAL/LAB and INITIAL/CREATION';
  end if;
  if p_amount is null or p_amount <= 0 then raise exception 'fin: transfer must be positive'; end if;
  if exists (select 1 from fin.ledger where type = 'OPERATIONAL_START') then
    raise exception 'fin: the creation phase has ended (operational transition): no transfers';
  end if;
  if fin.ceiling_of(p_from) - p_amount < fin.committed_of(p_from) then
    raise exception 'fin: transfer would put % below what is already spent, reserved or held', p_from;
  end if;
  perform fin._append('TRANSFER', p_to, null, null, null, null, p_amount, 'INITIAL',
                      jsonb_build_object('from', p_from, 'owner_words', p_owner_words));
  if fin.ceiling_of('INITIAL/LAB') + fin.ceiling_of('INITIAL/CREATION') > fin.ceiling_of('INITIAL') then
    raise exception 'fin: LAB + CREATION would exceed INITIAL';
  end if;
end $$;

create function fin.operational_start(p_owner_words text) returns void language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
begin
  perform fin._lock();
  if exists (select 1 from fin.ledger where type = 'OPERATIONAL_START') then raise exception 'fin: already operational'; end if;
  if p_owner_words is null or length(trim(p_owner_words)) = 0 then raise exception 'fin: needs the owner''s words'; end if;
  -- Open reservations and holds stay in the window they were approved in (C02): nothing is moved.
  perform fin._append('OPERATIONAL_START', null, null, null, null, null, 0, null, jsonb_build_object('owner_words', p_owner_words));
end $$;

create function fin._month_open(p_win text) returns void language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
begin
  if not exists (select 1 from fin.ledger where type = 'MONTH_OPEN' and account = 'OPERATIONAL/' || p_win) then
    perform fin._append('MONTH_OPEN', 'OPERATIONAL/' || p_win, null, null, null, null, 1000, p_win, '{"source":"D132 standing 10.00 EUR"}');
  end if;
end $$;

-- A raise sets the month's NEW TOTAL (15.00 means 15.00), at most 20.00, never below what is committed.
create function fin.raise_month(p_win text, p_new_total bigint, p_owner_words text) returns void
language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
begin
  perform fin._lock();
  if not exists (select 1 from fin.ledger where type = 'OPERATIONAL_START') then raise exception 'fin: not operational yet'; end if;
  if p_win !~ '^\d{4}-\d{2}$' then raise exception 'fin: month must be yyyy-mm'; end if;
  if p_new_total is null or p_new_total > 2000 then raise exception 'fin: a month can never exceed 20.00 EUR'; end if;
  perform fin._month_open(p_win);
  if p_new_total < fin.committed_of('OPERATIONAL/' || p_win) then
    raise exception 'fin: new total is below what is already spent, reserved or held';
  end if;
  perform fin._append('RAISE', 'OPERATIONAL/' || p_win, null, null, null, null, p_new_total, p_win,
                      jsonb_build_object('owner_words', p_owner_words));
end $$;

create function fin.unfreeze(p_account text, p_owner_words text) returns void language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
begin
  perform fin._lock();
  if p_account is not null and not fin._known_account(p_account) then raise exception 'fin: unknown account %', p_account; end if;
  if p_owner_words is null or length(trim(p_owner_words)) = 0 then raise exception 'fin: only the owner unfreezes, with their words'; end if;
  if p_account is null and fin.open_recon_runs() > 0 then
    raise exception 'fin: a reconciliation run is still open; close it or abort it first (fin.recon_abort)';
  end if;
  if p_account is null and fin._recovery_pending() then
    raise exception 'fin: after a recovery, a reconciliation run covering the provider''s usage up to the import must be closed first';
  end if;
  perform fin._append('UNFREEZE', p_account, null, null, null, null, 0, null, jsonb_build_object('owner_words', p_owner_words));
end $$;

-- A recovery (finish_import) is pending until a reconciliation run closes after it, with covers_until at or after the
-- import time (the provider's usage since the export has been booked: post-export liabilities).
create function fin._recovery_pending() returns boolean language sql stable security definer set search_path = fin, pg_catalog as $$
  select exists (
    select 1 from fin.ledger f
    where f.type = 'FREEZE' and f.account is null and (f.payload->>'recovery')::boolean
      and not exists (select 1 from fin.ledger u where u.type = 'UNFREEZE' and u.account is null and u.seq > f.seq)
      and not exists (select 1 from fin.ledger c where c.type = 'RECON' and c.seq > f.seq
                        and c.payload->>'result' <> 'aborted'
                        and (c.payload->'totals'->>'covers_until')::timestamptz >= f.at))
$$;

-- Owner disposition of a HELD attempt: an EXPLICIT amount (0 included) and a reason; above the worst case freezes.
create function fin.dispose(p_attempt text, p_amount bigint, p_reason text) returns void
language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
declare a fin.v_attempt;
begin
  perform fin._lock();
  select * into a from fin.v_attempt where id = p_attempt;
  if not found or a.state <> 'HELD' then raise exception 'fin: only a HELD attempt can be disposed'; end if;
  if p_amount is null or p_amount < 0 or p_reason is null or length(trim(p_reason)) = 0 then
    raise exception 'fin: disposal needs an explicit amount (0 or more, never left out) and a reason';
  end if;
  -- Never below what pending invoice lines already charge; a final line later makes the invoice authoritative.
  perform fin._append('DISPOSE', a.account, a.approval, a.intent, a.id, null, greatest(p_amount, fin._pending_cents(a.id)), a.win,
                      jsonb_build_object('reason', p_reason, 'held_cents', a.held_cents, 'requested_cents', p_amount,
                                         'pending_line_cents', fin._pending_cents(a.id),
                                         'disposed_cents', greatest(p_amount, fin._pending_cents(a.id))));
  p_amount := greatest(p_amount, fin._pending_cents(a.id));
  if p_amount > a.worst_cents then perform fin._freeze(null, 'disposal above the worst case on ' || a.id); end if;
end $$;

-- ---------------------------------------------------------------------------------------------------------------------
-- Gateway (fin_gateway, GitHub environment lab-send).

create function fin.create_intent(p_logical_key text, p_approval text, p_category text, p_provider_account text, p_model text,
                                  p_quote_version text, p_quote_date date, p_dims jsonb, p_fee numeric,
                                  p_fx_rate numeric, p_fx_date date, p_privacy_class text, p_entitlement_ref text default null)
returns text language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
declare id text := fin._mint('fint'); ap fin.v_approval; worst bigint;
begin
  perform fin._lock();
  if p_logical_key is null or p_logical_key !~ '^[a-z0-9_:/.-]+#[0-9]+$' then
    raise exception 'fin: logical key must be <category:target:profile>#<ordinal>';
  end if;
  if exists (select 1 from fin.ledger where type = 'INTENT' and payload->>'logical_key' = p_logical_key) then
    raise exception 'fin: duplicate logical key % (refused; a deliberate redo needs the next ordinal)', p_logical_key
      using errcode = '23505';
  end if;
  select * into ap from fin.v_approval where v_approval.id = p_approval;
  if not found then raise exception 'fin: unknown approval'; end if;
  if ap.provider_account is distinct from p_provider_account or ap.model is distinct from p_model then
    raise exception 'fin: provider account or model is outside the approval (a provider switch needs a new approval)';
  end if;
  if not (p_category = any (ap.categories)) then raise exception 'fin: category % is outside the approval', p_category; end if;
  if not fin._fx_ok(p_fx_date) then raise exception 'fin: exchange rate is missing or too old'; end if;
  worst := fin.worst_case(p_dims, p_fee, p_fx_rate);
  perform fin._append('INTENT', ap.account, p_approval, id, null, null, worst, null, jsonb_build_object(
    'logical_key', p_logical_key, 'category', p_category, 'provider_account', p_provider_account, 'model', p_model,
    'quote_version', p_quote_version, 'quote_date', p_quote_date, 'dims', p_dims, 'fee', coalesce(p_fee, 0),
    'fx_rate', p_fx_rate, 'fx_date', p_fx_date, 'privacy_class', p_privacy_class, 'entitlement_ref', p_entitlement_ref));
  return id;
end $$;

create function fin.intent_by_key(p_logical_key text) returns jsonb language sql stable security definer set search_path = fin, pg_catalog as $$
  select to_jsonb(i) from fin.v_intent i where i.logical_key = p_logical_key
$$;

-- Read-only receipt a game backup may keep (design §6): never written back, never restores money.
create function fin.receipt(p_intent text) returns jsonb language sql stable security definer set search_path = fin, pg_catalog as $$
  select jsonb_build_object('intent', p_intent, 'spent_cents', coalesce(sum(m.spent_cents), 0),
    'journal_seq', (select max(l.seq) from fin.ledger l where l.intent = p_intent),
    'journal_hash', (select l.hash from fin.ledger l where l.intent = p_intent order by l.seq desc limit 1))
  from fin.v_money m where m.intent = p_intent
$$;

create function fin._set_intent_status(p_intent text, p_status text, p_reason text) returns void
language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
declare cur text;
begin
  select status into cur from fin.v_intent where id = p_intent;
  if cur is distinct from p_status then
    perform fin._append('INTENT_STATUS', (select account from fin.v_intent where id = p_intent), null, p_intent, null, null, 0, null,
                        jsonb_build_object('status', p_status, 'reason', p_reason));
  end if;
end $$;

-- What an approval has used in a money window (standing approvals: per month; others: everything): reserved + held +
-- spent of its attempts, post-export charges booked on it, and unidentified charges the owner resolved onto it; and the
-- number of requests (distinct jobs) behind that. Used by reserve AND again by mark_sending (third verification).
create function fin._approval_usage(p_approval text, p_win text, out used_cents bigint, out requests int)
language plpgsql stable security definer set search_path = fin, pg_catalog as $$
declare ap fin.v_approval;
begin
  select * into ap from fin.v_approval where id = p_approval;
  select count(distinct m.intent), coalesce(sum(m.reserved_cents + m.held_cents + m.spent_cents), 0) into requests, used_cents
    from fin.v_money m where m.approval = ap.id and (not ap.standing or m.win = p_win);
  -- Post-export spending booked by a recovery reconciliation counts against its original approval too.
  used_cents := used_cents + coalesce((select sum(u.amount) from fin.ledger u where u.type = 'UNMATCHED_CHARGE' and u.approval = ap.id
                                         and (not ap.standing or u.win = p_win)), 0);
  -- A recovered job's request is already counted only by an attempt that counts in the SAME window: for a standing
  -- approval that is the same month (an older month's attempt does not cover it); otherwise its lifetime.
  requests := requests + (select count(distinct u.intent) from fin.ledger u where u.type = 'UNMATCHED_CHARGE' and u.approval = ap.id
                            and (not ap.standing or u.win = p_win)
                            and not exists (select 1 from fin.v_money m where m.intent = u.intent and m.approval = ap.id
                                              and (not ap.standing or m.win = p_win)));
  -- An unattributed charge the owner resolved against this approval counts too (money and one request).
  used_cents := used_cents + coalesce((select sum((r.payload->>'charge_cents')::bigint) from fin.ledger r where r.type = 'RESOLVE'
                                         and r.approval = ap.id and (not ap.standing or r.win = p_win)), 0);
  requests := requests + (select count(*) from fin.ledger r where r.type = 'RESOLVE' and r.approval = ap.id
                            and (not ap.standing or r.win = p_win))::int;
end $$;

-- Reserve one attempt's worst case against every cap it touches. Returns {"ok":true,"attempt":..} or
-- {"ok":false,"reason":..}; a budget shortfall marks the intent DEFERRED_BUDGET (it is reused later, same key).
create function fin.reserve(p_intent text, p_worker text) returns jsonb
language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
declare i fin.v_intent; ap fin.v_approval; now_ts timestamptz; v_win text; v_acc text; n int; v_att text; c bigint; v_avail bigint;
        v_used bigint; v_reqs int; v_scope text; v_idem text;
begin
  perform fin._lock();
  if p_worker is null or length(p_worker) < 16 then return '{"ok":false,"reason":"a lease secret of at least 16 characters is required"}'; end if;
  now_ts := fin._now();
  select * into i from fin.v_intent where id = p_intent;
  if not found then return '{"ok":false,"reason":"unknown intent"}'; end if;
  if i.status not in ('ACTIVE', 'DEFERRED_BUDGET') then
    return jsonb_build_object('ok', false, 'reason', 'intent is ' || i.status);
  end if;
  select * into ap from fin.v_approval where id = i.approval;
  if ap.revoked then return '{"ok":false,"reason":"approval revoked"}'; end if;
  if now_ts < ap.valid_from or now_ts >= ap.valid_until then return '{"ok":false,"reason":"approval expired or not yet valid"}'; end if;
  if ap.account <> 'OPERATIONAL' and exists (select 1 from fin.ledger where type = 'OPERATIONAL_START') then
    return '{"ok":false,"reason":"the creation phase has ended (operational transition): INITIAL money takes no new requests"}';
  end if;
  if i.worst_cents > ap.max_request_cents then return '{"ok":false,"reason":"worst case above the approval''s per-request maximum"}'; end if;
  if not fin._fx_ok(i.fx_date) then return '{"ok":false,"reason":"exchange rate too old"}'; end if;
  if exists (select 1 from fin.v_attempt where intent = p_intent and state not in ('RELEASED','SETTLED','DISPOSED')) then
    return '{"ok":false,"reason":"an earlier attempt has not ended in a known state"}';
  end if;
  if exists (select 1 from fin.v_attempt where intent = p_intent and state = 'SETTLED') then
    return '{"ok":false,"reason":"intent already settled"}';
  end if;
  select count(*) into n from fin.v_attempt where intent = p_intent;
  if n >= ap.max_attempts then return '{"ok":false,"reason":"attempt limit reached (only the owner re-queues, next ordinal)"}'; end if;
  -- Same logical job + same attempt number = same idempotency key, also after a recovery rebuilt the intent.
  v_idem := fin._idem(i.logical_key, n + 1);
  -- Any attempt number of this logical job already charged (booked by reconciliation after a recovery): never again.
  -- A provider charge nobody can attribute (no idempotency key) blocks every new send to that provider account until
  -- the owner resolves it (fin.resolve_charge): it may be this very job, already performed.
  if exists (select 1 from fin.ledger r where r.type = 'RESOLVE' and r.payload->>'provider_account' = i.provider_account
               and r.payload->>'logical_key' = i.logical_key) then
    perform fin._set_intent_status(p_intent, 'DONE', 'the owner resolved an unattributed charge as this job');
    return '{"ok":false,"reason":"the owner resolved an earlier charge as this job; never sent again","already_done":true}';
  end if;
  if exists (select 1 from fin.ledger u, generate_series(1, greatest(10, ap.max_attempts)) k   -- every possible attempt number
               where u.type = 'UNMATCHED_CHARGE' and u.payload->>'idem_key' = fin._idem(i.logical_key, k)
                 and u.payload->>'provider_account' = i.provider_account) then
    perform fin._set_intent_status(p_intent, 'DONE', 'performed before a recovery; its charge was booked by reconciliation');
    return '{"ok":false,"reason":"already performed before the recovery (charge booked); never sent again","already_done":true}';
  end if;
  if fin._provider_blocked(i.provider_account) then
    return '{"ok":false,"reason":"an unattributed provider charge needs the owner''s resolution first (fin.resolve_charge)"}';
  end if;

  if ap.account = 'OPERATIONAL' then
    v_win := fin.brussels_month(now_ts);
    v_acc := 'OPERATIONAL/' || v_win;
    perform fin._month_open(v_win);
  else
    v_win := 'INITIAL';
    v_acc := ap.account;
  end if;
  if fin.frozen_of(v_acc) then return '{"ok":false,"reason":"frozen"}'; end if;

  -- Envelope: request count and money (standing approvals count per month window). No second margin.
  select u.used_cents, u.requests into v_used, v_reqs from fin._approval_usage(ap.id, v_win) u;
  -- A new job needs a free request; a retry of a job already counted must not be over the limit either (an attribution
  -- may have used the request up since): it waits instead of burning attempts (third verification, review follow-up).
  if (not exists (select 1 from fin.v_attempt where intent = p_intent and (not ap.standing or v_attempt.win = v_win)) and v_reqs >= ap.max_requests)
     or v_reqs > ap.max_requests then
    perform fin._set_intent_status(p_intent, 'DEFERRED_BUDGET', 'approval request count used up');
    return '{"ok":false,"reason":"approval request count used up","deferred":true}';
  end if;
  if v_used + i.worst_cents > ap.amount_cents then   -- a standing approval: its amount per month window
    perform fin._set_intent_status(p_intent, 'DEFERRED_BUDGET', 'approval amount');
    return '{"ok":false,"reason":"approval amount would be passed","deferred":true}';
  end if;

  -- Every account cap on the way up (LAB or CREATION, then INITIAL; or the month).
  v_scope := v_acc;
  loop
    c := fin.ceiling_of(v_scope);
    if fin.committed_of(v_scope) < 0 then
      perform fin._freeze(null, 'negative committed amount on ' || v_scope);
      return jsonb_build_object('ok', false, 'reason', 'negative committed amount on ' || v_scope || ' (frozen)');
    end if;
    v_avail := c - fin.committed_of(v_scope) - fin.margin_of(c);
    if i.worst_cents > v_avail then
      perform fin._set_intent_status(p_intent, 'DEFERRED_BUDGET', 'cap ' || v_scope);
      return jsonb_build_object('ok', false, 'reason', 'cap ' || v_scope || ' would be passed', 'deferred', true);
    end if;
    exit when position('/' in v_scope) = 0 or v_scope like 'OPERATIONAL/%';
    v_scope := regexp_replace(v_scope, '/[^/]+$', '');
  end loop;

  v_att := fin._mint('fatt');
  perform fin._append('RESERVE', v_acc, ap.id, p_intent, v_att, null, i.worst_cents, v_win, jsonb_build_object(
    'n', n + 1, 'lease_owner', fin._lease(p_worker), 'idem_key', v_idem,
    'lease_until', now_ts + make_interval(secs => (select lease_seconds from fin.config where id = 1))));
  perform fin._set_intent_status(p_intent, 'ACTIVE', 'reserved');
  return jsonb_build_object('ok', true, 'attempt', v_att, 'worst_cents', i.worst_cents, 'n', n + 1, 'idem_key', v_idem);
end $$;

-- Committed BEFORE any network call; the worker may send only if this returns true.
create function fin.mark_sending(p_attempt text, p_worker text, p_provider_account text, p_model text) returns boolean
language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
declare a fin.v_attempt; ap fin.v_approval; now_ts timestamptz; i fin.v_intent;
begin
  perform fin._lock();
  now_ts := fin._now();
  select * into a from fin.v_attempt where id = p_attempt;
  if not found or a.state <> 'RESERVED' or a.lease_owner is distinct from fin._lease(p_worker) or a.lease_until <= now_ts then
    return false;
  end if;
  if a.account <> 'OPERATIONAL' and a.account not like 'OPERATIONAL/%'
     and exists (select 1 from fin.ledger where type = 'OPERATIONAL_START') then
    return false;   -- reserved just before the operational transition: INITIAL money sends nothing after it
  end if;
  select * into ap from fin.v_approval where id = a.approval;
  if ap.revoked or now_ts >= ap.valid_until or fin.frozen_of(a.account) then
    return false;   -- not sent; the sweep releases it after the lease
  end if;
  select * into i from fin.v_intent where id = a.intent;
  -- A reservation made before an unidentified charge arrived sends nothing until the owner resolves it.
  if fin._provider_blocked(i.provider_account) then
    perform fin._log('SEND_REFUSED', jsonb_build_object('attempt', a.id, 'why', 'an unidentified provider charge awaits the owner''s resolution'));
    return false;
  end if;
  -- The owner identified an earlier charge as this very job (or it was ended otherwise): a reservation made before
  -- that never sends.
  if i.status = 'DONE' or exists (select 1 from fin.ledger r where r.type = 'RESOLVE' and r.payload->>'provider_account' = i.provider_account
                                    and r.payload->>'logical_key' = i.logical_key) then
    perform fin._log('SEND_REFUSED', jsonb_build_object('attempt', a.id, 'why', 'this job is already done (resolved by the owner)'));
    return false;
  end if;
  -- The approval's limits again, now: an attribution after this reservation was made (fin.resolve_charge, a
  -- recovered charge) may have used up its money or requests. This reservation is already in the usage (counted
  -- once). Over a limit: never sent; the reservation is released at once and the job waits (DEFERRED_BUDGET).
  declare v_u bigint; v_r int; v_scope text := a.account; v_why text;
  begin
    select u.used_cents, u.requests into v_u, v_r from fin._approval_usage(ap.id, a.win) u;
    if v_u > ap.amount_cents then v_why := 'approval amount would be passed';
    elsif v_r > ap.max_requests then v_why := 'approval request count used up';
    end if;
    while v_why is null loop
      if fin.committed_of(v_scope) > fin.ceiling_of(v_scope) - fin.margin_of(fin.ceiling_of(v_scope)) then
        v_why := 'cap ' || v_scope || ' would be passed';
      end if;
      exit when position('/' in v_scope) = 0 or v_scope like 'OPERATIONAL/%';
      v_scope := regexp_replace(v_scope, '/[^/]+$', '');
    end loop;
    if v_why is not null then
      perform fin._append('RELEASE', a.account, a.approval, a.intent, a.id, null, 0, a.win,
                          jsonb_build_object('reason', 'not sent: ' || v_why || ' (checked again before sending)', 'documented_free_refusal', false));
      perform fin._set_intent_status(a.intent, 'DEFERRED_BUDGET', v_why);
      perform fin._log('SEND_REFUSED', jsonb_build_object('attempt', a.id, 'why', v_why));
      return false;
    end if;
  end;
  if p_provider_account is null or p_model is null
     or p_provider_account is distinct from i.provider_account or p_model is distinct from i.model
     or p_provider_account is distinct from ap.provider_account or p_model is distinct from ap.model then
    perform fin._log('SEND_REFUSED', jsonb_build_object('attempt', a.id, 'why', 'provider account or model differs from the intent/approval'));
    return false;   -- never sent to a provider the owner did not approve
  end if;
  perform fin._append('MARK_SENDING', a.account, a.approval, a.intent, a.id, null, 0, a.win,
                      jsonb_build_object('idem_key', a.idem_key, 'provider_account', p_provider_account, 'model', p_model));
  return true;
end $$;

-- An answer arrived. SENDING -> RECEIVED; after a HOLD it is only stored (LATE_ANSWER), never settles by itself.
-- p_lease: the worker's lease secret. Only an answer recorded with it can settle from its usage numbers; any other
-- (a callback, another session) is kept but holds the attempt at its worst case until reconciliation (closeout r2).
create function fin.record_answer(p_attempt text, p_provider_account text, p_provider_request_id text, p_usage jsonb, p_output_sha256 text,
                                  p_lease text default null)
returns text language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
declare a fin.v_attempt;
begin
  perform fin._lock();
  select * into a from fin.v_attempt where id = p_attempt;
  if not found then raise exception 'fin: unknown attempt'; end if;
  if (select provider_account from fin.v_intent where id = a.intent) is distinct from p_provider_account then
    raise exception 'fin: answer from another provider account';
  end if;
  if a.state = 'SENDING' then
    perform fin._append('RECEIVED', a.account, a.approval, a.intent, a.id, null, 0, a.win, jsonb_build_object(
      'by_lease', coalesce(length(p_lease) >= 16 and fin._lease(p_lease) = a.lease_owner, false),
      'provider_account', p_provider_account, 'provider_request_id', p_provider_request_id, 'usage', p_usage,
      'output_sha256', p_output_sha256));
    return 'RECEIVED';
  elsif a.state = 'HELD' then
    if a.late_answer is null then
      perform fin._append('LATE_ANSWER', a.account, a.approval, a.intent, a.id, null, 0, a.win, jsonb_build_object(
        'provider_account', p_provider_account, 'provider_request_id', p_provider_request_id, 'usage', p_usage,
        'output_sha256', p_output_sha256));
      return 'LATE_ANSWER';
    end if;
    return 'DUPLICATE';
  elsif a.state in ('RECEIVED', 'SETTLED') and a.provider_request_id = p_provider_request_id then
    return 'DUPLICATE';
  elsif a.state = 'SETTLED' and a.provider_request_id is null then
    -- Reconciliation settled it while it was in flight: the answer is kept as a LATE_ANSWER, money unchanged.
    if a.late_answer is null then
      perform fin._append('LATE_ANSWER', a.account, a.approval, a.intent, a.id, null, 0, a.win, jsonb_build_object(
        'provider_account', p_provider_account, 'provider_request_id', p_provider_request_id, 'usage', p_usage,
        'output_sha256', p_output_sha256));
      return 'LATE_ANSWER';
    end if;
    return 'DUPLICATE';
  end if;
  raise exception 'fin: an answer is not expected in state %', a.state;
end $$;

-- Settle a RECEIVED attempt from its stored usage (its own step), or hold it when the usage is missing.
create function fin.settle_from_usage(p_attempt text) returns text language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
declare a fin.v_attempt; i fin.v_intent; gross bigint;
begin
  perform fin._lock();
  select * into a from fin.v_attempt where id = p_attempt;
  if not found or a.state <> 'RECEIVED' then raise exception 'fin: only a RECEIVED attempt settles from usage'; end if;
  select * into i from fin.v_intent where id = a.intent;
  if not coalesce((select (l.payload->>'by_lease')::boolean from fin.ledger l where l.attempt = a.id and l.type = 'RECEIVED'), false) then
    perform fin._append('HOLD', a.account, a.approval, a.intent, a.id, null, a.worst_cents, a.win,
                        '{"reason":"answer not recorded by the worker holding the lease: reconciliation decides"}');
    return 'HELD';
  end if;
  if a.usage is null or a.usage->>'cost' is null or (a.usage->>'cost')::numeric < 0 then
    perform fin._append('HOLD', a.account, a.approval, a.intent, a.id, null, a.worst_cents, a.win, '{"reason":"answer without usage numbers"}');
    return 'HELD';
  end if;
  gross := fin.gross_from_cost((a.usage->>'cost')::numeric, i.fx_rate);
  -- Never below what pending invoice lines already charge (the larger of usage and lines until a final line).
  gross := greatest(gross, fin._pending_cents(a.id));
  perform fin._append('SETTLE', a.account, a.approval, a.intent, a.id, null, gross, a.win, jsonb_build_object(
    'source', 'usage', 'pending_line_cents', fin._pending_cents(a.id), 'provider_cost', a.usage->>'cost', 'currency', a.usage->>'currency', 'fx_rate', i.fx_rate,
    'vat_cents', gross - round(gross / 1.21)));
  perform fin._set_intent_status(a.intent, 'DONE', 'settled');
  if gross > a.worst_cents then perform fin._freeze(null, 'overcharge on ' || a.id); end if;
  return 'SETTLED';
end $$;

-- Gateway hold of its own attempt (timeout / unknown failure / charged failure without numbers): full worst case.
create function fin.hold(p_attempt text, p_reason text) returns void language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
declare a fin.v_attempt;
begin
  perform fin._lock();
  select * into a from fin.v_attempt where id = p_attempt;
  if not found or a.state not in ('SENDING', 'RECEIVED') then raise exception 'fin: only SENDING or RECEIVED can be held'; end if;
  perform fin._append('HOLD', a.account, a.approval, a.intent, a.id, null, a.worst_cents, a.win, jsonb_build_object('reason', p_reason));
end $$;

-- The charges of an attempt's pending (not yet final) invoice lines.
create function fin._pending_cents(p_attempt text) returns bigint language sql stable security definer set search_path = fin, pg_catalog as $$
  select coalesce(sum(greatest((payload->>'line_gross_cents')::bigint, 0)), 0)::bigint from fin.ledger
  where attempt = p_attempt and type = 'ADJUST' and coalesce((payload->>'pending')::boolean, false)
$$;

-- A pending (not yet final) invoice line with a charge above zero exists for this attempt.
create function fin._pending_charge(p_attempt text) returns boolean language sql stable security definer set search_path = fin, pg_catalog as $$
  select exists (select 1 from fin.ledger where attempt = p_attempt and type = 'ADJUST' and coalesce((payload->>'pending')::boolean, false)
                   and (payload->>'line_gross_cents')::bigint > 0)
$$;

-- An unidentified provider charge (no known job or approval) not yet resolved by the owner blocks every send to that
-- provider account: checked when reserving AND again right before sending (second verification, correction 2).
create function fin._provider_blocked(p_provider_account text) returns boolean language sql stable security definer set search_path = fin, pg_catalog as $$
  select exists (select 1 from fin.ledger u where u.type = 'UNMATCHED_CHARGE' and u.payload->>'provider_account' = p_provider_account
                   and not coalesce((u.payload->>'identified')::boolean, true)
                   and not exists (select 1 from fin.ledger r where r.type = 'RESOLVE' and r.payload->>'provider_account' = p_provider_account
                                     and r.payload->>'line_ref' = u.payload->>'line_ref'))
$$;

-- Release: RESERVED (never sent), or SENDING/RECEIVED only on a provider-documented free refusal. A documented free
-- refusal for an attempt reconciliation already HELD, SETTLED or DISPOSED (invoice first, refusal second) contradicts
-- the booked charge: decided here, under the journal lock (no separate read first, verification round 1), the charge
-- stays booked, the contradiction is chained once and the journal freezes for the owner. Returns RELEASED or
-- CONTRADICTION.
create function fin.release(p_attempt text, p_worker text, p_documented_free_refusal boolean, p_reason text) returns text
language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
declare a fin.v_attempt;
begin
  perform fin._lock();
  select * into a from fin.v_attempt where id = p_attempt;
  if not found then raise exception 'fin: unknown attempt'; end if;
  if a.lease_owner is distinct from fin._lease(p_worker) then
    raise exception 'fin: only the worker that reserved this attempt may release it';
  end if;
  -- A pending invoice line that already charges this attempt contradicts a "free" refusal too: hold the worst case.
  if a.state in ('SENDING', 'RECEIVED') and p_documented_free_refusal and fin._pending_charge(a.id) then
    perform fin._append('HOLD', a.account, a.approval, a.intent, a.id, null, a.worst_cents, a.win,
                        '{"reason":"free refusal while an invoice line already charges it"}');
    a.state := 'HELD';
  end if;
  if a.state = 'RESERVED' or (a.state in ('SENDING', 'RECEIVED') and p_documented_free_refusal) then
    perform fin._append('RELEASE', a.account, a.approval, a.intent, a.id, null, 0, a.win,
                        jsonb_build_object('reason', p_reason, 'documented_free_refusal', p_documented_free_refusal));
    return 'RELEASED';
  end if;
  if p_documented_free_refusal and a.state in ('HELD', 'SETTLED', 'DISPOSED') then
    if not exists (select 1 from fin.ledger where type = 'CONTRADICTION' and attempt = a.id) then
      perform fin._append('CONTRADICTION', a.account, a.approval, a.intent, a.id, null, 0, a.win, jsonb_build_object(
        'what', 'documented free refusal after the attempt was ' || a.state, 'reason', p_reason,
        'spent_cents', (select spent_cents from fin.v_money where attempt = a.id),
        'held_cents', (select held_cents from fin.v_money where attempt = a.id)));
    end if;
    perform fin._freeze(null, 'provider refusal contradicts the booked or held charge on ' || a.id || '; the owner decides');
    return 'CONTRADICTION';
  end if;
  raise exception 'fin: % cannot be released (a timeout never means it cost nothing)', a.state;
end $$;

-- Sweep (gateway, at every start and before every new reservation). Returns what it did.
create function fin.sweep() returns jsonb language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
declare a fin.v_attempt; now_ts timestamptz; released int := 0; held int := 0; settled int := 0; hold_s int;
begin
  perform fin._lock();
  now_ts := fin._now();
  hold_s := (select sending_hold_seconds from fin.config where id = 1);
  for a in select * from fin.v_attempt where state in ('RESERVED','SENDING','RECEIVED') order by reserved_at loop
    if a.state = 'RESERVED' and a.lease_until <= now_ts then
      perform fin._append('RELEASE', a.account, a.approval, a.intent, a.id, null, 0, a.win, '{"reason":"sweep: lease expired, never sent"}');
      released := released + 1;
    elsif a.state = 'SENDING' and a.sending_at <= now_ts - make_interval(secs => hold_s) then
      perform fin._append('HOLD', a.account, a.approval, a.intent, a.id, null, a.worst_cents, a.win, '{"reason":"sweep: sent without an answer"}');
      held := held + 1;
    elsif a.state = 'RECEIVED' then
      perform fin.settle_from_usage(a.id);
      settled := settled + 1;
    end if;
  end loop;
  return jsonb_build_object('released', released, 'held', held, 'settled_or_held_from_answer', settled);
end $$;

-- Provider callback (authentication checked by the gateway). Unknown or fake: refused and logged, no money moves.
create function fin.callback(p_idem_key text, p_authenticated boolean, p_provider_account text, p_provider_request_id text,
                             p_usage jsonb, p_output_sha256 text) returns text
language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
declare att text;
begin
  perform fin._lock();
  if not p_authenticated then
    perform fin._log('CALLBACK_REFUSED', jsonb_build_object('why', 'not authenticated', 'idem_key', p_idem_key));
    return 'REFUSED';
  end if;
  select attempt into att from fin.ledger where type = 'MARK_SENDING' and payload->>'idem_key' = p_idem_key;
  if att is null then
    perform fin._log('CALLBACK_REFUSED', jsonb_build_object('why', 'no matching attempt', 'idem_key', p_idem_key));
    return 'REFUSED';
  end if;
  return fin.record_answer(att, p_provider_account, p_provider_request_id, p_usage, p_output_sha256);
end $$;

-- Cancellation: money is released only when nothing was sent or the provider confirmed no charge.
create function fin.cancel(p_intent text, p_worker text, p_provider_confirmed_no_charge boolean) returns jsonb
language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
declare a fin.v_attempt; out jsonb := '[]';
begin
  perform fin._lock();
  for a in select * from fin.v_attempt where intent = p_intent and state in ('RESERVED','SENDING','RECEIVED') loop
    -- Only the attempt's own worker can vouch for a provider's no-charge answer; anything else sent is held.
    if a.state = 'RESERVED' or (p_provider_confirmed_no_charge and a.lease_owner is not distinct from fin._lease(p_worker)
                                and not fin._pending_charge(a.id)) then
      perform fin._append('RELEASE', a.account, a.approval, a.intent, a.id, null, 0, a.win,
                          jsonb_build_object('reason', 'cancelled', 'documented_free_refusal', p_provider_confirmed_no_charge));
      out := out || jsonb_build_object(a.id, 'RELEASED');
    else
      perform fin._append('HOLD', a.account, a.approval, a.intent, a.id, null, a.worst_cents, a.win, '{"reason":"cancelled with uncertain charge"}');
      out := out || jsonb_build_object(a.id, 'HELD');
    end if;
  end loop;
  perform fin._set_intent_status(p_intent, 'ABANDONED', 'cancelled');
  return out;
end $$;

-- Any role may freeze (gateway, reconciler, owner).
create function fin.freeze(p_account text, p_reason text) returns void language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
begin
  perform fin._lock();
  if p_account is not null and not fin._known_account(p_account) then raise exception 'fin: unknown account %', p_account; end if;
  perform fin._append('FREEZE', p_account, null, null, null, null, 0, null, jsonb_build_object('reason', p_reason));
end $$;

-- ---------------------------------------------------------------------------------------------------------------------
-- Reconciler (fin_reconciler, GitHub environment lab-reconcile).

-- Opens a run: RECON_OPEN is committed ON ITS OWN before any line, and freezes the journal until the run is closed
-- (or aborted by the owner). A run that dies half-way, even with the connection lost, leaves the journal frozen.
create function fin.recon_open(p_source text) returns text language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
declare id text := fin._mint('frec'); v_tok text := fin._mint('frec');
begin
  perform fin._lock();
  perform set_config('fin.recon_token', v_tok, false);   -- this session only
  perform fin._append('RECON_OPEN', null, null, null, null, id, 0, null, jsonb_build_object('source', p_source, 'session', fin._lease(v_tok)));
  return id;
end $$;

-- Owner: close a run that died (nothing of it was booked if its transaction rolled back). Spending stays frozen
-- until the owner also unfreezes.
create function fin.recon_abort(p_recon text, p_owner_words text) returns void
language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
begin
  perform fin._lock();
  if not exists (select 1 from fin.ledger where type = 'RECON_OPEN' and recon = p_recon) then raise exception 'fin: unknown run'; end if;
  if exists (select 1 from fin.ledger where type = 'RECON' and recon = p_recon) then raise exception 'fin: run already closed'; end if;
  if p_owner_words is null or length(trim(p_owner_words)) = 0 then raise exception 'fin: needs the owner''s words'; end if;
  perform fin._append('RECON', null, null, null, null, p_recon, 0, null,
                      jsonb_build_object('result', 'aborted', 'owner_words', p_owner_words));
  perform fin._append('FREEZE', null, null, null, null, null, 0, null,
                      jsonb_build_object('reason', 'reconciliation run aborted; owner must look'));
end $$;

-- One provider usage/invoice line (real gross in cents, already at the invoice's real rate).
-- Matches by idempotency key (derived from the attempt id, so it also works for an attempt whose MARK_SENDING was
-- lost in a recovery) or provider request id, always within the same provider account. The invoice is
-- authoritative: an attempt still in flight is held and settled at the invoiced amount (review round 1).
create function fin.recon_line(p_recon text, p_provider_account text, p_idem_key text, p_provider_request_id text,
                               p_gross_cents bigint, p_vat_cents bigint, p_ref text, p_final boolean default false) returns text
language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
declare att text; a fin.v_attempt; diff bigint; acc text; accs text[]; invoiced bigint; prev fin.ledger; line jsonb;
        charges bigint; credits bigint; has_charge boolean; base bigint; spent_after bigint; is_final boolean;
        v_int text; v_apr text; v_known boolean;
begin
  perform fin._lock();
  if p_recon !~ '^frec_[0-9a-f]{32}$' then raise exception 'fin: bad reconciliation id'; end if;
  if not exists (select 1 from fin.ledger where type = 'RECON_OPEN' and recon = p_recon) then raise exception 'fin: run was never opened'; end if;
  if exists (select 1 from fin.ledger where type = 'RECON' and recon = p_recon) then raise exception 'fin: reconciliation run already closed'; end if;
  if (select payload->>'session' from fin.ledger where type = 'RECON_OPEN' and recon = p_recon) is distinct from fin._run_token_hash() then
    raise exception 'fin: this run belongs to the session that opened it; a dead run is ended only by the owner (fin.recon_abort)';
  end if;
  if p_gross_cents is null then raise exception 'fin: an invoice line needs its gross amount'; end if;
  if p_provider_account is null or p_provider_account = '' then raise exception 'fin: an invoice line needs its provider account'; end if;
  -- Each line carries the provider's own line reference: a replayed line is never booked twice, and two different
  -- lines for one request ADD UP (a double charge is seen, not overwritten).
  if p_ref is null or length(p_ref) not between 1 and 200 then raise exception 'fin: an invoice line needs its own line reference'; end if;
  if p_idem_key ~ '^idem_[0-9a-f]{32}$' then
    select r.attempt into att from fin.ledger r
      where r.type = 'RESERVE' and r.payload->>'idem_key' = p_idem_key
        and (select i.payload->>'provider_account' from fin.ledger i where i.type = 'INTENT' and i.intent = r.intent) = p_provider_account;
  end if;
  if att is null and p_provider_request_id is not null then
    select attempt into att from fin.ledger where type in ('RECEIVED','LATE_ANSWER')
      and payload->>'provider_account' = p_provider_account and payload->>'provider_request_id' = p_provider_request_id limit 1;
  end if;
  -- A line reference seen before: the same line replayed (identical content) changes nothing; the same reference with
  -- different content (e.g. a provider that restarts its numbering) is never dropped silently: it freezes for the owner
  -- and the run still commits that freeze (review round 2 verification, V3 F-1).
  select * into prev from fin.ledger where type in ('SETTLE', 'ADJUST', 'UNMATCHED_CHARGE')
    and payload->>'provider_account' = p_provider_account and payload->>'line_ref' = p_ref;
  if found then
    if prev.attempt is not distinct from att
       and (prev.payload->>'line_gross_cents')::bigint = p_gross_cents
       and (prev.payload->>'vat_cents')::bigint is not distinct from p_vat_cents
       and prev.payload->>'idem_key' is not distinct from p_idem_key
       and prev.payload->>'provider_request_id' is not distinct from p_provider_request_id
       and coalesce((prev.payload->>'final')::boolean, false) = coalesce(p_final, false) then
      return 'ALREADY_BOOKED';
    end if;
    perform fin._freeze(null, 'invoice line reference reused with different content: ' || p_ref);
    return 'REF_CONFLICT';
  end if;
  line := jsonb_build_object('provider_account', p_provider_account, 'line_ref', p_ref, 'line_gross_cents', p_gross_cents,
                             'vat_cents', p_vat_cents, 'idem_key', p_idem_key, 'provider_request_id', p_provider_request_id,
                             'final', coalesce(p_final, false));
  if att is null then
    -- A charge with no attempt at all (manual console use, or a send after the last export before a database loss):
    -- booked and frozen. Its idempotency key is kept, so the same logical job is never sent again (reserve).
    if p_gross_cents < 0 then
      perform fin._freeze(null, 'a credit line with no request needs the owner: ' || p_ref);
      return 'NEEDS_OWNER';
    end if;
    -- The logical job, by its deterministic idempotency key (attempts 1..10 of every known intent of this provider).
    if p_idem_key ~ '^idem_[0-9a-f]{32}$' then
      select i.id, i.approval into v_int, v_apr from fin.v_intent i, generate_series(1, 10) k
        where i.provider_account = p_provider_account and fin._idem(i.logical_key, k) = p_idem_key limit 1;
    end if;
    v_known := v_int is not null;
    if v_known then
      -- Counted against its original approval (and that approval's account), so the approval's remaining allowance
      -- after recovery is what it really is.
      acc := (select account from fin.v_approval where id = v_apr);
    else
      select array_agg(distinct account) into accs from fin.v_approval where provider_account = p_provider_account and not revoked;
      acc := case when accs is not null and array_length(accs, 1) = 1 then accs[1] else 'INITIAL' end;
    end if;
    if acc = 'OPERATIONAL' then acc := 'OPERATIONAL/' || fin.brussels_month(fin._now()); perform fin._month_open(substr(acc, 13)); end if;
    perform fin._append('UNMATCHED_CHARGE', acc, v_apr, v_int, null, p_recon, p_gross_cents,
                        case when acc like 'OPERATIONAL/%' then substr(acc, 13) else 'INITIAL' end,
                        line || jsonb_build_object('identified', v_known,
                                                   'logical_job_known', v_known));
    -- reserve() refuses the job from now on (already_done), by its key.
    perform fin._freeze(acc, 'unmatched charge ' || p_ref);
    return 'UNMATCHED';
  end if;
  select * into a from fin.v_attempt where id = att;
  if a.state in ('RESERVED', 'SENDING', 'RECEIVED', 'HELD') then
    if p_gross_cents < 0 then
      perform fin._freeze(null, 'a credit for a request still in flight needs the owner: ' || p_ref);
      return 'NEEDS_OWNER';
    end if;
    -- Not (yet) final: a zero or partial line never ends an attempt in flight or held. It is kept as a pending line
    -- (amount 0); the attempt keeps its reservation, its hold or its own usage settlement (verification round 1).
    if not coalesce(p_final, false) then
      if a.state = 'RESERVED' then
        perform fin._append('HOLD', a.account, a.approval, a.intent, a.id, p_recon, a.worst_cents, a.win,
                            jsonb_build_object('reason', 'invoiced while RESERVED'));
        perform fin._freeze(null, 'invoiced but never marked as sent: ' || a.id);
      end if;
      perform fin._append('ADJUST', a.account, a.approval, a.intent, a.id, p_recon, 0, a.win,
                          line || jsonb_build_object('after', a.state, 'pending', true));
      if fin._pending_cents(a.id) > a.worst_cents then
        perform fin._freeze(null, 'pending invoice lines above the worst case on ' || a.id);
      end if;
      return 'PENDING';
    end if;
    -- Final: the invoice is authoritative; the charge total is every pending line plus this one.
    select coalesce(sum((payload->>'line_gross_cents')::bigint), 0) into charges
      from fin.ledger where attempt = a.id and type = 'ADJUST' and payload ? 'line_ref';
    invoiced := charges + p_gross_cents;
    if a.state <> 'HELD' then
      perform fin._append('HOLD', a.account, a.approval, a.intent, a.id, p_recon, a.worst_cents, a.win,
                          jsonb_build_object('reason', 'invoiced while ' || a.state));
      if a.state = 'RESERVED' then perform fin._freeze(null, 'invoiced but never marked as sent: ' || a.id); end if;
    end if;
    perform fin._append('SETTLE', a.account, a.approval, a.intent, a.id, p_recon, invoiced, a.win,
                        line || jsonb_build_object('source', 'reconciliation', 'invoiced_cents', invoiced));
    perform fin._set_intent_status(a.intent, 'DONE', 'settled by reconciliation');
    if invoiced > a.worst_cents then perform fin._freeze(null, 'overcharge on ' || a.id); end if;
    return 'SETTLED';
  end if;
  -- Already closed (SETTLED, DISPOSED, RELEASED). What the provider invoiced for this attempt:
  --   charges = the sum of its distinct charge lines (0 or more);
  --   base    = the journal's own amount (settled from usage or disposed by the owner);
  --   credits = the sum of its distinct credit lines (below 0).
  -- Until a line marked FINAL says the charge total is complete, the charge part is the LARGER of charges and base:
  -- a zero or partial line never removes a usage-settled liability (verification fix). Once final, the invoice is
  -- authoritative (charges replace base). A lone credit reduces the usage amount (5 settled + a 2 credit = 3).
  select coalesce(sum(greatest((payload->>'line_gross_cents')::bigint, 0)), 0),
         coalesce(sum(least((payload->>'line_gross_cents')::bigint, 0)), 0),
         coalesce(bool_or((payload->>'line_gross_cents')::bigint >= 0), false)
    into charges, credits, has_charge
    from fin.ledger where attempt = a.id and type in ('SETTLE', 'ADJUST') and payload ? 'line_ref';
  if p_gross_cents >= 0 then charges := charges + p_gross_cents; has_charge := true; else credits := credits + p_gross_cents; end if;
  select coalesce(sum(amount), 0) into base from fin.ledger
    where attempt = a.id and type in ('SETTLE', 'DISPOSE') and not (payload ? 'line_ref');
  is_final := coalesce(p_final, false) or exists (select 1 from fin.ledger where attempt = a.id and type in ('SETTLE', 'ADJUST')
                                                    and payload ? 'line_ref' and coalesce((payload->>'final')::boolean, false));
  invoiced := (case when is_final and has_charge then charges else greatest(charges, base) end) + credits;
  if invoiced < 0 then
    perform fin._freeze(null, 'credits above what was charged for ' || a.id || ' need the owner');
    return 'NEEDS_OWNER';
  end if;
  diff := invoiced - (select spent_cents from fin.v_money where attempt = a.id);
  perform fin._append('ADJUST', a.account, a.approval, a.intent, a.id, p_recon, diff, a.win,
                      line || jsonb_build_object('after', a.state, 'invoiced_cents', invoiced));
  spent_after := (select spent_cents from fin.v_money where attempt = a.id);
  if a.state = 'RELEASED' and p_gross_cents > 0 then
    perform fin._freeze(null, 'a released ("free") attempt was billed: ' || a.id);
  end if;
  -- Cumulative overcharge: everything invoiced for one request above its reserved worst case freezes the journal.
  if spent_after > a.worst_cents then perform fin._freeze(null, 'overcharge (cumulative) on ' || a.id); end if;
  -- Overrun of the original window is shown honestly and freezes that account; so does a credit that drives it below zero.
  if fin.committed_of(a.account) > fin.ceiling_of(a.account) then perform fin._freeze(a.account, 'overrun'); end if;
  if fin.committed_of(a.account) < 0 then perform fin._freeze(a.account, 'credit drove the committed amount below zero'); end if;
  -- The tolerance is judged once per attempt when the run closes (a correct split invoice is not a difference).
  return case when diff = 0 then 'MATCHED' else 'ADJUSTED' end;
end $$;

-- Closes a run. Per attempt, the run's net difference above max(0.10 EUR, 2 % of that attempt's invoiced lines) freezes
-- its account; the whole run's net difference above max(0.10 EUR, 2 % of its gross) freezes the journal
-- (P4-09a §13: threshold per line/request and per run). p_totals may carry covers_until (recovery).
create function fin.recon_close(p_recon text, p_source text, p_totals jsonb, p_result text) returns void
language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
declare net bigint; gross bigint; r record; v_cov timestamptz;
begin
  perform fin._lock();
  if exists (select 1 from fin.ledger where type = 'RECON' and recon = p_recon) then raise exception 'fin: reconciliation run already closed'; end if;
  if p_recon !~ '^frec_[0-9a-f]{32}$' then raise exception 'fin: bad reconciliation id'; end if;
  if not exists (select 1 from fin.ledger where type = 'RECON_OPEN' and recon = p_recon) then raise exception 'fin: run was never opened'; end if;
  if (select payload->>'session' from fin.ledger where type = 'RECON_OPEN' and recon = p_recon) is distinct from fin._run_token_hash() then
    raise exception 'fin: this run belongs to the session that opened it; a dead run is ended only by the owner (fin.recon_abort)';
  end if;
  -- covers_until (recovery): a real time, never in the future.
  if p_totals ? 'covers_until' then
    if coalesce(p_totals->>'covers_until', '') !~ '^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(:\d{2}(\.\d+)?)?(Z|[+-]\d{2}:?\d{2})$' then
      raise exception 'fin: covers_until is not a valid time (ISO 8601 with an explicit offset)';
    end if;
    begin
      v_cov := (p_totals->>'covers_until')::timestamptz;
    exception when others then
      raise exception 'fin: covers_until is not a valid time';
    end;
    if v_cov is null or v_cov > fin._now() then raise exception 'fin: covers_until can''t be in the future'; end if;
    p_totals := jsonb_set(p_totals, '{covers_until}', to_jsonb(to_char(v_cov at time zone 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"')));
  end if;
  for r in select attempt, account, sum(amount) as net, sum(abs((payload->>'line_gross_cents')::bigint)) as g
           from fin.ledger where recon = p_recon and type = 'ADJUST' group by attempt, account loop
    if abs(r.net) > greatest(10, ceil(r.g * 0.02)::bigint) then
      perform fin._freeze(r.account, 'reconciliation difference ' || r.net || ' cents on ' || r.attempt);
    end if;
  end loop;
  select coalesce(sum(amount), 0) into net from fin.ledger where recon = p_recon and type in ('ADJUST', 'UNMATCHED_CHARGE');
  select coalesce(sum(abs((payload->>'line_gross_cents')::bigint)), 0) into gross
    from fin.ledger where recon = p_recon and type in ('SETTLE', 'ADJUST', 'UNMATCHED_CHARGE') and payload ? 'line_ref';
  perform fin._append('RECON', null, null, null, null, p_recon, 0, null,
                      jsonb_build_object('source', p_source, 'totals', p_totals, 'result', p_result, 'net_difference_cents', net));
  if abs(net) > greatest(10, ceil(abs(gross) * 0.02)::bigint) then
    perform fin._freeze(null, 'reconciliation run ' || p_recon || ' differs by ' || net || ' cents in total');
  end if;
end $$;

-- Owner: resolve an unattributed provider charge (its logical job or approval could not be identified). Until then
-- every send to that provider account waits (reserve and mark_sending). The owner either names the logical job it was
-- (that job is then never sent again; a line with an idempotency key can only be the job that key belongs to) or
-- states explicitly that it was unrelated to any app job (p_unrelated). Either way the owner names the live approval
-- it counts against (default: the named job's approval). The charge then MOVES, exactly once, from the account it was
-- booked on to that approval's account and window, and counts against the approval (money and one request). Resolving
-- never removes spending (second verification, correction 3).
create function fin.resolve_charge(p_provider_account text, p_line_ref text, p_logical_key text, p_approval text,
                                   p_unrelated boolean, p_owner_words text)
returns void language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
declare u fin.ledger; v_apr text; ap fin.v_approval; v_win text; v_acc text;
begin
  perform fin._lock();
  if p_owner_words is null or length(trim(p_owner_words)) = 0 then raise exception 'fin: needs the owner''s words'; end if;
  select * into u from fin.ledger where type = 'UNMATCHED_CHARGE' and payload->>'provider_account' = p_provider_account
    and payload->>'line_ref' = p_line_ref and not coalesce((payload->>'identified')::boolean, true);
  if not found then raise exception 'fin: no unattributed charge % for %', p_line_ref, p_provider_account; end if;
  if exists (select 1 from fin.ledger where type = 'RESOLVE' and payload->>'provider_account' = p_provider_account
               and payload->>'line_ref' = p_line_ref) then raise exception 'fin: already resolved'; end if;
  if p_logical_key is null and not coalesce(p_unrelated, false) then
    raise exception 'fin: name the job this charge was, or state explicitly that it was unrelated to any app job';
  end if;
  if p_logical_key is not null and coalesce(p_unrelated, false) then
    raise exception 'fin: a charge is either a named job or unrelated, not both';
  end if;
  if coalesce(p_unrelated, false) and u.payload->>'idem_key' ~ '^idem_[0-9a-f]{32}$' then
    raise exception 'fin: this charge carries an app idempotency key: it was an app job; name the job';
  end if;
  if p_logical_key is not null and p_logical_key !~ '^[a-z0-9_:/.-]+#[0-9]+$' then
    raise exception 'fin: logical key must be <category:target:profile>#<ordinal> (as for a new job)';
  end if;
  if p_logical_key is not null then
    if exists (select 1 from fin.v_intent where logical_key = p_logical_key and provider_account <> p_provider_account) then
      raise exception 'fin: that job belongs to another provider account';
    end if;
    if u.payload->>'idem_key' ~ '^idem_[0-9a-f]{32}$' and not exists (
         select 1 from generate_series(1, 10) k where fin._idem(p_logical_key, k) = u.payload->>'idem_key') then
      raise exception 'fin: that job does not match the charge''s idempotency key';
    end if;
  end if;
  v_apr := coalesce(p_approval, (select approval from fin.v_intent where logical_key = p_logical_key
                                   and provider_account = p_provider_account limit 1));
  if v_apr is null then raise exception 'fin: name the approval this charge counts against'; end if;
  select * into ap from fin.v_approval where id = v_apr;
  if not found then raise exception 'fin: unknown approval'; end if;
  if ap.provider_account <> p_provider_account then raise exception 'fin: that approval is for another provider account'; end if;
  if ap.revoked then raise exception 'fin: that approval is revoked; name a live one'; end if;
  if ap.account = 'OPERATIONAL' then
    v_win := coalesce(nullif(u.win, 'INITIAL'), fin.brussels_month(u.at));
    v_acc := 'OPERATIONAL/' || v_win;
    perform fin._month_open(v_win);
  else
    v_win := 'INITIAL';
    v_acc := ap.account;
  end if;
  perform fin._append('RESOLVE', v_acc, ap.id, null, null, null, u.amount, v_win, jsonb_build_object(
    'provider_account', p_provider_account, 'line_ref', p_line_ref, 'logical_key', p_logical_key,
    'unrelated', coalesce(p_unrelated, false), 'from_account', u.account, 'charge_cents', u.amount,
    'owner_words', p_owner_words));
  if fin.committed_of(v_acc) > fin.ceiling_of(v_acc) then
    perform fin._freeze(v_acc, 'a resolved charge puts ' || v_acc || ' above its ceiling');
  end if;
  if p_logical_key is not null then
    perform fin._set_intent_status(i.id, 'DONE', 'resolved by the owner as an earlier charge')
      from fin.v_intent i where i.logical_key = p_logical_key and i.provider_account = p_provider_account
                            and i.status in ('ACTIVE', 'DEFERRED_BUDGET');
  end if;
end $$;

-- ---------------------------------------------------------------------------------------------------------------------
-- Owner admin: manual console use is only allowed when first recorded under an approval (design §6).

create function fin.manual_intent(p_logical_key text, p_approval text, p_category text, p_provider_account text, p_model text,
                                  p_quote_version text, p_quote_date date, p_dims jsonb, p_fee numeric,
                                  p_fx_rate numeric, p_fx_date date) returns jsonb
language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
declare i text; r jsonb; v_secret text := fin._mint('fatt');
begin
  i := fin.create_intent(p_logical_key, p_approval, p_category, p_provider_account, p_model, p_quote_version, p_quote_date,
                         p_dims, p_fee, p_fx_rate, p_fx_date, 'manual', null);
  r := fin.reserve(i, v_secret);
  if not (r->>'ok')::boolean then return r || jsonb_build_object('intent', i); end if;
  if not fin.mark_sending(r->>'attempt', v_secret, p_provider_account, p_model) then
    raise exception 'fin: could not mark the manual request';
  end if;
  return r || jsonb_build_object('intent', i);
end $$;

-- ---------------------------------------------------------------------------------------------------------------------
-- Verification and recovery.

create function fin.verify_chain() returns jsonb language plpgsql stable security definer set search_path = fin, pg_catalog as $$
declare l fin.ledger; prev text := repeat('0', 64); expect bigint := 1; h fin.head;
begin
  for l in select * from fin.ledger order by seq loop
    if l.seq <> expect then return jsonb_build_object('ok', false, 'at', l.seq, 'why', 'gap'); end if;
    if l.prev_hash <> prev then return jsonb_build_object('ok', false, 'at', l.seq, 'why', 'prev hash'); end if;
    if fin.entry_hash(l) <> l.hash then return jsonb_build_object('ok', false, 'at', l.seq, 'why', 'hash'); end if;
    prev := l.hash; expect := expect + 1;
  end loop;
  select * into h from fin.head where id = 1;
  if h.seq <> expect - 1 or h.hash <> prev then return jsonb_build_object('ok', false, 'at', h.seq, 'why', 'head'); end if;
  return jsonb_build_object('ok', true, 'seq', h.seq, 'head', h.hash);
end $$;

-- Export rows with every hashed field as text (independent re-verification and recovery).
create function fin.export_rows() returns setof jsonb language sql stable security definer set search_path = fin, pg_catalog as $$
  select jsonb_build_object('seq', l.seq, 'type', l.type, 'account', l.account, 'approval', l.approval, 'intent', l.intent,
    'attempt', l.attempt, 'recon', l.recon, 'amount', l.amount, 'win', l.win, 'actor', l.actor,
    'at', to_char(l.at at time zone 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'), 'payload_text', l.payload::text,
    'prev_hash', l.prev_hash, 'hash', l.hash)
  from fin.ledger l order by l.seq
$$;

-- Recovery (owner admin, empty journal only): import an export row by row; every hash must verify.
create function fin.begin_import() returns void language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
begin
  perform fin._lock();
  if (select seq from fin.head where id = 1) <> 0 then raise exception 'fin: import only into an empty journal'; end if;
  update fin.head set importing = true where id = 1;
end $$;

create function fin.import_row(r jsonb) returns void language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
begin
  perform fin._lock();
  if not (select importing from fin.head where id = 1) then raise exception 'fin: not importing'; end if;
  insert into fin.ledger (seq, type, account, approval, intent, attempt, recon, amount, win, actor, at, payload, prev_hash, hash)
  values ((r->>'seq')::bigint, r->>'type', r->>'account', r->>'approval', r->>'intent', r->>'attempt', r->>'recon',
          (r->>'amount')::bigint, r->>'win', r->>'actor', (r->>'at')::timestamptz, (r->>'payload_text')::jsonb,
          r->>'prev_hash', r->>'hash');
end $$;

-- End of import: the journal stays FROZEN; every attempt still in flight is held at worst case (gaps = liability).
-- p_expected_seq / p_expected_head: the export's last sequence and head hash as kept OUTSIDE the export (printed by
-- the export run; the owner keeps them). A shorter but valid export (an older prefix) is refused.
create function fin.finish_import(p_expected_seq bigint, p_expected_head text, p_owner_words text) returns jsonb
language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
declare a fin.v_attempt; held int := 0; h fin.head; v jsonb;
begin
  perform fin._lock();
  select * into h from fin.head where id = 1;
  if not h.importing then raise exception 'fin: not importing'; end if;
  if p_expected_seq is null or p_expected_head is null or h.seq <> p_expected_seq or h.hash <> p_expected_head then
    raise exception 'fin: the imported chain ends at seq % (%), not at the export you kept (seq %, %); nothing is unlocked',
      h.seq, left(h.hash, 12), p_expected_seq, left(coalesce(p_expected_head, ''), 12);
  end if;
  v := fin.verify_chain();
  if not (v->>'ok')::boolean then raise exception 'fin: the imported chain does not verify: %', v; end if;
  update fin.head set importing = false where id = 1;
  perform fin._append('FREEZE', null, null, null, null, null, 0, null,
                      jsonb_build_object('reason', 'recovered from export; owner must reconcile (covering the provider''s usage since the export) and unfreeze',
                                         'recovery', true, 'owner_words', p_owner_words));
  -- Every attempt still open in the export is held at worst case, RESERVED included: the export is older than the lost
  -- database, so it may have been sent (and charged) afterwards. Only reconciliation or an owner DISPOSE ends it.
  for a in select * from fin.v_attempt where state in ('RESERVED','SENDING','RECEIVED') loop
    perform fin._append('HOLD', a.account, a.approval, a.intent, a.id, null, a.worst_cents, a.win,
                        jsonb_build_object('reason', 'recovery: outcome unknown (was ' || a.state || ' in the export)'));
    held := held + 1;
  end loop;
  return jsonb_build_object('held', held, 'verify', fin.verify_chain());
end $$;

reset role;
