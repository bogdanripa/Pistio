#!/usr/bin/env python3
"""Ad pictures of Sinaia (ReelUITests, ReelTest with place "sinaia"): writes scenes.json and sinaia-board.json into a folder.

    tools/reel/sinaia.py <folder>

The board is MADE UP for the ad (Bogdan, 26 Dec 2026: "mock it in a way that shows 80% of the slopes as being opened"):
17 of 21 slopes open and 7 of 8 lifts running, whatever the resort says today. Only the debug switch `-reelBoard` and
ReelTest read it. Never send it to the server, and never merge this to main.
"""
import json, math, sys, time

ROOT = __file__.rsplit("/", 3)[0] if "/tools/" in __file__ else "."
RESORT = f"{ROOT}/live-status/resorts/ska-249b71bbd0"
# The hard ones down to 1400, and one nobody needs in the pictures. No route and no friend may be on them.
CLOSED = {"Papagal", "Tarle", "Carp", "Valcel", "lift-5"}  # lift-5: the drag lift of a slope that's closed for good

M_LAT, M_LON = 111_320, 78_250


def pin(points, phone, steps):
    """The camera "lat,lon,metres across" that shows [points], clear of what covers the map (over open steps, or over the panel)."""
    aspect = 2868 / 1320 if phone == "ios" else 2400 / 1080
    centre = 0.5 if phone == "ios" else 0.544        # where on the screen the camera's point is
    middle, room = (0.34, 0.17) if steps else (0.44, 0.33)  # of the screen's height: the middle and the height of the free map
    lats, lons = [p[0] for p in points], [p[1] for p in points]
    width, height = (max(lons) - min(lons)) * M_LON, (max(lats) - min(lats)) * M_LAT
    across = max(width * 1.35, height / (room * aspect))
    lat = (max(lats) + min(lats)) / 2 - (centre - middle) * aspect * across / M_LAT
    return f"{lat:.5f},{(max(lons) + min(lons)) / 2:.5f},{round(across)}"


def ll(s):
    return [tuple(map(float, p.split(","))) for p in s.split(";")]


TOP, ME = "45.36367,25.49238", "45.36215,25.49072"      # top of chair 8; on red 18 Lăptici 1
MORNING = "|".join(["Telegondola Carp", "Telescaun Dorului", "Telescaun Valea Soarelui", "Telescaun Dorului", "Telescaun Valea Soarelui",
                    "Teleschi Călugărul", "Telescaun Dorului", "Telescaun Valea Soarelui", "Telescaun Dorului", "Telescaun Valea Soarelui"])
SKI = "45.36215,25.49072;45.36163,25.48885;45.36159,25.48760"  # on down red 18
APRES, CHAIR8, GENUNE = "45.35747,25.47479", "45.36115,25.48485", "45.36715,25.49050"
BISTRO, CEAUN = "45.36205,25.49467", "45.35530,25.51804"

# scene: who is where, and the way to show
SCENES = {
    "main": (dict(ioana=GENUNE, andrei=CHAIR8, mihai=APRES), ""),
    "ioana": (dict(ioana="45.36752,25.48647", andrei="45.36230,25.48835", mihai="45.35761,25.48761"),
              "45.36104,25.48575;45.35795,25.48085;45.35708,25.47509;45.36066,25.48357;45.36367,25.49238"),
    "lift": (dict(ioana="45.36405,25.48676", andrei=CHAIR8, mihai=BISTRO),
             "45.36104,25.48575;45.35806,25.48313;45.35663,25.48440;45.35957,25.49402"),
    "mihai": (dict(ioana="45.36405,25.48676", andrei="45.35967,25.50239", mihai=CEAUN),
              "45.36104,25.48575;45.35806,25.48313;45.35663,25.48440;45.35957,25.49402;45.35442,25.49691;45.35106,25.50300;45.35508,25.50868"),
    "bistro": (dict(ioana="45.36405,25.48676", andrei="45.35858,25.49081", mihai=BISTRO),
               "45.36104,25.48575;45.35795,25.48085;45.35708,25.47509;45.36066,25.48357;45.36367,25.49238"),
}
SCENES["day"] = SCENES["main"]


def scenes(phone):
    out = {}
    for name, (who, way) in SCENES.items():
        seen = ll(";".join([ME, *who.values()] + ([way] if way else [])))
        out[name] = {"top": TOP, "me": ME, "morning": MORNING, "ski": SKI,
                     "people": ";".join(f"demo-{k}:{v.replace(',', ':')}" for k, v in who.items()),
                     "pin": f"{pin(seen, phone, True)}|{pin(seen, phone, False)}"}
    return out


def board():
    items, ways = json.load(open(f"{RESORT}/expected.json"))["items"], json.load(open(f"{RESORT}/connector.json"))
    # The server leaves out the slope that's closed for good, so does this.
    items = [i for i in items if i["id"] != "Partia_Noua"]
    now = time.time()
    said = []
    for i in items:
        shut = i["id"] in CLOSED
        said.append({"id": i["id"], "name": i["name"].replace("de Vara", "de Vară"), "kind": i["kind"], "status": "closed" if shut else "open", "ways": ways["items"].get(i["id"], []),
                     **({"closedUntil": now + 3 * 3600} if shut else {})})
    for kind, of in (("slope", 21), ("lift", 8)):
        mine = [i for i in said if i["kind"] == kind]
        assert len(mine) == of, f"{len(mine)} {kind}s"
        print(kind, sum(i["status"] == "open" for i in mine), "of", of)
    return {"area": "ska-249b71bbd0", "now": now, "read": True,
            "status": {"tz": "Europe/Bucharest", "updatedAt": now - 300, "checkedAt": now - 60, "hours": ways["hours"], "items": said}}


if __name__ == "__main__":
    folder = sys.argv[1]
    json.dump({"sinaia": scenes("ios"), "sinaia-android": scenes("android")}, open(f"{folder}/scenes.json", "w"), indent=1, ensure_ascii=False)
    json.dump(board(), open(f"{folder}/sinaia-board.json", "w"), ensure_ascii=False)
