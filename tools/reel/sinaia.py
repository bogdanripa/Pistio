#!/usr/bin/env python3
"""Ad pictures of Sinaia (ReelUITests, ReelTest with place "sinaia"): writes scenes.json and sinaia-board.json into a folder.

    tools/reel/sinaia.py <folder>

The board is MADE UP for the ad (Bogdan, 26 Dec 2026: "mock it in a way that shows 80% of the slopes as being opened"):
17 of 21 slopes open and 7 of 8 lifts running, whatever the resort says today. Only the debug switch `-reelBoard` and
ReelTest read it. Never send it to the server, and never merge this to main.
"""
import json, sys, time

ROOT = __file__.rsplit("/", 3)[0] if "/tools/" in __file__ else "."
RESORT = f"{ROOT}/live-status/resorts/ska-249b71bbd0"
# The hard ones down to 1400, and one nobody needs in the pictures. No route and no friend may be on them.
CLOSED = {"Papagal", "Tarle", "Carp", "Valcel", "lift-5"}  # lift-5: the drag lift of a slope that's closed for good

TOP, ME = "45.36367,25.49238", "45.36215,25.49072"      # top of chair 8; on red 18 Lăptici 1
MORNING = "|".join(["Telegondola Carp", "Telescaun Dorului", "Telescaun Valea Soarelui", "Telescaun Dorului", "Telescaun Valea Soarelui",
                    "Teleschi Călugărul", "Telescaun Dorului", "Telescaun Valea Soarelui", "Telescaun Dorului", "Telescaun Valea Soarelui"])
SKI = "45.36215,25.49072;45.36163,25.48885;45.36159,25.48760"  # on down red 18

# phone, scene: the cameras "lat,lon,metres across" and who is where. The first camera leaves room for the open steps ("main":
# for the whole map), the second for the way's card over the panel. Worked out so that the way, me and the three circles
# are all in the free part of the map, and no circle lies on another, on a bar's sign or under a button.
SCENES = {
    "ios": {
        "main": ("45.35663,25.48191,2100|45.35493,25.48191,2100",
                dict(ioana="45.36499,25.47512", andrei="45.35733,25.48668", mihai="45.35840,25.47480")),
        "ioana": ("45.35035,25.48347,2844|45.35482,25.48347,1914",
                 dict(ioana="45.36406,25.48606", andrei="45.35733,25.48668", mihai="45.36277,25.47715")),
        "lift": ("45.35254,25.48437,1700|45.35354,25.48437,1700",
                dict(ioana="45.35904,25.47609", andrei="45.36066,25.48357", mihai="45.35686,25.48012")),
        "mihai": ("45.34276,25.50201,3537|45.34603,25.50185,3140",
                 dict(ioana="45.35621,25.50982", andrei="45.35989,25.50163", mihai="45.35530,25.51804")),
        "bistro": ("45.35256,25.48449,1914|45.35432,25.48449,1914",
                  dict(ioana="45.36179,25.47980", andrei="45.35772,25.48797", mihai="45.35902,25.49272")),
        "meet": ("45.35256,25.48449,1914|45.35432,25.48449,1914",  # the way to Bistro Carp, and a crew that meets there
                 dict(ioana="45.36179,25.47980", andrei="45.35772,25.48797", mihai="45.35902,25.49272")),
    },
    "android": {
        "main": ("45.35080,25.48558,2100|45.35080,25.48558,2100",
                dict(ioana="45.35716,25.48533", andrei="45.35842,25.49025", mihai="45.35840,25.47480")),
        "ioana": ("45.34756,25.49131,3753|45.34685,25.49131,3905",
                 dict(ioana="45.36406,25.48606", andrei="45.35852,25.50633", mihai="45.36294,25.47628")),
        "lift": ("45.35208,25.49310,1804|45.35170,25.49313,1876",
                dict(ioana="45.35745,25.48620", andrei="45.35989,25.50163", mihai="45.35834,25.49686")),
        "mihai": ("45.34169,25.50207,3680|45.34121,25.50210,3753",
                 dict(ioana="45.35344,25.48877", andrei="45.35756,25.50964", mihai="45.35530,25.51804")),
        "bistro": ("45.35164,25.48713,2156|45.35118,25.48716,2243",
                  dict(ioana="45.35716,25.48533", andrei="45.35900,25.49821", mihai="45.35858,25.49280")),
        "meet": ("45.35164,25.48713,2156|45.35118,25.48716,2243",
                 dict(ioana="45.35716,25.48533", andrei="45.35842,25.49025", mihai="45.36179,25.47980")),
    },
}


def scenes(phone):
    out = {name: {"top": TOP, "me": ME, "morning": MORNING, "ski": SKI, "pin": pin,
                  "people": ";".join(f"demo-{k}:{v.replace(',', ':')}" for k, v in who.items())}
           for name, (pin, who) in SCENES[phone].items()}
    return {**out, "day": out["main"]}


def board():
    items, ways = json.load(open(f"{RESORT}/expected.json"))["items"], json.load(open(f"{RESORT}/connector.json"))
    # The server leaves out the slope that's closed for good, so does this.
    items = [i for i in items if i["id"] != "Partia_Noua"]
    now = time.time()
    said = []
    for i in items:
        shut = i["id"] in CLOSED
        said.append({"id": i["id"], "name": i["name"].replace("de Vara", "de Vară").replace("Partia Noua", "Pârtia Nouă"), "kind": i["kind"], "status": "closed" if shut else "open", "ways": ways["items"].get(i["id"], []),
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
