-- B04b rollback (NOT a migration; run only by hand, only with the owner's approval).
--
-- Allowed ONLY while no B04b client (phone, web or Claude connector) has written through the new functions yet:
-- then nothing depends on change numbers, save histories, the hero writer or operation records, and the old apps can
-- simply keep writing the records table as before. The script checks this first and refuses otherwise.
--
-- After B04b clients have written, do NOT roll back by removing the triggers: tombstones could come back, a stale
-- client could overwrite newer progress, and an old phone could overwrite the hero. Fix forward instead (a corrected
-- `create or replace function`, tested on an isolated database first), see master-kit/RELEASE_GATE.md.
--
-- What it removes: the B04b functions and the records trigger. What it keeps: the added column records.rev and the
-- tables sync_heads, sync_ops, records_archive and restore_stage (harmless to old clients; the migration can be applied
-- again later and continues from them).

do $$
begin
  if exists (select 1 from public.sync_ops)
     or exists (select 1 from public.sync_heads where epoch is not null or hero_writer is not null)
     or exists (select 1 from public.records_archive)
     or exists (select 1 from public.restore_stage) then
    raise exception 'B04b clients have already written to this database: roll forward instead (see master-kit/RELEASE_GATE.md).';
  end if;
end $$;

drop trigger if exists records_rev on public.records;
drop function if exists public.records_rev();
drop function if exists public.hobbies_undelete(text, text, uuid);
drop function if exists public.hobbies_restore_commit(text, bigint, integer, text, text, uuid);
drop function if exists public.hobbies_restore_stage(text, jsonb, uuid);
drop function if exists public.hobbies_claim_hero(text, integer, uuid);
drop function if exists public.hobbies_write(jsonb, boolean, text, text, text, text, text, uuid, integer);
drop function if exists public.hobbies_head(uuid);
drop function if exists public.hobbies_caller(uuid);
