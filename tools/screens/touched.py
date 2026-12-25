#!/usr/bin/env python3
"""Which screens a build touches: the list to look at before a release (docs/design-system.md, "Before a release").
  tools/screens/touched.py              # since the last "Build N" commit before HEAD
  tools/screens/touched.py 16cdf99      # since a commit or tag
Prints the screen files that changed, the changed texts with the screens that use them, and the changed code behind the
screens, which can change what they show too."""
import json, re, subprocess, sys

SCREENS = ("Pistio/Views/", "androidApp/src/main/kotlin/app/pistio/android/ui/", "Pistio/Resources/", "androidApp/src/main/res/")
BEHIND = ("Pistio/", "shared/src/commonMain/", "shared/src/iosMain/", "shared/src/androidMain/", "androidApp/src/main/")

def git(*args):
    return subprocess.run(("git",) + args, capture_output=True, text=True, check=True).stdout

def texts(rev, lang):
    try:
        return json.loads(git("show", f"{rev}:shared/strings/{lang}.json"))
    except subprocess.CalledProcessError:
        return {}  # a language added since

def last_build():
    for line in git("log", "--format=%H %s", "HEAD~1").splitlines():
        sha, subject = line.split(" ", 1)
        if re.match(r"Build \d+:", subject):
            return sha
    sys.exit("No build commit found: give the commit of the last released build")

top = git("rev-parse", "--show-toplevel").strip()
since = sys.argv[1] if len(sys.argv) > 1 else last_build()
print("Since", git("log", "-1", "--format=%h %s", since).strip())
changed = git("-C", top, "diff", "--name-only", since, "HEAD").splitlines()
screens = [f for f in changed if f.startswith(SCREENS)]
print("\nScreens changed:")
print("\n".join("  " + f for f in screens) or "  none")

languages = [f.rsplit("/", 1)[-1][:-5] for f in git("-C", top, "ls-tree", "--name-only", "HEAD", "shared/strings/").splitlines()]
keys = sorted({k for lang in languages for a, b in [(texts(since, lang), texts("HEAD", lang))]
               for k in a.keys() | b.keys() if a.get(k) != b.get(k)})
print("\nTexts changed, and where they show:")
for k in keys:
    found = subprocess.run(("git", "-C", top, "grep", "-lw", k, "HEAD", "--", "Pistio", "shared/src/commonMain", "androidApp/src/main"),
                           capture_output=True, text=True).stdout.splitlines()
    print(f"  {k}: " + (", ".join(f.split("/")[-1] for f in found) or "not used"))
if not keys:
    print("  none")

behind = [f for f in changed if f.startswith(BEHIND) and f not in screens]
print("\nCode behind the screens changed (look at every screen that shows what it works out):")
print("\n".join("  " + f for f in behind) or "  none")
