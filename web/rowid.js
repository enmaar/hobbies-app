// P7-05a3 (T23): web only. Kept out of ids.js, which must stay identical to the Claude connector's copy
// (supabase/functions/hobbies-mcp/ids.ts, checked in CI); the connector gets the same fallback in its own batch.
import { rowNumber } from "./ids.js";

/**
 * P7-05a3 (T23, DEFERRED P4-06 closeout row 40): the data of a live title or session row as this page uses it. Its `id`
 * is the row's number, like the phone (CloudRows.itemOf / logOf take the id from the row key), also when an old or
 * hand-made row has no `id` field, `id: null` or the number as text. Anything else is returned as it is: other kinds,
 * deleted rows, data that is not an object, and rows that must be set aside (rowNumber null; applyRow drops those).
 */
export function withRowId(kind, key, data, deleted, texts) {
  if ((kind !== "item" && kind !== "log") || deleted || !data || typeof data !== "object" || Array.isArray(data)) return data;
  const n = rowNumber(kind, key, data, deleted, texts);
  return n == null || data.id === n ? data : { ...data, id: n };
}

