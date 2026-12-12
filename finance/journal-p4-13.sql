-- P4-13a (D154): the generation queue's side of the SAME journal (AM-01: no second ledger, nothing rewound).
-- Applied by finance/install.mjs right after journal.sql on a new journal, and by finance/upgrade.mjs on an existing one
-- (the Neon lab journal): the SAME file both ways, so a fresh install and an upgraded journal have identical functions.
-- It adds no table, no ledger type and no column: a product job's intent is an ordinary INTENT entry whose payload also
-- carries the job (job id, save history, app, target picture). Every ledger row already written stays byte-identical,
-- so the hash chain, the balances and every historical charge carry over exactly.

set role fin_owner;
set search_path = fin, pg_catalog;

-- A product job's logical key, as the phone builds it (GenKeys.logicalKey):
--   gen:<category>:<target asset id>:<entitlement hash 16 hex>:<save history h+24 hex>:<identity v>:<canon v>:<profile>:t<try>#<ordinal>
-- The same key = the same paid try of the same job forever (any phone, any restore); the journal refuses a second intent
-- for it. <try> (1 or 2, D154 (d)) is the job's paid try: a billed failure is retried at most once, as its own intent (so it
-- is counted and capped like any request); only the owner's re-queue starts a new <ordinal>.
create function fin._job_key_ok(p_job jsonb) returns boolean language sql immutable as $$
  select (p_job->>'logical_key') ~ '^gen:[a-z]{2,16}:[a-z0-9][a-z0-9._-]{0,127}:[0-9a-f]{16}:h[0-9a-f]{24}:[0-9]{1,6}:[0-9]{1,6}:[a-z0-9-]{1,32}:t[12]#[1-9][0-9]{0,5}$'
     and split_part(p_job->>'logical_key', ':', 2) = p_job->>'category'
     and split_part(p_job->>'logical_key', ':', 3) = p_job->>'target_asset'
     and split_part(p_job->>'logical_key', ':', 5) = p_job->>'history'
     and split_part(p_job->>'logical_key', ':', 8) = p_job->>'profile'
     and split_part(split_part(p_job->>'logical_key', ':', 9), '#', 1) = 't' || (p_job->>'try')
     and split_part(p_job->>'logical_key', '#', 2) = p_job->>'ordinal'
$$;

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
  if coalesce(p_job->>'entitlement_ref', '') !~ '^[A-Za-z0-9:._@/-]{1,200}$' then raise exception 'fin: bad entitlement ref'; end if;
  if not fin._job_key_ok(p_job) then raise exception 'fin: logical key does not match the job'; end if;
  if p_route->>'category' is distinct from p_job->>'category' or p_route->>'profile' is distinct from p_job->>'profile' then
    raise exception 'fin: the route is not for this job''s category and quality profile';
  end if;
  if exists (select 1 from fin.ledger where type = 'INTENT' and payload->>'logical_key' = p_job->>'logical_key') then
    raise exception 'fin: duplicate logical key % (refused; a deliberate redo needs the next ordinal)', p_job->>'logical_key'
      using errcode = '23505';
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
                              'target_asset', p_job->>'target_asset', 'try', p_job->>'try', 'route', p_route->>'id', 'route_version', p_route->>'version')));
  return id;
end $$;

-- What the journal knows about one logical key (the phone's "ask again", never a resend): the intent, its status, each
-- attempt's state and output checksum, and the read-only receipt. Null when the key was never seen.
create function fin.job_status(p_logical_key text) returns jsonb language sql stable security definer set search_path = fin, pg_catalog as $$
  select case when i.id is null then null else jsonb_build_object(
    'intent', i.id, 'status', i.status, 'account', i.account, 'worst_cents', i.worst_cents,
    'job', (select l.payload->'job' from fin.ledger l where l.type = 'INTENT' and l.intent = i.id),
    'attempts', coalesce((select jsonb_agg(jsonb_build_object('attempt', a.id, 'n', a.n, 'state', a.state,
                                   'output_sha256', a.output_sha256) order by a.n)
                          from fin.v_attempt a where a.intent = i.id), '[]'::jsonb),
    'receipt', fin.receipt(i.id)) end
  from (select 1) one left join fin.v_intent i on i.logical_key = p_logical_key
$$;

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
  return jsonb_build_object('month', p_win, 'open', true, 'ceiling_cents', ceil, 'committed_cents', com,
    'frozen', fin.frozen_of(acc),
    'usable_left_cents', greatest(ceil - fin.margin_of(ceil) - com, 0),
    'notice_8', com >= 800,
    -- "Full" = the next request no longer fits under the cap minus its safety margin (D132: €9 usable of €10).
    'ask_raise_at_10', ceil <= 1000 and com >= ceil - fin.margin_of(ceil),
    'raised', ceil > 1000,
    'raised_80', ceil > 1000 and com * 100 >= ceil * 80,
    'raised_100', ceil > 1000 and com >= ceil - fin.margin_of(ceil),
    'max_month_cents', 2000);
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
