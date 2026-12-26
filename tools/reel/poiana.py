#!/usr/bin/env python3
"""Ad and poster picture of Poiana Brașov (ReelUITests/test1_map with place "poiana"): writes scenes.json and poiana-board.json.

    tools/reel/poiana.py <folder> [time zone]

The board is MADE UP (about 80% of the slopes open, as Bogdan asked for Sinaia): 11 of 14 slopes, 7 of 8 lifts (the app itself counts
14 and 8 there), whatever the
resort says today. Only the debug switch `-reelBoard` reads it. Never send it to the server, and never merge this to main.
Time zone: the one the app is started in (TEST_RUNNER_REEL_TZ), so that it's morning in the picture. Default Europe/Bucharest.
"""
import json, sys, time

SCENE = {
    "top": "45.57513,25.56038", "me": "45.57686,25.56049",  # both on red Sulinar, a straight bit
    "morning": "|".join(["Postăvarul Expres", "Ruia", "Postăvarul Expres", "Ruia", "Kanzel"]),
    "pin": "45.5735,25.5555,3190",  # lat, lon, metres across: all of Postăvaru between the buttons and the panel
    # Andrei on the Ruia chair, Ioana on the Lupului chair, Mihai at the bottom of Sulinar.
    "people": "demo-ioana:45.58640:25.54383;demo-andrei:45.57652:25.55176;demo-mihai:45.58324:25.55419",
}
# name, open, its pieces on our map (none: the piece isn't named there)
SLOPES = [
    ("Drumul Roșu", True, [365303807, 694463997, 365303815]), ("Lupului", True, [208664632, 361418354, 702431747]),
    ("Sulinar", True, [1410516651, 1410516652, 365303791, 208664631, 238474607, 208675739, 208665316, 442020808, 365303801]),
    ("Bradul", True, [361366461, 1410516655, 1410516656]), ("Stadion", True, [151628798]), ("Ruia", True, []), ("Slalom", True, []),
    ("Lupului Superior", True, []), ("Lupului Inferior", True, []), ("Sulinar Superior", True, []), ("Sulinar Inferior", True, []),
    ("Subteleferic", False, [1410516650, 538953026, 846633075]), ("Kanzel", False, [208664633]), ("Kanzel Superior", False, []),
]
LIFTS = [("Postăvarul Expres", True, 151628773), ("Kanzel", True, 39125781), ("Capra Neagră", True, 43797777), ("Ruia", True, 151628760),
         ("Lupului", True, 208567770), ("Stadion", True, 151628796), ("Bradul", True, 1280027867), ("Teleschi Ruia", False, 238475461)]


def board(zone):
    now = time.time()
    def line(kind, n, name, is_open, ways):
        return {"id": f"{kind}-{n}", "name": name, "kind": kind, "status": "open" if is_open else "closed", "ways": [f"osm-way-{w}" for w in ways],
                **({} if is_open else {"closedUntil": now + 3 * 3600})}
    items = [line("slope", n, *s) for n, s in enumerate(SLOPES)] + [line("lift", n, name, up, [way]) for n, (name, up, way) in enumerate(LIFTS)]
    for kind in ("slope", "lift"):
        mine = [i for i in items if i["kind"] == kind]
        print(kind, sum(i["status"] == "open" for i in mine), "of", len(mine))
    return {"area": "ska-e057dafbfd", "now": now, "read": True, "status": {"tz": zone, "updatedAt": now - 300, "checkedAt": now - 60, "items": items}}


if __name__ == "__main__":
    folder, zone = sys.argv[1], sys.argv[2] if len(sys.argv) > 2 else "Europe/Bucharest"
    json.dump({"poiana": {"main": SCENE}}, open(f"{folder}/scenes.json", "w"), indent=1, ensure_ascii=False)
    json.dump(board(zone), open(f"{folder}/poiana-board.json", "w"), ensure_ascii=False)
