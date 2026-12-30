# Ski area catalog

`shared/catalog/skiareas.tsv` lists the world's operating downhill ski areas (name, country, bounding box).
Phones keep it, so arriving at any resort, even one never opened in Pistio, is recognised offline.

Changing it needs no new build: merge the change to main, the server publishes the file when it deploys
(`server/arealist.js`), and phones download it within a day of being opened (`SkiAreaList.kt` in shared). The copy
inside each build is only for a first start without internet.

Source: OpenSkiMap's ski areas export, built from OpenStreetMap data (© OpenStreetMap contributors, ODbL).

Rebuild:

    curl -L --compressed -o ski_areas.geojson https://tiles.openskimap.org/geojson/ski_areas.geojson
    python3 tools/skiareas/build.py ski_areas.geojson shared/catalog/skiareas.tsv
    node tools/skiareas/villages.mjs shared/catalog/skiareas.tsv > /tmp/new.tsv && mv /tmp/new.tsv shared/catalog/skiareas.tsv

The second step adds the last column, the cities, towns and villages up to 3 km from a slope or lift, so that typing
"Itter" in Explore finds the SkiWelt. It reads our own published maps (`maps.pistioapp.com`).

The order matters: a phone that's in several areas opens the first one. Areas too big for a map of ours (Ski amadé, Dolomiti Superski) are last.

Kept: operating downhill areas with at least one lift and one run.
