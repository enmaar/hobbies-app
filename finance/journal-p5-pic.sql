-- P5-PICa (D300, D306): the in-app picture gateway's journal additions. Applied after journal.sql + journal-p4-13.sql by
-- a new install, and by finance/upgrade.mjs to an existing journal (loss-free: no ledger entry is written by the upgrade).
--
-- The app gateway logs in as its OWN role, fin_app_gateway (finance/install.mjs GRANTS): exactly the product functions of
-- the lab's fin_gateway plus the capped month raise below, never approve, transfer, unfreeze or dispose. Either role can
-- be revoked alone.

set role fin_owner;
set search_path = fin, pg_catalog;

-- D306: the owner's tap in the real app may raise THIS month's cap (OPERATIONAL only) to EUR 12, 15 or 20 total.
-- The month comes from the database's own clock (Europe/Brussels), never from the phone: a pop-up shown for another month
-- (held at bedtime on the 31st, tapped on the 1st) is refused and asks again; so is a tap older than 10 minutes or from
-- the future. The raise itself is fin.raise_month (the same checks as the owner's admin raise: never above EUR 20, never
-- below what is already committed), with the actor fin_app_gateway and the words marked "app-owner-tap".
create function fin.app_month_raise(p_new_total bigint, p_shown_win text, p_tap_at timestamptz, p_words text) returns jsonb
language plpgsql volatile security definer set search_path = fin, pg_catalog as $$
declare v_win text := fin.brussels_month(now()); v_ceil bigint;
begin
  -- Review A-4: one raise at a time (two taps at once can never end in a LOWER cap); transaction-scoped, re-taken below.
  perform fin._lock();
  if p_shown_win is null or p_shown_win !~ '^[0-9]{4}-(0[1-9]|1[0-2])$' then raise exception 'fin: month must be yyyy-mm'; end if;
  if p_shown_win <> v_win then raise exception 'fin: the question was shown for another month; ask again'; end if;
  if p_tap_at is null or p_tap_at < now() - interval '10 minutes' or p_tap_at > now() + interval '1 minute' then
    raise exception 'fin: the tap is too old (or from the future); ask again';
  end if;
  if p_new_total is null or p_new_total not in (1200, 1500, 2000) then
    raise exception 'fin: the app may only offer 12, 15 or 20 EUR (a month can never exceed 20.00 EUR)';
  end if;
  v_ceil := fin.ceiling_of('OPERATIONAL/' || v_win);
  if v_ceil is not null and p_new_total <= v_ceil then raise exception 'fin: this month already allows that much'; end if;
  perform fin.raise_month(v_win, p_new_total,
    'app-owner-tap: ' || coalesce(nullif(left(regexp_replace(coalesce(p_words, ''), '[[:cntrl:]]', ' ', 'g'), 120), ''), 'raise'));
  return fin.notices(v_win);
end $$;
revoke all on function fin.app_month_raise(bigint, text, timestamptz, text) from public;

reset role;
