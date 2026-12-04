-- B04b: reliable synchronization (ADDITIVE ONLY: no table, column, row or id is removed or re-keyed).
--
-- What it adds:
--   * records.rev: a per-profile change number given by the server. Every write takes the profile's head row lock
--     (sync_heads), so change numbers of one profile are committed strictly in order: a client that reads
--     "rev > my cursor, ordered by rev" can never skip a change, even when many rows share one timestamp.
--   * Tombstones stay tombstones: a deleted row only comes back through an explicit recovery (restore / undelete).
--   * One hero writer per profile (sync_heads.hero_writer): other devices, the web and Claude can't overwrite the hero.
--   * Save history (sync_heads.epoch): after the profile is replaced on purpose, writes from the abandoned history are refused.
--   * Operation records (sync_ops): an operation id is applied at most once; reusing it for a different request is refused.
--   * RPC functions for safe writes (compare-and-set, field merge, one current pick per moment, logs need their title),
--     for replacing the online profile with a restored save (staged, atomic, with a recovery copy), and for the hero writer.
--
-- Older clients that still write the records table directly keep working while the profile has never been replaced;
-- the triggers keep them from resurrecting tombstones or overwriting a hero that has a writer, and once a profile was
-- replaced on purpose (it has a save history, `epoch`) their direct writes are ignored, like any write from an abandoned
-- history. Closing direct writes completely is the separate, later step
-- supabase/deploy-later/20261201130000_b04b_strict.sql (only after every client uses the RPCs).
-- Rollback: supabase/deploy-later/20261201140000_b04b_rollback.sql, ONLY while no B04b client has written yet (it
-- refuses otherwise); after that, problems are fixed forward (see master-kit/RELEASE_GATE.md, B04b deployment).

-- ---------------------------------------------------------------- per-profile head

create table if not exists public.sync_heads (
  user_id     uuid        primary key references auth.users (id) on delete cascade,
  rev         bigint      not null default 0,
  epoch       text,
  hero_writer text,
  hero_gen    integer     not null default 0,
  updated_at  timestamptz not null default now()
);
alter table public.sync_heads enable row level security;
drop policy if exists "own head" on public.sync_heads;
create policy "own head" on public.sync_heads for select to authenticated using (user_id = (select auth.uid()));
revoke insert, update, delete on public.sync_heads from anon, authenticated;

create table if not exists public.sync_ops (
  user_id    uuid        not null references auth.users (id) on delete cascade,
  op_id      text        not null,
  op_hash    text,
  result     jsonb       not null default '{}'::jsonb,
  created_at timestamptz not null default now(),
  primary key (user_id, op_id)
);
-- The save history (sync_heads.epoch) the operation was applied in: its answer only counts in that history.
alter table public.sync_ops add column if not exists epoch text;
alter table public.sync_ops enable row level security;
drop policy if exists "own ops" on public.sync_ops;
create policy "own ops" on public.sync_ops for select to authenticated using (user_id = (select auth.uid()));
revoke insert, update, delete on public.sync_ops from anon, authenticated;

-- Recovery copies of whatever an explicit "replace the online profile" overwrote.
create table if not exists public.records_archive (
  archive_id  text        not null,
  user_id     uuid        not null references auth.users (id) on delete cascade,
  kind        text        not null,
  id          text        not null,
  data        jsonb       not null,
  deleted     boolean     not null,
  rev         bigint,
  archived_at timestamptz not null default now(),
  primary key (user_id, archive_id, kind, id)
);
alter table public.records_archive enable row level security;
drop policy if exists "own archive" on public.records_archive;
create policy "own archive" on public.records_archive for select to authenticated using (user_id = (select auth.uid()));
revoke insert, update, delete on public.records_archive from anon, authenticated;

-- Rows of a restored save waiting to replace the profile (uploaded in parts, committed at once).
create table if not exists public.restore_stage (
  user_id    uuid        not null references auth.users (id) on delete cascade,
  restore_id text        not null,
  kind       text        not null,
  id         text        not null,
  data       jsonb       not null,
  staged_at  timestamptz not null default now(),
  primary key (user_id, restore_id, kind, id)
);
alter table public.restore_stage enable row level security;
revoke all on public.restore_stage from anon, authenticated;

-- ---------------------------------------------------------------- change numbers (existing rows keep everything)

alter table public.records add column if not exists rev bigint;
create index if not exists records_user_rev on public.records (user_id, rev);

-- Existing rows get change numbers in their current order, without touching updated_at (so older clients don't refetch).
alter table public.records disable trigger records_touch;
with numbered as (
  select user_id, kind, id, row_number() over (partition by user_id order by updated_at, kind, id) as n
  from public.records where rev is null
)
update public.records r set rev = numbered.n
from numbered where r.user_id = numbered.user_id and r.kind = numbered.kind and r.id = numbered.id;
alter table public.records enable trigger records_touch;

insert into public.sync_heads (user_id, rev)
select user_id, max(rev) from public.records group by user_id
on conflict (user_id) do update set rev = greatest(public.sync_heads.rev, excluded.rev);

create or replace function public.records_rev() returns trigger
language plpgsql security definer set search_path = '' as $$
declare
  h public.sync_heads%rowtype;
  v_role text := coalesce(auth.role(), '');
begin
  -- B05a closeout (SEC-01): ownership FIRST. This function is SECURITY DEFINER and, as a BEFORE ROW trigger, runs
  -- before row level security's WITH CHECK. So a signed-in or anonymous caller writing a row of another profile is
  -- refused here, before any privileged step (head change number, hero writer) and before any quiet "ignore"
  -- (return null) that would otherwise skip the WITH CHECK. The hobbies_* functions always write the caller's own
  -- profile (hobbies_caller), so they pass; the connector's service role and the database owner (no JWT) are not limited.
  if v_role <> '' and v_role <> 'service_role' then
    if auth.uid() is null or new.user_id is distinct from auth.uid()
       or (tg_op = 'UPDATE' and old.user_id is distinct from auth.uid()) then
      raise exception 'This is not your profile.' using errcode = '42501';
    end if;
  end if;
  -- A deleted row stays deleted, unless an explicit recovery says otherwise (hobbies_restore_commit / hobbies_undelete).
  -- Older clients that still write directly are simply ignored here (no error), so they can't bring titles back.
  if tg_op = 'UPDATE' and old.deleted and not new.deleted
     and coalesce(current_setting('hobbies.allow_undelete', true), '') <> 'on' then
    return null;
  end if;
  -- A direct write from an app version before B04b (not through the hobbies_* functions) into a profile that was
  -- replaced on purpose belongs to the abandoned save history: ignored, as the functions refuse it with 'epoch'.
  if coalesce(current_setting('hobbies.rpc', true), '') <> 'on' and coalesce(auth.role(), '') in ('authenticated', 'anon')
     and exists (select 1 from public.sync_heads s where s.user_id = new.user_id and s.epoch is not null) then
    return null;
  end if;
  -- Takes the profile's head row lock until commit: change numbers of one profile commit in order.
  insert into public.sync_heads as s (user_id, rev) values (new.user_id, 1)
    on conflict (user_id) do update set rev = s.rev + 1, updated_at = now()
    returning * into h;
  -- The hero has one writer. Writes from anyone else (older clients included) are ignored.
  if new.kind = 'rpg' and h.hero_writer is not null
     and coalesce(current_setting('hobbies.device', true), '') <> h.hero_writer then
    return null;
  end if;
  new.rev := h.rev;
  return new;
end $$;

drop trigger if exists records_rev on public.records;
create trigger records_rev before insert or update on public.records
  for each row execute function public.records_rev();

-- ---------------------------------------------------------------- who is calling

-- The signed-in user; or, only for the service role (the Claude connector), the user its secret link belongs to.
create or replace function public.hobbies_caller(p_user uuid) returns uuid
language plpgsql stable security definer set search_path = '' as $$
declare
  uid uuid := auth.uid();
begin
  if uid is not null then
    if p_user is not null and p_user <> uid then
      raise exception 'This is not your profile.' using errcode = '42501';
    end if;
    return uid;
  end if;
  if coalesce(auth.role(), '') = 'service_role' and p_user is not null then
    return p_user;
  end if;
  raise exception 'Not signed in.' using errcode = '42501';
end $$;

-- ---------------------------------------------------------------- the profile head (for previews and checks)

create or replace function public.hobbies_head(p_user uuid default null) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
  v_user uuid := public.hobbies_caller(p_user);
  h public.sync_heads%rowtype;
begin
  select * into h from public.sync_heads where user_id = v_user;
  return jsonb_build_object(
    'rev', coalesce(h.rev, 0),
    'epoch', h.epoch,
    'heroWriter', h.hero_writer,
    'heroGen', coalesce(h.hero_gen, 0),
    'items', (select count(*) from public.records where user_id = v_user and kind = 'item' and not deleted),
    'logs', (select count(*) from public.records where user_id = v_user and kind = 'log' and not deleted),
    'hero', (select data - 'seed' - 'claimed' - 'stable' - 'log' from public.records where user_id = v_user and kind = 'rpg' and id = 'hero' and not deleted)
  );
end $$;

-- ---------------------------------------------------------------- safe writes

-- p_writes: [{ kind, id, mode, data, base, base_rev }]
--   mode 'replace': compare-and-set. base_rev must equal the row's current change number (null: the row must not exist).
--   mode 'merge':   only the fields that differ from `base` (what the client last saw) are written; newer changes to
--                   other fields stay. Without a row yet, `data` is inserted.
--   mode 'create':  the row must not exist yet (an identical row already there counts as done: a retry).
--   mode 'delete':  tombstone (data is kept for recovery). Deleting a title also deletes its logs.
--   mode 'put':     plain overwrite (only for the phone's status report).
-- p_atomic: true = every write is applied or none (a progress operation: title + log); false = each write on its own.
-- p_op_id / p_op_hash: an operation id is applied at most once per save history; the same id with a different request
--   is refused (mismatch). Its stored answer ('duplicate') is only given in the history it was applied in. Retried in a
--   later history (the profile was replaced meanwhile): 'duplicate' if its session (a log with this opId) is part of the
--   current history, otherwise 'stale' (its effect isn't in this profile; nothing is written, the caller says so).
-- p_hero_gen: the hero ownership generation the caller holds (sync_heads.hero_gen); a hero write from another
--   generation is refused (not_writer), even from the same device (an old write that arrived late).
-- Returns { status, results: [{ kind, id, status, rev, deleted, data }], head, heroGen }.
-- Statuses: applied, partial, duplicate, mismatch, stale, conflict, deleted, epoch, not_writer, invalid.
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
        update public.records r set deleted = true, updated_by = p_source || '+cascade'
          where r.user_id = v_user and r.kind = 'log' and not r.deleted and r.data ->> 'itemId' = v_id;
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
        and r.data ->> 'moment' = a ->> 'moment' and r.data ->> 'status' = 'UP_NEXT';
    front := least(front, -1);
    for out_row in
      update public.records r set data = r.data || jsonb_build_object('status', 'UP_NEXT', 'queueOrder', front), updated_by = p_source
        where r.user_id = v_user and r.kind = 'item' and not r.deleted and r.id <> (a ->> 'id')
          and r.data ->> 'moment' = a ->> 'moment' and r.data ->> 'status' = 'ACTIVE'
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

-- ---------------------------------------------------------------- hero writer

-- Makes p_device the hero's writer. p_expected_gen is the generation the caller saw (from hobbies_head): if another
-- device claimed in between, nothing changes.
create or replace function public.hobbies_claim_hero(p_device text, p_expected_gen integer, p_user uuid default null) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
  v_user uuid := public.hobbies_caller(p_user);
  h public.sync_heads%rowtype;
begin
  if p_device is null or length(p_device) = 0 or length(p_device) > 100 then
    return jsonb_build_object('status', 'invalid');
  end if;
  insert into public.sync_heads (user_id) values (v_user) on conflict (user_id) do nothing;
  select * into h from public.sync_heads where user_id = v_user for update;
  if h.hero_writer = p_device then
    return jsonb_build_object('status', 'claimed', 'heroGen', h.hero_gen);
  end if;
  if h.hero_gen <> p_expected_gen then
    return jsonb_build_object('status', 'changed', 'heroGen', h.hero_gen, 'heroWriter', h.hero_writer);
  end if;
  update public.sync_heads set hero_writer = p_device, hero_gen = hero_gen + 1, updated_at = now()
    where user_id = v_user returning * into h;
  return jsonb_build_object('status', 'claimed', 'heroGen', h.hero_gen);
end $$;

-- ---------------------------------------------------------------- replacing the online profile with a restored save

-- Part 1 (repeatable): uploads rows of the restored save. Nothing in the profile changes yet.
create or replace function public.hobbies_restore_stage(p_restore_id text, p_rows jsonb, p_user uuid default null) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
  v_user uuid := public.hobbies_caller(p_user);
begin
  if p_restore_id is null or length(p_restore_id) < 8 or length(p_restore_id) > 100 or jsonb_typeof(p_rows) is distinct from 'array' then
    return jsonb_build_object('status', 'invalid');
  end if;
  if exists (select 1 from jsonb_array_elements(p_rows) e
             where e ->> 'kind' not in ('item', 'log', 'prefs', 'rpg') or coalesce(e ->> 'id', '') = '' or jsonb_typeof(e -> 'data') is distinct from 'object') then
    return jsonb_build_object('status', 'invalid');
  end if;
  insert into public.restore_stage (user_id, restore_id, kind, id, data)
    select v_user, p_restore_id, e ->> 'kind', e ->> 'id', e -> 'data' from jsonb_array_elements(p_rows) e
    on conflict (user_id, restore_id, kind, id) do update set data = excluded.data, staged_at = now();
  return jsonb_build_object('status', 'staged',
    'count', (select count(*) from public.restore_stage where user_id = v_user and restore_id = p_restore_id));
end $$;

-- Part 2 (atomic, safe to call again): replaces the profile with the staged save, if the profile is still exactly the
-- one shown in the preview (p_expected_rev) and every row arrived (p_expected_count). Everything it replaces is copied to
-- records_archive first. Rows of the profile that the save doesn't have become tombstones (their data kept). The save
-- becomes a new history (p_new_epoch) and this device the hero's writer.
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

  update public.records r set deleted = true, updated_by = 'phone'
    where r.user_id = v_user and r.kind in ('item', 'log') and not r.deleted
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

-- Explicit recovery of one deleted title (and the sessions deleted with it) or of one session. Never happens by itself.
create or replace function public.hobbies_undelete(p_kind text, p_id text, p_user uuid default null) returns jsonb
language plpgsql security definer set search_path = '' as $$
declare
  v_user uuid := public.hobbies_caller(p_user);
  n integer;
begin
  if p_kind not in ('item', 'log') then return jsonb_build_object('status', 'invalid'); end if;
  insert into public.sync_heads (user_id) values (v_user) on conflict (user_id) do nothing;
  perform 1 from public.sync_heads where user_id = v_user for update;
  perform set_config('hobbies.allow_undelete', 'on', true);
  perform set_config('hobbies.rpc', 'on', true);
  update public.records r set deleted = false, updated_by = 'phone' where r.user_id = v_user and r.kind = p_kind and r.id = p_id and r.deleted;
  get diagnostics n = row_count;
  if p_kind = 'item' and n > 0 then
    -- Only the sessions that were deleted together with the title; one deleted on its own before stays deleted.
    update public.records r set deleted = false, updated_by = 'phone'
      where r.user_id = v_user and r.kind = 'log' and r.deleted and r.data ->> 'itemId' = p_id and r.updated_by like '%+cascade';
  end if;
  return jsonb_build_object('status', case when n > 0 then 'restored' else 'not_found' end);
end $$;

-- ---------------------------------------------------------------- who may call what

revoke all on function public.hobbies_caller(uuid) from public, anon;
revoke all on function public.hobbies_head(uuid) from public, anon;
revoke all on function public.hobbies_write(jsonb, boolean, text, text, text, text, text, uuid, integer) from public, anon;
revoke all on function public.hobbies_claim_hero(text, integer, uuid) from public, anon;
revoke all on function public.hobbies_restore_stage(text, jsonb, uuid) from public, anon;
revoke all on function public.hobbies_restore_commit(text, bigint, integer, text, text, uuid) from public, anon;
revoke all on function public.hobbies_undelete(text, text, uuid) from public, anon;
revoke all on function public.records_rev() from public, anon, authenticated;
grant execute on function public.hobbies_caller(uuid) to authenticated, service_role;
grant execute on function public.hobbies_head(uuid) to authenticated, service_role;
grant execute on function public.hobbies_write(jsonb, boolean, text, text, text, text, text, uuid, integer) to authenticated, service_role;
grant execute on function public.hobbies_claim_hero(text, integer, uuid) to authenticated, service_role;
grant execute on function public.hobbies_restore_stage(text, jsonb, uuid) to authenticated, service_role;
grant execute on function public.hobbies_restore_commit(text, bigint, integer, text, text, uuid) to authenticated, service_role;
grant execute on function public.hobbies_undelete(text, text, uuid) to authenticated, service_role;
