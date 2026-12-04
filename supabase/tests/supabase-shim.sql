-- B04b: a minimal stand-in for the parts of Supabase that the Hobbies migrations and RPC functions use, so they can be
-- tested on a plain, isolated PostgreSQL with made-up users only (never the live project).
-- What it imitates (the same way Supabase does it):
--   * the roles anon, authenticated and service_role (service_role bypasses row level security),
--   * auth.users, and auth.uid() / auth.role() / auth.jwt() read from the request's JWT claims
--     (PostgREST puts them in the setting request.jwt.claims for every request),
--   * the default grants Supabase gives these roles on the public schema (row level security does the limiting),
--   * the supabase_realtime publication.
-- What it does NOT imitate: PostgREST itself, GoTrue sign-in, Realtime, Edge Functions. Those are covered separately
-- (see supabase/tests/README.md).

do $$ begin
  if not exists (select 1 from pg_roles where rolname = 'anon') then create role anon nologin noinherit; end if;
  if not exists (select 1 from pg_roles where rolname = 'authenticated') then create role authenticated nologin noinherit; end if;
  if not exists (select 1 from pg_roles where rolname = 'service_role') then create role service_role nologin noinherit bypassrls; end if;
end $$;

create schema if not exists auth;
create table if not exists auth.users (id uuid primary key, email text);

create or replace function auth.jwt() returns jsonb language sql stable as $$
  select coalesce(nullif(current_setting('request.jwt.claims', true), ''), '{}')::jsonb
$$;
create or replace function auth.uid() returns uuid language sql stable as $$
  select nullif(auth.jwt() ->> 'sub', '')::uuid
$$;
create or replace function auth.role() returns text language sql stable as $$
  select auth.jwt() ->> 'role'
$$;

grant usage on schema auth to anon, authenticated, service_role;
grant execute on all functions in schema auth to anon, authenticated, service_role;
grant usage on schema public to anon, authenticated, service_role;
alter default privileges in schema public grant all on tables to anon, authenticated, service_role;
alter default privileges in schema public grant all on sequences to anon, authenticated, service_role;
alter default privileges in schema public grant execute on functions to anon, authenticated, service_role;

do $$ begin
  if not exists (select 1 from pg_publication where pubname = 'supabase_realtime') then create publication supabase_realtime; end if;
end $$;
