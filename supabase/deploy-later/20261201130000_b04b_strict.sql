-- B04b, step 2 (NOT applied with the other migrations): close the old direct write path.
-- Apply only after every client (phone app, web version, Claude connector) writes through the hobbies_* functions,
-- and only with the owner's explicit approval. Move this file into supabase/migrations/ to deploy it.
--
-- 1. Signed-in users can still READ records directly (sync pulls, live updates), but can't write them directly:
--    every write goes through hobbies_write / hobbies_restore_commit (compare-and-set, tombstones, hero writer, ops).
-- 2. One current pick per moment becomes a database rule (checked at commit, so a swap in one transaction is fine).
--    The migration refuses to run while a profile still has two current picks in one moment.
-- Rollback: grant insert, update on public.records to authenticated; alter table public.records drop constraint records_one_pick;

do $$
begin
  if exists (
    select 1 from public.records
    where kind = 'item' and not deleted and data ->> 'status' = 'ACTIVE'
    group by user_id, data ->> 'moment' having count(*) > 1
  ) then
    raise exception 'A profile has two current picks in one moment. Fix them (open the app once) before this step.';
  end if;
end $$;

revoke insert, update, delete on public.records from authenticated, anon;

alter table public.records drop constraint if exists records_one_pick;
alter table public.records add constraint records_one_pick
  exclude using btree (user_id with =, (data ->> 'moment') with =)
  where (kind = 'item' and not deleted and data ->> 'status' = 'ACTIVE')
  deferrable initially deferred;
