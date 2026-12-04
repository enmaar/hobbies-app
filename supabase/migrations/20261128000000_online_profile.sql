-- Hobbies online profile.
-- Every piece of app data is one row: an item, a log entry, the settings, or the phone's status.
-- Rows are never hard-deleted by the apps; they are marked deleted so every device hears about it.

create table if not exists public.records (
  user_id    uuid        not null default auth.uid() references auth.users (id) on delete cascade,
  kind       text        not null check (kind in ('item', 'log', 'prefs', 'status')),
  id         text        not null,
  data       jsonb       not null default '{}'::jsonb,
  deleted    boolean     not null default false,
  updated_at timestamptz not null default now(),
  updated_by text,
  primary key (user_id, kind, id)
);

create index if not exists records_user_updated on public.records (user_id, updated_at);

-- The server sets the time of every change, so devices with wrong clocks can't confuse syncing.
create or replace function public.records_touch() returns trigger
language plpgsql set search_path = '' as $$
begin
  new.updated_at := clock_timestamp();
  return new;
end $$;

drop trigger if exists records_touch on public.records;
create trigger records_touch before insert or update on public.records
  for each row execute function public.records_touch();

alter table public.records enable row level security;

drop policy if exists "own records" on public.records;
create policy "own records" on public.records
  for all to authenticated
  using (user_id = (select auth.uid()))
  with check (user_id = (select auth.uid()));

-- Live updates for the phone and the web version.
do $$
begin
  if not exists (select 1 from pg_publication_tables
                 where pubname = 'supabase_realtime' and schemaname = 'public' and tablename = 'records') then
    alter publication supabase_realtime add table public.records;
  end if;
end $$;

-- Links that let Claude reach your profile. Only a fingerprint (SHA-256) of each secret is stored.
create table if not exists public.claude_keys (
  token_hash text        primary key,
  user_id    uuid        not null default auth.uid() references auth.users (id) on delete cascade,
  label      text        not null default 'Claude',
  created_at timestamptz not null default now(),
  last_used  timestamptz
);

alter table public.claude_keys enable row level security;

drop policy if exists "own keys" on public.claude_keys;
create policy "own keys" on public.claude_keys
  for all to authenticated
  using (user_id = (select auth.uid()))
  with check (user_id = (select auth.uid()));
