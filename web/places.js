// B18: where a title is in its moment (the same rules as the phone's Item.place / PlaceRules and the Claude connector).
// An ON_HOLD title is on a shelf: Someday (wishlist, apart from Up next), Abandoned (stopped on purpose) or Paused.
// The shelf only counts while the status is ON_HOLD.
export const PLACE_LABEL = { ACTIVE: "Current pick", UP_NEXT: "Up next", SOMEDAY: "Someday", PAUSED: "Paused", ABANDONED: "Abandoned", FINISHED: "Finished" };

export function placeOf(i) {
  if (i.status !== "ON_HOLD") return i.status;
  return i.shelf === "SOMEDAY" ? "SOMEDAY" : i.shelf === "ABANDONED" ? "ABANDONED" : "PAUSED";
}

// Sets status and shelf of [u] for a place. A shelf that was set and is cleared becomes "" so the change syncs (like
// quotes). B18 closeout F03: every place without a shelf (current pick, Up next, Paused, Finished) clears a stale shelf,
// so going back to plain On hold later gives Paused, never an old Someday or Abandoned.
export function withPlace(u, cur, place) {
  const onHold = ["SOMEDAY", "PAUSED", "ABANDONED"].includes(place);
  u.status = onHold ? "ON_HOLD" : place;
  const shelf = place === "SOMEDAY" || place === "ABANDONED" ? place : null;
  if (shelf) u.shelf = shelf; else if (cur.shelf != null && cur.shelf !== "") u.shelf = "";
  return u;
}

// Someday and Abandoned titles are set aside: no +1, timer or app launch until they are moved back (F04, phone rule).
export const setAside = (i) => ["SOMEDAY", "ABANDONED"].includes(placeOf(i));
