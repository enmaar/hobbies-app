-- P4-13a (D154): the generation queue's side of the SAME journal (AM-01: no second ledger, nothing rewound).
-- Applied by finance/install.mjs right after journal.sql on a new journal, and by finance/upgrade.mjs on an existing one
-- (the Neon lab journal): the SAME file both ways, so a fresh install and an upgraded journal have identical functions.
-- It adds no table, no ledger type and no column: a product job's intent is an ordinary INTENT entry whose payload also
-- carries the job (job id, save history, app, target picture). Every ledger row already written stays byte-identical,
-- so the hash chain, the balances and every historical charge carry over exactly.

set role fin_owner;
set search_path = fin, pg_catalog;

-- Final closeout F02 (ChatGPT 8.4): a job id that only RETRIEVES a result (a second phone's own new id for a key that
-- already has its intent) is bound durably too, by a JOB_BIND entry in the same chained ledger (no money, no intent), so
-- it can never later name another request. The only schema change of P4-13a: one more ledger entry type and its unique
-- index (one binding per job id); every row already written stays byte-identical.
alter table fin.ledger drop constraint ledger_type_check;
alter table fin.ledger add constraint ledger_type_check check (type in (
    'GENESIS','APPROVE','REVOKE','TRANSFER','RAISE','OPERATIONAL_START','MONTH_OPEN','FREEZE','UNFREEZE',
    'INTENT','INTENT_STATUS','RESERVE','MARK_SENDING','RECEIVED','LATE_ANSWER','HOLD','RELEASE','SETTLE','DISPOSE',
    'ADJUST','UNMATCHED_CHARGE','RECON_OPEN','RECON','RESOLVE','CONTRADICTION','JOB_BIND'));
create unique index ledger_one_job_bind on fin.ledger ((payload->>'job_id')) where type = 'JOB_BIND';
create index ledger_intent_job_id on fin.ledger ((payload->'job'->>'job_id')) where type = 'INTENT';

-- A product job's logical key, as the phone builds it (GenKeys.logicalKey):
--   gen:<category>:<target asset id>:<entitlement hash 16 hex>:<save history h+24 hex>:<identity v>:<canon v>:<profile>:t<try>#<ordinal>
-- The same key = the same paid try of the same job forever (any phone, any restore); the journal refuses a second intent
-- for it. <try> (1 or 2, D154 (d)) is the job's paid try: a billed failure is retried at most once, as its own intent (so it
-- is counted and capped like any request); only the owner's re-queue starts a new <ordinal>.
create function fin._job_key_ok(p_job jsonb) returns boolean language sql stable as $$
  -- External review F02: every field must be present and canonical (a missing field is a refusal, never NULL), and the
  -- key must be exactly the one these fields build, entitlement hash included (the phone's GenKeys.logicalKey).
  select coalesce(
    jsonb_typeof(p_job) = 'object'
    and (p_job->>'category') ~ '^[a-z]{2,16}$'
    and (p_job->>'target_asset') ~ '^[a-z0-9][a-z0-9._-]{0,127}$'
    and (p_job->>'entitlement_ref') ~ '^[A-Za-z0-9:._@/-]{1,200}$'
    and (p_job->>'history') ~ '^h[0-9a-f]{24}$'
    and (p_job->>'identity_version') ~ '^(0|[1-9][0-9]{0,5})$'
    and (p_job->>'canon_version') ~ '^(0|[1-9][0-9]{0,5})$'
    and (p_job->>'profile') ~ '^[a-z0-9-]{1,32}$'
    and (p_job->>'try') in ('1', '2')
    and (p_job->>'ordinal') ~ '^[1-9][0-9]{0,5}$'
    and (p_job->>'logical_key') = 'gen:' || (p_job->>'category') || ':' || (p_job->>'target_asset') || ':'
          || substr(encode(sha256(convert_to('hobbies-ent:v1:' || (p_job->>'entitlement_ref'), 'UTF8')), 'hex'), 1, 16) || ':'
          || (p_job->>'history') || ':' || (p_job->>'identity_version') || ':' || (p_job->>'canon_version') || ':'
          || (p_job->>'profile') || ':t' || (p_job->>'try') || '#' || (p_job->>'ordinal'),
    false)
$$;

-- External review F02: a job id names ONE request forever. Every intent that carries this job id, and every JOB_BIND of
-- it (final closeout F02), must be the same job (same key apart from its try, same entitlement, same app). A second
-- phone re-plans with its OWN new job id. True when the job id is free or bound to this very request.
create function fin.job_bound(p_job_id text, p_logical_key text, p_entitlement_ref text, p_app text) returns boolean
language sql stable security definer set search_path = fin, pg_catalog as $$
  select not exists (select 1 from fin.ledger l where l.type = 'INTENT' and l.payload->'job'->>'job_id' = p_job_id
    and (regexp_replace(l.payload->>'logical_key', ':t[12]#', ':t#') is distinct from regexp_replace(p_logical_key, ':t[12]#', ':t#')
         or l.payload->>'entitlement_ref' is distinct from p_entitlement_ref
         or l.payload->'job'->>'app' is distinct from p_app))
  and not exists (select 1 from fin.ledger l where l.type = 'JOB_BIND' and l.payload->>'job_id' = p_job_id
    and (regexp_replace(l.payload->>'logical_key', ':t[12]#', ':t#') is distinct from regexp_replace(p_logical_key, ':t[12]#', ':t#')
         or l.payload->>'entitlement_ref' is distinct from p_entitlement_ref
         or l.payload->>'app' is distinct from p_app))
$$;

-- Final closeout F02: binds a job id to its request in ONE locked step, before the runner does anything else with the
-- job (create an intent, or only retrieve what the journal already has). False = the id already names another request.
-- An id that an intent or an earlier binding already carries needs no new entry; otherwise one JOB_BIND entry (no money).
create function fin.bind_job(p_job_id text, p_logical_key text, p_entitlement_ref text, p_app text) returns boolean
language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
begin
  perform fin._lock();
  if coalesce(p_job_id, '') !~ '^job_[0-9a-f]{32}$' or coalesce(p_logical_key, '') !~ '^gen:.+:t[12]#[1-9][0-9]{0,5}$'
     or coalesce(p_entitlement_ref, '') !~ '^[A-Za-z0-9:._@/-]{1,200}$'
     or coalesce(p_app, '') not in ('com.hobbies.tracker', 'com.hobbies.tracker.test') then
    raise exception 'fin: bad job binding';
  end if;
  if not fin.job_bound(p_job_id, p_logical_key, p_entitlement_ref, p_app) then return false; end if;
  if not exists (select 1 from fin.ledger l where l.type = 'INTENT' and l.payload->'job'->>'job_id' = p_job_id)
     and not exists (select 1 from fin.ledger l where l.type = 'JOB_BIND' and l.payload->>'job_id' = p_job_id) then
    perform fin._append('JOB_BIND', null, null, null, null, null, 0, null, jsonb_build_object(
      'job_id', p_job_id, 'logical_key', p_logical_key, 'entitlement_ref', p_entitlement_ref, 'app', p_app));
  end if;
  return true;
end $$;

-- One product generation job -> one intent (P4-13a). The route (provider account, model, quote and every billable
-- dimension's price and maximum) comes from the gateway's owner-approved route table, never from the phone.
-- Refused: a PRIVATE job (G09: prayer and private habit records never become generation requests), a Hobbies Test job on
-- any provider but the mock ("test mode can't charge production"), a malformed or inconsistent key, a duplicate key
-- (a deliberate redo is the next ordinal), and everything create_intent refuses (approval scope, old exchange rate).
create function fin.create_job_intent(p_job jsonb, p_approval text, p_route jsonb, p_fx_rate numeric, p_fx_date date)
returns text language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
declare id text := fin._mint('fint'); ap fin.v_approval; worst bigint;
begin
  perform fin._lock();
  if p_job is null or jsonb_typeof(p_job) <> 'object' then raise exception 'fin: job must be an object'; end if;
  if coalesce(p_job->>'privacy', '') <> 'ORDINARY' then
    raise exception 'fin: only ORDINARY jobs can be generated (a PRIVATE job never leaves the phone, G09)';
  end if;
  if coalesce(p_job->>'job_id', '') !~ '^job_[0-9a-f]{32}$' then raise exception 'fin: bad job id'; end if;
  if coalesce(p_job->>'app', '') not in ('com.hobbies.tracker', 'com.hobbies.tracker.test') then raise exception 'fin: unknown app'; end if;
  if p_job->>'app' = 'com.hobbies.tracker.test' and coalesce(p_route->>'provider_account', '') not in ('mock-provider', 'mock-provider-b') then
    raise exception 'fin: a Hobbies Test job can only use the mock provider (test mode never charges)';
  end if;
  if coalesce(p_job->>'entitlement_ref', '') !~ '^[A-Za-z0-9:._@/-]{1,200}$' or p_job->>'entitlement_ref' like '%..%'
     or coalesce(p_job->>'target_asset', '') like '%..%' then
    raise exception 'fin: bad entitlement ref or target asset';
  end if;
  if not fin._job_key_ok(p_job) then raise exception 'fin: logical key does not match the job (or a field is missing)'; end if;
  if not fin.job_bound(p_job->>'job_id', p_job->>'logical_key', p_job->>'entitlement_ref', p_job->>'app') then
    raise exception 'fin: job id % already names another request (a new request needs its own job id)', p_job->>'job_id'
      using errcode = 'P0414';
  end if;
  if p_route->>'category' is distinct from p_job->>'category' or p_route->>'profile' is distinct from p_job->>'profile' then
    raise exception 'fin: the route is not for this job''s category and quality profile';
  end if;
  if exists (select 1 from fin.ledger where type = 'INTENT' and payload->>'logical_key' = p_job->>'logical_key') then
    raise exception 'fin: duplicate logical key % (refused; a deliberate redo needs the next ordinal)', p_job->>'logical_key'
      using errcode = '23505';
  end if;
  -- Try 2 only after try 1 has ENDED (D135, review A-F2): try 1's intent exists, is not cancelled, had at least one
  -- attempt, and none of its attempts is still open (reserved, sending, received or held at worst case). An uncertain
  -- try 1 is never "retried": it waits for its answer or the reconciliation. (Whether try 1's picture was good is the
  -- runner's check: the journal can't see the bytes.)
  if p_job->>'try' = '2' then
    declare t1 fin.v_intent;
    begin
      select * into t1 from fin.v_intent
        where logical_key = regexp_replace(p_job->>'logical_key', ':t2#([0-9]+)$', ':t1#\1');
      if not found or t1.status = 'ABANDONED'
         or not exists (select 1 from fin.v_attempt a where a.intent = t1.id)
         or exists (select 1 from fin.v_attempt a where a.intent = t1.id and a.state in ('RESERVED','SENDING','RECEIVED','HELD')) then
        raise exception 'fin: try 1 has not ended (try 2 starts only after try 1 failed; an uncertain try is never retried)'
          using errcode = 'P0413';
      end if;
    end;
  end if;
  select * into ap from fin.v_approval where v_approval.id = p_approval;
  if not found then raise exception 'fin: unknown approval'; end if;
  if ap.provider_account is distinct from p_route->>'provider_account' or ap.model is distinct from p_route->>'model' then
    raise exception 'fin: provider account or model is outside the approval (a provider switch needs a new approval)';
  end if;
  if not ((p_job->>'category') = any (ap.categories)) then raise exception 'fin: category % is outside the approval', p_job->>'category'; end if;
  if not fin._fx_ok(p_fx_date) then raise exception 'fin: exchange rate is missing or too old'; end if;
  worst := fin.worst_case(p_route->'dims', (p_route->>'fee')::numeric, p_fx_rate);
  perform fin._append('INTENT', ap.account, p_approval, id, null, null, worst, null, jsonb_build_object(
    'logical_key', p_job->>'logical_key', 'category', p_job->>'category',
    'provider_account', p_route->>'provider_account', 'model', p_route->>'model',
    'quote_version', p_route->>'quote_version', 'quote_date', p_route->>'quote_date', 'dims', p_route->'dims',
    'fee', coalesce((p_route->>'fee')::numeric, 0), 'fx_rate', p_fx_rate, 'fx_date', p_fx_date,
    'privacy_class', 'ORDINARY', 'entitlement_ref', p_job->>'entitlement_ref',
    'job', jsonb_build_object('job_id', p_job->>'job_id', 'history', p_job->>'history', 'app', p_job->>'app',
                              'target_asset', p_job->>'target_asset', 'try', p_job->>'try', 'route', p_route->>'id', 'route_version', p_route->>'version',
                              'identity_version', p_job->>'identity_version', 'canon_version', p_job->>'canon_version')));
  return id;
end $$;

-- What the journal knows about one logical key (the phone's "ask again", never a resend): the intent, its status, each
-- attempt's state and output checksum, and the read-only receipt. Null when the key was never seen.
create function fin.job_status(p_logical_key text) returns jsonb language sql stable security definer set search_path = fin, pg_catalog as $$
  select case when i.id is null then null else jsonb_build_object(
    'intent', i.id, 'status', i.status, 'account', i.account, 'worst_cents', i.worst_cents,
    'job', (select l.payload->'job' from fin.ledger l where l.type = 'INTENT' and l.intent = i.id),
    'attempts', coalesce((select jsonb_agg(jsonb_build_object('attempt', a.id, 'n', a.n, 'state', a.state,
                                   'output_sha256', a.output_sha256,
                                   -- A picture that arrived after the timeout (or by callback) is kept as LATE_ANSWER:
                                   -- it is this try's result too, so it is delivered, never paid for again (review A-F1).
                                   'late_sha256', a.late_answer->>'output_sha256',
                                   -- Sent to the provider (MARK_SENDING): an attempt released without being sent does
                                   -- not use up the try (internal verification M-01).
                                   'sent', exists (select 1 from fin.ledger l where l.attempt = a.id and l.type = 'MARK_SENDING')) order by a.n)
                          from fin.v_attempt a where a.intent = i.id), '[]'::jsonb),
    'receipt', fin.receipt(i.id),
    -- Final closeout F03: the journal position this read saw (one statement = one snapshot). A try 2 reserves only
    -- with it (fin.reserve_try), so a try-1 picture recorded after the runner looked is never paid over.
    'seen_seq', (select h.seq from fin.head h where h.id = 1)) end
  from (select 1) one left join fin.v_intent i on i.logical_key = p_logical_key
$$;

-- Review A-F3: the general create_intent stays for the lab's own requests (P4-10 'lab_image:' keys), but it can no
-- longer mint a product job's key (those go through create_job_intent and its checks) nor a PRIVATE request (G09).
create or replace function fin.create_intent(p_logical_key text, p_approval text, p_category text, p_provider_account text, p_model text,
                                  p_quote_version text, p_quote_date date, p_dims jsonb, p_fee numeric,
                                  p_fx_rate numeric, p_fx_date date, p_privacy_class text, p_entitlement_ref text default null)
returns text language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
declare id text := fin._mint('fint'); ap fin.v_approval; worst bigint;
begin
  perform fin._lock();
  if p_logical_key is null or p_logical_key !~ '^[a-z0-9_:/.-]+#[0-9]+$' then
    raise exception 'fin: logical key must be <category:target:profile>#<ordinal>';
  end if;
  if p_logical_key like 'gen:%' then
    raise exception 'fin: a generation job''s key is created only through create_job_intent';
  end if;
  if upper(coalesce(p_privacy_class, '')) like '%PRIVATE%' then
    raise exception 'fin: a PRIVATE request never leaves the phone (G09)';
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

-- The operational month's notices (D132/D133, BUD-01): read-outs only, nothing changes. €8 notice; at €10 the one
-- question "allow up to €20 this month?"; for a raised month 80 % and 100 % of the new total. Committed = spent +
-- reserved + held (an uncertain charge counts at its worst case). "€10" and "100 %" mean the month is full: what is
-- committed has reached the cap minus its safety margin. A month that is not open answers open = false.
create function fin.notices(p_win text) returns jsonb language plpgsql stable security definer set search_path = fin, pg_catalog as $$
declare acc text := 'OPERATIONAL/' || p_win; ceil bigint; com bigint;
begin
  if p_win is null or p_win !~ '^[0-9]{4}-(0[1-9]|1[0-2])$' then raise exception 'fin: month must be yyyy-mm'; end if;
  ceil := fin.ceiling_of(acc);
  if ceil is null then return jsonb_build_object('month', p_win, 'open', false); end if;
  com := fin.committed_of(acc);
  return jsonb_build_object('month', p_win, 'open', true, 'frozen', fin.frozen_of(acc)) || fin._notice_flags(ceil, com);
end $$;

-- The notice rules alone (pure, so their edges are tested exactly). "Full" = what is committed has reached the cap minus
-- its safety margin (D132: margin = max(€1, 5 %)), so for the standing €10 month the "allow up to €20?" question comes at
-- €9.00 committed, which is when the next picture no longer fits.
create function fin._notice_flags(p_ceil bigint, p_com bigint) returns jsonb language sql immutable set search_path = fin, pg_catalog as $$
  select jsonb_build_object('ceiling_cents', p_ceil, 'committed_cents', p_com,
    'usable_left_cents', greatest(p_ceil - fin.margin_of(p_ceil) - p_com, 0),
    'notice_8', p_com >= 800,
    'ask_raise_at_10', p_ceil <= 1000 and p_com >= p_ceil - fin.margin_of(p_ceil),
    'raised', p_ceil > 1000,
    'raised_80', p_ceil > 1000 and p_com * 100 >= p_ceil * 80,
    'raised_100', p_ceil > 1000 and p_com >= p_ceil - fin.margin_of(p_ceil),
    'max_month_cents', 2000)
$$;

-- External review F01: ONE sent attempt per generation try, decided inside the journal lock. A product try is its own intent
-- (try 2 = its own key), so once a try has had an attempt (whatever became of it: settled, disposed, released or still
-- open) the try is over: a worker that created the intent and resumed late never reserves again. The lab's own intents
-- (P4-09b / P4-10 'lab_image:' keys) keep their contract: a released attempt may be retried up to the approval's maximum.
alter function fin.reserve(text, text) rename to _reserve_any;
revoke all on function fin._reserve_any(text, text) from public;
do $$ begin
  if exists (select 1 from pg_roles where rolname = 'fin_gateway') then
    execute 'revoke all on function fin._reserve_any(text, text) from fin_gateway';
  end if;
end $$;

-- Final closeout F03: try 1 of this try-2 intent got a picture (on time or late) recorded AFTER journal position p_seq.
create function fin._t1_picture_after(p_intent text, p_seq bigint) returns boolean
language sql stable set search_path = fin, pg_catalog as $$
  select exists (select 1 from fin.v_intent i2
                   join fin.v_intent i1 on i1.logical_key = regexp_replace(i2.logical_key, ':t2#([0-9]+)$', ':t1#\1')
                   join fin.ledger l on l.intent = i1.id and l.type in ('RECEIVED', 'LATE_ANSWER')
                                    and l.payload->>'output_sha256' is not null
                  where i2.id = p_intent and i2.logical_key ~ '^gen:.+:t2#[0-9]+$' and l.seq > coalesce(p_seq, -1))
$$;

create function fin._reserve_gen(p_intent text, p_worker text) returns jsonb
language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
begin
  perform fin._lock();
  -- Counted: every attempt that was sent (it may have cost money or brought a picture) or is not yet released. An
  -- attempt released without ever being sent (its lease ran out after a crash, or it was refused before sending) cost
  -- nothing and reached no provider, so it does not use up the try (internal verification M-01).
  if exists (select 1 from fin.v_intent i where i.id = p_intent and i.logical_key like 'gen:%')
     and exists (select 1 from fin.v_attempt a where a.intent = p_intent
                   and (a.state <> 'RELEASED' or exists (select 1 from fin.ledger l where l.attempt = a.id and l.type = 'MARK_SENDING'))) then
    return '{"ok":false,"reason":"this generation try already had its one attempt (never sent again; a new try is its own intent)","one_attempt":true}';
  end if;
  return fin._reserve_any(p_intent, p_worker);
end $$;

-- The gateway's reserve. A product try 2 reserves only through fin.reserve_try (with the runner's view of try 1).
create function fin.reserve(p_intent text, p_worker text) returns jsonb
language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
begin
  perform fin._lock();
  if exists (select 1 from fin.v_intent i where i.id = p_intent and i.logical_key ~ '^gen:.+:t2#[0-9]+$') then
    return '{"ok":false,"reason":"a try 2 reserves only with the runner''s view of try 1 (fin.reserve_try)"}';
  end if;
  return fin._reserve_gen(p_intent, p_worker);
end $$;

-- Final closeout F03: reserve with the journal position at which the runner checked try 1 (job_status seen_seq). A try-1
-- picture recorded after that position is checked first: nothing is reserved or sent, the runner looks again.
create function fin.reserve_try(p_intent text, p_worker text, p_t1_seen bigint) returns jsonb
language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
begin
  perform fin._lock();
  if p_t1_seen is null or p_t1_seen > (select h.seq from fin.head h where h.id = 1) then
    return '{"ok":false,"reason":"no valid view of try 1 (nothing reserved)"}';
  end if;
  if fin._t1_picture_after(p_intent, p_t1_seen) then
    return '{"ok":false,"reason":"try 1''s picture arrived after the runner looked; it is checked first (nothing sent)","t1_picture":true}';
  end if;
  return fin._reserve_gen(p_intent, p_worker);
end $$;

-- Final closeout F03: the last check before sending, in the same lock as fin.record_answer. A try 2 whose try 1 got a
-- picture after this reservation is never sent: the reservation is released at once (free; it never reached the
-- provider, so the try is not used up) and the runner checks try 1's picture first.
alter function fin.mark_sending(text, text, text, text) rename to _mark_sending_any;
revoke all on function fin._mark_sending_any(text, text, text, text) from public;
do $$ begin
  if exists (select 1 from pg_roles where rolname = 'fin_gateway') then
    execute 'revoke all on function fin._mark_sending_any(text, text, text, text) from fin_gateway';
  end if;
end $$;

create function fin.mark_sending(p_attempt text, p_worker text, p_provider_account text, p_model text) returns boolean
language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
declare a fin.v_attempt; rs bigint;
begin
  perform fin._lock();
  select * into a from fin.v_attempt where id = p_attempt;
  if found and a.state = 'RESERVED' and a.lease_owner = fin._lease(p_worker) then
    select max(l.seq) into rs from fin.ledger l where l.attempt = a.id and l.type = 'RESERVE';
    if fin._t1_picture_after(a.intent, rs) then
      perform fin._append('RELEASE', a.account, a.approval, a.intent, a.id, null, 0, a.win, jsonb_build_object(
        'reason', 'try 1''s picture arrived after this reservation; never sent', 'documented_free_refusal', false));
      return false;
    end if;
  end if;
  return fin._mark_sending_any(p_attempt, p_worker, p_provider_account, p_model);
end $$;

-- External review F03: an answer that arrives after the owner DISPOSED a held attempt is kept as that attempt's
-- LATE_ANSWER (its picture is the try's result); no money moves. Otherwise exactly as journal.sql.
create or replace function fin.record_answer(p_attempt text, p_provider_account text, p_provider_request_id text, p_usage jsonb, p_output_sha256 text,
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
  elsif a.state = 'HELD' or (a.state = 'DISPOSED' and a.provider_request_id is null) then
    if a.late_answer is null then
      perform fin._append('LATE_ANSWER', a.account, a.approval, a.intent, a.id, null, 0, a.win, jsonb_build_object(
        'provider_account', p_provider_account, 'provider_request_id', p_provider_request_id, 'usage', p_usage,
        'output_sha256', p_output_sha256));
      return 'LATE_ANSWER';
    end if;
    return 'DUPLICATE';
  elsif a.state = 'DISPOSED' then
    return 'DUPLICATE';   -- disposed after its answer was recorded: nothing more is kept, no money moves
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

-- External review F03: cancelling a product job is ONE locked step. A try whose attempt already received its picture
-- (on time or late, booked or not yet) is never cancelled; otherwise fin.cancel holds what was sent and releases what was not, and
-- the answer reports exactly what stays booked: held and spent cents of the try, and whether anything was sent.
create function fin.cancel_job(p_logical_key text, p_worker text) returns jsonb
language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
declare i fin.v_intent; r jsonb := '[]';
begin
  perform fin._lock();
  select * into i from fin.v_intent where logical_key = p_logical_key;
  if not found then
    return jsonb_build_object('cancelled', true, 'intent', null, 'sent', false, 'held_cents', 0, 'spent_cents', 0, 'changed', '[]'::jsonb);
  end if;
  -- Internal verification V-01/V-02: a picture that has ARRIVED (recorded, not yet settled; or late, on a held try) is
  -- the try's result as well: it will be booked and delivered, so the try is never cancelled, whatever its state.
  if exists (select 1 from fin.v_attempt a where a.intent = i.id
               and (a.output_sha256 is not null or a.late_answer->>'output_sha256' is not null)) then
    return jsonb_build_object('cancelled', false, 'intent', i.id, 'reason', 'its picture already arrived (kept, never undone)');
  end if;
  if i.status <> 'ABANDONED' then r := fin.cancel(i.id, p_worker, false); end if;
  return jsonb_build_object('cancelled', true, 'intent', i.id, 'changed', r,
    'sent', exists (select 1 from fin.ledger l join fin.v_attempt a on a.id = l.attempt where a.intent = i.id and l.type = 'MARK_SENDING'),
    'held_cents', (select coalesce(sum(m.held_cents), 0) from fin.v_money m where m.intent = i.id),
    'reserved_cents', (select coalesce(sum(m.reserved_cents), 0) from fin.v_money m where m.intent = i.id),
    'spent_cents', (select coalesce(sum(m.spent_cents), 0) from fin.v_money m where m.intent = i.id));
end $$;

-- DEFERRED P4-09b V4-7 (closed here): every amount leaves as TEXT, so an independent checker never loses precision
-- (finance/verify.mjs reads it with BigInt). Everything else is exactly as before; import_row accepts both.
create or replace function fin.export_rows() returns setof jsonb language sql stable security definer set search_path = fin, pg_catalog as $$
  select jsonb_build_object('seq', l.seq, 'type', l.type, 'account', l.account, 'approval', l.approval, 'intent', l.intent,
    'attempt', l.attempt, 'recon', l.recon, 'amount', l.amount::text, 'win', l.win, 'actor', l.actor,
    'at', to_char(l.at at time zone 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'), 'payload_text', l.payload::text,
    'prev_hash', l.prev_hash, 'hash', l.hash)
  from fin.ledger l order by l.seq
$$;

reset role;
