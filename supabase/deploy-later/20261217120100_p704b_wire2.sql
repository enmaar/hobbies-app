-- P7-04b (D604, design 4.2, D281): the server asks for wire version 2. NOT DEPLOYED: the LAST server step of the
-- P7-13 deploy order (rule-8 owner card), after 20261217120000_p704b_hero_guards.sql and after the WIRE 2 phone, web page
-- and connector are live. From then on clients older than WIRE 2 (they don't know `heroFormat`) neither write nor
-- recover until updated; they tell the person so (SyncEngine.kt, web/ids.js, hobbies-mcp/ids.ts) and send nothing.
-- Rollback (by hand, owner approval): update public.hobbies_wire set wire = 1, wire_min = 1;
-- Safe to run twice.
insert into public.hobbies_wire (wire, wire_min) values (2, 2)
  on conflict (one) do update set wire = greatest(public.hobbies_wire.wire, 2), wire_min = greatest(public.hobbies_wire.wire_min, 2);
