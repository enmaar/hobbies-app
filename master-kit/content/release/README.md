# Release texts (draft content)

**Status:** CONTENT DRAFT, not published anywhere and not wired into the app. Written 2026-12-16 by the thread "Write
help pages and release texts". Docs only. Used later by P7-10 (About page), P7-11 (release checklist) and P7-13
(release, owner steps).

| File | What it is | Used when |
|---|---|---|
| [PRIVACY_POLICY_DRAFT.md](PRIVACY_POLICY_DRAFT.md) | Plain-language privacy policy: what stays on the phone, what can leave it, why each permission | About page, the GitHub release page, a store listing if one ever happens |
| [RELEASE_NOTES_DRAFT.md](RELEASE_NOTES_DRAFT.md) | "What's new" for the first release after 1.0.77, long and short version | P7-13 release text, in-app "What's new" |
| [STORE_LISTING_DRAFT.md](STORE_LISTING_DRAFT.md) | Title, short and full description, screenshot captions, data-safety answers | Only if the app is ever listed publicly (D17) |

## Rules

- **Hobbies is a personal app (D17).** It is installed from the GitHub release, not from a store. The store listing is
  kept ready for a possible public release later, which first needs the D17 checks (picture rights, provider terms,
  privacy). It must not be used before the owner decides that.
- **Only what is built.** Each text says what the app really does. Lines for parts not yet integrated are marked
  `[if built]` and are checked at P7-11 against the release candidate; anything unbuilt is removed, never promised.
- **No private data.** No real titles, library, routines, times, places, saves or owner details. Private habits are
  never named in public texts: they say "private habits" (owner card H1 = A, 2026-12-16).
- **No third-party names in marketing text** beyond the connected apps the app really talks to, and never the names of
  the games the sticker sets are drawn from.
- Placeholders: `{version}`, `{date}`, `{contact}` (a contact address the owner chooses; never committed here if it is
  a personal one).
