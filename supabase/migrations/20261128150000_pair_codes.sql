-- One-time codes for "sign in on a computer with your phone". Only the hobbies-pair function
-- (service role) reads or writes them: RLS is on and there are no policies for app users.
create table if not exists public.pair_codes (
  code_hash  text        primary key,
  user_id    uuid        not null references auth.users (id) on delete cascade,
  expires_at timestamptz not null
);
alter table public.pair_codes enable row level security;
