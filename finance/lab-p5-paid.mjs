// P5-05b / P5-07b / P5-08b lab part (owner cards 2026-12-15 23:10 UTC): the first real paid pictures for the wardrobe
// (D204 "A: up to EUR 2, 8 pictures"), the boss stages (D330 "A: up to EUR 3, 12 pictures") and the companions (D331
// "A: up to EUR 7, 30 pictures"), through the same journal, gateway and adapter as P4-10, P5-08p and P5-04b. Each run has
// its own category, envelope and decision, written into the journal ONCE ever (like D196 after its closeout F03), so no
// approval can pay for another run and an expired or revoked one never turns into fresh money.
// Words (hobbies-privacy-guard, D223): generic and public. Wardrobe = the app's own Monk art + gear names; bosses = the
// app's own creature kinds (Encounters.CREATURES); companions = original creatures by genre, never a title, a note, a
// rating, a date or a habit. Which companion slot belongs to which title is kept outside this public repository.
// D800 (title art): original bosses and companions in the mood of a story's world, still never a title or a real character.
// Pictures never public: the workflow encrypts every output to the lab viewing key; no artifact.
import { readFileSync, writeFileSync, mkdirSync, existsSync, readdirSync } from "node:fs";
import { createHash, createCipheriv, createDecipheriv, randomBytes } from "node:crypto";
import { join } from "node:path";
import { Gateway } from "./gateway.mjs";
import { openaiProvider, dims, OPENAI_PROVIDER_ACCOUNT, QUOTE_VERSION, QUOTE_DATE, safeName, promptFits } from "./openai-provider.mjs";

export const MODEL = "gpt-image-2.5-flare";
export const MAX_ATTEMPTS = 2;
export const VALID_DAYS = 14;
/** Worst case per request as in P4-10 (60 cents); the envelope amount is the real cap. */
export const MAX_REQUEST_CENTS = 60;
export const SIZES = ["1024x1024", "1024x1536", "1536x1024"];
/** The app's own hero art (public in this repository) that a wardrobe job may show the model. */
export const ART_DIR = "app/src/main/assets/hero/";
/** D197: the owner's chosen hero look (P5-04b round c1, look 1); kept only in the encrypted P5-04b cache. */
export const HERO_PICK = "c1-r1";
/** Review A4: the approved look's exact bytes (sha256 from the P5-04b sheet run's encrypted provenance, run 49579213957). */
export const HERO_PICK_SHA256 = "33ed78735d20556499283558013b5f5e8a16346f306f732852f0371774f57954";
/** D253: the app draws every word over a manga picture; the picture itself asks for none. */
export const NO_WORDS = "No text, no letters, no speech bubbles, no captions, no sound effects, no logos, no watermark, no panel border.";
/** Review B3 (D318): the flat key colour each figure is painted on, so the cut-out can find it (grey or green). */
export const KEY_COLOURS = Object.freeze({ grey: "#C8C8C8", green: "#00B140" });
/** D510: the app's own sticker pictures (public in this repository) that a sample card may show the model. */
export const STICKER_DIR = "app/src/main/assets/stickers/";
/** D511: one card per sticker, keyed by set and sticker file (stable, unique across the three sets). */
const CARD_KEY = /^k-(so3|ff9|ffx)-[a-z0-9]+(-[a-z0-9]+)*(?<!-r[0-9]+)$/; // review B F3: a first card never ends in -r<n>
/** D512: a redone card (own scene per character) keeps its card's key plus -r2, so it never collides with the first one. */
const CARD_KEY_R2 = /^k-(so3|ff9|ffx)-[a-z0-9]+(-[a-z0-9]+)*-r2$/;
/** D538: a media test card, keyed by its title's short tag and the character (no app sticker exists for it). */
const MEDIA_KEY = /^k-ff7-[a-z0-9]+(-[a-z0-9]+)*(?<!-r[0-9]+)$/;
/** D545: a reworded refused media card keeps its key plus -r2, so the refused key is never sent again. */
const MEDIA_KEY_MORE = /^k-ff7-[a-z0-9]+(-[a-z0-9]+)*$/;

/** Three-skin pilot: one key per picture; plates are full scenes, the rest are figures on a key colour (D318). */
const SKIN_PILOT_KEY = /^sp-(ar-(stage|hero|enc|m-car|m-deck|m-bed)|ap-(map|hero|enc|i-car|i-deck|i-bed)|or-(ring|smoke|hero|enc)|kn-t[12])$/;
export const SKIN_PILOT_FIGURE = /^sp-(ap-i-[a-z]+|or-ring|kn-t[12])$/;
/** Round 2 (D830): generic keys, and the private title-scene keys (slot t1..t6 x skin; which title is which stays private). */
const SKIN_R2_KEY = /^r2-(ar-m-(car|bed|quick|kobo|tv)|ap-i-(quick|kobo|tv)|kn-t[12]-pieces)$/;
const SKIN_R2_TITLE_KEY = /^r2-ts-t[1-6]-(ar|ap|or)$/;
export const SKIN_R2_FIGURE = /^r2-(ap-i-[a-z]+|kn-t[12]-pieces|ts-t[1-6]-ap)$/;
/** Media banners (D860): private keys, slot t1..t6 x skin (t2 has an official banner already); which title is which stays private. */
const MEDIA_PANO_KEY = /^mp-t[13-6]-(ar|ap|or)$/;
/** Hero media cards (D861): the hero (or, in variant c, the title's own lead) in each title's own art style; private keys. */
const MEDIA_HERO_KEY = { "p8-mh-a": /^mha-t[1-6]-(ar|ap|or)$/, "p8-mh-b": /^mhb-t[1-6]-(ar|ap|or)$/, "p8-mh-c": /^mhc-t[1-6]-(ar|ap|or)$/ };
/** The hero reference picture of a variant: decrypted by the workflow onto the runner only, under this output name. */
export const MEDIA_HERO_REF = "mh-ref";
/** Body guides (D900): one of three sheet kinds x the guide drawn as clay, ink or flat, or "stranger" = another creature on the clay body. */
const BODY_GUIDE_KEY = /^bg-(pet|boss|parts)-(clay|ink|flat|stranger)$/;
/** The run's own input pictures: 9 guides and 2 style cards. Never sealed into the cache and never printed. */
const BODY_GUIDE_REF = /^bgr-(pet|boss|parts)-(clay|ink|flat)$|^bgr-style-[ab]$/;
/** An independent run (pictures that don't need each other) goes on after a miss, but stops at this many misses in one pass. */
export const MAX_MISSES = 3;
/** The private job list of a variant: decrypted by the workflow onto the runner only, path in LAB_PRIVATE_JOBS. */
export const PRIVATE_JOBS_ENV = "LAB_PRIVATE_JOBS";
/** Words every skin-pilot picture carries: no lettering or interface inside the art (the app draws all text live). */
export const SKIN_NO_TEXT = "No text, no letters, no numbers, no signs, no labels, no logos, no brand names, no watermark, no frame, no user interface, no buttons.";

export const RUNS = Object.freeze({
  wardrobe: Object.freeze({
    decision: Object.freeze({ id: "D204", words: "A: up to EUR 2, 8 pictures" }),
    category: "lab_wardrobe", requests: 8, amountCents: 200, lock: 505204, tag: "p5-05b",
    // Round 1 = the look reached now (base) + the next weapon tier + the next armour band; round 2 = one redo of the
    // three if the owner's taste card asks for it. 2 x 3 = 6 of the 8 requests; the rest stays unused.
    variants: Object.freeze({
      "p5-05b-r1": { file: "lab/p5-05b/jobs-r1.json", count: 3, key: /^w-(base|w4|a2)-r1$/ },
      "p5-05b-r2": { file: "lab/p5-05b/jobs-r2.json", count: 3, key: /^w-(base|w4|a2)-r2$/ },
    }),
  }),
  boss: Object.freeze({
    decision: Object.freeze({ id: "D330", words: "A: up to EUR 3, 12 pictures" }),
    category: "lab_boss", requests: 12, amountCents: 300, lock: 507330, tag: "p5-07b",
    // 6 boss kinds x (stage 1 + stage 2 painted ahead); stage 2 draws on stage 1 (same creature).
    variants: Object.freeze({ "p5-07b": { file: "lab/p5-07b/jobs.json", count: 12, key: /^b-[a-z]+(-[a-z]+)*-st[12]$/, cache: true } }),
  }),
  bossRedo: Object.freeze({
    decision: Object.freeze({ id: "D332", words: "A: up to EUR 2, 8 pictures" }),
    category: "lab_boss_redo", requests: 8, amountCents: 200, lock: 507332, tag: "p5-07b-r2",
    // Owner 2026-12-16 00:34 UTC: stage damage far more dramatic and mature. The 6 stage-2 pictures repainted from
    // their own stage 1 (kept in the p5-07b encrypted cache); 2 requests spare for a retry.
    variants: Object.freeze({ "p5-07b-r2": { file: "lab/p5-07b/jobs-r2.json", count: 6, key: /^b-[a-z]+(-[a-z]+)*-st2-r2$/, cache: true } }),
  }),
  stickerSample: Object.freeze({
    // Owner 2026-12-16 12:58 UTC in the project chat (D510): "give me an example of what that would look like. you may use
    // openai api to show me a few examples of the card remakes". A few sample remakes of existing stickers as full D232
    // cards (frame, name plate, tier gem and painted art in one picture; full card art is exempt from the cut-out rule,
    // D318). One request per tier, two spare for a retry; under EUR 2. The budget for all 164 is a separate owner card.
    decision: Object.freeze({ id: "D510", words: "you may use openai api to show me a few examples of the card remakes" }),
    category: "lab_sticker_sample", requests: 8, amountCents: 200, lock: 512510, tag: "p5-12s",
    variants: Object.freeze({ "p5-12s": { file: "lab/p5-12s/jobs.json", count: 6, key: /^s-(common|rare|veryrare|epic|legendary|deity)-[a-z0-9]+(-[a-z0-9]+)*$/, card: true } }),
  }),
  stickerCards: Object.freeze({
    // Owner card 2026-12-16 13:47 UTC (D511), after the D510 samples: remake all 164 stickers as D232 cards. Same card
    // rules as the samples (one app sticker each, full card art, no cut-out); 164 cards + 56 spare for retries and
    // redos; nine runs of at most 19 (log size), sharing the one envelope.
    decision: Object.freeze({ id: "D511", words: "A: up to EUR 8, 220 pictures" }),
    category: "lab_sticker_cards", requests: 220, amountCents: 800, lock: 512511, tag: "p5-12c",
    variants: Object.freeze({
      "p5-12c-1": { file: "lab/p5-12c/jobs-1.json", count: 19, key: CARD_KEY, card: true },
      "p5-12c-2": { file: "lab/p5-12c/jobs-2.json", count: 19, key: CARD_KEY, card: true },
      "p5-12c-3": { file: "lab/p5-12c/jobs-3.json", count: 19, key: CARD_KEY, card: true },
      "p5-12c-4": { file: "lab/p5-12c/jobs-4.json", count: 19, key: CARD_KEY, card: true },
      "p5-12c-5": { file: "lab/p5-12c/jobs-5.json", count: 19, key: CARD_KEY, card: true },
      "p5-12c-6": { file: "lab/p5-12c/jobs-6.json", count: 19, key: CARD_KEY, card: true },
      "p5-12c-7": { file: "lab/p5-12c/jobs-7.json", count: 19, key: CARD_KEY, card: true },
      "p5-12c-8": { file: "lab/p5-12c/jobs-8.json", count: 19, key: CARD_KEY, card: true },
      "p5-12c-9": { file: "lab/p5-12c/jobs-9.json", count: 12, key: CARD_KEY, card: true },
      // D512 (owner card 2026-12-16 14:43 UTC): the first 76 cards (parts 1-4) redone with each character's own scene;
      // the first 56 from this envelope's spare requests, the last 20 from the D512 envelope below.
      "p5-12c-r1": { file: "lab/p5-12c/redo-1.json", count: 19, key: CARD_KEY_R2, card: true },
      "p5-12c-r2": { file: "lab/p5-12c/redo-2.json", count: 19, key: CARD_KEY_R2, card: true },
      "p5-12c-r3": { file: "lab/p5-12c/redo-3.json", count: 18, key: CARD_KEY_R2, card: true },
    }),
  }),
  stickerCardsRedo: Object.freeze({
    // Owner card 2026-12-16 14:43 UTC (D512): "A: Redo all 76, limit EUR 10" = EUR 2 more for the last 20 redos (and
    // margin), own category, written once ever.
    decision: Object.freeze({ id: "D512", words: "A: Redo all 76, limit EUR 10" }),
    category: "lab_sticker_cards_redo", requests: 40, amountCents: 200, lock: 512512, tag: "p5-12r",
    variants: Object.freeze({ "p5-12c-r4": { file: "lab/p5-12c/redo-4.json", count: 20, key: CARD_KEY_R2, card: true } }),
  }),
  mediaCards: Object.freeze({
    // Owner card 2026-12-16 14:56 UTC (D538), media cards design D535-D537: one title's full test set in the D232/D512 card
    // style, 30 cards in story order. No app sticker exists for these characters, so a media card shows the model no
    // picture (the character as fans know it; full card art, no cut-out, D318). 30 cards + 10 spare; two runs of 15
    // (log size) share the one envelope. The owner allowed these names in this public lab code (card 14:58 UTC); the
    // pictures stay encrypted and private.
    decision: Object.freeze({ id: "D538", words: "Yes, up to EUR 2 (30 cards)" }),
    category: "lab_media_cards", requests: 40, amountCents: 200, lock: 512538, tag: "p5-12m",
    variants: Object.freeze({
      // D545 review F1: retired after run #46; never sent again (p5-12n finishes the set from its own envelope).
      "p5-12m-1": { file: "lab/p5-12m/jobs-1.json", count: 15, key: MEDIA_KEY, card: true, media: true, retired: true },
      "p5-12m-2": { file: "lab/p5-12m/jobs-2.json", count: 15, key: MEDIA_KEY, card: true, media: true, retired: true },
    }),
  }),
  // D546: runs #53/#54 used D545 (13 painted, 4 more refusals held); both parts are retired.
  mediaCardsMore: Object.freeze({
    // Owner card 2026-12-16 16:31 UTC (D545): run #46 painted 4 cards; the provider refused 3, and each refusal stays held
    // at its worst case in the D538 envelope (the lab never frees a hold), so the rest was deferred. A fresh EUR 3 envelope,
    // own category, written once ever, finishes the set: the 8 deferred cards (same keys, new category = new logical keys;
    // their D538 intents never sent anything), the 3 refused ones reworded under -r2 keys, and part 2. D538 never pays again.
    decision: Object.freeze({ id: "D545", words: "Yes, new limit up to €3" }),
    category: "lab_media_cards_more", requests: 40, amountCents: 300, lock: 512545, tag: "p5-12n",
    variants: Object.freeze({
      // Review F2: exactly these keys (never a painted or a refused one).
      "p5-12n-1": { file: "lab/p5-12m/more-1.json", count: 11, key: MEDIA_KEY_MORE, card: true, media: true, retired: true,
        only: Object.freeze(["k-ff7-rude", "k-ff7-president-shinra", "k-ff7-professor-hojo", "k-ff7-cid-highwind", "k-ff7-yuffie-kisaragi", "k-ff7-cait-sith", "k-ff7-rufus-shinra", "k-ff7-vincent-valentine", "k-ff7-tifa-lockhart-r2", "k-ff7-guard-scorpion-r2", "k-ff7-reno-r2"]) },
      "p5-12n-2": { file: "lab/p5-12m/jobs-2.json", count: 15, key: MEDIA_KEY, card: true, media: true, retired: true },
    }),
  }),
  mediaCardsLast: Object.freeze({
    // Owner card 2026-12-16 18:23 UTC (D546): the last 9 never-tried cards of the media test set (the Epic, Legendary and
    // Deity ones), own category, written once ever; same keys (new category = new logical keys; their D545 intents never
    // sent anything). Exact key list; D538 and D545 never pay again (their parts are retired).
    decision: Object.freeze({ id: "D546", words: "Yes, up to €2 more" }),
    category: "lab_media_cards_last", requests: 20, amountCents: 200, lock: 512546, tag: "p5-12o",
    variants: Object.freeze({
      "p5-12o-1": { file: "lab/p5-12m/last-1.json", count: 9, key: MEDIA_KEY, card: true, media: true, retired: true,
        only: Object.freeze(["k-ff7-heidegger", "k-ff7-diamond-weapon", "k-ff7-bahamut-zero", "k-ff7-ultima-weapon", "k-ff7-emerald-weapon", "k-ff7-ruby-weapon", "k-ff7-knights-of-the-round", "k-ff7-safer-sephiroth", "k-ff7-bizarro-sephiroth"]) },
    }),
  }),
  mediaCardsFix: Object.freeze({
    // Owner card D548 (chosen 2026-12-16 19:40 UTC, "Fix + repaint 4 cards") and the limit card (D549, chosen 19:48 UTC): a web check (D547) found
    // 4 tiers off; repaint those 4 with the right frame and tier plate. Own category, written once ever; new -r2 keys, so
    // no earlier card is ever touched or paid again. Exact key list; p5-12o-1 is retired after run #56 (9 of 9 painted).
    // Each reservation holds ~50c worst case and a refusal stays held, so EUR 1 paints all 4 only without a refusal;
    // the most refusal-prone card runs last. The spare requests can't be used with money this tight.
    decision: Object.freeze({ id: "D549", words: "Yes, limit €1 for the 4 repaints" }),
    category: "lab_media_cards_fix", requests: 8, amountCents: 100, lock: 512549, tag: "p5-12p",
    variants: Object.freeze({
      "p5-12p-1": { file: "lab/p5-12m/fix-1.json", count: 4, key: MEDIA_KEY_MORE, card: true, media: true,
        only: Object.freeze(["k-ff7-ultima-weapon-r2", "k-ff7-emerald-weapon-r2", "k-ff7-ruby-weapon-r2", "k-ff7-bizarro-sephiroth-r2"]) },
    }),
  }),
  companion: Object.freeze({
    decision: Object.freeze({ id: "D331", words: "A: up to EUR 7, 30 pictures" }),
    category: "lab_companion_real", requests: 30, amountCents: 700, lock: 508331, tag: "p5-08b",
    // 6 companions x (1 evolution sheet + 4 piece sheets that draw on it), D314 epic forms; two runs of 3 creatures
    // each (review B6: run time and log size), sharing the one D331 envelope.
    variants: Object.freeze({
      "p5-08b-1": { file: "lab/p5-08b/jobs-1.json", count: 15, key: /^c[1-3]-(look|form[1-4])$/, cache: true },
      "p5-08b-2": { file: "lab/p5-08b/jobs-2.json", count: 15, key: /^c[4-6]-(look|form[1-4])$/, cache: true },
    }),
  }),
  // D800 (owner card 2026-12-21 06:13 UTC, "Yes, as described (max €15)"): title-fitted art. Six ORIGINAL bosses, each in the
  // mood of one story's world (owner 06:13 UTC: "must feel like they are straight from that world", never a real character),
  // in the 4 Home damage stages (stages 2-4 draw on their own stage 1), and six original companions with bold evolutions
  // (1 evolution sheet + 4 piece sheets that draw on it, D314). Which slot belongs to which title is kept outside this public
  // repository; the prompts name no title. 54 pictures + 16 spare; four runs share the one envelope, written once ever.
  titleArt: Object.freeze({
    decision: Object.freeze({ id: "D800", words: "Yes, as described (max €15)" }),
    category: "lab_title_art", requests: 70, amountCents: 1500, lock: 508800, tag: "p8-ta",
    variants: Object.freeze({
      "p8-ta-1": { file: "lab/p8-ta/jobs-1.json", count: 12, key: /^tb[1-3]-st[1-4]$/, cache: true },
      "p8-ta-2": { file: "lab/p8-ta/jobs-2.json", count: 12, key: /^tb[4-6]-st[1-4]$/, cache: true },
      "p8-ta-3": { file: "lab/p8-ta/jobs-3.json", count: 15, key: /^tp[1-3]-(look|form[1-4])$/, cache: true },
      // Run #76: the provider answered tp4-look with 429 credit_balance_exhausted; that attempt stays held at its worst
      // case (never re-sent), so p8-ta-4 is retired and its 3 companions run again as p8-ta-5 with the turtle under the
      // new slot tp7 (tp5/tp6 never sent anything: their intents don't exist yet, same keys).
      "p8-ta-4": { file: "lab/p8-ta/jobs-4.json", count: 15, key: /^tp[4-6]-(look|form[1-4])$/, cache: true, retired: true },
      "p8-ta-5": { file: "lab/p8-ta/jobs-5.json", count: 15, key: /^tp[5-7]-(look|form[1-4])$/, cache: true },
    }),
  }),
  // Three-skin art pilot (Phase 8 Wave 1; owner 2026-12-21 23:33 UTC, word for word: "I pre-approve the three-skin artwork
  // pilot with a HARD TOTAL CAP of €5, including retries"). 18 generic, original pictures: environment plates for the Arena,
  // Archipelago and Orbit skins, 3 moment thumbnails, 3 map islands, the Orbit ring and the Knight hero class in 2 armour
  // tiers. No title, no personal data, no outside reference picture; only tier 2 draws on tier 1 (same knight). Plates are
  // full scenes; islands, ring and knights are figures on a flat key colour for their cut-out (D318). EUR 5 hard cap on 25
  // requests (18 + 7 retries, at most 2 tries each), one envelope written once ever.
  skinPilot: Object.freeze({
    decision: Object.freeze({ id: "D817", words: "I pre-approve the three-skin artwork pilot with a HARD TOTAL CAP of €5, including retries" }),
    category: "lab_skin_pilot", requests: 25, amountCents: 500, lock: 508817, tag: "p8-sp",
    variants: Object.freeze({ "p8-sp-1": { file: "lab/p8-sp/jobs.json", count: 18, key: SKIN_PILOT_KEY, cache: true } }),
  }),
  // Three-skin art round 2 (D830; owner card after the D817 pilot, which cost 37 cents): the other moments for Arena and
  // Archipelago, the 2 pilot thumbnails redone without people, the Knight puppet piece sheets (drawing on the pilot's own
  // knights, restored from the pilot's encrypted cache) and, in the full option only, title scenes. The title scenes are
  // title-fitted, so their job list is never in this public repository in plain: it is committed age-encrypted and only
  // the lab-send runner can read it (secret LAB_PRIVATE_AGE_KEY); without it nothing is sent, and a decrypted list whose
  // sha256 differs from the reviewed one is refused. One envelope for both parts, written once ever (the owner picked
  // the full option; the card's other options have no envelope here).
  skinR2: Object.freeze({
    decision: Object.freeze({ id: "D830", words: "Yes, full round 2, max €8" }),
    category: "lab_skin_r2", requests: 60, amountCents: 800, lock: 508830, tag: "p8-r2",
    variants: Object.freeze({
      "p8-r2-1": { file: "lab/p8-r2/jobs-generic.json", count: 10, key: SKIN_R2_KEY, cache: true },
      "p8-r2-2": { file: null, privateFile: "lab/p8-r2/title-scenes.json.age", sha256: "ea35ded7ffea466a074e5b3a4946c86901deb62754454caeab15d44eae2369f9", count: 18, key: SKIN_R2_TITLE_KEY, cache: true },
    }),
  }),
  // Media banners for Home's wide media card (D860; owner 2026-12-22 15:09 UTC, word for word: "Max 150" = EUR 150 for all
  // remaining Phase 8 Wave 1 art, retries included, no tap per run; owner 2026-12-23 10:31 UTC asked for title-specific
  // media cards). 5 titles x 3 skins, one illustrated character on the left of a wide scene. Title-fitted, so the list is
  // committed only age-encrypted (same scheme and secret as D830); invented characters only, never a real person's
  // likeness. Own small envelope: EUR 3 on 30 requests (15 + retries), written once ever.
  mediaPano: Object.freeze({
    decision: Object.freeze({ id: "D860", words: "Max 150" }), // the words of D829 (EUR 150 total); this EUR 3 counts toward it
    category: "lab_media_pano", requests: 30, amountCents: 300, lock: 508860, tag: "p8-mp",
    variants: Object.freeze({
      "p8-mp-1": { file: null, privateFile: "lab/p8-mp/media-panos.json.age", sha256: "53a5b6987b4881b82e39975713265732e9200a9d8476a7360f07579c03a525b2", count: 15, key: MEDIA_PANO_KEY, cache: true },
    }),
  }),
  // Hero media cards (D861; owner 2026-12-23 12:28 UTC: "The media cards should always be a version of the hero in the style
  // of the media itself with a contextual background of that media ... You have all aprovals"; money = D829 "Max 150").
  // 6 titles x 3 skins. Three variants for the owner's choice of hero, only one is run: a = the hero of the current skin
  // art, b = the hero-creator look (D197), c = each title's own lead (no reference). The list and the reference picture
  // are committed only age-encrypted (same secret as D830/D860) and pinned by sha256; a variant whose reference isn't
  // the pinned one sends nothing. Own envelope EUR 10 / 80 requests, written once ever, so redos need no new envelope.
  mediaHero: Object.freeze({
    decision: Object.freeze({ id: "D861", words: "Max 150" }),
    category: "lab_media_hero", requests: 80, amountCents: 1000, lock: 508861, tag: "p8-mh",
    variants: Object.freeze({
      "p8-mh-a": { file: null, privateFile: "lab/p8-mh/jobs-a.json.age", sha256: "3b81c744013fc991c14e0f0e46c2d76cd8e25b95570abdc7fbd6fa3977b72af3", count: 18, key: MEDIA_HERO_KEY["p8-mh-a"], cache: true,
        refFile: "lab/p8-mh/ref-a.png.age", refSha256: "42cca86db16d1a4d11f815cb8f5182d5c5f394cfd832a522ea9e2781745c5786" },
      "p8-mh-b": { file: null, privateFile: "lab/p8-mh/jobs-b.json.age", sha256: "f66ca09e7db897d32727bb3a7140c80c73d7466f3c8a5b182164eddb9a4eb4a1", count: 18, key: MEDIA_HERO_KEY["p8-mh-b"], cache: true,
        refFile: "lab/p8-mh/ref-b.png.age", refSha256: "9c4559f3d2b1d0bfe128afcf0bcd6853cefb8d4de1aced968d3aa0302056d19c" },
      "p8-mh-c": { file: null, privateFile: "lab/p8-mh/jobs-c.json.age", sha256: "6c4b8f69bf05043dabc2363880ae28150f7feae985266032fb893049f9faf5fa", count: 18, key: MEDIA_HERO_KEY["p8-mh-c"], cache: true },
    }),
  }),
  // Body guides (D900; owner card 2026-12-23 21:16 UTC, word for word "Yes, 12 pictures, max €2"): one test of "body first,
  // painting second". The model paints over a neutral 3D body so that a new creature fits ready-made movements. 9 pictures
  // compare three ways to draw the body (clay, ink, flat) for three sheets (pet, whole boss, boss in parts); 3 more put a
  // different creature on the same body with the other style card. The list and its input pictures (the owner's private
  // art) are one file, committed only age-encrypted (same secret as D830) and pinned by sha256; every job also pins its two
  // input pictures. The pictures don't need each other, so a refused one doesn't stop the rest (MAX_MISSES does);
  // the most useful pictures come first, because every miss keeps its worst case held. A re-run picks up pictures that were
  // never sent; a held miss is not sent again until it is reconciled. EUR 2 on 12 requests, written once ever.
  bodyGuide: Object.freeze({
    decision: Object.freeze({ id: "D900", words: "Yes, 12 pictures, max €2" }),
    category: "lab_body_guide", requests: 12, amountCents: 200, lock: 508900, tag: "p8-bg",
    variants: Object.freeze({
      "p8-bg-1": { file: null, privateFile: "lab/p8-bg/jobs.json.age", sha256: "989db27eb2736725a594752700ab7c5355081dfc54ab0ad8e9a819541dec2d33", count: 12, key: BODY_GUIDE_KEY, cache: true, independent: true, embedded: true },
    }),
  }),
  // P6-02a (D250 "B: Small paid sample"; owner 2026-12-16 12:56 UTC: "the euro limit for the manga is 12" = D515): one
  // synthetic scene (the made-up Lantern Road) in 4 manga styles (the kit's 3 + the app's own HD-2D look, D151), so the
  // owner can pick style and layout (D251). Per style one character line-up on flat grey (a figure: cut out afterwards,
  // D318) + 6 full-scene panels drawing on it (full scene art like card art: no cut-out; the app draws the words, D253),
  // two of them tall for the vertical-scroll layout. 28 pictures = 28 requests (a retry is a 2nd attempt of the same
  // request); two runs of 2 styles each share the envelope (review: run time and log size, like D331). EUR 12 is a hard
  // cap, never a target.
  manga: Object.freeze({
    decision: Object.freeze({ id: "D515", words: "the euro limit for the manga is 12" }),
    category: "lab_manga", requests: 28, amountCents: 1200, lock: 602515, tag: "p6-02a",
    variants: Object.freeze({
      "p6-02a-1": { file: "lab/p6-02a/jobs-1.json", count: 14, key: /^m-(seinen|manhwa)-(cast|p[1-6])$/, cache: true },
      "p6-02a-2": { file: "lab/p6-02a/jobs-2.json", count: 14, key: /^m-(novel|hd2d)-(cast|p[1-6])$/, cache: true },
    }),
  }),
});

export const VARIANT_NAMES = Object.values(RUNS).flatMap((r) => Object.keys(r.variants));
export function runOf(variant) {
  const e = Object.entries(RUNS).find(([, r]) => r.variants[variant]);
  if (!e) throw new Error("unknown paid picture variant");
  return { name: e[0], run: e[1], v: e[1].variants[variant] };
}
export const usesPick = (variant) => runOf(variant).name === "wardrobe";

/**
 * D830: a private list is read only from the runner's decrypted copy, must be byte-for-byte the reviewed list, and no
 * error ever quotes it (the run log is public).
 */
function readPrivateList(v, privateSha256) {
  const path = process.env[PRIVATE_JOBS_ENV];
  if (!path || !existsSync(path)) throw new Error("this run's private job list isn't on this runner (secret missing?); nothing was sent. Tell Claude.");
  const buf = readFileSync(path);
  if (createHash("sha256").update(buf).digest("hex") !== (privateSha256 ?? v.sha256))
    throw new Error("this run's private job list isn't the reviewed one; nothing was sent. Tell Claude.");
  try { return JSON.parse(buf.toString("utf8")) ?? {}; } catch { throw new Error("this run's private job list is unreadable; nothing was sent. Tell Claude."); }
}

/** D900: the input pictures inside the private list go onto this runner (output folder only); returns how many. */
export function writeEmbeddedRefs(outDir, { variant, privateSha256 } = {}) {
  const { v } = runOf(variant);
  if (!v.embedded) return 0;
  const images = Object.entries(readPrivateList(v, privateSha256).images ?? {});
  if (images.some(([name, b64]) => !BODY_GUIDE_REF.test(name) || typeof b64 !== "string"))
    throw new Error("an input picture in this run's private list has a wrong name; nothing was sent. Tell Claude.");
  mkdirSync(outDir, { recursive: true });
  for (const [name, b64] of images) writeFileSync(join(outDir, name + ".png"), Buffer.from(b64, "base64"));
  return images.length;
}

export function loadJobs(repoRoot = ".", file, { variant, privateSha256 } = {}) {
  const { v } = runOf(variant);
  let jobs;
  if (!file && v.privateFile) jobs = readPrivateList(v, privateSha256).jobs;
  else jobs = JSON.parse(readFileSync(join(repoRoot, file ?? v.file), "utf8")).jobs;
  checkJobs(jobs, variant, repoRoot);
  return jobs.map((j) => ({ ...j, refs: (j.refs ?? []).map((r) => (r === "@pick" ? `@output:hero-${HERO_PICK}` : r)) }));
}

/**
 * Exactly the planned jobs: cheap model, medium, opaque (the flat grey is cut out later, D318). References: a wardrobe
 * job draws on the pick plus at most one piece of the app's own art; a boss stage 2 or a companion piece sheet draws only
 * on an EARLIER output of this run.
 */
export function checkJobs(jobs, variant, repoRoot = ".") {
  const { name, v } = runOf(variant);
  if (!Array.isArray(jobs)) throw new Error("jobs: not a list");
  if (jobs.length !== v.count) throw new Error(`jobs: ${jobs.length} jobs, this run allows exactly ${v.count}`);
  const keys = new Set();
  for (const j of jobs) {
    if (!v.key.test(j.key ?? "")) throw new Error("jobs: key outside this run " + j.key);
    if (keys.has(j.key)) throw new Error("jobs: duplicate key " + j.key);
    if (j.model !== MODEL) throw new Error("jobs: model outside the plan in " + j.key);
    if (!SIZES.includes(j.size)) throw new Error("jobs: size outside the plan in " + j.key);
    if (j.quality !== "medium") throw new Error("jobs: quality outside the plan in " + j.key);
    // D900 asks the model itself for the cut-out (the app's own picture route does the same); every other run is opaque.
    const background = name === "bodyGuide" ? "transparent" : "opaque";
    if ((j.background ?? "opaque") !== background) throw new Error(`jobs: background must be ${background} in ${j.key}`);
    if (!promptFits(j.prompt)) throw new Error("jobs: prompt empty or too long in " + j.key);
    const refs = j.refs ?? [];
    if (v.only && !v.only.includes(j.key)) throw new Error("jobs: key outside this run's exact list " + j.key);
    if (v.media) {
      // D538: a media card shows the model nothing; a portrait full card with the step it unlocks at (D536/D537).
      if (refs.length !== 0) throw new Error("jobs: a media card draws on no picture, in " + j.key);
      if (j.size !== "1024x1536") throw new Error("jobs: a card is portrait 1024x1536, in " + j.key);
      if (![0, 20, 40, 60, 80, 100].includes(j.step)) throw new Error("jobs: a media card unlocks at 0, 20, 40, 60, 80 or 100 %, in " + j.key);
      keys.add(j.key);
      continue;
    }
    if (v.card) {
      // A sample card redraws exactly one of the app's own sticker pictures; nothing else is shown to the model.
      if (refs.length !== 1 || !refs[0].startsWith(STICKER_DIR) || refs[0].includes("..") || !refs[0].endsWith(".webp") || !existsSync(join(repoRoot, refs[0])))
        throw new Error("jobs: a sample card draws on exactly one of the app's own sticker pictures, in " + j.key);
      if (j.size !== "1024x1536") throw new Error("jobs: a card is portrait 1024x1536, in " + j.key);
      keys.add(j.key);
      continue;
    }
    if (name === "mediaPano") {
      // D860: a full wide scene (no key colour), nothing shown to the model, no lettering, an invented character only.
      if (!j.prompt.includes(SKIN_NO_TEXT) || !/Original artwork, not a copy of any existing/.test(j.prompt) || !/never a likeness of a real person/.test(j.prompt))
        throw new Error("jobs: a media banner asks for no text, original art and no real person, in " + j.key);
      if (/Background: one flat/.test(j.prompt)) throw new Error("jobs: a media banner is a full scene, in " + j.key);
      if (j.size !== "1536x1024") throw new Error("jobs: a media banner is landscape 1536x1024, in " + j.key);
      if (refs.length !== 0) throw new Error("jobs: a media banner draws on no picture, in " + j.key);
      keys.add(j.key);
      continue;
    }
    if (name === "bodyGuide") {
      // D900: exactly two pinned input pictures, the body guide first and a style card second; a stranger uses the clay guide.
      const [, kind, look] = v.key.exec(j.key);
      if (!/^The first image is an exact placement template only\./.test(j.prompt) || !/no text, no letters, no numbers, no logos, no watermark, no frame/.test(j.prompt)
        || !/An original creature, not a copy of any existing character\.$/.test(j.prompt)) throw new Error("jobs: a body-guide picture follows the template, asks for no text and is original, in " + j.key);
      if (j.prompt.length > 1500) throw new Error("jobs: a body-guide recipe has at most 1500 characters, in " + j.key);
      if (j.size !== (kind === "pet" ? "1536x1024" : "1024x1024")) throw new Error("jobs: size doesn't match the guide, in " + j.key);
      const style = (kind === "pet") !== (look === "stranger") ? "a" : "b"; // a stranger gets the other style card
      const want = [`@output:bgr-${kind}-${look === "stranger" ? "clay" : look}`, `@output:bgr-style-${style}`];
      if (refs.length !== 2 || refs.some((r, i) => r !== want[i])) throw new Error("jobs: a body-guide picture draws on its guide first and its style card second, in " + j.key);
      if (!Array.isArray(j.refSha256) || j.refSha256.length !== 2 || j.refSha256.some((h) => !/^[0-9a-f]{64}$/.test(h))) throw new Error("jobs: both input pictures must be pinned, in " + j.key);
      keys.add(j.key);
      continue;
    }
    if (name === "mediaHero") {
      // D861: a full wide scene; no lettering, original, never a real person, never a panel; draws only on the pinned hero.
      if (!j.prompt.includes(SKIN_NO_TEXT) || !/Original artwork, not a copy of any existing/.test(j.prompt) || !/Never a likeness of a real person/.test(j.prompt))
        throw new Error("jobs: a hero media card asks for no text, original art and no real person, in " + j.key);
      if (!/One continuous scene from edge to edge: no panels, no boxes, no rectangles/.test(j.prompt)) throw new Error("jobs: a hero media card forbids panels, in " + j.key);
      if (/Background: one flat/.test(j.prompt)) throw new Error("jobs: a hero media card is a full scene, in " + j.key);
      if (j.size !== "1536x1024") throw new Error("jobs: a hero media card is landscape 1536x1024, in " + j.key);
      const want = v.refFile ? [`@output:${MEDIA_HERO_REF}`] : [];
      if (refs.length !== want.length || refs.some((r, i) => r !== want[i])) throw new Error("jobs: a hero media card draws only on the pinned hero, in " + j.key);
      keys.add(j.key);
      continue;
    }
    if (name === "skinR2") {
      if (!j.prompt.includes(SKIN_NO_TEXT) || !/Original artwork, not a copy of any existing/.test(j.prompt))
        throw new Error("jobs: a round-2 picture asks for no text and original art, in " + j.key);
      const fig = SKIN_R2_FIGURE.test(j.key);
      const kc = /Background: one flat, plain, even (?:light grey|green) colour \((#[0-9A-F]{6})\) everywhere/.exec(j.prompt)?.[1];
      if (fig && (!Object.values(KEY_COLOURS).includes(kc) || !/inside the frame with a clear empty border/.test(j.prompt)))
        throw new Error("jobs: a figure needs a flat key colour background inside the frame (D318) in " + j.key);
      if (!fig && /Background: one flat/.test(j.prompt)) throw new Error("jobs: a scene is a full picture, not a key colour, in " + j.key);
      if (!/-pieces$/.test(j.key) && !/No people, no figures/.test(j.prompt))
        throw new Error("jobs: a thumbnail, island or medallion shows no people (pilot review), in " + j.key);
      const shape = /-pieces$/.test(j.key) ? "1024x1536" : "1024x1024";
      if (j.size !== shape) throw new Error(`jobs: ${j.key} must be ${shape}`);
      // Only a piece sheet draws on a picture: its own pilot knight (restored from the pilot's encrypted cache).
      const want = /^r2-kn-t[12]-pieces$/.test(j.key) ? [`@output:sp-kn-${j.key.slice(6, 8)}`] : [];
      if (refs.length !== want.length || refs.some((r, i) => r !== want[i]))
        throw new Error("jobs: only a piece sheet draws on its own pilot knight; nothing else draws on a picture, in " + j.key);
      keys.add(j.key);
      continue;
    }
    if (name === "skinPilot") {
      // Generic and public: never a reference outside this run, never lettering; figures cut out, plates full scenes.
      if (!j.prompt.includes(SKIN_NO_TEXT) || !/Original artwork, not a copy of any existing/.test(j.prompt))
        throw new Error("jobs: a skin-pilot picture asks for no text and original art, in " + j.key);
      const fig = SKIN_PILOT_FIGURE.test(j.key);
      const kc = /Background: one flat, plain, even (?:light grey|green) colour \((#[0-9A-F]{6})\) everywhere/.exec(j.prompt)?.[1];
      if (fig && (!Object.values(KEY_COLOURS).includes(kc) || !/inside the frame with a clear empty border/.test(j.prompt)))
        throw new Error("jobs: a figure needs a flat key colour background inside the frame (D318) in " + j.key);
      if (!fig && /Background: one flat/.test(j.prompt)) throw new Error("jobs: a plate is a full scene, not a key colour, in " + j.key);
      // Plates and knights are portrait; thumbnails (round crop), islands and the ring are square; tier 2 lines up with tier 1.
      const shape = /-(stage|hero|enc|map|smoke)$|^sp-kn-t[12]$/.test(j.key) ? "1024x1536" : "1024x1024";
      if (j.size !== shape) throw new Error(`jobs: ${j.key} must be ${shape}`);
      const want = j.key === "sp-kn-t2" ? ["@output:sp-kn-t1"] : [];
      if (refs.length !== want.length || refs.some((r, i) => r !== want[i] || !keys.has(r.slice(8))))
        throw new Error("jobs: only tier 2 draws on tier 1 (already made in this run); nothing else draws on a picture, in " + j.key);
      keys.add(j.key);
      continue;
    }
    // P6-02a: a manga picture carries no words (the app draws them, D253); a panel is a full scene (like card art, no
    // cut-out), every other picture is a figure on a flat key colour for its cut-out (D318).
    if (name === "manga" && (!j.prompt.includes(NO_WORDS) || /speech bubble|caption|letter|lettering|sound effect|onomatopoeia|title/i.test(j.prompt.replace(NO_WORDS, ""))))
      throw new Error("jobs: a manga picture carries no words (D253) in " + j.key);
    const panel = name === "manga" && /-p[1-6]$/.test(j.key);
    if (panel) {
      if (/Background: one flat/.test(j.prompt)) throw new Error("jobs: a manga panel is a full scene, not a figure on a key colour, in " + j.key);
    } else {
      const kc = /Background: one flat, plain, even (?:light grey|green) colour \((#[0-9A-F]{6})\) everywhere/.exec(j.prompt)?.[1];
      if (!Object.values(KEY_COLOURS).includes(kc)) throw new Error("jobs: a figure needs a flat key colour background for its cut-out (D318) in " + j.key);
      if (!/inside the frame with a clear empty border/.test(j.prompt)) throw new Error("jobs: a figure must stay inside the frame (cut-out) in " + j.key);
    }
    if (refs.length > 2) throw new Error("jobs: more than 2 references in " + j.key);
    if (name === "wardrobe") {
      if (refs[0] !== "@pick") throw new Error("jobs: a wardrobe look must draw on the chosen hero first, in " + j.key);
      for (const r of refs.slice(1))
        if (!r.startsWith(ART_DIR) || r.includes("..") || !existsSync(join(repoRoot, r))) throw new Error("jobs: a second reference must be the app's own hero art, in " + j.key);
    } else {
      for (const r of refs)
        if (!r.startsWith("@output:") || (!keys.has(r.slice(8)) && !(name === "bossRedo" && /-st1$/.test(r))))
          throw new Error("jobs: a reference must name an EARLIER job of this run in " + j.key);
      if (name === "boss" && j.key.endsWith("-st2") && !(refs.length === 1 && refs[0] === `@output:${j.key.replace(/-st2$/, "-st1")}`))
        throw new Error("jobs: stage 2 must draw on its own stage 1, in " + j.key);
      if (name === "bossRedo" && !(refs.length === 1 && refs[0] === `@output:${j.key.replace(/-st2-r2$/, "-st1")}`))
        throw new Error("jobs: a repainted stage 2 must draw on its own stage 1, in " + j.key);
      if (name === "manga" && (panel ? !(refs.length === 1 && refs[0] === `@output:${j.key.replace(/-p[1-6]$/, "-cast")}`) : refs.length !== 0))
        throw new Error("jobs: a manga panel draws only on its own style's line-up (and a line-up on nothing), in " + j.key);
      if (name === "titleArt" && (/-st1$/.test(j.key) || /-look$/.test(j.key) ? refs.length !== 0
        : !(refs.length === 1 && refs[0] === `@output:${j.key.replace(/-st[2-4]$/, "-st1").replace(/-form[1-4]$/, "-look")}`)))
        throw new Error("jobs: a later stage or piece sheet draws only on its own stage 1 or evolution sheet (and those on nothing), in " + j.key);
      if (name === "titleArt" && j.key.startsWith("tb") && j.size !== "1024x1024")
        throw new Error("jobs: a boss stage is square 1024x1024 (the Home slot), in " + j.key);
      if (name === "companion" && /-form[1-4]$/.test(j.key) && !(refs.length === 1 && refs[0] === `@output:${j.key.replace(/-form[1-4]$/, "-look")}`))
        throw new Error("jobs: a piece sheet must draw on its own evolution sheet, in " + j.key);
    }
    keys.add(j.key);
  }
}

export const logicalKey = (job, variant) => { const { run } = runOf(variant); return `${run.category}:${run.tag}/${job.key}:s1#1`; };

/** lab-admin: the run's decision with the owner's exact card words, written ONCE ever for its category. */
export async function approveEnvelope(admin, { ownerWords, source, variant, now = new Date() }) {
  const { run } = runOf(variant);
  const d = run.decision;
  if (!ownerWords || !ownerWords.trim() || !source || !source.trim()) throw new Error("the owner's exact words and their source are required");
  if (ownerWords.trim() !== d.words) throw new Error(`these aren't the owner's ${d.id} words ("${d.words}"); a new envelope needs a new owner decision`);
  const from = now.toISOString(), until = new Date(now.getTime() + VALID_DAYS * 86400000).toISOString();
  await admin.query("begin");
  try {
    await admin.query("select pg_advisory_xact_lock($1)", [run.lock]);
    const ever = (await admin.query("select count(*)::int n from fin.v_approval where $1 = any(categories)", [run.category])).rows[0];
    if (ever.n) throw new Error(`${d.id} was already written into the journal (${ever.n} approval(s) for ${run.category}); it is never written again. A new envelope needs a new owner decision.`);
    const r = await admin.query(
      "select fin.approve('INITIAL/LAB', $1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, false) as id",
      [run.amountCents, OPENAI_PROVIDER_ACCOUNT, MODEL, [run.category], MAX_REQUEST_CENTS, run.requests, MAX_ATTEMPTS, from, until,
        d.words, `${d.id}: ${source.trim()}`]);
    await admin.query("commit");
    return [r.rows[0].id];
  } catch (err) {
    await admin.query("rollback").catch(() => {});
    throw err;
  }
}

async function approvalId(gw, category) {
  const r = (await gw.query(
    `select id from fin.v_approval_limits where provider_account = $1 and model = $2 and $3 = any(categories) and not revoked
       and valid_from <= now() and valid_until > now() and account = 'INITIAL/LAB'`, [OPENAI_PROVIDER_ACCOUNT, MODEL, category])).rows;
  if (r.length !== 1) throw new Error(`expected exactly one live ${category} approval, found ${r.length}`);
  return r[0].id;
}

/** lab-send: one pass; settled jobs are skipped (never paid twice); stops at the first unclear answer. */
export async function generate(gwDb, { jobs, variant, apiKey, fetchImpl = globalThis.fetch, fx, outDir, repoRoot = ".", env = process.env,
  timeoutMs = 300000, log = () => {}, gateways = [], pickSha256 = HERO_PICK_SHA256 }) {
  const { run, v } = runOf(variant);
  if (v.retired) throw new Error(`${variant} is retired; nothing was sent`);
  const results = [];
  try {
    // A reference to the pick must be on this runner before anything is reserved (cache missing: nothing sent).
    for (const j of jobs) for (const r of j.refs ?? []) {
      if (r === `@output:hero-${HERO_PICK}` && !existsSync(join(outDir ?? "", safeName(r.slice(8)) + ".png")))
        throw new Error("the chosen hero look isn't on this runner (cache missing); nothing was sent. Tell Claude.");
      if (r === `@output:hero-${HERO_PICK}` && sha(join(outDir, `hero-${HERO_PICK}.png`)) !== pickSha256)
        throw new Error("the look on this runner isn't the approved one (D197); nothing was sent. Tell Claude.");
    }
    // D861: the hero reference must be on this runner and be the pinned picture before anything is reserved.
    if (v.refSha256) {
      const f = join(outDir ?? "", MEDIA_HERO_REF + ".png");
      if (!existsSync(f)) throw new Error("the hero reference isn't on this runner (secret missing?); nothing was sent. Tell Claude.");
      if (sha(f) !== v.refSha256) throw new Error("the hero reference on this runner isn't the pinned one; nothing was sent. Tell Claude.");
    }
    // D900: both input pictures of every job must be on this runner and be the pinned ones before anything is reserved.
    for (const j of jobs) for (const [i, h] of (v.embedded ? j.refSha256 : []).entries()) {
      const f = join(outDir ?? "", safeName(j.refs[i].slice(8)) + ".png");
      if (!existsSync(f)) throw new Error("an input picture isn't on this runner; nothing was sent. Tell Claude.");
      if (sha(f) !== h) throw new Error("an input picture on this runner isn't the pinned one; nothing was sent. Tell Claude.");
    }
    const blocked = new Set();
    let misses = 0;
    const approval = await approvalId(gwDb, run.category);
    for (const job of jobs) {
      const key = logicalKey(job, variant);
      const intent = (await gwDb.query("select fin.intent_by_key($1) as i", [key])).rows[0].i;
      if (intent && intent.status === "DONE") { results.push({ key: job.key, status: "already_done" }); log(`${job.key}: already done, skipped`); continue; }
      if (intent && intent.status !== "ACTIVE") {
        results.push({ key: job.key, status: "stopped", reason: "intent " + intent.status });
        // Review B1 (D511): an independent card that has used its tries stays as it is; the other cards still run.
        if (v.card || v.independent) { log(`${job.key}: not retried (intent ${intent.status}); tell Claude`); continue; }
        break;
      }
      // Review A1/B1: a job whose earlier picture isn't on this runner (not settled, or not in the cache) is skipped
      // unsent, and so is the rest of that creature; the other creatures still run (they never depend on it).
      const missing = (job.refs ?? []).some((r) => r.startsWith("@output:") && r !== `@output:hero-${HERO_PICK}`
        && (blocked.has(r.slice(8)) || !existsSync(join(outDir ?? "", safeName(r.slice(8)) + ".png"))));
      if (missing) {
        blocked.add(job.key);
        results.push({ key: job.key, status: "skipped", reason: "the earlier picture it draws on isn't on this runner" });
        log(`${job.key}: skipped, the earlier picture it draws on isn't on this runner; nothing sent. Tell Claude.`);
        continue;
      }
      const provider = openaiProvider(job, { apiKey, fetchImpl, outDir, repoRoot });
      const id = intent ? intent.id : (await gwDb.query(
        "select fin.create_intent($1, $2, $3, $4, $5, $6, $7, $8, 0, $9, $10, 'synthetic-lab-art', null) as id",
        [key, approval, run.category, OPENAI_PROVIDER_ACCOUNT, job.model, QUOTE_VERSION, QUOTE_DATE, JSON.stringify(dims()), fx.rate, fx.date])).rows[0].id;
      const gw = new Gateway({ db: gwDb, provider, worker: `${run.tag}-lab`, timeoutMs, env });
      gateways.push(gw);
      const t0 = Date.now();
      const r = await gw.run(id);
      const ms = Date.now() - t0;
      const att = r.attempt ? (await gwDb.query("select output_sha256 from fin.v_attempt where id = $1", [r.attempt])).rows[0] : null;
      const status = r.status === "settled" && !att?.output_sha256 ? "settled_without_image" : r.status;
      results.push({ key: job.key, status, ms, why: r.why ?? r.reason ?? null, sha256: att?.output_sha256 ?? null,
        file: status === "settled" ? safeName(job.key) + ".png" : null });
      // D817: the real cost of each answer in the log (journal cents), so the owner sees actual spending; read-only and
      // never fatal (a role without read access just logs "n/a").
      let spent = "n/a";
      if (r.attempt) {
        try { spent = String((await gwDb.query("select spent_cents from fin.v_money where attempt = $1", [r.attempt])).rows[0]?.spent_cents ?? "n/a"); }
        catch { spent = "n/a"; }
      }
      log(`${job.key}: ${status}${r.why ? " (" + r.why + ")" : ""} in ${(ms / 1000).toFixed(1)} s; spent ${spent} cents`);
      // Anything but settled (held, refused by the gateway, timeout) stops the run; a re-run retries it (at most 2 tries)
      // and resumes from the encrypted cache.
      // Review B1 (D511): sticker cards don't depend on each other, so a refused or unclear card is left held (the journal
      // keeps its worst case until the total is reconciled) and the next card still runs; every send stays inside the
      // one envelope, which refuses further reservations once it is used up.
      if (status === "settled" || v.card) continue;
      // D900: independent pictures go on after a miss too, but MAX_MISSES of them mean something is wrong for all: stop.
      if (!v.independent) break;
      if (++misses >= MAX_MISSES) { log(`${misses} pictures without a clean answer: stopped, nothing more is sent. Tell Claude.`); break; }
    }
  } finally {
    if (outDir) {
      mkdirSync(outDir, { recursive: true });
      writeFileSync(join(outDir, "results.json"), JSON.stringify({ quote: QUOTE_VERSION, fxDate: fx?.date, results }, null, 2));
      try { writeFileSync(join(outDir, "paid-provenance.json"), JSON.stringify(provenance(jobs, results, outDir, variant, env), null, 1)); }
      catch (e) { log(`provenance NOT written (${e.message}); tell Claude`); }
    }
  }
  return results;
}

const sha = (f) => createHash("sha256").update(readFileSync(f)).digest("hex");

// ------------------------------------------------- the encrypted output cache (review A1/B1: a re-run can resume)

const cacheKey = (apiKey) => createHash("sha256").update("p5-paid-output-cache|" + apiKey).digest();
const MAGIC = Buffer.from("P5C1");
const CACHED = /^(b-[a-z-]+-st[12](-r2)?|c[1-6]-(look|form[1-4])|tb[1-6]-st[1-4]|tp[1-7]-(look|form[1-4])|m-(seinen|manhwa|novel|hd2d)-(cast|p[1-6])|sp-[a-z0-9-]+|r2-[a-z0-9-]+|mp-t[13-6]-(ar|ap|or)|mh[abc]-t[1-6]-(ar|ap|or)|bg-(pet|boss|parts)-(clay|ink|flat|stranger))\.png$/;

/** AES-256-GCM (authenticated): magic | iv | tag | data; the key exists only inside lab-send. */
export function seal(png, apiKey) {
  const iv = randomBytes(12);
  const c = createCipheriv("aes-256-gcm", cacheKey(apiKey), iv);
  const data = Buffer.concat([c.update(png), c.final()]);
  return Buffer.concat([MAGIC, iv, c.getAuthTag(), data]);
}
export function open(buf, apiKey) {
  if (buf.length < 32 || !buf.subarray(0, 4).equals(MAGIC)) throw new Error("not a paid-picture cache file");
  const d = createDecipheriv("aes-256-gcm", cacheKey(apiKey), buf.subarray(4, 16));
  d.setAuthTag(buf.subarray(16, 32));
  return Buffer.concat([d.update(buf.subarray(32)), d.final()]);
}
/** Before a boss/companion run: earlier settled pictures back onto this runner (a changed file is refused). */
export function cacheIn(cacheDir, outDir, apiKey) {
  mkdirSync(outDir, { recursive: true });
  let n = 0;
  for (const name of existsSync(cacheDir) ? readdirSync(cacheDir) : []) {
    const png = name.replace(/\.p5c$/, "");
    if (!name.endsWith(".p5c") || !CACHED.test(png)) continue;
    writeFileSync(join(outDir, png), open(readFileSync(join(cacheDir, name)), apiKey));
    n++;
  }
  return n;
}
/** After it (also after an early stop): every settled picture sealed into the cache. */
export function cacheOut(outDir, cacheDir, apiKey) {
  mkdirSync(cacheDir, { recursive: true });
  let n = 0;
  for (const name of existsSync(outDir) ? readdirSync(outDir) : []) {
    if (!CACHED.test(name)) continue;
    writeFileSync(join(cacheDir, name + ".p5c"), seal(readFileSync(join(outDir, name)), apiKey));
    n++;
  }
  return n;
}

/** What this run made: per settled picture its key, journal key, journal hash and file hash (hashes and keys only). */
export function provenance(jobs, results, outDir, variant, env = process.env) {
  const pickFile = join(outDir, `hero-${HERO_PICK}.png`);
  return {
    kind: "p5-paid-provenance", format: 1, run: env.GITHUB_RUN_ID ?? null, variant,
    pickSha256: usesPick(variant) && existsSync(pickFile) ? sha(pickFile) : null,
    outputs: results.filter((r) => r.status === "settled" && r.file && existsSync(join(outDir, r.file))).map((r) => ({
      key: r.key, logicalKey: logicalKey(jobs.find((j) => j.key === r.key), variant), journalSha256: r.sha256, fileSha256: sha(join(outDir, r.file)),
    })),
  };
}
