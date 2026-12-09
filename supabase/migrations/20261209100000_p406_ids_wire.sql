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

-- Every NEW title or session row (any path: the safe functions, a restore, an old app's direct insert) must have a safe
-- number, its own `id` field (when it has one) must be that number, and a session's title number must be safe.
-- Rows that already exist are not checked again (an old row in an old spelling stays editable and deletable).
create or replace function public.records_check_ids() returns trigger
language plpgsql set search_path = '' as $$
begin
  if new.kind not in ('item', 'log') then return new; end if;
  if exists (select 1 from public.records r where r.user_id = new.user_id and r.kind = new.kind and r.id = new.id) then
    return new;
  end if;
  if not public.hobbies_safe_id(new.id) then
    raise exception 'Not a safe title or session number: %', left(new.id, 40) using errcode = '22023';
  end if;
  if jsonb_typeof(new.data) = 'object' and new.data ? 'id' and (new.data ->> 'id') is distinct from new.id then
    raise exception 'The row''s own id does not match its number %', new.id using errcode = '22023';
  end if;
  if new.kind = 'log' and jsonb_typeof(new.data) = 'object' and new.data ? 'itemId'
     and not public.hobbies_safe_id(new.data ->> 'itemId') then
    raise exception 'Not a safe title number in session %', new.id using errcode = '22023';
  end if;
  return new;
end $$;

drop trigger if exists records_check_ids on public.records;
-- Named so it runs before records_rev and records_touch (triggers of one event run in name order).
create trigger records_check_ids before insert on public.records
  for each row execute function public.records_check_ids();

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
