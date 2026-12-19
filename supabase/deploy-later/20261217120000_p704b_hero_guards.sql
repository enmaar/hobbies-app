-- P7-04b server drafts (D600-D604): hero safety rules on the server. NOT A MIGRATION YET and NOT DEPLOYED.
-- Proven only on a throwaway local PostgreSQL with made-up users (supabase/tests/p704b-db.test.mjs). Going live is a
-- rule-8 owner card in the P7-13 deploy order (D281): move this file into supabase/migrations/ then, AFTER the P4-06
-- migration (20261209100000_p406_ids_wire.sql) and BEFORE 20261217120100_p704b_wire2.sql. Additive: no table, column,
-- row or id is added, removed or re-keyed; only functions and one trigger. Safe to run twice.
--
-- What it adds (DEFERRED P7-04a-2..-4, -6, -7; P4-06 review round 1; design reports/P7-04_design.md 4.2, 4.3, 4.5):
--   D600  the hero and its display row (`rpg/*`) are never deleted online: hobbies_write answers 'invalid', and a
--         direct write (an old client before the B04b strict step, the service role) is ignored by the trigger
--         records_keep_rpg, the B04b way (no error, so the rest of an old client's statement still goes through).
--   D601  a title or session number the database would refuse gets a per-row 'invalid' in hobbies_write instead of an
--         error for the whole call (records_check_ids stays as the backstop).
--   D602  `heroFormat` on the server: a hero of an unreadable or OLDER format never replaces the online hero
--         (hobbies_write, hobbies_restore_commit; records_keep_rpg ignores such a direct write too), with the phone's
--         reading (HeroSections.formatOf) except that only ASCII spaces, tabs and line breaks are trimmed (stricter).
--         Full protection of the direct table path still relies on the B04b strict step (deploy-later, release order).
--   D603  the writer claim can be bound to what the phone inspected: the hero row's rev, the save history (epoch) and
--         the caller's own hero format, checked under the profile lock; old calls (two arguments) work as before.
--   D604  one consistent read for readers (hobbies_hero_read: head + hero summary + display row + freshness) and a
--         narrowed hobbies_head hero (allow-list, no seed/claimed/stable/log/look ids at all).
-- No web page or connector reads hero_view or hobbies_hero_read until the G09 re-approval (P7-06).
--
-- Rollback (by hand, owner approval): run the P4-06 migration again (it restores hobbies_write, hobbies_restore_commit
-- and hobbies_head) and B04b's hobbies_restore_stage (20261201120000_b04b_reliable_sync.sql), then:
--   drop trigger if exists records_keep_rpg on public.records; drop function if exists public.records_keep_rpg();
--   drop function if exists public.hobbies_hero_read(uuid); drop function if exists public.hobbies_hero_public(jsonb);
--   drop function if exists public.hobbies_hero_summary(jsonb);
--   drop function if exists public.hobbies_merged(jsonb, jsonb, jsonb); drop function if exists public.hobbies_hero_safe(jsonb); drop function if exists public.hobbies_hero_zones(jsonb); drop function if exists public.hobbies_hero_format(jsonb);
--   drop function if exists public.hobbies_claim_hero(text, integer, uuid, bigint, text, integer);
--   and the B04b claim function (20261201120000_b04b_reliable_sync.sql, hobbies_claim_hero + its grants) again. The
--   B04b rollback script (deploy-later/20261201140000_b04b_rollback.sql) drops only the 3-argument claim: after this
--   draft is live, drop the 6-argument one by hand as well.

-- ---------------------------------------------------------------- the hero's format (same reading as the phone)

-- HeroSections.formatOf: a missing `heroFormat` is 1 (every hero before P7-04a); an explicit null, a fraction, a sign,
-- more than 6 digits, 0 or anything that isn't a number or a digit text is unreadable (null). Not an object: null.
create or replace function public.hobbies_hero_format(p jsonb) returns integer
language sql immutable set search_path = '' as $$
  select case
    when jsonb_typeof(p) is distinct from 'object' then null
    when not (p ? 'heroFormat') then 1
    when jsonb_typeof(p -> 'heroFormat') not in ('number', 'string') then null
    when btrim(p ->> 'heroFormat', E' \t\n\r') !~ '^[0-9]{1,6}$' then null
    when btrim(p ->> 'heroFormat', E' \t\n\r')::integer < 1 then null
    else btrim(p ->> 'heroFormat', E' \t\n\r')::integer
  end
$$;

-- ---------------------------------------------------------------- D600: the hero is never deleted online

-- hobbies_write, a direct UPDATE/INSERT by an old client, the service role: an `rpg` row never becomes deleted and
-- never changes its kind or id (ChatGPT closeout F07). Named so it runs after records_check_ids and before records_rev (triggers of one event run in
-- name order). A plain SQL DELETE is NOT guarded here (an account removal cascades through it); no client sends one,
-- and the B04b strict step revokes direct writes. An old deleted hero can still come back through a profile
-- replacement (hobbies_restore_commit; hobbies_undelete takes titles and sessions only).
-- Deploy note: the owner's manual SQL repair of a hero row must set hobbies.rpc = on (or it is silently ignored).
-- Review round 1 (F3): like B04b's records_rev, a direct write that isn't allowed is IGNORED (no error), so an old
-- client's statement that also touches titles still writes those. Inside the hobbies_* functions (which check first)
-- it would be a bug: raised. A direct write also never lowers the hero's format or makes it unreadable (D602 backstop).
create or replace function public.records_keep_rpg() returns trigger
language plpgsql set search_path = '' as $$
declare
  rpc boolean := coalesce(current_setting('hobbies.rpc', true), '') = 'on';
begin
  if tg_op = 'UPDATE' and old.kind = 'rpg' and (new.kind, new.id) is distinct from (old.kind, old.id) then
    if rpc then raise exception 'A hero row keeps its kind and id (%).', left(old.id, 40) using errcode = '42501'; end if;
    return null;
  end if;
  if new.kind <> 'rpg' then return new; end if;
  if new.deleted and (tg_op = 'INSERT' or not old.deleted) then
    if rpc then raise exception 'The hero is never deleted online (%).', left(new.id, 40) using errcode = '42501'; end if;
    return null;
  end if;
  if not rpc and tg_op = 'UPDATE' and new.id = 'hero' and not old.deleted
     and (public.hobbies_hero_format(new.data) is null
          or coalesce(public.hobbies_hero_format(new.data) < public.hobbies_hero_format(old.data), true)) then
    return null;
  end if;
  return new;
end $$;

drop trigger if exists records_keep_rpg on public.records;
create trigger records_keep_rpg before insert or update on public.records
  for each row execute function public.records_keep_rpg();

-- ---------------------------------------------------------------- D600-D602: writes and the profile replacement

-- The payload a 'merge' writes onto an existing row: the row's data with every key of the write whose value differs
-- from the write's base (exactly step 2 of hobbies_write).
create or replace function public.hobbies_merged(p_cur jsonb, p_data jsonb, p_base jsonb) returns jsonb
language sql immutable set search_path = '' as $$
  select coalesce(p_cur, '{}'::jsonb) || coalesce((select jsonb_object_agg(k, p_data -> k) from jsonb_object_keys(p_data) k
                                                   where (p_data -> k) is distinct from (p_base -> k)), '{}'::jsonb)
$$;

-- hobbies_write and hobbies_restore_commit exactly as in P4-06 (20261209100000_p406_ids_wire.sql), with the P7-04b
-- blocks added (each marked "P7-04b"); nothing else changes.

create or replace function public.hobbies_write(
  p_writes jsonb,
  p_atomic boolean default true,
  p_op_id text default null,
  p_op_hash text default null,
  p_epoch text default null,
  p_device text default null,
  p_source text default 'phone',
  p_user uuid default null,
  p_hero_gen integer default null
) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
  v_user uuid := public.hobbies_caller(p_user);
  h public.sync_heads%rowtype;
  op public.sync_ops%rowtype;
  op_found boolean := false;
  w jsonb;
  cur public.records%rowtype;
  n integer;
  i integer;
  verdict text[];
  results jsonb := '[]'::jsonb;
  failed boolean := false;
  k text;
  merged jsonb;
  activated jsonb := '[]'::jsonb;
  a jsonb;
  front integer;
  out_row public.records%rowtype;
  v_mode text;
  v_kind text;
  v_id text;
  v_deleted boolean;
  v_data jsonb;
  v_eff jsonb;
  v_t text;
begin
  if p_source is null or p_source not in ('phone', 'web', 'claude') then p_source := 'phone'; end if;
  if jsonb_typeof(p_writes) is distinct from 'array' then
    return jsonb_build_object('status', 'invalid', 'message', 'p_writes must be a list');
  end if;
  n := jsonb_array_length(p_writes);
  if n = 0 or n > 500 then
    return jsonb_build_object('status', 'invalid', 'message', 'between 1 and 500 writes per call');
  end if;
  if p_op_id is not null and (length(p_op_id) = 0 or length(p_op_id) > 200) then
    return jsonb_build_object('status', 'invalid', 'message', 'operation id too long');
  end if;

  -- One writer at a time per profile (also orders the change numbers).
  insert into public.sync_heads (user_id) values (v_user) on conflict (user_id) do nothing;
  select * into h from public.sync_heads where user_id = v_user for update;

  if p_epoch is distinct from h.epoch then
    return jsonb_build_object('status', 'epoch', 'epoch', h.epoch, 'head', h.rev);
  end if;

  if p_op_id is not null then
    select * into op from public.sync_ops where user_id = v_user and op_id = p_op_id;
    if found then
      if op.op_hash is distinct from p_op_hash then
        return jsonb_build_object('status', 'mismatch', 'message', 'This operation id was already used for a different request.');
      end if;
      if op.epoch is not distinct from h.epoch then
        return jsonb_build_object('status', 'duplicate', 'result', op.result, 'head', h.rev, 'heroGen', h.hero_gen);
      end if;
      -- Applied in a save history that was replaced since. Its answer doesn't count here.
      if exists (select 1 from public.records r where r.user_id = v_user and r.kind = 'log' and not r.deleted and r.data ->> 'opId' = p_op_id) then
        update public.sync_ops set epoch = h.epoch where user_id = v_user and op_id = p_op_id;
        return jsonb_build_object('status', 'duplicate', 'result', op.result, 'head', h.rev, 'heroGen', h.hero_gen);
      end if;
      return jsonb_build_object('status', 'stale', 'head', h.rev, 'heroGen', h.hero_gen,
        'message', 'This change was made before your online profile was replaced, and it is not part of the profile now. Nothing was changed.');
    end if;
  end if;

  perform set_config('hobbies.device', coalesce(p_device, ''), true);
  perform set_config('hobbies.rpc', 'on', true);

  -- 1. Check every write first (nothing is written yet).
  verdict := array_fill('ok'::text, array[n]);
  for i in 0 .. n - 1 loop
    w := p_writes -> i;
    v_kind := w ->> 'kind'; v_id := w ->> 'id'; v_mode := coalesce(w ->> 'mode', 'replace');
    if v_kind is null or v_kind not in ('item', 'log', 'prefs', 'rpg', 'status') or v_id is null or length(v_id) = 0 or length(v_id) > 100
       or v_mode not in ('replace', 'merge', 'create', 'delete', 'put')
       or (v_mode <> 'delete' and jsonb_typeof(w -> 'data') is distinct from 'object')
       or (v_mode = 'put' and v_kind <> 'status') then
      verdict[i + 1] := 'invalid'; continue;
    end if;
    -- P7-04b (D600, P7-04a-4): the hero and its display row are never deleted online, by anyone (writer included).
    if v_kind = 'rpg' and v_mode = 'delete' then verdict[i + 1] := 'invalid'; continue; end if;
    -- P7-04b ChatGPT closeout F01: every write of a call is checked against the state BEFORE the call, so a row is
    -- targeted at most once per call (two replaces with one base_rev would otherwise both pass). The one exception is a
    -- SESSION: one write of it followed by deletes of it, which the web Undo sends (a replace with base_rev as a
    -- compare-and-set witness, then the delete, in one atomic call: web/opsb.js). A title written and deleted in one
    -- call (which would demote the real pick and orphan a session of the same call) is refused (internal check N2/N3).
    if exists (select 1 from jsonb_array_elements(p_writes) with ordinality x(e, ord)
               where ord - 1 <> i and e ->> 'kind' = v_kind and e ->> 'id' = v_id
                 and (v_kind <> 'log'
                      or (v_mode <> 'delete' and (coalesce(e ->> 'mode', 'replace') <> 'delete' or ord - 1 < i))
                      or (v_mode = 'delete' and coalesce(e ->> 'mode', 'replace') <> 'delete' and ord - 1 > i))) then
      -- 'conflict', not 'invalid': a web title create whose new number clashes with a title edited in the same call
      -- (createTitle: new pick + old pick demoted) must still be retried with a fresh number (D127).
      verdict[i + 1] := 'conflict'; continue;
    end if;
    -- P7-04b ChatGPT closeout F02: the display row is bound to the hero row it describes. Without `heroRev` (or null)
    -- it is taken only in the same call as its hero, AFTER it (so its rev is the higher one); with `heroRev` it is sent
    -- alone and must name the live hero row's current rev. So a delayed or misordered view never reads as fresh.
    -- P7-06 C1 (D606): today's display row `hero_today` is bound the same way.
    if v_kind = 'rpg' and v_id in ('hero_view', 'hero_today') then
      if jsonb_typeof(w -> 'data' -> 'heroRev') is null or jsonb_typeof(w -> 'data' -> 'heroRev') = 'null' then
        if not exists (select 1 from jsonb_array_elements(p_writes) with ordinality x(e, ord)
                       where ord - 1 < i and e ->> 'kind' = 'rpg' and e ->> 'id' = 'hero') then
          verdict[i + 1] := 'invalid'; continue;
        end if;
      elsif jsonb_typeof(w -> 'data' -> 'heroRev') <> 'number'
            or exists (select 1 from jsonb_array_elements(p_writes) x(e) where e ->> 'kind' = 'rpg' and e ->> 'id' = 'hero')
            or (w -> 'data' ->> 'heroRev') is distinct from
               (select r.rev::text from public.records r where r.user_id = v_user and r.kind = 'rpg' and r.id = 'hero' and not r.deleted) then
        verdict[i + 1] := 'invalid'; continue;
      end if;
    end if;
    select * into cur from public.records r where r.user_id = v_user and r.kind = v_kind and r.id = v_id;
    if not found then cur := null; end if;

    -- P4-06 closeout round 2: a set-aside title or session (a live row with a safe number that is not readable as
    -- itself), a session of a set-aside title, and a session that would join a set-aside title are never changed by any
    -- write (delete included): 'aside'. Rows under an old key spelling ("007") are no title of any number and stay
    -- editable and deletable as D126 decided. Round 3: a create onto any existing row is left to the create check below
    -- (a clash, 'conflict', nothing written), so the web and Claude try a fresh number (D127) and the phone pauses (D44).
    if v_kind in ('item', 'log') and not (v_mode = 'create' and cur.id is not null) and (
         (cur.id is not null and not cur.deleted and public.hobbies_safe_id(cur.id) and not public.hobbies_row_ok(cur.kind, cur.id, cur.data, cur.deleted))
      or (v_kind = 'log' and exists (select 1 from public.records t where t.user_id = v_user and t.kind = 'item' and not t.deleted
            and t.id in (cur.data ->> 'itemId', w -> 'data' ->> 'itemId') and public.hobbies_safe_id(t.id)
            and not public.hobbies_row_ok(t.kind, t.id, t.data, t.deleted)))) then
      verdict[i + 1] := 'aside'; continue;
    end if;

    -- P7-04b (D601, DEFERRED P4-06 review round 1): a title or session number the database would refuse is answered
    -- 'invalid' for that row (nothing written) instead of an error that refuses the whole call. Same rules as
    -- records_check_ids (which stays as the backstop), checked on the payload that would be written: for 'merge' onto
    -- an existing row, the merged one (ChatGPT closeout F06; hobbies_merged mirrors step 2 below).
    -- A create onto a row that exists is left to the create check below ('conflict': the web and Claude retry a fresh number).
    if v_kind in ('item', 'log') and not (v_mode = 'create' and cur.id is not null) then
      if cur.id is null and not public.hobbies_safe_id(v_id) then verdict[i + 1] := 'invalid'; continue; end if;
      v_eff := case when v_mode = 'merge' and cur.id is not null then public.hobbies_merged(cur.data, w -> 'data', w -> 'base') else w -> 'data' end;
      if v_mode <> 'delete' and jsonb_typeof(v_eff -> 'id') is distinct from 'null' and v_eff ? 'id'
         and (cur.id is null or (cur.data -> 'id') is distinct from (v_eff -> 'id'))
         and (v_eff ->> 'id') is distinct from v_id then
        verdict[i + 1] := 'invalid'; continue;
      end if;
      if v_mode <> 'delete' and v_kind = 'log' and v_eff ? 'itemId' and jsonb_typeof(v_eff -> 'itemId') is distinct from 'null'
         and (cur.id is null or (cur.data -> 'itemId') is distinct from (v_eff -> 'itemId'))
         and not public.hobbies_safe_id(v_eff ->> 'itemId') then
        verdict[i + 1] := 'invalid'; continue;
      end if;
    end if;

    if v_mode = 'delete' then continue; end if;
    if cur.id is not null and cur.deleted then verdict[i + 1] := 'deleted'; continue; end if;

    if v_mode = 'replace' then
      if (w -> 'base_rev') is null or jsonb_typeof(w -> 'base_rev') = 'null' then
        if cur.id is not null then verdict[i + 1] := 'conflict'; continue; end if;
      elsif cur.id is null or cur.rev is distinct from (w ->> 'base_rev')::bigint then
        verdict[i + 1] := 'conflict'; continue;
      end if;
    elsif v_mode = 'create' then
      if cur.id is not null and cur.data is distinct from (w -> 'data') then verdict[i + 1] := 'conflict'; continue; end if;
    end if;

    if v_kind = 'rpg' then
      if h.hero_writer is not null and h.hero_writer is distinct from p_device then verdict[i + 1] := 'not_writer'; continue; end if;
      if p_hero_gen is not null and p_hero_gen <> h.hero_gen then verdict[i + 1] := 'not_writer'; continue; end if;
      if p_device is null or length(p_device) = 0 then verdict[i + 1] := 'not_writer'; continue; end if;
      if v_mode <> 'replace' then verdict[i + 1] := 'invalid'; continue; end if;
      -- A hero without a class never replaces one that has a class (an empty new phone can't wipe the hero).
      if cur.id is not null and coalesce(cur.data ->> 'heroClass', '') <> '' and coalesce(w -> 'data' ->> 'heroClass', '') = '' then
        verdict[i + 1] := 'invalid'; continue;
      end if;
      -- P7-04b (D602, P7-04a-6 / design 4.2): a hero of an unreadable format, or of an OLDER format than the one stored
      -- online, never replaces it (an older app can't overwrite what a newer app wrote). The display row is not checked.
      if v_id = 'hero' then
        if public.hobbies_hero_format(w -> 'data') is null then verdict[i + 1] := 'invalid'; continue; end if;
        if cur.id is not null and not cur.deleted
           and (public.hobbies_hero_format(cur.data) is null
                or public.hobbies_hero_format(w -> 'data') < public.hobbies_hero_format(cur.data)) then
          verdict[i + 1] := 'invalid'; continue;
        end if;
      end if;
    end if;

    if v_kind = 'log' then
      -- A log needs its title: alive online, or written in this same call.
      if not exists (select 1 from public.records r where r.user_id = v_user and r.kind = 'item' and r.id = (w -> 'data' ->> 'itemId') and not r.deleted)
         and not exists (select 1 from jsonb_array_elements(p_writes) x where x ->> 'kind' = 'item' and x ->> 'id' = (w -> 'data' ->> 'itemId') and coalesce(x ->> 'mode', 'replace') <> 'delete') then
        verdict[i + 1] := 'deleted'; continue;
      end if;
    end if;

    if v_kind = 'item' and coalesce(w -> 'data' ->> 'status', '') = 'ACTIVE' and v_mode <> 'merge' then
      if exists (select 1 from jsonb_array_elements(p_writes) with ordinality x(e, ord)
                 where ord - 1 <> i and e ->> 'kind' = 'item' and coalesce(e ->> 'mode', 'replace') <> 'delete'
                   and e -> 'data' ->> 'status' = 'ACTIVE' and e -> 'data' ->> 'moment' = w -> 'data' ->> 'moment') then
        verdict[i + 1] := 'invalid'; continue; -- two current picks for one moment in one call
      end if;
    end if;
  end loop;

  -- P7-04b ChatGPT closeout F05: a session is written only if its title survives this call: a title write of this call
  -- that passed, or a live title online that this call doesn't delete. Otherwise 'deleted' (no orphan session, also in
  -- a non-atomic call). An atomic call that already has a refused row writes nothing anyway: its rows keep their own
  -- verdicts there, so the web Undo still tells "the title changed" (plan again) from "the session changed".
  for i in 0 .. n - 1 loop
    exit when p_atomic and exists (select 1 from unnest(verdict) v where v <> 'ok');
    w := p_writes -> i;
    if w ->> 'kind' = 'log' and coalesce(w ->> 'mode', 'replace') <> 'delete' and verdict[i + 1] = 'ok' then
      v_t := w -> 'data' ->> 'itemId';
      -- A title write of this call that was refused also refuses its session (it must not land on another device's
      -- title with that number, D44); a title deleted in this call never keeps a session of it.
      if not (exists (select 1 from jsonb_array_elements(p_writes) with ordinality x(e, ord)
                      where e ->> 'kind' = 'item' and e ->> 'id' = v_t and coalesce(e ->> 'mode', 'replace') <> 'delete' and verdict[ord] = 'ok')
              or (exists (select 1 from public.records r where r.user_id = v_user and r.kind = 'item' and r.id = v_t and not r.deleted)
                  and not exists (select 1 from jsonb_array_elements(p_writes) with ordinality x(e, ord)
                                  where e ->> 'kind' = 'item' and e ->> 'id' = v_t)))
         or exists (select 1 from jsonb_array_elements(p_writes) with ordinality x(e, ord)
                    where e ->> 'kind' = 'item' and e ->> 'id' = v_t and (coalesce(e ->> 'mode', 'replace') = 'delete' or verdict[ord] <> 'ok')) then
        verdict[i + 1] := 'deleted';
      end if;
    end if;
  end loop;

  -- P7-04b (D604, review round 1 F1): a display row is never written in a call whose hero row is refused, also in a
  -- non-atomic call (it would describe a hero that isn't online).
  if exists (select 1 from jsonb_array_elements(p_writes) with ordinality x(e, ord)
             where e ->> 'kind' = 'rpg' and e ->> 'id' = 'hero' and verdict[ord] <> 'ok') then
    for i in 0 .. n - 1 loop
      if p_writes -> i ->> 'kind' = 'rpg' and p_writes -> i ->> 'id' in ('hero_view', 'hero_today') and verdict[i + 1] = 'ok' then
        verdict[i + 1] := 'not_applied';
      end if;
    end loop;
  end if;

  if p_atomic and exists (select 1 from unnest(verdict) v where v <> 'ok') then
    failed := true;
  end if;

  -- 2. Write (all, or the ones that passed).
  for i in 0 .. n - 1 loop
    w := p_writes -> i;
    v_kind := w ->> 'kind'; v_id := w ->> 'id'; v_mode := coalesce(w ->> 'mode', 'replace');
    select * into cur from public.records r where r.user_id = v_user and r.kind = v_kind and r.id = v_id;
    if not found then cur := null; end if;
    if failed or verdict[i + 1] <> 'ok' then
      results := results || jsonb_build_object('kind', v_kind, 'id', v_id,
        'status', case when verdict[i + 1] = 'ok' then 'not_applied' else verdict[i + 1] end,
        'rev', cur.rev, 'deleted', cur.deleted, 'data', cur.data);
      continue;
    end if;

    if v_mode = 'delete' then
      if cur.id is null then
        insert into public.records (user_id, kind, id, data, deleted, updated_by)
          values (v_user, v_kind, v_id, coalesce(w -> 'data', '{}'::jsonb), true, p_source) returning * into out_row;
      elsif cur.deleted then
        out_row := cur;
      else
        update public.records r set deleted = true, updated_by = p_source
          where r.user_id = v_user and r.kind = v_kind and r.id = v_id returning * into out_row;
      end if;
      if v_kind = 'item' then
        -- Marked as deleted together with their title, so an explicit undelete of the title brings back exactly these.
        -- P4-06 closeout: a set-aside session (one that can't be read as a session of its own) is never touched.
        update public.records r set deleted = true, updated_by = p_source || '+cascade'
          where r.user_id = v_user and r.kind = 'log' and not r.deleted and r.data ->> 'itemId' = v_id
            and public.hobbies_row_ok(r.kind, r.id, r.data, r.deleted);
      end if;
    else
      if v_mode = 'merge' and cur.id is not null then
        merged := cur.data;
        for k in select jsonb_object_keys(w -> 'data') loop
          if (w -> 'data' -> k) is distinct from (w -> 'base' -> k) then
            merged := merged || jsonb_build_object(k, w -> 'data' -> k);
          end if;
        end loop;
        v_data := merged;
      else
        v_data := w -> 'data';
      end if;
      if v_kind = 'item' and v_data ->> 'status' = 'ACTIVE' and coalesce(cur.data ->> 'status', '') <> 'ACTIVE' then
        activated := activated || jsonb_build_object('id', v_id, 'moment', v_data ->> 'moment');
      end if;
      if v_kind = 'rpg' and h.hero_writer is null then
        update public.sync_heads set hero_writer = p_device, hero_gen = hero_gen + 1 where user_id = v_user returning * into h;
      end if;
      insert into public.records as r (user_id, kind, id, data, deleted, updated_by)
        values (v_user, v_kind, v_id, v_data, false, p_source)
        on conflict (user_id, kind, id) do update set data = excluded.data, deleted = false, updated_by = excluded.updated_by
        returning * into out_row;
    end if;
    results := results || jsonb_build_object('kind', v_kind, 'id', v_id, 'status', 'applied',
      'rev', out_row.rev, 'deleted', out_row.deleted, 'data', out_row.data);
  end loop;

  if failed then
    return jsonb_build_object('status', (select coalesce(min(v), 'conflict') from unnest(verdict) v where v <> 'ok'),
                              'results', results, 'head', h.rev, 'heroGen', h.hero_gen);
  end if;

  -- 3. One current pick per moment: a title that just became the pick moves the old pick to the front of Up next.
  for a in select * from jsonb_array_elements(activated) loop
    select coalesce(min((r.data ->> 'queueOrder')::integer), 0) - 1 into front
      from public.records r where r.user_id = v_user and r.kind = 'item' and not r.deleted
        and r.data ->> 'moment' = a ->> 'moment' and r.data ->> 'status' = 'UP_NEXT'
        and public.hobbies_row_ok(r.kind, r.id, r.data, r.deleted);
    front := least(front, -1);
    for out_row in
      update public.records r set data = r.data || jsonb_build_object('status', 'UP_NEXT', 'queueOrder', front), updated_by = p_source
        where r.user_id = v_user and r.kind = 'item' and not r.deleted and r.id <> (a ->> 'id')
          and r.data ->> 'moment' = a ->> 'moment' and r.data ->> 'status' = 'ACTIVE'
          -- P4-06 closeout: a set-aside row is never demoted (nobody can see or fix it as a title).
          and public.hobbies_row_ok(r.kind, r.id, r.data, r.deleted)
        returning r.*
    loop
      results := results || jsonb_build_object('kind', 'item', 'id', out_row.id, 'status', 'demoted',
        'rev', out_row.rev, 'deleted', false, 'data', out_row.data);
    end loop;
  end loop;

  select * into h from public.sync_heads where user_id = v_user;
  if p_op_id is not null then
    insert into public.sync_ops (user_id, op_id, op_hash, result, epoch)
      values (v_user, p_op_id, p_op_hash, jsonb_build_object('results', results), h.epoch)
      on conflict (user_id, op_id) do update set result = excluded.result, epoch = excluded.epoch, created_at = now();
  end if;
  return jsonb_build_object('status', case when exists (select 1 from unnest(verdict) v where v <> 'ok') then 'partial' else 'applied' end,
                            'results', results, 'head', h.rev, 'heroGen', h.hero_gen);
end $$;

create or replace function public.hobbies_restore_commit(
  p_restore_id text, p_expected_rev bigint, p_expected_count integer, p_new_epoch text, p_device text, p_user uuid default null
) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
  v_user uuid := public.hobbies_caller(p_user);
  h public.sync_heads%rowtype;
  op public.sync_ops%rowtype;
  staged integer;
  archived integer;
  result jsonb;
begin
  if p_new_epoch is null or length(p_new_epoch) < 8 or p_device is null or length(p_device) = 0 then
    return jsonb_build_object('status', 'invalid');
  end if;
  insert into public.sync_heads (user_id) values (v_user) on conflict (user_id) do nothing;
  select * into h from public.sync_heads where user_id = v_user for update;
  select * into op from public.sync_ops where user_id = v_user and op_id = 'restore:' || p_restore_id;
  if found then
    return jsonb_build_object('status', 'duplicate', 'result', op.result, 'head', h.rev, 'epoch', h.epoch);
  end if;
  if h.rev <> p_expected_rev then
    return jsonb_build_object('status', 'changed', 'head', h.rev,
      'message', 'The online profile changed after the preview. Look at the new preview and confirm again.');
  end if;
  select count(*) into staged from public.restore_stage where user_id = v_user and restore_id = p_restore_id;
  if staged <> p_expected_count then
    return jsonb_build_object('status', 'incomplete', 'staged', staged);
  end if;
  -- P4-06 closeout round 2: a save holding the key of a set-aside row (a live title or session not readable as itself,
  -- or a session of a set-aside title) would overwrite it: nothing is replaced and nothing is recorded ('aside'). Only rows
  -- with a safe number can be set aside: old key spellings ("007") keep working, restore included (D126).
  if exists (select 1 from public.restore_stage s join public.records r on r.user_id = s.user_id and r.kind = s.kind and r.id = s.id
             where s.user_id = v_user and s.restore_id = p_restore_id and s.kind in ('item', 'log') and not r.deleted
               and public.hobbies_safe_id(r.id)
               and (not public.hobbies_row_ok(r.kind, r.id, r.data, r.deleted)
                    or (r.kind = 'log' and exists (select 1 from public.records t where t.user_id = v_user and t.kind = 'item' and not t.deleted
                          and t.id = r.data ->> 'itemId' and public.hobbies_safe_id(t.id) and not public.hobbies_row_ok(t.kind, t.id, t.data, t.deleted))))) then
    return jsonb_build_object('status', 'aside',
      'message', 'This save has the number of an online title or session that can''t be read as itself. Nothing was replaced.');
  end if;

  -- Internal check N1: rows staged before this draft (or by hand) that carry another hero row than the hero itself.
  if exists (select 1 from public.restore_stage s where s.user_id = v_user and s.restore_id = p_restore_id and s.kind = 'rpg' and s.id <> 'hero') then
    return jsonb_build_object('status', 'invalid', 'message', 'The save carries a hero row it may not restore. Nothing was replaced.');
  end if;
  -- P7-04b (D602): the save's hero must be readable and of the same or a newer format than a readable online hero (an
  -- older app can't replace what a newer app wrote). A hero online that no app can read (malformed format) is what this
  -- replacement is for, so it doesn't block it.
  if exists (select 1 from public.restore_stage s where s.user_id = v_user and s.restore_id = p_restore_id and s.kind = 'rpg' and s.id = 'hero'
             and (public.hobbies_hero_format(s.data) is null
                  or exists (select 1 from public.records r where r.user_id = v_user and r.kind = 'rpg' and r.id = 'hero' and not r.deleted
                             and public.hobbies_hero_format(r.data) > public.hobbies_hero_format(s.data)))) then
    return jsonb_build_object('status', 'invalid',
      'message', 'The online hero was made by a newer version of the app. Update the app first. Nothing was replaced.');
  end if;

  insert into public.records_archive (archive_id, user_id, kind, id, data, deleted, rev)
    select p_restore_id, user_id, kind, id, data, deleted, rev from public.records
    where user_id = v_user and kind in ('item', 'log', 'prefs', 'rpg')
    on conflict do nothing;
  get diagnostics archived = row_count;

  perform set_config('hobbies.allow_undelete', 'on', true);
  perform set_config('hobbies.device', p_device, true);
  perform set_config('hobbies.rpc', 'on', true);
  update public.sync_heads set hero_writer = p_device, hero_gen = hero_gen + 1, epoch = p_new_epoch, updated_at = now()
    where user_id = v_user;

  -- P4-06 closeout: set-aside rows (not readable as a title or session of their own) stay exactly as they are.
  update public.records r set deleted = true, updated_by = 'phone'
    where r.user_id = v_user and r.kind in ('item', 'log') and not r.deleted
      and public.hobbies_row_ok(r.kind, r.id, r.data, r.deleted)
      -- ... and so do the sessions of a set-aside title (they can't belong to the save that replaces the profile).
      and not (r.kind = 'log' and exists (select 1 from public.records t where t.user_id = v_user and t.kind = 'item' and not t.deleted
               and t.id = r.data ->> 'itemId' and not public.hobbies_row_ok(t.kind, t.id, t.data, t.deleted)))
      and not exists (select 1 from public.restore_stage s where s.user_id = v_user and s.restore_id = p_restore_id and s.kind = r.kind and s.id = r.id);
  insert into public.records as r (user_id, kind, id, data, deleted, updated_by)
    select v_user, s.kind, s.id, s.data, false, 'phone' from public.restore_stage s
    where s.user_id = v_user and s.restore_id = p_restore_id
    on conflict (user_id, kind, id) do update set data = excluded.data, deleted = false, updated_by = 'phone';
  delete from public.restore_stage where user_id = v_user and restore_id = p_restore_id;

  select * into h from public.sync_heads where user_id = v_user;
  result := jsonb_build_object('status', 'replaced', 'head', h.rev, 'epoch', h.epoch, 'heroGen', h.hero_gen,
    'count', staged, 'archived', archived, 'archiveId', p_restore_id);
  insert into public.sync_ops (user_id, op_id, op_hash, result, epoch) values (v_user, 'restore:' || p_restore_id, null, result, p_new_epoch);
  return result;
end $$;

-- ---------------------------------------------------------------- ChatGPT closeout F03: staging under the profile lock

-- B04b's staging (20261201120000_b04b_reliable_sync.sql), with three changes (the third: of the hero rows only `hero`
-- itself may be staged, internal check N1): it takes the same profile lock as the
-- commit (sync_heads row, FOR UPDATE), so staged rows can't change between the commit's checks (D602) and the rows it
-- applies; and a restore id whose replacement already finished can't be staged again ('duplicate', nothing staged).
create or replace function public.hobbies_restore_stage(p_restore_id text, p_rows jsonb, p_user uuid default null) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
  v_user uuid := public.hobbies_caller(p_user);
begin
  if p_restore_id is null or length(p_restore_id) < 8 or length(p_restore_id) > 100 or jsonb_typeof(p_rows) is distinct from 'array' then
    return jsonb_build_object('status', 'invalid');
  end if;
  if exists (select 1 from jsonb_array_elements(p_rows) e
             where e ->> 'kind' not in ('item', 'log', 'prefs', 'rpg') or coalesce(e ->> 'id', '') = '' or jsonb_typeof(e -> 'data') is distinct from 'object'
                -- Internal check N1: of the hero rows a save carries only the hero itself. Its display row is written by
                -- the phone after the replacement (view-only write, bound to the hero), never restored (it would read fresh).
                or (e ->> 'kind' = 'rpg' and e ->> 'id' <> 'hero')) then
    return jsonb_build_object('status', 'invalid');
  end if;
  insert into public.sync_heads (user_id) values (v_user) on conflict (user_id) do nothing;
  perform 1 from public.sync_heads where user_id = v_user for update;
  if exists (select 1 from public.sync_ops where user_id = v_user and op_id = 'restore:' || p_restore_id) then
    return jsonb_build_object('status', 'duplicate', 'message', 'This replacement already finished. Nothing was staged.');
  end if;
  insert into public.restore_stage (user_id, restore_id, kind, id, data)
    select v_user, p_restore_id, e ->> 'kind', e ->> 'id', e -> 'data' from jsonb_array_elements(p_rows) e
    on conflict (user_id, restore_id, kind, id) do update set data = excluded.data, staged_at = now();
  return jsonb_build_object('status', 'staged',
    'count', (select count(*) from public.restore_stage where user_id = v_user and restore_id = p_restore_id));
end $$;

-- ---------------------------------------------------------------- D603: the claim bound to what the phone inspected

-- B04b's claim, plus three optional checks under the profile lock (all null = exactly the B04b claim, so phones that
-- call it with two arguments work as before):
--   p_hero_rev     the live hero row's rev the phone inspected; 0 = no live hero row (none, or an old deleted one,
--                  which the phone treats as absent too): another rev = 'changed';
--   p_epoch        the save history the phone inspected: another one = 'changed' (with p_hero_rev, null = no history);
--   p_hero_format  the newest hero format the caller can read: an online hero that is newer or unreadable = 'newer'
--                  (checked first, also for the device that is already the writer).
-- Any answer but 'claimed' leaves the writer as it is; the phone treats it as "kept by another phone" (safe).
drop function if exists public.hobbies_claim_hero(text, integer, uuid);
create or replace function public.hobbies_claim_hero(
  p_device text, p_expected_gen integer, p_user uuid default null,
  p_hero_rev bigint default null, p_epoch text default null, p_hero_format integer default null
) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
  v_user uuid := public.hobbies_caller(p_user);
  h public.sync_heads%rowtype;
  hero public.records%rowtype;
begin
  -- ChatGPT closeout F04: a missing generation is invalid (it used to compare as "unknown" and let the claim through).
  if p_device is null or length(p_device) = 0 or length(p_device) > 100 or p_expected_gen is null
     or (p_hero_rev is not null and p_hero_rev < 0) or (p_hero_format is not null and p_hero_format < 1) then
    return jsonb_build_object('status', 'invalid');
  end if;
  insert into public.sync_heads (user_id) values (v_user) on conflict (user_id) do nothing;
  select * into h from public.sync_heads where user_id = v_user for update;
  select * into hero from public.records r where r.user_id = v_user and r.kind = 'rpg' and r.id = 'hero';
  if not found then hero := null; end if;
  if p_hero_format is not null and hero.id is not null and not hero.deleted
     and coalesce(public.hobbies_hero_format(hero.data) > p_hero_format, true) then
    return jsonb_build_object('status', 'newer', 'heroGen', h.hero_gen, 'heroRev', hero.rev);
  end if;
  -- ChatGPT closeout F04: the supplied bindings are checked before the current-writer shortcut. A BOUND claim
  -- (p_hero_rev given) always binds the save history: p_epoch null means "no history yet" and differs from a set one.
  -- A legacy claim (no p_hero_rev) compares the history only when p_epoch is given, as before.
  if (p_hero_rev is not null and (p_epoch is distinct from h.epoch
                                  or (case when hero.id is null or hero.deleted then 0 else hero.rev end) <> p_hero_rev))
     or (p_hero_rev is null and p_epoch is not null and p_epoch is distinct from h.epoch) then
    return jsonb_build_object('status', 'changed', 'heroGen', h.hero_gen, 'heroWriter', h.hero_writer,
                              'heroRev', case when hero.id is null or hero.deleted then 0 else hero.rev end, 'epoch', h.epoch);
  end if;
  if h.hero_writer = p_device then
    return jsonb_build_object('status', 'claimed', 'heroGen', h.hero_gen);
  end if;
  if h.hero_gen <> p_expected_gen then
    return jsonb_build_object('status', 'changed', 'heroGen', h.hero_gen, 'heroWriter', h.hero_writer,
                              'heroRev', case when hero.id is null or hero.deleted then 0 else hero.rev end, 'epoch', h.epoch);
  end if;
  update public.sync_heads set hero_writer = p_device, hero_gen = hero_gen + 1, updated_at = now()
    where user_id = v_user returning * into h;
  return jsonb_build_object('status', 'claimed', 'heroGen', h.hero_gen);
end $$;

-- ---------------------------------------------------------------- D604: what readers may see of the hero

-- The summary keys that may be shown (cloud/HeroView.kt SUMMARY_KEYS: hobby-only numbers and tier names, D279 = A), as
-- HeroView.summaryOf shows them: text stays text; a whole number beyond 2^53 - 1 (that still fits the phone's 64-bit
-- Long) becomes its digits as text; any other number beyond it, and every other value, is left out.
create or replace function public.hobbies_hero_safe(v jsonb) returns jsonb
language sql immutable set search_path = '' as $$
  select case
    when jsonb_typeof(v) = 'string' then v
    when jsonb_typeof(v) <> 'number' then null
    when abs((v #>> '{}')::numeric) <= 9007199254740991 then v
    when (v #>> '{}') ~ '^-?[0-9]+$' and abs((v #>> '{}')::numeric) <= 9223372036854775807
      then to_jsonb(trunc((v #>> '{}')::numeric)::text)
    else null
  end
$$;

create or replace function public.hobbies_hero_summary(p jsonb) returns jsonb
language sql immutable set search_path = '' as $$
  select coalesce(jsonb_object_agg(k, public.hobbies_hero_safe(p -> k)), '{}'::jsonb)
  from unnest(array['class', 'level', 'xp', 'xpToNextLevel', 'gold', 'home', 'weapon', 'armor', 'title', 'stickersOwned',
                    'stickersTotal', 'houseTier', 'wornWeapon', 'wornArmor', 'wornHome']) k
  where jsonb_typeof(p) = 'object' and public.hobbies_hero_safe(p -> k) is not null
$$;

-- The hero as previews and readers may see it: heroClass and name (text only), heroFormat (as stored, and only when
-- present, so a missing format still reads as 1 and is never turned into an unreadable null), the top-level gold (the
-- phone's preview falls back to it) and the allow-listed summary. Never the seed, claims, stable sections, log, perks,
-- the worn look's id or anything private.
create or replace function public.hobbies_hero_public(p jsonb) returns jsonb
language sql immutable set search_path = '' as $$
  select case when jsonb_typeof(p) is distinct from 'object' then null else
    coalesce((select jsonb_object_agg(k, p -> k) from unnest(array['heroClass', 'name']) k where jsonb_typeof(p -> k) = 'string'), '{}'::jsonb)
    || case when p ? 'heroFormat' then jsonb_build_object('heroFormat', p -> 'heroFormat') else '{}'::jsonb end
    || case when jsonb_typeof(p -> 'gold') = 'number' and public.hobbies_hero_safe(p -> 'gold') is not null
            then jsonb_build_object('gold', public.hobbies_hero_safe(p -> 'gold')) else '{}'::jsonb end
    || case when p ? 'summary' then jsonb_build_object('summary', public.hobbies_hero_summary(p -> 'summary')) else '{}'::jsonb end
  end
$$;

-- The time-zone history as `{from, zone}` entries only (HeroView.zonesOf: from a whole number 0 .. 2^53 - 1, zone text).
create or replace function public.hobbies_hero_zones(p jsonb) returns jsonb
language sql immutable set search_path = '' as $$
  select coalesce(jsonb_agg(jsonb_build_object('from', z -> 'from', 'zone', z -> 'zone') order by o), '[]'::jsonb)
  from jsonb_array_elements(case when jsonb_typeof(p) = 'array' then p else '[]'::jsonb end) with ordinality x(z, o)
  where jsonb_typeof(z) = 'object' and jsonb_typeof(z -> 'from') = 'number' and jsonb_typeof(z -> 'zone') = 'string'
    and (z ->> 'zone') <> '' and (z ->> 'from') ~ '^[0-9]{1,16}$' and (z ->> 'from')::numeric <= 9007199254740991
$$;

-- The profile head as in P4-06, with the hero narrowed to hobbies_hero_public (design 4.3: an allow-list instead of
-- P4-06's deny-list). The phone's recovery preview line (heroClass, summary.level, summary.gold) still works.
create or replace function public.hobbies_head(p_user uuid default null) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
  v_user uuid := public.hobbies_caller(p_user);
  h public.sync_heads%rowtype;
  w public.hobbies_wire%rowtype;
begin
  select * into h from public.sync_heads where user_id = v_user;
  select * into w from public.hobbies_wire limit 1;
  return jsonb_build_object(
    'rev', coalesce(h.rev, 0),
    'epoch', h.epoch,
    'heroWriter', h.hero_writer,
    'heroGen', coalesce(h.hero_gen, 0),
    'items', (select count(*) from public.records where user_id = v_user and kind = 'item' and not deleted),
    'logs', (select count(*) from public.records where user_id = v_user and kind = 'log' and not deleted),
    'hero', (select public.hobbies_hero_public(data) from public.records where user_id = v_user and kind = 'rpg' and id = 'hero' and not deleted),
    'wire', w.wire,
    'wireMin', w.wire_min
  );
end $$;

-- ONE consistent read for web and Claude (P7-04a-7): the head, the hero's public part and the display row, from a
-- single snapshot (one SQL statement), plus the freshness rule of HeroView.shown decided on the server:
--   fresh = the view and the hero are both live, view.v = 2 (P7-06 C1), view.heroGen = head.heroGen, view.epoch = head.epoch, and
--           the view describes this hero: a view sent alone names it (view.heroRev = hero.rev); a view sent in one call
--           with its hero (heroRev null or absent) has view.rev > hero.rev.
-- The view's data is returned only when fresh: otherwise readers show the hero part labelled "updating from your
-- phone" (or "from an older app" without a view), never stale view numbers. `fresh` is necessary, not sufficient:
-- readers still read the view strictly (HeroView.read: exact keys, required fields, numbers beyond 2^53 as text).
-- A view left over from before a profile replacement (P7-04a-2) has the old epoch: not fresh.
-- P7-06 C1 (D606): today's row `hero_today` with the same rule (todayFresh; its data only when fresh); whether it is of
-- today's game day is the reader's check (web day rules), never the server's.
-- ChatGPT closeout F06 (P7-06 C1): `v` and `heroGen` must be JSON numbers in both checks ("2" as text is not fresh).
-- Display only: nothing reads rewards, claims or money from it (R3).
create or replace function public.hobbies_hero_read(p_user uuid default null) returns jsonb
language sql stable security definer set search_path = '' as $$
  with u as (select public.hobbies_caller(p_user) as id),
  h as (select s.* from public.sync_heads s, u where s.user_id = u.id),
  hero as (select r.* from public.records r, u where r.user_id = u.id and r.kind = 'rpg' and r.id = 'hero'),
  v as (select r.* from public.records r, u where r.user_id = u.id and r.kind = 'rpg' and r.id = 'hero_view'),
  t as (select r.* from public.records r, u where r.user_id = u.id and r.kind = 'rpg' and r.id = 'hero_today'),
  w as (select * from public.hobbies_wire limit 1),
  ft as (select coalesce((select not hero.deleted and not t.deleted and jsonb_typeof(t.data) = 'object'
                                and jsonb_typeof(t.data -> 'v') = 'number' and jsonb_typeof(t.data -> 'heroGen') = 'number'
                                and (t.data ->> 'v') = '1'
                                and (t.data ->> 'heroGen') = coalesce((select hero_gen from h), 0)::text
                                and (t.data ->> 'epoch') is not distinct from (select epoch from h)
                                and case when jsonb_typeof(t.data -> 'heroRev') is null or jsonb_typeof(t.data -> 'heroRev') = 'null'
                                         then t.rev > hero.rev
                                         else jsonb_typeof(t.data -> 'heroRev') = 'number' and (t.data ->> 'heroRev') = hero.rev::text end
                         from hero, t), false) as fresh),
  f as (select coalesce((select not hero.deleted and not v.deleted and jsonb_typeof(v.data) = 'object'
                                and jsonb_typeof(v.data -> 'v') = 'number' and jsonb_typeof(v.data -> 'heroGen') = 'number'
                                and (v.data ->> 'v') = '2'
                                and (v.data ->> 'heroGen') = coalesce((select hero_gen from h), 0)::text
                                and (v.data ->> 'epoch') is not distinct from (select epoch from h)
                                and case when jsonb_typeof(v.data -> 'heroRev') is null or jsonb_typeof(v.data -> 'heroRev') = 'null'
                                         then v.rev > hero.rev
                                         else jsonb_typeof(v.data -> 'heroRev') = 'number' and (v.data ->> 'heroRev') = hero.rev::text end
                         from hero, v), false) as fresh)
  select jsonb_build_object(
    'head', jsonb_build_object('rev', coalesce((select rev from h), 0), 'epoch', (select epoch from h),
                               'heroGen', coalesce((select hero_gen from h), 0),
                               'wire', (select wire from w), 'wireMin', (select wire_min from w)),
    'hero', (select jsonb_build_object('rev', rev, 'deleted', deleted, 'zones', public.hobbies_hero_zones(data -> 'stable' -> 'zones'))
                    || coalesce(public.hobbies_hero_public(data), '{}'::jsonb) from hero),
    'view', (select jsonb_build_object('rev', rev, 'deleted', deleted)
                    || case when (select fresh from f) then jsonb_build_object('data', data) else '{}'::jsonb end from v),
    'fresh', (select fresh from f),
    'today', (select jsonb_build_object('rev', rev, 'deleted', deleted)
                    || case when (select fresh from ft) then jsonb_build_object('data', data) else '{}'::jsonb end from t),
    'todayFresh', (select fresh from ft)
  )
$$;

revoke all on function public.records_keep_rpg() from public, anon, authenticated;
revoke all on function public.hobbies_claim_hero(text, integer, uuid, bigint, text, integer) from public, anon;
grant execute on function public.hobbies_claim_hero(text, integer, uuid, bigint, text, integer) to authenticated, service_role;
revoke all on function public.hobbies_head(uuid) from public, anon;
grant execute on function public.hobbies_head(uuid) to authenticated, service_role;
revoke all on function public.hobbies_hero_read(uuid) from public, anon;
grant execute on function public.hobbies_hero_read(uuid) to authenticated, service_role;
-- The pure helpers read no data; they are still only for signed-in callers and the service role.
revoke all on function public.hobbies_merged(jsonb, jsonb, jsonb) from public, anon;
grant execute on function public.hobbies_merged(jsonb, jsonb, jsonb) to authenticated, service_role;
revoke all on function public.hobbies_restore_stage(text, jsonb, uuid) from public, anon;
grant execute on function public.hobbies_restore_stage(text, jsonb, uuid) to authenticated, service_role;
revoke all on function public.hobbies_hero_format(jsonb) from public, anon;
revoke all on function public.hobbies_hero_safe(jsonb) from public, anon;
revoke all on function public.hobbies_hero_summary(jsonb) from public, anon;
revoke all on function public.hobbies_hero_public(jsonb) from public, anon;
revoke all on function public.hobbies_hero_zones(jsonb) from public, anon;
grant execute on function public.hobbies_hero_format(jsonb) to authenticated, service_role;
grant execute on function public.hobbies_hero_safe(jsonb) to authenticated, service_role;
grant execute on function public.hobbies_hero_summary(jsonb) to authenticated, service_role;
grant execute on function public.hobbies_hero_public(jsonb) to authenticated, service_role;
grant execute on function public.hobbies_hero_zones(jsonb) to authenticated, service_role;
