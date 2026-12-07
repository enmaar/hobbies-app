// P4-03 (D100-D104): the Claude connector's eligibility rules for a switched-off moment (only Kobo reading can be
// switched off on the phone; off by default, synced as the settings field "ui.momentOn.KOBO"). The same shared cases as
// the phone (MomentSwitch, Item.place) and the web (web/places.js): test-fixtures/p4-03/eligibility-cases.json, run by
// scripts/eligibility-check.mjs. Claude only refuses; the phone archives and restores ("the switch wins").
type Row = { status: string; shelf?: string | null };

export const SWITCHABLE = ["KOBO"];

/** A switched-off moment's former current pick (ARCHIVED_PICK) or Up next title (ARCHIVED). Only the phone writes these. */
export function isArchived(i: Row): boolean { return i.status === "ON_HOLD" && (i.shelf === "ARCHIVED" || i.shelf === "ARCHIVED_PICK"); }

/** Where a title is, as the phone's Item.place says it (ACTIVE = current pick). */
export function placeOf(i: Row): string {
  if (i.status !== "ON_HOLD") return i.status;
  if (isArchived(i)) return "ARCHIVED";
  return i.shelf === "SOMEDAY" ? "SOMEDAY" : i.shelf === "ABANDONED" ? "ABANDONED" : i.shelf === "CAUGHT_UP" ? "CAUGHT_UP" : "PAUSED";
}

/** No session, timer or app launch on these until they are moved back (phone Item.setAside). */
export function setAside(i: Row): boolean { return ["SOMEDAY", "ABANDONED", "CAUGHT_UP", "ARCHIVED"].includes(placeOf(i)); }

/** True when [moment] is switched off in the settings row's data (a missing field means off: the default). */
export function momentOff(prefs: Record<string, unknown> | null | undefined, moment: string): boolean {
  return SWITCHABLE.includes(moment) && prefs?.[`ui.momentOn.${moment}`] !== true;
}

/** Refused: a title moved TO Archived by hand, or a current pick / Up next in a switched-off moment. */
export function refusesPlace(prefs: Record<string, unknown> | null | undefined, moment: string, place: string): boolean {
  return place === "ARCHIVED" || (momentOff(prefs, moment) && (place === "ACTIVE" || place === "UP_NEXT"));
}
