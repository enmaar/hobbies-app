"""B04a: writes progression-rules.json. The expected values are worked out here from the written contract
(master-kit/reports/B04a.md section 3), independently of the Kotlin, web and connector code that is checked against them.
Run: python3 test-fixtures/b04a/generate.py"""
import json, math, os

NOW = 1796167800000  # 2026-12-02 00:30 Europe/Brussels (game day 2026-12-01)
DEF = {"AUDIOBOOK": 30, "MANGA": 6, "EBOOK": 20, "GAME": 60, "ANIME": 24, "SERIES": 45}
ALL = ["android", "web", "connector"]

def item(**kw):
    base = {"id": 101, "title": "Test title", "type": "MANGA", "moment": "QUICK", "status": "ACTIVE", "queueOrder": 0,
            "coverUrl": None, "bannerUrl": None, "description": None, "creator": None, "year": None, "source": None,
            "externalId": None, "chapter": 0, "totalChapters": None, "minutesLeft": None, "totalMinutes": None,
            "hoursPlayed": 0.0, "percent": 0, "season": 1, "episode": 0, "seasonEpisodes": None, "episodeMinutes": None,
            "addedAt": 1790000000000, "startedAt": 1791000000000, "finishedAt": None, "lastActivityAt": 1795000000000,
            "rating": None, "note": None, "linkSource": None, "linkId": None, "achievementPct": None}
    base.update(kw)
    return base

def per_unit(i):
    if i["type"] in ("SERIES", "ANIME"): return i["episodeMinutes"] if i["episodeMinutes"] is not None else DEF[i["type"]]
    if i["type"] == "EBOOK": return DEF["EBOOK"] // 5
    return DEF[i["type"]]

def counts(i):
    return [int(x) for x in (i["seasonEpisodes"] or "").split(",") if x.strip().lstrip("-").isdigit()]

def at_end(i):
    t = i["type"]
    if t == "AUDIOBOOK": return (i["totalChapters"] is not None and i["chapter"] >= i["totalChapters"]) or i["minutesLeft"] == 0
    if t == "MANGA": return i["totalChapters"] is not None and i["chapter"] >= i["totalChapters"]
    if t in ("EBOOK", "GAME"): return i["percent"] >= 100
    c = counts(i)
    this = c[i["season"] - 1] if 0 <= i["season"] - 1 < len(c) and c[i["season"] - 1] > 0 else None
    return bool(c) and i["season"] >= len(c) and this is not None and i["episode"] >= this

def plus(i, amount, now, reported=None):
    step = amount if amount is not None else (5.0 if i["type"] == "EBOOK" else 1.0)
    if not (step > 0 and step <= 10000): return {"refused": "INVALID"}
    if reported is not None and not (1 <= reported <= 1440): return {"refused": "INVALID"}
    whole = max(1, int(step))
    u = dict(i); t = i["type"]
    if t in ("AUDIOBOOK", "MANGA"): u["chapter"] += whole; units = whole
    elif t == "EBOOK":
        p = min(100, i["percent"] + whole); units = max(0, p - i["percent"]); u["percent"] = p
        if i["totalMinutes"] is not None: u["minutesLeft"] = int(i["totalMinutes"] * (100 - p) / 100)
    elif t == "GAME": u["hoursPlayed"] = i["hoursPlayed"] + step; units = step
    else:
        for _ in range(whole):
            c = counts(u); this = c[u["season"] - 1] if 0 <= u["season"] - 1 < len(c) and c[u["season"] - 1] > 0 else None
            if this is not None and u["episode"] >= this and u["season"] < len(c): u["season"] += 1; u["episode"] = 1
            else: u["episode"] += 1
        units = whole
    if units <= 0: return {"refused": "AT_END"}
    minutes = int(reported) if reported is not None else max(1, int(per_unit(i) * units))
    u["lastActivityAt"] = now
    if u["startedAt"] is None: u["startedAt"] = now
    return {"item": u, "log": {"itemId": i["id"], "moment": i["moment"], "type": t, "at": now, "minutes": minutes, "units": float(units), "kind": "PLUS"}, "reachedEnd": at_end(u)}

def finish(i, now):
    if i["status"] == "FINISHED": return {"refused": "ALREADY_FINISHED"}
    u = dict(i, status="FINISHED", finishedAt=now)
    if i["type"] == "GAME": u["percent"] = max(i["percent"], 100)
    return {"item": u, "log": {"itemId": i["id"], "moment": i["moment"], "type": i["type"], "at": now, "minutes": 0, "units": 0.0, "kind": "FINISH"}, "reachedEnd": at_end(u)}

def timer(i, minutes, now):
    if minutes <= 0: return {"refused": "INVALID"}
    u = dict(i); t = i["type"]; units = 0.0
    if t == "GAME": u["hoursPlayed"] = i["hoursPlayed"] + minutes / 60.0; units = minutes / 60.0
    elif t in ("AUDIOBOOK", "EBOOK") and i["minutesLeft"] is not None: u["minutesLeft"] = max(0, i["minutesLeft"] - minutes)
    u["lastActivityAt"] = now
    if u["startedAt"] is None: u["startedAt"] = now
    return {"item": u, "log": {"itemId": i["id"], "moment": i["moment"], "type": t, "at": now, "minutes": minutes, "units": units, "kind": "TIMER"}, "reachedEnd": at_end(u)}

def sync(old, new, cur, minutes, units, now):
    changed = [k for k in new if new[k] != old[k]]
    if any(cur[k] != old[k] for k in changed): return {"refused": "STALE"}
    u = dict(cur)
    for k in changed: u[k] = new[k]
    if units > 0:
        u["lastActivityAt"] = now
        if u["startedAt"] is None: u["startedAt"] = now
    log = {"itemId": cur["id"], "moment": cur["moment"], "type": cur["type"], "at": now, "minutes": minutes, "units": float(units), "kind": "SYNC"} if (units > 0 or minutes > 0) else None
    if log is None and u == cur: return {"refused": "DUPLICATE"}
    return {"item": u, "log": log, "reachedEnd": at_end(u)}

def undo(cur, before, after):
    if after is None: return {"refused": "NOTHING_TO_UNDO"}
    if cur["status"] != after["status"] or cur["moment"] != after["moment"]: return {"refused": "STALE"}
    changed = [k for k in before if before[k] != after[k]]
    if any(cur[k] != after[k] for k in changed): return {"refused": "STALE"}
    u = dict(cur)
    for k in changed: u[k] = before[k]
    return {"item": u, "log": None, "reachedEnd": at_end(u)}

def next_after(before, items, promote, now):
    if before["status"] != "ACTIVE": return None
    if any(x["moment"] == before["moment"] and x["status"] == "ACTIVE" and x["id"] != before["id"] for x in items): return None
    q = sorted([x for x in items if x["moment"] == before["moment"] and x["status"] == "UP_NEXT" and x["id"] != before["id"]], key=lambda x: (x["queueOrder"], x["addedAt"]))
    if not q: return None
    n = dict(q[0])
    if promote:
        n["status"] = "ACTIVE"
        if n["startedAt"] is None: n["startedAt"] = now
    return n

cases = []
def add(name, action, clients=ALL, **kw):
    c = {"name": name, "clients": clients, "action": action, "now": NOW}
    c.update(kw); cases.append(c)

def P(name, it, amount=None, reported=None, clients=ALL):
    add(name, "plus", clients, item=it, params={"amount": amount, "reportedMinutes": reported}, expect=plus(it, amount, NOW, reported))

manga = item(chapter=731)
P("manga +1 chapter", manga)
P("manga +3 chapters (chosen amount)", manga, 3)
P("manga 2.7 counts 2 whole chapters", manga, 2.7)
P("audiobook +1 chapter (30 min estimate)", item(type="AUDIOBOOK", moment="CAR", chapter=4, totalChapters=40))
P("manga at its known total keeps counting (ongoing series) and reports reachedEnd", item(chapter=99, totalChapters=100))
P("manga already past its total: still +1, reachedEnd", item(chapter=100, totalChapters=100))
P("series last episode of season 1 rolls into season 2", item(type="SERIES", moment="BEDTIME", season=1, episode=8, seasonEpisodes="8,8"))
P("series last episode of the last season keeps counting", item(type="SERIES", moment="BEDTIME", season=2, episode=8, seasonEpisodes="8,8"))
P("anime with its own episode length (23 min)", item(type="ANIME", moment="BEDTIME", episode=3, episodeMinutes=23))
P("anime unknown season length +2", item(type="ANIME", moment="BEDTIME", season=5, episode=1), 2)
ebook = item(type="EBOOK", moment="KOBO", percent=12, totalMinutes=600, minutesLeft=528)
P("e-book +5% = 20 minutes (the web used to log 4)", ebook)
P("e-book +5% with unknown total: minutes left untouched", item(type="EBOOK", moment="KOBO", percent=40, minutesLeft=300))
P("e-book partial final step 98% +5 = 2% and 8 minutes", item(type="EBOOK", moment="KOBO", percent=98, totalMinutes=600, minutesLeft=12))
P("e-book 97% +5 = 3% and 12 minutes", item(type="EBOOK", moment="KOBO", percent=97))
P("e-book already at 100%: nothing logged", item(type="EBOOK", moment="KOBO", percent=100))
P("e-book chosen +12%", ebook, 12)
P("e-book chosen 0.5% counts as 1%", ebook, 0.5)
P("game +1 hour", item(type="GAME", moment="DECK", hoursPlayed=2.0))
P("game +0.5 hour = 30 minutes", item(type="GAME", moment="DECK", hoursPlayed=2.0), 0.5)
P("game +0.01 hour still logs at least 1 minute", item(type="GAME", moment="DECK"), 0.01)
P("first +1 sets startedAt", item(startedAt=None, status="UP_NEXT"))
P("zero amount refused", manga, 0)
P("negative amount refused", manga, -1)
P("negative game hours refused", item(type="GAME", moment="DECK", hoursPlayed=5.0), -2)
P("absurd amount refused", manga, 20000)
P("reported minutes replace the estimate (Claude)", manga, None, 45)
P("reported minutes 0 refused", manga, None, 0)
P("reported minutes over a day refused", manga, None, 2000)

def F(name, it, clients=ALL):
    add(name, "finish", clients, item=it, params={}, expect=finish(it, NOW))
F("finish a manga: FINISH log, progress kept", item(chapter=120, rating=None))
F("finish a game sets it to at least 100%", item(type="GAME", moment="DECK", hoursPlayed=30.0, percent=40))
F("finish keeps an existing rating and note", item(type="SERIES", moment="BEDTIME", rating=4, note="Great"))
F("finish twice: nothing happens the second time", item(status="FINISHED", finishedAt=1795000000000))
F("finish an Up next title (no promotion follows)", item(status="UP_NEXT"))

def N(name, before, items, promote, clients=ALL):
    add(name, "nextAfterFinish", clients, item=before, params={"items": items, "promote": promote}, expect={"next": next_after(before, items, promote, NOW)})
cur = item(id=1, status="ACTIVE")
q1 = item(id=2, status="UP_NEXT", queueOrder=2, startedAt=None)
q2 = item(id=3, status="UP_NEXT", queueOrder=1, startedAt=None)
other = item(id=4, moment="KOBO", type="EBOOK", status="UP_NEXT", queueOrder=0, startedAt=None)
N("queue: the first of Up next (lowest order) becomes the pick", cur, [cur, q1, q2, other], True)
N("queue: suggestion only (phone) leaves it in Up next", cur, [cur, q1, q2], False)
N("empty queue: no next title", cur, [cur, other], True)
N("finished title was not the pick: nothing promoted", item(id=1, status="UP_NEXT"), [item(id=1, status="UP_NEXT"), q1], True)
N("another pick already exists: nothing promoted (never two picks)", cur, [cur, item(id=9, status="ACTIVE"), q1], True)
bed = item(id=1, type="SERIES", moment="BEDTIME", status="ACTIVE")
bq = item(id=2, type="SERIES", moment="BEDTIME", status="UP_NEXT", startedAt=None)
N("bedtime: web and Claude do not promote (promote=false)", bed, [bed, bq], False)
add("bedtime: promotesOnFinish is false only for Bedtime", "promotesOnFinish", ALL, item=bed, params={}, expect={"promotes": {"BEDTIME": False, "QUICK": True, "CAR": True, "KOBO": True, "DECK": True, "BIG_SCREEN": True}})

def L(at, moment, kind="PLUS"):
    return {"itemId": 1, "moment": moment, "type": "MANGA", "at": at, "minutes": 6, "units": 1.0, "kind": kind}
# game day 2026-12-01 in Brussels runs 2026-12-01 04:00 (1796094000000) to 2026-12-02 04:00 (1796180400000)
logs = [L(1796094000000, "QUICK"), L(1796130000000, "QUICK"), L(1796131000000, "QUICK"), L(1796167800000, "BEDTIME"),
        L(1796093999000, "DECK"), L(1796180400000, "KOBO"), L(1796150000000, "CAR", "FINISH")]
add("daily goal counts distinct moments of the game day (FINISH counts, before 04:00 and after the next 04:00 do not)", "momentsToday", ALL,
    item=None, params={"logs": logs, "zone": "Europe/Brussels"}, expect={"moments": 3})
add("daily goal: three logs of one moment are one moment", "momentsToday", ALL, item=None,
    params={"logs": logs[:3], "zone": "Europe/Brussels"}, expect={"moments": 1})

PHONE = ["android"]
def T(name, it, minutes):
    add(name, "timer", PHONE, item=it, params={"minutes": minutes}, expect=timer(it, minutes, NOW))
T("timer 90 min on a game adds 1.5 hours", item(type="GAME", moment="DECK", hoursPlayed=2.0), 90)
T("timer on an audiobook lowers the time left", item(type="AUDIOBOOK", moment="CAR", minutesLeft=100), 30)
T("timer on an e-book with unknown time left: time only", item(type="EBOOK", moment="KOBO", percent=30), 30)
T("timer on manga: time only, no units", manga, 25)
T("timer of 0 minutes refused", manga, 0)
T("timer across midnight and 04:00 is one log at its end", item(type="GAME", moment="DECK", hoursPlayed=1.0), 300)

def S(name, old, new, cur, minutes, units):
    add(name, "sync", PHONE, item=cur, params={"old": old, "new": new, "minutes": minutes, "units": units}, expect=sync(old, new, cur, minutes, units, NOW))
o = item(chapter=10)
S("linked app moves manga 10 -> 12", o, dict(o, chapter=12), o, 12, 2)
S("same report applied twice: second is stale, nothing logged", o, dict(o, chapter=12), dict(o, chapter=12, lastActivityAt=NOW), 12, 2)
S("a +1 meanwhile makes the report stale (no double count)", o, dict(o, chapter=11), dict(o, chapter=11, lastActivityAt=NOW - 1000), 6, 1)
S("title edited meanwhile is kept", o, dict(o, chapter=12), dict(o, title="Renamed"), 12, 2)
S("unchanged report with no time: nothing to do", o, dict(o), dict(o), 0, 0)
S("listening time without progress (Listen)", item(type="AUDIOBOOK", moment="CAR", chapter=3), item(type="AUDIOBOOK", moment="CAR", chapter=3), item(type="AUDIOBOOK", moment="CAR", chapter=3), 25, 0)
S("linked app corrects a chapter downwards (Listen), no units", item(type="AUDIOBOOK", moment="CAR", chapter=9), item(type="AUDIOBOOK", moment="CAR", chapter=7), item(type="AUDIOBOOK", moment="CAR", chapter=9), 0, 0)

def U(name, cur, before, after):
    add(name, "undo", PHONE, item=cur, params={"before": before, "after": after}, expect=undo(cur, before, after))
b = item(chapter=731); a = plus(b, None, NOW - 60000)["item"]
U("undo right after +1 puts it back", a, b, a)
U("undo after a newer +1 is refused", dict(a, chapter=733), b, a)
U("undo after finishing it is refused", dict(a, status="FINISHED"), b, a)
U("undo after moving it to Up next is refused", dict(a, status="UP_NEXT"), b, a)
U("undo keeps a cover found meanwhile", dict(a, coverUrl="https://example.invalid/c.jpg"), b, a)
U("undo note from before B04a (no after) is refused", a, b, None)

out = {"description": "B04a shared progression cases. 'clients' says which implementations run a case: android = ProgressRules.kt (ProgressRulesFixtureTest), web = web/progress.js, connector = supabase/functions/hobbies-mcp/progress.ts (scripts/progression-check.mjs). Timer, linked-app sync and Undo exist only on the phone. Expected values come from generate.py, written from the contract in reports/B04a.md section 3. Logs are compared without their id.",
       "now": NOW, "zone": "Europe/Brussels", "cases": cases}
path = os.path.join(os.path.dirname(__file__), "progression-rules.json")
with open(path, "w") as f: json.dump(out, f, indent=1); f.write("\n")
print(len(cases), "cases")
