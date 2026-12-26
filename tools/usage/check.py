#!/usr/bin/env python3
"""Fails when something people can tap in the apps doesn't say so in the logs.

We only learn how strangers use Pistio from the logs, so every button, row and tap area logs its use: `Analytics.tap("name")`
on the iPhone, `Usage.tap("name")` on Android (`previewTap` in a route preview). This finds the ones that don't.

A control whose log is somewhere else (a helper that hands the tap to its caller, an event the action logs itself) says where, in a
comment on its line or the one above:  // usage: logged by the caller

    python3 tools/usage/check.py
"""
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
IOS = ("Pistio/Views", "Pistio/App", "Pistio/Voice")
ANDROID = ("androidApp/src/main/kotlin/app/pistio/android/ui",)
LOGGED = re.compile(r"\b(Analytics|Usage)\.(tap|previewTap)\(")

SWIFT = re.compile(r"\bButton\b(?=\s*[({])|\.onTapGesture\b|\.onLongPressGesture\b")
KOTLIN = re.compile(r"\.(?:combinedC|c)lickable\b(?=\s*[({])|\.(?:selectable|toggleable)\(|"
                    r"(?<![\w.])(?:Outlined|Text|Icon|FilledTonal|FilledIcon|Elevated|FloatingAction|ExtendedFloatingAction|Radio|Segmented)?Button\(|"
                    r"(?<!\w)(?:FilterChip|AssistChip|InputChip|SuggestionChip|DropdownMenuItem|Checkbox|Switch)\(")
PAIRS = {"(": ")", "{": "}", "[": "]"}


def blank(src: str) -> str:
    """[src] with comments and the text inside strings blanked, at the same length, so brackets count right."""
    out, i, n = list(src), 0, len(src)
    while i < n:
        if src.startswith("//", i):
            j = src.find("\n", i)
            j = n if j < 0 else j
        elif src.startswith("/*", i):
            j = src.find("*/", i)
            j = n if j < 0 else j + 2
        elif src[i] == '"':
            triple = src.startswith('"""', i)
            end = '"""' if triple else '"'
            j = i + len(end)
            while j < n and not src.startswith(end, j):
                j += 2 if src[j] == "\\" and not triple else 1
            j += len(end)
        else:
            i += 1
            continue
        for k in range(i, min(j, n)):
            if out[k] != "\n":
                out[k] = " "
        i = j
    return "".join(out)


def closing(text: str, at: int) -> int:
    """Just past the bracket that closes the one at [at]."""
    stack = []
    for i in range(at, len(text)):
        if text[i] in PAIRS:
            stack.append(PAIRS[text[i]])
        elif stack and text[i] == stack[-1]:
            stack.pop()
            if not stack:
                return i + 1
    return len(text)


def call(text: str, at: int) -> int:
    """The end of a call whose name ends at [at]: its arguments and the closure after them (what it does; the label may follow)."""
    end = at
    for _ in range(2):
        m = re.compile(r"\s*(?=[({])").match(text, end)
        if not m or (end > at and text[m.end()] == "("):
            break
        end = closing(text, m.end())
        if text[m.end()] == "{":
            break
    return end


def missing(path: Path, pattern: re.Pattern) -> list[tuple[int, str]]:
    src = path.read_text()
    text = blank(src)
    lines = src.splitlines()
    found = []
    for m in pattern.finditer(text):
        before = text[text.rfind("\n", 0, m.start()) + 1:m.start()]
        if re.search(r"\b(func|fun|struct|class|extension|import)\s+[\w.<>]*$", before):
            continue
        end = call(text, m.end() - 1 if text[m.end() - 1] == "(" else m.end())
        if LOGGED.search(src, m.start(), end):
            continue
        line = src.count("\n", 0, m.start())
        if any("usage: " in x for x in lines[max(0, line - 1):line + 1]):
            continue
        found.append((line + 1, lines[line].strip()[:150]))
    return found


def main() -> int:
    bad = 0
    for folders, suffix, pattern in ((IOS, ".swift", SWIFT), (ANDROID, ".kt", KOTLIN)):
        for folder in folders:
            files = sorted((ROOT / folder).rglob("*" + suffix))
            if not files:
                sys.exit(f"nothing to check in {folder}")
            for f in files:
                for line, what in missing(f, pattern):
                    bad += 1
                    print(f"{f.relative_to(ROOT)}:{line}: not logged: {what}")
    if bad:
        print(f'\n{bad} without a log. Add Analytics.tap("name") / Usage.tap("name"), the same name on both phones (tools/usage/check.py says more).')
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
