#!/usr/bin/env python3
"""Decides which UI tests a change needs. Nothing starts them by itself (Bogdan, 25 Dec 2026: "You need to have a step
that decides what ui tests need to run, based on the changes").
  tools/screens/touched.py              # this branch since it left main; on main: since the last "Build N" commit
  tools/screens/touched.py 16cdf99      # since a commit or tag
  tools/screens/touched.py --check      # tools/screens/stops.json knows every screen file and names only stops there are
It compares each screen's code before and after, leaving out what a picture can't show (what a tap does, waiting for the
server, logs, comments), and prints the screen tour's stops that show what is left: often none. stops.json says which stop
shows which screen; "" is a screen no stop shows. It reads code, so it can be too careful: it prints the lines it goes by,
and whoever runs the tests may leave out a stop when those lines can't change its picture.
On GitHub (screens.yml) it also sets the step outputs `iphone` and `android`: the stops, "all", or nothing."""
import difflib, json, os, re, subprocess, sys

MAP = "tools/screens/stops.json"
PHONES = {
    "iphone": {"views": "Pistio/Views/", "tour": "PistioUITests/ScreenTourUITests.swift", "test": r"    func test(\w+)\("},
    "android": {"views": "androidApp/src/main/kotlin/app/pistio/android/ui/", "tour": "androidApp/src/androidTest/kotlin/app/pistio/android/ScreenTourTest.kt", "test": r"    @Test fun t(\d\w*)\("},
}
FONTS = {"iphone": "Pistio/Resources/Fonts/", "android": "androidApp/src/main/res/font/"}
BEHIND = ("Pistio/", "shared/src/commonMain/", "shared/src/iosMain/", "shared/src/androidMain/", "androidApp/src/main/")

def git(*args):
    return subprocess.run(("git",) + args, capture_output=True, text=True, check=True).stdout

def show(rev, path):
    done = subprocess.run(("git", "show", f"{rev}:{path}"), capture_output=True, text=True)
    return done.stdout if done.returncode == 0 else "" # not there yet, or not any more

# --- what a piece of code draws

def without_comments(code):
    return re.sub(r'("(?:\\.|[^"\\\n])*")|//[^\n]*|/\*.*?\*/', lambda m: m.group(1) or "", code, flags=re.S)

def end_of(code, i, pair):
    """Just after the bracket that closes the one at [i]."""
    depth, quoted = 0, False
    while i < len(code):
        c = code[i]
        if quoted:
            if c == "\\": i += 1
            elif c == '"' or c == "\n": quoted = False
        elif c == '"': quoted = True
        elif c == pair[0]: depth += 1
        elif c == pair[1]:
            depth -= 1
            if depth == 0: return i + 1
        i += 1
    return len(code)

def cut(code, head, keep=lambda args: True):
    """Takes out what stands in braces after [head], with an argument list between them or not."""
    at = 0
    while m := re.compile(head).search(code, at):
        i = m.end()
        args = ""
        if i < len(code) and code[i] == "(":
            j = end_of(code, i, "()")
            args, i = code[i:j], j
        j = i
        while j < len(code) and code[j] in " \n": j += 1
        if j < len(code) and code[j] == "{" and keep(args):
            code = code[:j] + "{}" + code[end_of(code, j, "{}"):]
        at = i
    return code

def calls_out(code, head):
    while m := re.search(head + r"\(", code):
        code = code[:m.start()] + code[end_of(code, m.end() - 1, "()"):]
    return code

def drawn(code, swift):
    """The lines of [code] that a picture can show."""
    code = without_comments(code)
    code = calls_out(code, r"\b(?:[a-z.]+\.)?(?:Analytics|Usage|Diag)\.\w+")
    code = calls_out(code, r"\.tracked" if swift else r"\bTrackScreen")
    # Names only the code knows ("find_me").
    code = re.sub(r'(?<!systemImage: )(?<!systemName: )"[a-z][a-z0-9_]*(?:\$\{[^}"]*\})?"', "_", code)
    if swift:
        code = cut(code, r"\bButton\b", lambda args: not args.startswith("(action:"))
        code = cut(code, r"\bTask\b|\.(?:onTapGesture|onLongPressGesture|onChange|onAppear|onDisappear|onReceive|onOpenURL|task|refreshable|onSubmit)\b")
        code = cut(code, r"\n +(?:@\w+ )*(?:private )?func \w+(?=\([^\n]*\)[^\n>]*\{)") # those that give nothing back
        skip = r"import |@(?:State|Environment|Binding|FocusState|AppStorage|ObservationIgnored)\b|(?:private )?(?:let|var) \w+: [\w.?<>\[\], ]+$|var body: some View|(?:@ViewBuilder )?private var trackedBody"
    else:
        code = cut(code, r"\bon[A-Z]\w* = |\b(?:\w*[sS]cope)\.launch\b|\b(?:LaunchedEffect|DisposableEffect|SideEffect|BackHandler)\b|\.(?:clickable|pointerInput)\b")
        code = cut(code, r"\n +fun \w+(?=\([^\n]*\) \{)")
        code = re.sub(r"\bon[A-Z]\w* = \w+", "", code)
        skip = r"import |package |@|val \w*[sS]cope = |va[lr] \w+ by "
    code = calls_out(code, r"\bfunc \w+" if swift else r"\bfun (?:<[^>]*> )?[\w.]+") # what a function takes
    lines = [re.sub(r"\s+", " ", re.sub(r"(^|\{)\s*;", r"\1", l)).strip() for l in code.split("\n")]
    return [l for l in lines if l and not re.match(skip, l) and not re.fullmatch(r"[\s{}(),;]*|if [^{}]*\{ ?\}", l)]

NAME = {
    True: re.compile(r"^(?:@\w+(?:\([^)\n]*\))? )*(?:(?:private|fileprivate|final|public|indirect) )*(?:struct|class|enum|extension|protocol|func|let|var) (\w+)", re.M),
    False: re.compile(r"^(?:@\w+(?:\([^)\n]*\))? )*(?:(?:private|internal|data|sealed|enum|const|abstract|open|suspend|inline) )*(?:fun|object|class|interface|val|var) (?:<[^>]*> )?(?:[\w.]+\.)?(\w+)", re.M),
}

def pieces(code, swift):
    """The file's declarations by name."""
    found = {}
    starts = [(m.start(), m.group(1)) for m in NAME[swift].finditer(code)]
    for (start, name), nxt in zip(starts, starts[1:] + [(len(code), "")]):
        found[name] = found.get(name, "") + "\n" + code[start:nxt[0]]
    return found

# What gives a screen its look: a view or colour by name, a number, a quoted text, one of the app's texts, a named setting
# of a view. The rest is plumbing: which variable is handed on, which service is asked.
LOOK = re.compile(r'"(?:\\.|[^"\\])*"|\btexts\.\w+|\b[A-Z]\w*|(?<![\w])\d[\d.]*|(?<=\.)(?:bold|italic|opacity|padding|font|frame|background|overlay|offset|disabled|hidden|clipShape|fitLines|fitName|lineLimit|dp|sp|copy|weight|fill\w*|size|width\w*|height\w*|align\w*|uppercase\w*|lowercase\w*|capitalized|'
                  r'red|green|blue|white|black|gray|orange|yellow|primary|secondary|brand\w+)\b|\b(?:spacing|alignment|style|color|colors|modifier|fontWeight|fontSize|maxLines|minLines|overflow|shape|enabled|textAlign|lineHeight|systemImage|scale|if|else|when|switch)\b')

WHEN = re.compile(r"\b(?:if|switch|guard) (?!\()([^{]*)\{|([\w.!()]+) \? ") # what decides whether something shows

def looks(lines):
    found = [t for l in lines for t in LOOK.findall(l)]
    for l in lines:
        found += [a or b for a, b in WHEN.findall(l)]
        found += [l[m.end():end_of(l, m.end(), "()")] for m in re.finditer(r"\b(?:if|when) (?=\()", l)]
    return sorted(found)

def changes(old, new, swift, moved):
    """name -> the drawing lines that came (+) and went (-). [moved]: declarations that left another file."""
    before, after = {**moved, **pieces(old, swift)}, pieces(new, swift)
    found = {}
    for name in after: # one that's gone has no picture; whoever used it changed too
        a, b = drawn(before.get(name, ""), swift), drawn(after[name], swift)
        lines = [l for l in difflib.ndiff(a, b) if l[0] in "+-"]
        came, went = ([l[2:] for l in lines if l[0] == sign] for sign in "+-")
        if looks(came) == looks(went) and not set(came) & set(went): continue # the same line in both has moved: that shows
        # A question or sheet that's gone leaves nothing to look at.
        if lines and not all(re.match(r"- \.(?:alert|sheet|confirmationDialog|fullScreenCover)\(", l) for l in lines):
            found[name] = lines
    return found

# --- which stops show it

def stops_of(entry, name):
    stops = entry if isinstance(entry, str) else entry.get(name, entry["*"])
    return stops.split()

def tests(phone, rev="HEAD"):
    code = show(rev, PHONES[phone]["tour"])
    starts = [(m.start(), m.group(1)) for m in re.finditer(PHONES[phone]["test"], code)]
    after = [m.start() for m in re.finditer(r"\n    (?:///|/\*\*|// MARK|@Test|private|func)", code)]
    return {name: without_comments(code[s:next((e for e in after if e > s), len(code))]) for s, name in starts}

def check(stops):
    wrong = []
    for phone, p in PHONES.items():
        names = tests(phone)
        files = {f.rsplit("/", 1)[-1] for f in git("ls-files", p["views"]).splitlines()}
        wrong += [f"{f}: which stops show it? (\"\" if none does)" for f in sorted(files - stops[phone].keys())]
        wrong += [f"{f}: there's no such file in {p['views']}" for f in sorted(stops[phone].keys() - files)]
        for f, entry in stops[phone].items():
            for s in " ".join([entry] if isinstance(entry, str) else entry.values()).split():
                if s != "all" and not any(n == s or n.startswith(s + "_") for n in names):
                    wrong.append(f"{f}: the {phone} tour has no stop {s}")
            if not isinstance(entry, str) and f in files:
                wrong += [f"{f}: nothing in it is called {n}" for n in entry if n != "*" and n not in pieces(show("HEAD", p["views"] + f), phone == "iphone")]
    wrong += [f"shared {f}: {v} is no screen file" for f, vs in stops["shared"].items() for v in vs.split() if v not in stops["iphone"] and v not in stops["android"]]
    if wrong: sys.exit(f"{MAP}:\n  " + "\n  ".join(wrong))
    print(f"{MAP} is right")

def start():
    if subprocess.run(("git", "merge-base", "--is-ancestor", "HEAD", "origin/main"), capture_output=True).returncode != 0:
        return git("merge-base", "HEAD", "origin/main").strip()
    for line in git("log", "--format=%H %s", "HEAD~1").splitlines():
        sha, subject = line.split(" ", 1)
        if re.match(r"Build \d+\b", subject): return sha
    sys.exit("No build commit found: give the commit of the last released build")

def main():
    os.chdir(git("rev-parse", "--show-toplevel").strip())
    stops = json.load(open(MAP))
    if sys.argv[1:] == ["--check"]: return check(stops)
    since = next((a for a in sys.argv[1:] if a), None) or start()
    print("Since", git("log", "-1", "--format=%h %s", since).strip())
    changed = git("diff", "--name-only", "--no-renames", since, "HEAD").splitlines()

    languages = [f.rsplit("/", 1)[-1][:-5] for f in git("ls-tree", "--name-only", "HEAD", "shared/strings/").splitlines()]
    words, said_in = set(), set()
    for lang in languages:
        old, new = (json.loads(show(rev, f"shared/strings/{lang}.json") or "{}") for rev in (since, "HEAD"))
        keys = {k for k in new if new[k] != old.get(k)} if old else set() # a new language has its own review
        words |= keys
        if keys: said_in.add(lang)

    picked, unseen = {}, []
    for phone, p in PHONES.items():
        swift, why = phone == "iphone", {} # stop -> reasons
        def add(file, name, reason, additions=False):
            for s in stops_of(stops[phone].get(file, ""), name):
                if s == "all" and additions: continue # a new colour changes nothing until a screen uses it
                why.setdefault(s, []).append(reason)
            if not stops_of(stops[phone].get(file, ""), name): unseen.append(reason)
        moved = {}
        for path in changed:
            if not path.startswith(p["views"]): continue
            left = pieces(show("HEAD", path), swift)
            moved.update({n: c for n, c in pieces(show(since, path), swift).items() if n not in left})
        for path in changed:
            if path.startswith(FONTS[phone]): why.setdefault("all", []).append(path)
            if not path.startswith(p["views"]) or not show("HEAD", path): continue
            file = path.rsplit("/", 1)[-1]
            if file not in stops[phone]: unseen.append(f"{file} isn't in {MAP}")
            for name, lines in changes(show(since, path), show("HEAD", path), swift, moved).items():
                sample = "".join(f"\n      {l[:150]}" for l in lines[:4]) + (f"\n      … {len(lines) - 4} more" if len(lines) > 4 else "")
                add(file, name, f"{file} {name}{sample}", additions=all(l[0] == "+" for l in lines))
        if words:
            used = re.compile(r"\b(?:texts|t)\.(" + "|".join(map(re.escape, sorted(words))) + r")\b")
            for file in stops[phone]:
                for name, code in pieces(show("HEAD", p["views"] + file), swift).items():
                    for key in sorted(set(used.findall(code))): add(file, name, f"{file} {name}: text {key}")
            for file, views in stops["shared"].items():
                for path in git("ls-files", f"shared/src/commonMain/**/{file}").splitlines():
                    for key in sorted(set(used.findall(show("HEAD", path)))):
                        for view in views.split():
                            if view in stops[phone]: add(view, "*", f"{file} for {view}: text {key}")
        old, new = tests(phone, since), tests(phone)
        for name in new:
            if new[name] != old.get(name): why.setdefault(name, []).append("the stop itself changed")
        names = list(new)
        # "14_events" and the tour's own "14_events" are one stop, "11" and "11_largest_text" too.
        full = {s: [n for n in names if n == s or n.startswith(s + "_")] or [s] for s in why}
        reasons = {}
        for s, rs in why.items():
            for n in full[s]: reasons.setdefault(n, []).extend(rs)
        picked[phone] = "all" if "all" in reasons else " ".join(n for n in names if n in reasons)
        print(f"\n{phone}: {picked[phone] or 'no UI tests needed'}")
        by_reason = {}
        for n, rs in reasons.items():
            for r in dict.fromkeys(rs): by_reason.setdefault(r, []).append(n)
        for r, ns in by_reason.items(): print(f"  {r.replace(chr(10), chr(10), 1)}\n    -> {' '.join(ns)}")
    if unseen:
        print("\nChanged, and no stop shows it (look by hand if it's new or looks different):")
        for u in dict.fromkeys(unseen): print("  " + u)
    if said_in and len(said_in) < len(languages): print("\nTexts changed only in: " + " ".join(sorted(said_in)))
    behind = [f for f in changed if f.startswith(BEHIND) and not f.startswith(tuple(p["views"] for p in PHONES.values()))]
    if behind:
        print("\nCode behind the screens (add a stop by hand if one of these changes what a screen shows):")
        print("\n".join("  " + f for f in behind))
    if out := os.environ.get("GITHUB_OUTPUT"):
        with open(out, "a") as f: f.write("".join(f"{k}={v}\n" for k, v in picked.items()))

main()
