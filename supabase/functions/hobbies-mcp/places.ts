// @ts-nocheck: exact copy of web/places.js (imports end in .ts; checked by scripts/web-parity-check.mjs), for the Claude connector (P7-05d, D731).
// B18: where a title is in its moment (the same rules as the phone's Item.place / PlaceRules and the Claude connector).
// An ON_HOLD title is on a shelf: Someday (wishlist, apart from Up next), Abandoned (stopped on purpose) or Paused.
// The shelf only counts while the status is ON_HOLD.
export const PLACE_LABEL = { ACTIVE: "Current pick", UP_NEXT: "Up next", SOMEDAY: "Someday", PAUSED: "Paused", ABANDONED: "Abandoned", CAUGHT_UP: "Caught up", FINISHED: "Finished", ARCHIVED: "Archived" };

export function placeOf(i) {
  if (i.status !== "ON_HOLD") return i.status;
  // P4-03 (D101): a switched-off moment's former pick / Up next waits on the Archived shelf (only the phone writes it).
  if (i.shelf === "ARCHIVED" || i.shelf === "ARCHIVED_PICK") return "ARCHIVED";
  // B21 (D66): the phone's Caught up shelf (a title still running, waiting for more). Full web presentation is B45.
  return i.shelf === "SOMEDAY" ? "SOMEDAY" : i.shelf === "ABANDONED" ? "ABANDONED" : i.shelf === "CAUGHT_UP" ? "CAUGHT_UP" : "PAUSED";
}

// Sets status and shelf of [u] for a place. A shelf that was set and is cleared becomes "" so the change syncs (like
// quotes). B18 closeout F03: every place without a shelf (current pick, Up next, Paused, Finished) clears a stale shelf,
// so going back to plain On hold later gives Paused, never an old Someday or Abandoned.
export function withPlace(u, cur, place) {
  const onHold = ["SOMEDAY", "PAUSED", "ABANDONED", "CAUGHT_UP"].includes(place);
  u.status = onHold ? "ON_HOLD" : place;
  const shelf = place === "SOMEDAY" || place === "ABANDONED" || place === "CAUGHT_UP" ? place : null;
  if (shelf) u.shelf = shelf; else if (cur.shelf != null && cur.shelf !== "") u.shelf = "";
  return u;
}

// Someday, Abandoned and Caught up titles are set aside: no +1, timer or app launch until they are moved back (B18 F04,
// B21 closeout F04, phone rule).
export const setAside = (i) => ["SOMEDAY", "ABANDONED", "CAUGHT_UP", "ARCHIVED"].includes(placeOf(i));

// P4-03 (D100/D104): the moments that can be switched off (only Kobo reading; off by default, so a profile without the
// field means off) and what that refuses. The phone settles the save (archive / exact restore); web and Claude only
// refuse: never a current pick or Up next in a switched-off moment, never a title moved TO the Archived shelf by hand.
export const SWITCHABLE = ["KOBO"];
export const momentOff = (prefs, moment) => SWITCHABLE.includes(moment) && prefs?.[`ui.momentOn.${moment}`] !== true;
export const refusesPlace = (prefs, moment, place) => place === "ARCHIVED" || (momentOff(prefs, moment) && (place === "ACTIVE" || place === "UP_NEXT"));
export const offText = (label) => `${label} is switched off. Turn it on on your phone in Settings › Home & moments.`;
