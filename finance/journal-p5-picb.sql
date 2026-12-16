-- P5-PICb1 (D525, plan master-kit/reports/P5-PICb_plan.md §3.1): a waiting job's exchange rate can be refreshed.
-- Applied after journal.sql + journal-p4-13.sql + journal-p5-pic.sql by a new install, and by finance/upgrade.mjs to an
-- existing journal (loss-free: the upgrade writes no ledger entry).
--
-- Closes the P5-PICa known limit 1 (DEFERRED MUST before the P5-PICb deployment): an intent created with a rate that
-- later became older than fx_max_age_days (4) could never reserve again ("exchange rate too old") under its own key.
-- fin.refresh_intent_fx gives such an intent today's rate as ONE chained INTENT_FX entry, only while no attempt of it
-- was ever sent, so a try is always reserved, sent and settled at the same rate.

set role fin_owner;
set search_path = fin, pg_catalog;

alter table fin.ledger drop constraint ledger_type_check;
alter table fin.ledger add constraint ledger_type_check check (type in (
    'GENESIS','APPROVE','REVOKE','TRANSFER','RAISE','OPERATIONAL_START','MONTH_OPEN','FREEZE','UNFREEZE',
    'INTENT','INTENT_STATUS','RESERVE','MARK_SENDING','RECEIVED','LATE_ANSWER','HOLD','RELEASE','SETTLE','DISPOSE',
    'ADJUST','UNMATCHED_CHARGE','RECON_OPEN','RECON','RESOLVE','CONTRADICTION','JOB_BIND','INTENT_FX'));

-- The intent's rate, rate date and worst case are those of its latest INTENT_FX entry, else of the INTENT row itself.
-- Same columns, same order and types as journal.sql's view (CREATE OR REPLACE keeps every grant and dependent view).
create or replace view fin.v_intent as
select i.intent as id, i.payload->>'logical_key' as logical_key, i.account, i.approval,
       i.payload->>'category' as category, i.payload->>'provider_account' as provider_account, i.payload->>'model' as model,
       i.payload->>'quote_version' as quote_version, (i.payload->>'quote_date')::date as quote_date,
       i.payload->'dims' as dims, (i.payload->>'fee')::numeric as fee,
       coalesce((fx.payload->>'fx_rate')::numeric, (i.payload->>'fx_rate')::numeric) as fx_rate,
       coalesce((fx.payload->>'fx_date')::date, (i.payload->>'fx_date')::date) as fx_date,
       coalesce(fx.amount, i.amount) as worst_cents, i.payload->>'privacy_class' as privacy_class,
       i.payload->>'entitlement_ref' as entitlement_ref, i.at as created_at,
       coalesce((select s.payload->>'status' from fin.ledger s where s.type = 'INTENT_STATUS' and s.intent = i.intent
                 order by s.seq desc limit 1), 'ACTIVE') as status
from fin.ledger i
left join lateral (select f.payload, f.amount from fin.ledger f where f.type = 'INTENT_FX' and f.intent = i.intent
                   order by f.seq desc limit 1) fx on true
where i.type = 'INTENT';

-- Gives a waiting, never-sent intent a newer exchange rate. Returns {"ok":true,...} or {"ok":false,"reason":..}.
-- Refused (nothing written) unless, in this one locked step:
--   * the intent is ACTIVE or DEFERRED_BUDGET;
--   * every attempt it has is RELEASED and none was ever marked sending (no reservation at the old rate is open,
--     and nothing reached a provider: settle_from_usage always uses the rate its try was reserved at);
--   * the new date is later than the intent's current date and is itself fresh (fin._fx_ok);
--   * nothing on its way is frozen (review A-2: a frozen journal writes nothing new here);
--   * the new rate is within 15 % of the current one. A bigger jump is treated as a broken rate source: refused, and the
--     journal freezes for the owner ONCE per intent (review B-3): after the owner unfreezes, the same intent is refused
--     again without a new freeze (it waits; the owner cancels or re-queues it), so no freeze loop and no row pile-up.
-- The worst case is recomputed only from the INTENT row's own dims and fee (never from a newer route table).
create function fin.refresh_intent_fx(p_intent text, p_rate numeric, p_date date) returns jsonb
language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
declare i fin.v_intent; v_worst bigint;
begin
  perform fin._lock();
  select * into i from fin.v_intent where id = p_intent;
  if not found then return '{"ok":false,"reason":"unknown intent"}'; end if;
  if i.status not in ('ACTIVE', 'DEFERRED_BUDGET') then
    return jsonb_build_object('ok', false, 'reason', 'intent is ' || i.status);
  end if;
  if exists (select 1 from fin.v_attempt where intent = p_intent and state <> 'RELEASED') then
    return '{"ok":false,"reason":"an attempt of this intent is open or has ended; its rate stays"}';
  end if;
  if exists (select 1 from fin.ledger m join fin.ledger r on r.attempt = m.attempt and r.type = 'RESERVE'
             where m.type = 'MARK_SENDING' and r.intent = p_intent) then
    return '{"ok":false,"reason":"an attempt of this intent was sent; its rate stays"}';
  end if;
  if fin.frozen_of(i.account) then return '{"ok":false,"reason":"frozen"}'; end if;
  if p_date is null or p_rate is null then return '{"ok":false,"reason":"no rate"}'; end if;
  if p_date <= i.fx_date then return '{"ok":false,"reason":"the rate is not newer"}'; end if;
  if not fin._fx_ok(p_date) then return '{"ok":false,"reason":"exchange rate is missing or too old"}'; end if;
  if p_rate <= 0 or abs(p_rate - i.fx_rate) > i.fx_rate * 0.15 then
    if exists (select 1 from fin.ledger f where f.type = 'FREEZE' and f.account is null
               and f.payload->>'reason' = 'exchange rate jump above 15 % offered for ' || p_intent) then
      return '{"ok":false,"reason":"the new rate differs more than 15 % from the last one; this job waits for the owner"}';
    end if;
    perform fin._freeze(null, 'exchange rate jump above 15 % offered for ' || p_intent);
    return '{"ok":false,"reason":"the new rate differs more than 15 % from the last one; the journal is frozen for the owner","frozen":true}';
  end if;
  v_worst := fin.worst_case(i.dims, i.fee, p_rate);
  perform fin._append('INTENT_FX', i.account, i.approval, i.id, null, null, v_worst, null, jsonb_build_object(
    'fx_rate', p_rate, 'fx_date', p_date, 'old_fx_rate', i.fx_rate, 'old_fx_date', i.fx_date,
    'old_worst_cents', i.worst_cents, 'worst_cents', v_worst));
  return jsonb_build_object('ok', true, 'worst_cents', v_worst, 'fx_date', p_date);
end $$;
revoke all on function fin.refresh_intent_fx(text, numeric, date) from public;

-- ChatGPT closeout F02 (D527): the rehearsal envelope, written at most ONCE, under the journal lock (so simultaneous
-- callers can't both pass a check), with a fixed identity and fixed limits that no caller can change: EUR 0.50 from
-- INITIAL/CREATION, at most EUR 0.25 a request, 6 requests, 2 tries, 7 days, category hero, the lab's OpenAI account
-- and the rehearsal route's model. Any earlier approval carrying the D527 source (also one written around this
-- function, or revoked) blocks a second one.
create function fin.approve_rehearsal_d527(p_owner_words text) returns text
language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
declare t timestamptz;
begin
  perform fin._lock();
  if exists (select 1 from fin.ledger where type = 'APPROVE' and payload->>'source' = 'P5-PICb1 rehearsal (D527)') then
    raise exception 'fin: the D527 rehearsal envelope already exists (it authorizes one)';
  end if;
  t := fin._now();
  return fin.approve('INITIAL/CREATION', 50, 'openai:hobbies-lab', 'gpt-image-2.5-flare', array['hero'], 25, 6, 2,
                     t, t + interval '7 days', p_owner_words, 'P5-PICb1 rehearsal (D527)', false);
end $$;
revoke all on function fin.approve_rehearsal_d527(text) from public;

-- The one D527 envelope, for the rehearsal run (fin_gateway): its id only when exactly one approval carries the D527
-- source, it is not revoked, and every limit is exactly the D527 one; otherwise null (the rehearsal refuses to run).
create function fin.rehearsal_approval() returns text
language sql stable security definer set search_path = fin, pg_catalog as $$
  select case when count(*) = 1 and bool_and(not revoked and account = 'INITIAL/CREATION' and amount_cents = 50
                   and provider_account = 'openai:hobbies-lab' and model = 'gpt-image-2.5-flare' and categories = array['hero']
                   and max_request_cents = 25 and max_requests = 6 and max_attempts = 2 and not standing
                   and extract(epoch from valid_until - valid_from) = 7 * 86400)
              then min(id) end
  from fin.v_approval where source = 'P5-PICb1 rehearsal (D527)'
$$;
revoke all on function fin.rehearsal_approval() from public;
