# Ski area catalog

`shared/catalog/skiareas.tsv` lists the world's operating downhill ski areas (name, country, bounding box).
It ships inside both apps, so arriving at any resort, even one never opened in Pistio, is recognised offline.

Source: OpenSkiMap's ski areas export, built from OpenStreetMap data (© OpenStreetMap contributors, ODbL).

Rebuild:

    curl -L --compressed -o ski_areas.geojson https://tiles.openskimap.org/geojson/ski_areas.geojson
    python3 tools/skiareas/build.py ski_areas.geojson shared/catalog/skiareas.tsv

Kept: operating downhill areas with at least one lift and one run.
