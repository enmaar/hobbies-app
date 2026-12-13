# P4-16 gym XP simulation (option F: shown on the Hero screen only)

2 seeds per profile, one year. Gym XP from the real P4-16 rules (`FitnessRules.evaluate`); hobby XP from the
P4-14a simulator (Adventure); prayer XP at the approved 8 XP for most salats (80 % of 4 a day). Synthetic players
only. Gold, armor, skill points and the online hero never change (D162).

Presets: small = 20 XP a visit, +25 % training bonus (5), 3rd visit +50; medium = 40, +25 % (10), +100;
large = 60, +25 % (15), +150.

## 1. Gym XP in one year, and where it comes from (medium preset)

| Gym pattern | Visits | Weeks on target | Streak at the end | Gym XP (small / medium / large) | Training bonus share | 3rd-visit share | Strength stage day 365 |
|---|---|---|---|---|---|---|---|
| 2 visits every week | 105 | 51 | 52 | 2615 / 5230 / 7845 | 20 % | 0 % | 3 |
| 3 visits every week | 157 | 51 | 52 | 6510 / 13020 / 19530 | 12 % | 40 % | 3 |
| Irregular: 0-3 a week (mostly 2) | 102 | 37 | 0 | 3095 / 6190 / 9285 | 11 % | 23 % | 3 |
| 2 a week, one missed week every 6 weeks | 97 | 43 | 4 | 2335 / 4670 / 7005 | 17 % | 0 % | 3 |
| 2 a week, 5 rest weeks (holidays, ill) | 95 | 46 | 47 | 2365 / 4730 / 7095 | 20 % | 0 % | 3 |
| 2 a week, 8 weeks switched off mid-year | 89 | 43 | 44 | 2215 / 4430 / 6645 | 20 % | 0 % | 3 |

## 2. Hero-screen level: Five moments often, manga in short bursts (no Kobo)

Cells: hobby only -> + prayer -> + prayer + gym (median over seeds).

| Gym pattern | Preset | Day 30 | Day 90 | Day 180 | Day 365 | Gym share of XP day 365 |
|---|---|---|---|---|---|---|
| 2 visits every week | small | 12 -> 12 -> 12 | 19 -> 21 -> 21 | 27 -> 29 -> 29 | 38 -> 40 -> 41 | 3 % |
| 2 visits every week | medium | 12 -> 12 -> 13 | 19 -> 21 -> 21 | 26 -> 28 -> 29 | 37 -> 40 -> 41 | 6 % |
| 2 visits every week | large | 12 -> 12 -> 13 | 19 -> 21 -> 21 | 27 -> 29 -> 30 | 37 -> 40 -> 42 | 9 % |
| 3 visits every week | small | 12 -> 12 -> 13 | 19 -> 21 -> 21 | 27 -> 29 -> 30 | 38 -> 40 -> 42 | 8 % |
| 3 visits every week | medium | 12 -> 12 -> 13 | 19 -> 21 -> 22 | 27 -> 29 -> 31 | 37 -> 40 -> 43 | 14 % |
| 3 visits every week | large | 12 -> 12 -> 13 | 19 -> 21 -> 23 | 27 -> 29 -> 32 | 38 -> 40 -> 45 | 20 % |
| Irregular: 0-3 a week (mostly 2) | small | 12 -> 12 -> 12 | 19 -> 21 -> 21 | 27 -> 29 -> 29 | 37 -> 40 -> 41 | 4 % |
| Irregular: 0-3 a week (mostly 2) | medium | 12 -> 12 -> 13 | 19 -> 21 -> 21 | 27 -> 29 -> 30 | 38 -> 40 -> 42 | 7 % |
| Irregular: 0-3 a week (mostly 2) | large | 12 -> 12 -> 13 | 19 -> 21 -> 22 | 27 -> 29 -> 30 | 37 -> 40 -> 42 | 10 % |
| 2 a week, one missed week every 6 weeks | small | 12 -> 12 -> 12 | 19 -> 21 -> 21 | 27 -> 29 -> 29 | 38 -> 40 -> 41 | 3 % |
| 2 a week, one missed week every 6 weeks | medium | 12 -> 12 -> 13 | 19 -> 21 -> 21 | 27 -> 29 -> 29 | 37 -> 40 -> 41 | 6 % |
| 2 a week, one missed week every 6 weeks | large | 12 -> 12 -> 13 | 19 -> 21 -> 21 | 27 -> 29 -> 30 | 37 -> 40 -> 42 | 8 % |

## 2. Hero-screen level: Busy: mostly one favourite hobby, busy weeks

Cells: hobby only -> + prayer -> + prayer + gym (median over seeds).

| Gym pattern | Preset | Day 30 | Day 90 | Day 180 | Day 365 | Gym share of XP day 365 |
|---|---|---|---|---|---|---|
| 2 visits every week | small | 4 -> 5 -> 6 | 7 -> 10 -> 10 | 10 -> 14 -> 15 | 14 -> 19 -> 21 | 12 % |
| 2 visits every week | medium | 4 -> 5 -> 6 | 7 -> 10 -> 11 | 10 -> 14 -> 16 | 14 -> 19 -> 22 | 22 % |
| 2 visits every week | large | 4 -> 5 -> 6 | 7 -> 10 -> 12 | 10 -> 14 -> 16 | 14 -> 19 -> 23 | 30 % |
| 3 visits every week | small | 4 -> 5 -> 6 | 7 -> 10 -> 11 | 10 -> 14 -> 16 | 14 -> 19 -> 22 | 26 % |
| 3 visits every week | medium | 4 -> 5 -> 7 | 7 -> 10 -> 13 | 10 -> 14 -> 18 | 14 -> 19 -> 25 | 41 % |
| 3 visits every week | large | 4 -> 5 -> 8 | 7 -> 10 -> 14 | 10 -> 14 -> 20 | 14 -> 19 -> 28 | 51 % |
| Irregular: 0-3 a week (mostly 2) | small | 4 -> 5 -> 6 | 7 -> 10 -> 11 | 10 -> 14 -> 15 | 14 -> 19 -> 21 | 14 % |
| Irregular: 0-3 a week (mostly 2) | medium | 4 -> 5 -> 6 | 7 -> 10 -> 11 | 10 -> 14 -> 16 | 14 -> 19 -> 22 | 25 % |
| Irregular: 0-3 a week (mostly 2) | large | 4 -> 5 -> 7 | 7 -> 10 -> 12 | 10 -> 14 -> 17 | 14 -> 19 -> 24 | 33 % |
| 2 a week, one missed week every 6 weeks | small | 4 -> 5 -> 6 | 7 -> 10 -> 10 | 10 -> 14 -> 15 | 14 -> 19 -> 21 | 11 % |
| 2 a week, one missed week every 6 weeks | medium | 4 -> 5 -> 6 | 7 -> 10 -> 11 | 10 -> 14 -> 15 | 14 -> 19 -> 22 | 20 % |
| 2 a week, one missed week every 6 weeks | large | 4 -> 5 -> 6 | 7 -> 10 -> 11 | 10 -> 14 -> 16 | 14 -> 19 -> 23 | 27 % |

## 3. Strength stages (4 / 12 / 26 / 52 / 104 final weeks on target)

| Gym pattern | Stage 1 | Stage 2 | Stage 3 | Stage 4 |
|---|---|---|---|---|
| 2 visits every week | week 5 | week 13 | week 27 | week 53 |
| 3 visits every week | week 5 | week 13 | week 27 | week 53 |
| Irregular: 0-3 a week (mostly 2) | week 8 | week 18 | week 43 | week 80 |
| 2 a week, one missed week every 6 weeks | week 5 | week 15 | week 32 | week 63 |
| 2 a week, 5 rest weeks (holidays, ill) | week 5 | week 15 | week 29 | week 58 |
| 2 a week, 8 weeks switched off mid-year | week 5 | week 13 | week 35 | week 61 |

## How to read it (D162 option F)
- Only the level number and XP bar on the phone's Hero screen change; gold, armor, skill points, titles and the online
  hero are the same in every row.
- Closest to everyday use ("five moments often", 2 visits a week): small adds about 1 level a year (3 % of all XP),
  medium about 1 level (6 %), large about 2 levels (9 %). Going 3 times a week roughly doubles the gym share
  (the 3rd-visit bonus is then about 40 % of gym XP).
- In busy weeks with little hobby time the gym weighs much more: at medium about a fifth of the year's XP with 2 visits
  a week, about 40 % with 3.
- Missing a week costs little XP directly (the training bonus is only about 20 % of gym XP); the streak and the stage
  pace are what slow down. Stages: stage 1 after about a month of steady weeks, stage 3 after half a year.
- Reproduce: `HOBBIES_SIM_16=1 HOBBIES_SIM_RUNS=2 ./gradlew testDebugUnitTest --tests '*P416FitnessSimTest*'` (off by
  default; about 30 minutes locally).
