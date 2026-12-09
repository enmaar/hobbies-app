-- P4-06 (D126, D129): safe title/session numbers and the wire version. ADDITIVE ONLY: no table, column, row or id is
-- removed, changed or re-keyed; rows that already exist keep their spelling and stay usable (edit, delete, restore).
-- NOT DEPLOYED: like the B04b migration it is deployed with the first real release, in the D85 order (rule 8).
-- Safe to run twice.

-- ---------------------------------------------------------------- D126: title and session numbers

-- A title or session number: plain digits, no leading zero, 1 .. 2^53 - 1 (the largest whole number JavaScript holds
-- exactly). So '007', '7.0', '1e3', '-7' and '9007199254740992' are not numbers here.
create or replace function public.hobbies_safe_id(p text) returns boolean
language sql immutable set search_path = '' as $$
  select case when p ~ '^[1-9][0-9]{0,15}$' then p::numeric <= 9007199254740991 else false end
$$;

-- P4-06 closeout (correction 4): whether a title or session row can be read as one of its own, exactly as the phone
-- (CloudRows.rowNumber), the web version and the Claude connector (ids.js rowNumber with the ->> texts) decide it:
-- the row's number is safe; a live row's own `id` field, when present and not null, spells that number exactly (its
-- text as stored, never a rounded value); a live session's `itemId`, when present and not null, spells a safe number.
-- Rows of other kinds are always readable here. A row that is not readable is SET ASIDE: nothing changes it by itself.
create or replace function public.hobbies_row_ok(p_kind text, p_id text, p_data jsonb, p_deleted boolean) returns boolean
language sql immutable set search_path = '' as $$
  select case
    when p_kind not in ('item', 'log') then true
    when not public.hobbies_safe_id(p_id) then false
    when coalesce(p_deleted, false) or jsonb_typeof(p_data) is distinct from 'object' then true
    when jsonb_typeof(p_data -> 'id') is not null and jsonb_typeof(p_data -> 'id') <> 'null' and (p_data ->> 'id') is distinct from p_id then false
    when p_kind = 'log' and jsonb_typeof(p_data -> 'itemId') is not null and jsonb_typeof(p_data -> 'itemId') <> 'null'
         and not public.hobbies_safe_id(p_data ->> 'itemId') then false
    else true
  end
$$;

-- Every NEW title or session row (any path: the safe functions, a restore, an old app's direct insert) must have a safe
-- number. On a new row, and on an update that CHANGES the field (review round 1), a live row's own `id` field (when
-- present and not null) must name that number and a session's `itemId` (when present and not null) must be safe.
-- Rows that already exist keep working as they are: an old row in an old spelling stays editable and deletable as long
-- as an edit doesn't change those fields. JSON null counts as absent, as on the phone, the web and in Claude.
create or replace function public.records_check_ids() returns trigger
language plpgsql set search_path = '' as $$
declare
  fresh boolean := tg_op = 'INSERT';
begin
  -- P4-06 closeout (correction 4): a title or session row keeps its kind and number (and no other row becomes one).
  if tg_op = 'UPDATE' and (old.kind, old.id) is distinct from (new.kind, new.id)
     and (old.kind in ('item', 'log') or new.kind in ('item', 'log')) then
    raise exception 'A title or session row keeps its kind and number (%)', left(old.id, 40) using errcode = '22023';
  end if;
  if new.kind not in ('item', 'log') then return new; end if;
  if fresh then
    -- An upsert of a row that already exists becomes an update, which the update trigger checks.
    if exists (select 1 from public.records r where r.user_id = new.user_id and r.kind = new.kind and r.id = new.id) then
      return new;
    end if;
    if not public.hobbies_safe_id(new.id) then
      raise exception 'Not a safe title or session number: %', left(new.id, 40) using errcode = '22023';
    end if;
  end if;
  if coalesce(new.deleted, false) or jsonb_typeof(new.data) is distinct from 'object' then return new; end if;
  if jsonb_typeof(new.data -> 'id') is distinct from 'null' and new.data ? 'id'
     and (fresh or (old.data -> 'id') is distinct from (new.data -> 'id'))
     and (new.data ->> 'id') is distinct from new.id then
    raise exception 'The row''s own id does not match its number %', left(new.id, 40) using errcode = '22023';
  end if;
  if new.kind = 'log' and new.data ? 'itemId' and jsonb_typeof(new.data -> 'itemId') is distinct from 'null'
     and (fresh or (old.data -> 'itemId') is distinct from (new.data -> 'itemId'))
     and not public.hobbies_safe_id(new.data ->> 'itemId') then
    raise exception 'Not a safe title number in session %', left(new.id, 40) using errcode = '22023';
  end if;
  return new;
end $$;

drop trigger if exists records_check_ids on public.records;
-- Named so it runs before records_rev and records_touch (triggers of one event run in name order).
create trigger records_check_ids before insert or update on public.records
  for each row execute function public.records_check_ids();

-- ---------------------------------------------------------------- closeout (correction 3): set-aside rows stay untouched

-- hobbies_write and hobbies_restore_commit as in B04b (20261201120000_b04b_reliable_sync.sql), with three changes only:
-- a new current pick never demotes a set-aside row (nor counts it for the front of Up next), deleting a title never
-- cascades onto a set-aside session, and replacing the profile leaves set-aside rows (and the sessions of a set-aside
-- title) as they are (no tombstone).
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

-- ---------------------------------------------------------------- D129: wire version

-- One row: the contract version the server speaks (wire) and the oldest client version that may still write (wire_min).
-- Clients stop writing when wire_min is above their own version. No row = version 1 (as before P4-06).
create table if not exists public.hobbies_wire (
  one      boolean primary key default true check (one),
  wire     integer not null,
  wire_min integer not null
);
alter table public.hobbies_wire enable row level security;
revoke all on public.hobbies_wire from anon, authenticated;
insert into public.hobbies_wire (wire, wire_min) values (1, 1) on conflict (one) do nothing;

-- The profile head, as in B04b, plus wire and wireMin.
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
    'hero', (select data - 'seed' - 'claimed' - 'stable' - 'log' from public.records where user_id = v_user and kind = 'rpg' and id = 'hero' and not deleted),
    'wire', w.wire,
    'wireMin', w.wire_min
  );
end $$;

revoke all on function public.hobbies_head(uuid) from public, anon;
grant execute on function public.hobbies_head(uuid) to authenticated, service_role;
revoke all on function public.records_check_ids() from public, anon, authenticated;
grant execute on function public.hobbies_row_ok(text, text, jsonb, boolean) to authenticated, service_role;
