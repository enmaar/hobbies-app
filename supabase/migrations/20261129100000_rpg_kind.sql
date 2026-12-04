-- Let the hero (kind 'rpg') be saved in the online profile next to items, logs, settings and status.
alter table public.records drop constraint records_kind_check,
  add constraint records_kind_check check (kind = any (array['item', 'log', 'prefs', 'status', 'rpg']));
