#!/usr/bin/env python3
"""B04b: shared zone-history cases (independent of the app code). The phone (DayClock), the web and the Claude connector
(zoneAt + gameDay + momentsToday) must agree: a moment uses the zone of the last mark at or before it, a moment before
the first mark uses the first mark's zone, no marks = the fallback (the zone the phone last reported), an unknown zone
name = the fallback. Game day = the local date of (local time - 4 h). Run: python3 generate_zones.py > zone-history.json"""
import json
from datetime import datetime, timedelta, timezone
from zoneinfo import ZoneInfo

def ms(s, zone):  # local wall time in a zone -> epoch ms
    return int(datetime.fromisoformat(s).replace(tzinfo=ZoneInfo(zone)).timestamp() * 1000)

def zone_at(marks, t, fallback):
    if not marks: return fallback
    out = marks[0]["zone"]
    for m in marks:
        if m["from"] <= t: out = m["zone"]
        else: break
    try: ZoneInfo(out); return out
    except Exception: return fallback

def game_day(t, zone):
    local = datetime.fromtimestamp(t / 1000, timezone.utc).astimezone(ZoneInfo(zone))
    return (local - timedelta(hours=4)).date().isoformat()

T_TOKYO = ms("2026-12-10T09:00", "Asia/Tokyo")      # landed in Tokyo
T_BACK = ms("2026-12-17T18:00", "Europe/Brussels")   # back home
travel = [{"from": 0, "zone": "Europe/Brussels"}, {"from": T_TOKYO, "zone": "Asia/Tokyo"}, {"from": T_BACK, "zone": "Europe/Brussels"}]
late = [{"from": ms("2026-12-01T12:00", "Europe/Brussels"), "zone": "Europe/Brussels"}]
broken = [{"from": 0, "zone": "Not/AZone"}]
points = [
    ("before travelling, 23:30 Brussels", travel, ms("2026-12-09T23:30", "Europe/Brussels")),
    ("before travelling, 00:30 Brussels belongs to the day before", travel, ms("2026-12-10T00:30", "Europe/Brussels")),
    ("exactly at the Tokyo mark", travel, T_TOKYO),
    ("in Tokyo, 02:00 local (still the previous game day)", travel, ms("2026-12-12T02:00", "Asia/Tokyo")),
    ("in Tokyo, 04:00 local (new game day)", travel, ms("2026-12-12T04:00", "Asia/Tokyo")),
    ("one ms before coming home", travel, T_BACK - 1),
    ("home again", travel, ms("2026-12-18T03:00", "Europe/Brussels")),
    ("before the first mark uses the first mark's zone", late, ms("2026-11-20T02:00", "Europe/Brussels")),
    ("no marks: the fallback zone", [], ms("2026-12-05T03:00", "America/New_York")),
    ("unknown zone name: the fallback zone", broken, ms("2026-12-05T03:00", "America/New_York")),
]
FALLBACK = "America/New_York"
cases = []
for name, marks, t in points:
    z = zone_at(marks, t, FALLBACK)
    cases.append({"name": name, "zones": marks, "at": t, "fallback": FALLBACK, "zone": z, "gameDay": game_day(t, z)})

# Daily goal across clients: logs written by the phone, the web and Claude (delayed/offline ones keep their own time).
now = ms("2026-12-12T21:00", "Asia/Tokyo")
logs = [
    {"moment": "QUICK", "at": ms("2026-12-12T05:00", "Asia/Tokyo"), "by": "phone"},
    {"moment": "QUICK", "at": ms("2026-12-12T07:00", "Asia/Tokyo"), "by": "web"},
    {"moment": "BEDTIME", "at": ms("2026-12-12T03:30", "Asia/Tokyo"), "by": "phone (offline, sent later)"},  # previous game day
    {"moment": "KOBO", "at": ms("2026-12-12T20:00", "Asia/Tokyo"), "by": "claude"},
    {"moment": "CAR", "at": ms("2026-12-11T23:00", "Europe/Brussels"), "by": "web"},  # = 07:00 on the 12th in Tokyo
]
today = game_day(now, zone_at(travel, now, FALLBACK))
goal = len({l["moment"] for l in logs if game_day(l["at"], zone_at(travel, l["at"], FALLBACK)) == today})
print(json.dumps({"resetHour": 4, "cases": cases, "goal": {"zones": travel, "fallback": FALLBACK, "now": now, "logs": logs, "momentsToday": goal}}, indent=1))
