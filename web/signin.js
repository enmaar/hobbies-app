// P7-09f (D715): the web takes a sign-in link's session only when THIS browser asked for it, recently, for the same
// email, while signed out. Before, any link with someone else's tokens in its address could sign this browser into
// their profile (and every edit here would then go there). The phone has had the same rule since D340.
// Pure functions only: app.js does the reading and writing, scripts/web-signin-check.mjs tests these.

export const PENDING_KEY = "hobbies-pending"; // the email a sign-in link was sent to (existing key)
export const PENDING_AT_KEY = "hobbies-pending-at"; // when it was sent (ms)
export const MAX_AGE_MS = 60 * 60 * 1000; // a sign-in link is good for one hour
const CLOCK_SLACK_MS = 60 * 1000;

/** The sign-in part of an address's #fragment: null (none), { error } or { access_token, refresh_token }. */
export function readLinkHash(hash) {
  if (typeof hash !== "string" || hash.length < 2 || hash[0] !== "#") return null;
  const p = new URLSearchParams(hash.slice(1));
  if (p.has("error") || p.has("error_description")) return { error: p.get("error_code") || p.get("error") || "error" };
  const access_token = p.get("access_token"), refresh_token = p.get("refresh_token");
  if (!access_token && !refresh_token) return null;
  return { access_token: access_token || "", refresh_token: refresh_token || "" };
}

/** The email inside a session token (read only to compare; never trusted for anything else), lower case, or null. */
export function tokenEmail(token) {
  try {
    const part = String(token).split(".")[1];
    if (!part) return null;
    const b64 = part.replace(/-/g, "+").replace(/_/g, "/").padEnd(Math.ceil(part.length / 4) * 4, "=");
    const bytes = Uint8Array.from(atob(b64), (ch) => ch.charCodeAt(0));
    const email = JSON.parse(new TextDecoder().decode(bytes))?.email;
    return typeof email === "string" && email.includes("@") ? email.trim().toLowerCase() : null;
  } catch {
    return null;
  }
}

/**
 * Whether to take a link's session. Refused (with a reason) when: no sign-in was started in this browser, it was
 * started too long ago (or the time is unreadable), this browser is already signed in, the link carries no complete
 * session, or the session's email is not the one the link was sent to.
 */
export function decide({ link, pendingEmail, pendingAt, now, signedIn }) {
  if (!link || link.error) return { accept: false, why: link?.error ? "link_error" : "no_link" };
  if (signedIn) return { accept: false, why: "signed_in" };
  const email = typeof pendingEmail === "string" ? pendingEmail.trim().toLowerCase() : "";
  if (!email) return { accept: false, why: "not_asked" };
  const at = Number(pendingAt);
  if (!Number.isFinite(at) || at <= 0 || now - at > MAX_AGE_MS || at - now > CLOCK_SLACK_MS) return { accept: false, why: "expired" };
  if (!link.access_token || !link.refresh_token) return { accept: false, why: "incomplete" };
  if (tokenEmail(link.access_token) !== email) return { accept: false, why: "other_email" };
  return { accept: true, why: "ok" };
}

/** What the person reads when a link is not taken (no server text, no tokens, no email). */
export const REFUSED_TEXT = {
  link_error: "That sign-in link has expired or was already used. Send a new one.",
  signed_in: "You're already signed in here. Sign out first to use another sign-in link.",
  not_asked: "This browser didn't ask for that sign-in link, so it wasn't used. Send a new one from here.",
  expired: "That sign-in link is too old for this browser. Send a new one.",
  incomplete: "That sign-in link is incomplete. Send a new one.",
  other_email: "That sign-in link is for another email, so it wasn't used.",
};
