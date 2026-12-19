#!/usr/bin/env python3
"""Writes the lift icons for the Live Activity, the Apple Watch and the Android notification from the shared
outlines (LiftIcons in shared/src/commonMain/kotlin/app/pistio/core/map/LiftKind.kt):
  LiftIconAssets/LiftIcons.xcassets/lift_<kind>.imageset  (template SVG, vector preserved)
  androidApp/src/main/res/drawable/ic_lift_<kind>.xml     (white vector drawable, for the status bar)
Run after changing an outline: python3 docs/brand/make_lift_icons.py. LiftIconAssetsTest fails until you do."""
import json
import os
import re
import sys

root = sys.argv[1] if len(sys.argv) > 1 else os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..")
src = open(f"{root}/shared/src/commonMain/kotlin/app/pistio/core/map/LiftKind.kt").read()
body = src[src.index("object LiftIcons"):]
consts = {}
for m in re.finditer(r'private const val (\w+) =\s*((?:"[^"]*"\s*(?:\+\s*(?://[^\n]*)?\s*)?)+)', body):
    parts = re.findall(r'"([^"]*)"', m.group(2))
    s = "".join(parts)
    s = re.sub(r'\$(\w+)', lambda mm: consts[mm.group(1)], s)
    consts[m.group(1)] = s
kinds = ["GONDOLA", "CHAIR", "CABLE_CAR", "DRAG", "GENERIC"]
cat = f"{root}/LiftIconAssets/LiftIcons.xcassets"
os.makedirs(cat, exist_ok=True)
json.dump({"info": {"author": "xcode", "version": 1}}, open(f"{cat}/Contents.json", "w"), indent=2)
for k in kinds:
    d = consts[k].strip()
    key = k.lower()
    iset = f"{cat}/lift_{key}.imageset"
    os.makedirs(iset, exist_ok=True)
    open(f"{iset}/lift_{key}.svg", "w").write(
        f'<svg xmlns="http://www.w3.org/2000/svg" width="24" height="24" viewBox="0 0 24 24">\n'
        f'  <path fill="#000000" fill-rule="nonzero" d="{d}"/>\n</svg>\n')
    json.dump({"images": [{"filename": f"lift_{key}.svg", "idiom": "universal"}],
               "info": {"author": "xcode", "version": 1},
               "properties": {"preserves-vector-representation": True, "template-rendering-intent": "template"}},
              open(f"{iset}/Contents.json", "w"), indent=2)
    open(f"{root}/androidApp/src/main/res/drawable/ic_lift_{key}.xml", "w").write(
        '<?xml version="1.0" encoding="utf-8"?>\n'
        f'<!-- Generated from LiftIcons ({k}) in shared/…/map/LiftKind.kt; regenerate with docs/brand/make_lift_icons.py. -->\n'
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        '    android:width="24dp" android:height="24dp" android:viewportWidth="24" android:viewportHeight="24">\n'
        f'    <path android:fillColor="#FFFFFFFF" android:fillType="nonZero" android:pathData="{d}" />\n'
        '</vector>\n')
    print(k, d[:60])
