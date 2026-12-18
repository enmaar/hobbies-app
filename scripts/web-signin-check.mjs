// P7-09f (D715): the web's sign-in link rule (web/signin.js). Run: node scripts/web-signin-check.mjs
// (CI runs it from scripts/web-parity-check.mjs, which scripts/progression-check.mjs runs; build.yml is owner-merged).
// Also checks that web/index.html keeps its content security policy and that app.js leaves link reading to signin.js.
import { readFileSync } from "node:fs";
import * as S from "../web/signin.js";

let fail = 0, ran = 0;
const check = (name, got, want) => { ran++; if (JSON.stringify(got) !== JSON.stringify(want)) { fail++; console.log(`FAIL ${name}\n  got      ${JSON.stringify(got)}\n  expected ${JSON.stringify(want)}`); } };

const b64url = (o) => Buffer.from(JSON.stringify(o)).toString("base64").replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
const jwt = (payload) => `${b64url({ alg: "HS256", typ: "JWT" })}.${b64url(payload)}.sig`;
const NOW = 1_800_000_000_000;
const EXP = NOW / 1000 + 3600;
const mine = jwt({ sub: "u1", email: "Me@Example.org", exp: EXP });
const theirs = jwt({ sub: "u2", email: "other@example.org", exp: EXP });
const hashOf = (at, rt = "r1") => `#access_token=${at}&expires_in=3600&refresh_token=${rt}&token_type=bearer&type=magiclink`;
const ok = { pendingEmail: " me@example.org ", pendingAt: String(NOW - 5 * 60 * 1000), now: NOW, signedIn: false };

// readLinkHash
check("no hash", S.readLinkHash(""), null);
check("plain fragment", S.readLinkHash("#settings"), null);
check("not a string", S.readLinkHash(undefined), null);
check("session link", S.readLinkHash(hashOf("a.b.c", "r9")), { access_token: "a.b.c", refresh_token: "r9" });
check("error link", S.readLinkHash("#error=access_denied&error_code=otp_expired&error_description=Email+link+is+invalid"), { error: "otp_expired" });

// tokenEmail
check("email read, lower case", S.tokenEmail(mine), "me@example.org");
check("garbage token", S.tokenEmail("nope"), null);
check("no email claim", S.tokenEmail(jwt({ sub: "u1" })), null);
check("non-ascii payload", S.tokenEmail(jwt({ email: "émile@exämple.org" })), "émile@exämple.org");

// decide
const link = S.readLinkHash(hashOf(mine));
check("asked here, same email, recent", S.decide({ link, ...ok }), { accept: true, why: "ok" });
check("never asked here", S.decide({ link, ...ok, pendingEmail: null }), { accept: false, why: "not_asked" });
check("blank pending email", S.decide({ link, ...ok, pendingEmail: "  " }), { accept: false, why: "not_asked" });
check("asked without a time (older web version)", S.decide({ link, ...ok, pendingAt: null }), { accept: false, why: "expired" });
check("asked over an hour ago", S.decide({ link, ...ok, pendingAt: String(NOW - S.MAX_AGE_MS - 1) }), { accept: false, why: "expired" });
check("asked exactly an hour ago", S.decide({ link, ...ok, pendingAt: String(NOW - S.MAX_AGE_MS) }), { accept: true, why: "ok" });
check("time in the future", S.decide({ link, ...ok, pendingAt: String(NOW + 10 * 60 * 1000) }), { accept: false, why: "expired" });
check("unreadable time", S.decide({ link, ...ok, pendingAt: "soon" }), { accept: false, why: "expired" });
check("someone else's session", S.decide({ link: S.readLinkHash(hashOf(theirs)), ...ok }), { accept: false, why: "other_email" });
check("token without email", S.decide({ link: S.readLinkHash(hashOf(jwt({ sub: "u3", exp: EXP }))), ...ok }), { accept: false, why: "other_email" });
// Review F1: a token with no or a past expiry makes supabase-js trust the refresh token alone (anyone's): refused.
check("forged token without expiry", S.decide({ link: S.readLinkHash(hashOf(jwt({ email: "me@example.org" }), "ATTACKER")), ...ok }), { accept: false, why: "link_error" });
check("token already expired", S.decide({ link: S.readLinkHash(hashOf(jwt({ sub: "u1", email: "me@example.org", exp: NOW / 1000 - 1 }))), ...ok }), { accept: false, why: "link_error" });
check("token about to expire", S.decide({ link: S.readLinkHash(hashOf(jwt({ sub: "u1", email: "me@example.org", exp: NOW / 1000 + 10 }))), ...ok }), { accept: false, why: "link_error" });
check("expiry as text", S.decide({ link: S.readLinkHash(hashOf(jwt({ sub: "u1", email: "me@example.org", exp: String(EXP) }))), ...ok }), { accept: false, why: "link_error" });
// After the server answered: the account must be the one the link was sent to.
check("server: same account", S.sameAccount({ id: "u1", email: "ME@example.org" }, "me@example.org", mine), true);
check("server: another account", S.sameAccount({ id: "u2", email: "other@example.org" }, "me@example.org", mine), false);
check("server: same email, other id", S.sameAccount({ id: "u9", email: "me@example.org" }, "me@example.org", mine), false);
check("server: no user", S.sameAccount(null, "me@example.org", mine), false);
check("server: nothing pending", S.sameAccount({ id: "u1", email: "me@example.org" }, null, mine), false);
check("already signed in", S.decide({ link, ...ok, signedIn: true }), { accept: false, why: "signed_in" });
check("no refresh token", S.decide({ link: S.readLinkHash(`#access_token=${mine}`), ...ok }), { accept: false, why: "incomplete" });
check("error link", S.decide({ link: { error: "otp_expired" }, ...ok }), { accept: false, why: "link_error" });
check("no link", S.decide({ link: null, ...ok }), { accept: false, why: "no_link" });
for (const why of ["link_error", "signed_in", "not_asked", "expired", "incomplete", "other_email"]) check(`text for ${why}`, typeof S.REFUSED_TEXT[why], "string");

// The page itself: Supabase must not read links on its own, and the page keeps its content security policy.
const app = readFileSync(new URL("../web/app.js", import.meta.url), "utf8");
check("app.js: detectSessionInUrl off", /detectSessionInUrl:\s*false/.test(app) && !/detectSessionInUrl:\s*true/.test(app), true);
check("app.js: takes link sessions through signin.js", app.includes("SignIn.decide(") && app.includes("await takeLinkSession()"), true);
check("app.js: checks the server's account and signs another out", /SignIn\.sameAccount\(data\?\.user/.test(app) && app.includes('signOut({ scope: "local" })'), true);
check("app.js: auth events wait while a link is checked", app.includes("if (authHeld) { authHeld.last = [event, session]; return; }"), true);
const html = readFileSync(new URL("../web/index.html", import.meta.url), "utf8");
const csp = (html.match(/<meta http-equiv="Content-Security-Policy" content="([^"]+)">/) || [])[1] || "";
for (const part of ["default-src 'self'", "object-src 'none'", "base-uri 'none'", "form-action 'none'"]) check(`CSP has ${part}`, csp.includes(part), true);
const scriptSrc = (csp.match(/script-src ([^;]+)/) || [])[1] || "";
check("CSP: no inline or eval scripts", /unsafe-inline|unsafe-eval|\*|data:/.test(scriptSrc), false);

console.log(fail === 0 ? `PASS: ${ran} web sign-in link checks` : `${fail} FAILURES of ${ran}`);
if (fail) process.exitCode = 1;
