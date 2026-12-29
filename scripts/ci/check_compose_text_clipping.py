#!/usr/bin/env python3
"""Fail CI when Compose UI introduces text clipping violations (WCAG 2.2 SC 1.4.4 / F69).

Checks Jetpack Compose UI files for:
  1. missing-overflow: `Text(...)` calls that set `maxLines = ...` without setting `overflow = ...`
     (Compose defaults to TextOverflow.Clip, silently cutting off scaled text).
  2. fixed-height-text-container: Compose containers (`Surface`, `Card`, `Box`, `Row`, `Column`,
     buttons, app bars, chips) with a fixed `.height(...)` modifier (<= 120.dp or button height
     tokens) wrapping `Text(...)` or `EllipsizedText(...)`. Use `Modifier.minScalableHeight(...)`
     or `Modifier.heightIn(min = ...)` instead.

Inline allowlist comment for rare structurally fixed geometric grids (e.g. MIDI piano roll):
  // text-clip-allow

Usage:
  python3 scripts/ci/check_compose_text_clipping.py
  python3 scripts/ci/check_compose_text_clipping.py --report CleverFerret/build/reports/compose-text-clipping-report.txt
  python3 scripts/ci/check_compose_text_clipping.py path/to/File.kt
"""

from __future__ import annotations

import argparse
import re
import sys
from collections import Counter, defaultdict
from dataclasses import dataclass
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]

DEFAULT_TARGETS = [
    Path("CleverFerret/src/main/java/com/universalmedialibrary/ui"),
]

ALLOWLIST_MARKER = "text-clip-allow"

MAX_FIXED_TEXT_CONTAINER_DP = 120.0

TEXT_CONTAINERS = (
    "Surface",
    "Card",
    "ElevatedCard",
    "OutlinedCard",
    "Box",
    "Row",
    "Column",
    "Button",
    "TextButton",
    "OutlinedButton",
    "FilledTonalButton",
    "ElevatedButton",
    "BottomAppBar",
    "TopAppBar",
    "FilterChip",
    "AssistChip",
    "SuggestionChip",
    "InputChip",
)

TEXT_CALL_RE = re.compile(r"(?<![A-Za-z0-9_])Text\s*\(")
ANY_TEXT_CALL_RE = re.compile(r"(?<![A-Za-z0-9_])(?:Ellipsized)?Text\s*\(")
CONTAINER_CALL_RE = re.compile(r"\b(" + "|".join(TEXT_CONTAINERS) + r")\s*\(")
FIXED_DP_HEIGHT_RE = re.compile(r"\.height\s*\(\s*(\d+(?:\.\d+)?)\.dp\s*\)")
FIXED_BUTTON_HEIGHT_RE = re.compile(r"\.height\s*\(\s*AppSizes\.ButtonHeight[A-Za-z0-9_]*\s*\)")


@dataclass
class Violation:
    path: str
    line: int
    rule: str
    snippet: str


def to_repo_posix(path: Path) -> str:
    resolved = path.resolve()
    try:
        return resolved.relative_to(REPO_ROOT).as_posix()
    except ValueError:
        return path.as_posix()


def find_balanced(text: str, start_idx: int, open_ch: str, close_ch: str) -> int:
    """Return index of matching close_ch for open_ch at start_idx, respecting strings & comments."""
    depth = 0
    in_str = False
    in_line_comment = False
    in_block_comment = False
    escape = False
    i = start_idx
    n = len(text)
    while i < n:
        c = text[i]
        nxt = text[i + 1] if i + 1 < n else ""
        if in_line_comment:
            if c == "\n":
                in_line_comment = False
        elif in_block_comment:
            if c == "*" and nxt == "/":
                in_block_comment = False
                i += 1
        elif in_str:
            if escape:
                escape = False
            elif c == "\\":
                escape = True
            elif c == '"':
                in_str = False
        else:
            if c == "/" and nxt == "/":
                in_line_comment = True
                i += 1
            elif c == "/" and nxt == "*":
                in_block_comment = True
                i += 1
            elif c == '"':
                in_str = True
            elif c == open_ch:
                depth += 1
            elif c == close_ch:
                depth -= 1
                if depth == 0:
                    return i
        i += 1
    return -1


def strip_nested_braces(text: str) -> str:
    """Strip lambda bodies `{ ... }` inside argument lists so inner Spacers do not trigger."""
    out: list[str] = []
    depth = 0
    in_str = False
    escape = False
    for c in text:
        if in_str:
            if escape:
                escape = False
            elif c == "\\":
                escape = True
            elif c == '"':
                in_str = False
            if depth == 0:
                out.append(c)
        else:
            if c == '"':
                in_str = True
                if depth == 0:
                    out.append(c)
            elif c == "{":
                depth += 1
            elif c == "}":
                depth = max(0, depth - 1)
            elif depth == 0:
                out.append(c)
    return "".join(out)


def has_allowlist_marker(lines: list[str], start_line: int, end_line: int) -> bool:
    """Check if ALLOWLIST_MARKER appears on the preceding line or anywhere in [start_line, end_line]."""
    lo = max(1, start_line - 1)
    hi = min(len(lines), end_line)
    for ln in range(lo, hi + 1):
        if ALLOWLIST_MARKER in lines[ln - 1]:
            return True
    return False


def collect_violations(root: Path) -> list[Violation]:
    violations: list[Violation] = []
    if not root.exists():
        return violations

    files = [root] if root.is_file() else sorted(root.rglob("*.kt"))
    for file in files:
        if file.suffix != ".kt" or "build" in file.parts:
            continue
        content = file.read_text(encoding="utf-8")
        if "@Composable" not in content and "compose" not in str(file).lower():
            continue

        lines = content.splitlines()
        rel_path = to_repo_posix(file)

        # Rule 1: Text(...) with maxLines = ... and no overflow = ...
        for m in TEXT_CALL_RE.finditer(content):
            paren_start = content.find("(", m.start())
            paren_end = find_balanced(content, paren_start, "(", ")")
            if paren_end == -1:
                continue
            call_body = content[paren_start + 1 : paren_end]
            if re.search(r"\bmaxLines\s*=", call_body) and not re.search(
                r"\boverflow\s*=", call_body
            ):
                start_line = content.count("\n", 0, m.start()) + 1
                end_line = content.count("\n", 0, paren_end) + 1
                if has_allowlist_marker(lines, start_line, end_line):
                    continue
                snippet = lines[start_line - 1].strip()
                violations.append(
                    Violation(rel_path, start_line, "missing-overflow", snippet)
                )

        # Rule 2: Fixed-height container wrapping Text / EllipsizedText
        for m in CONTAINER_CALL_RE.finditer(content):
            comp = m.group(1)
            paren_start = content.find("(", m.start())
            paren_end = find_balanced(content, paren_start, "(", ")")
            if paren_end == -1:
                continue
            raw_args = content[paren_start + 1 : paren_end]
            args = strip_nested_braces(raw_args)

            fixed_match = FIXED_DP_HEIGHT_RE.search(args)
            is_fixed_height = False
            height_desc = ""
            if fixed_match:
                dp_val = float(fixed_match.group(1))
                if dp_val <= MAX_FIXED_TEXT_CONTAINER_DP:
                    is_fixed_height = True
                    height_desc = fixed_match.group(0)
            elif FIXED_BUTTON_HEIGHT_RE.search(args):
                is_fixed_height = True
                height_desc = FIXED_BUTTON_HEIGHT_RE.search(args).group(0)

            if not is_fixed_height:
                continue

            rest = content[paren_end + 1 :]
            lambda_match = re.match(r"\s*\{", rest)
            if not lambda_match:
                continue
            brace_start = paren_end + 1 + lambda_match.end() - 1
            brace_end = find_balanced(content, brace_start, "{", "}")
            if brace_end == -1:
                continue
            body = content[brace_start + 1 : brace_end]
            if not ANY_TEXT_CALL_RE.search(body):
                continue

            start_line = content.count("\n", 0, m.start()) + 1
            args_end_line = content.count("\n", 0, paren_end) + 1
            if has_allowlist_marker(lines, start_line, args_end_line):
                continue

            violations.append(
                Violation(
                    rel_path,
                    start_line,
                    "fixed-height-text-container",
                    f"{comp}(...{height_desc}...)",
                )
            )

    return violations


def parse_args(argv: list[str]) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="CI guard for Compose text clipping (unellipsized maxLines & fixed-height text containers)."
    )
    parser.add_argument(
        "targets",
        nargs="*",
        help="Target files or directories to scan (defaults to CleverFerret Compose UI tree).",
    )
    parser.add_argument(
        "--report",
        type=Path,
        default=None,
        help="Optional path to write a consolidated violation report.",
    )
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    args = parse_args(sys.argv[1:] if argv is None else argv)
    targets = [Path(t) for t in args.targets] if args.targets else DEFAULT_TARGETS
    violations = [v for target in targets for v in collect_violations(target)]

    by_file: dict[str, list[Violation]] = defaultdict(list)
    rule_totals: Counter[str] = Counter()
    for v in violations:
        by_file[v.path].append(v)
        rule_totals[v.rule] += 1

    target_prefixes = [to_repo_posix(t) for t in targets]
    lines: list[str] = [
        "Compose Text Clipping & Resize-Safe Layout Guard (WCAG 2.2 SC 1.4.4 / F69)",
        f"Targets: {', '.join(target_prefixes)}",
        f"Total violations: {len(violations)} across {len(by_file)} files "
        f"(missing-overflow={rule_totals.get('missing-overflow', 0)}, "
        f"fixed-height-text-container={rule_totals.get('fixed-height-text-container', 0)})",
    ]

    if violations:
        lines.append("")
        lines.append(
            "FAILED: Compose text clipping violations detected. "
            "Use EllipsizedText (or overflow = TextOverflow.Ellipsis) and Modifier.minScalableHeight(...) / heightIn(min = ...):"
        )
        for file_path in sorted(by_file):
            lines.append(f"\n[{file_path}] ({len(by_file[file_path])} violation(s))")
            for v in by_file[file_path]:
                lines.append(f"- {v.path}:{v.line} [{v.rule}] {v.snippet}")
    else:
        lines.append("")
        lines.append("PASSED: Zero Compose text clipping violations detected.")

    report_text = "\n".join(lines) + "\n"
    if args.report is not None:
        args.report.parent.mkdir(parents=True, exist_ok=True)
        args.report.write_text(report_text, encoding="utf-8")

    print(report_text, end="")
    return 1 if violations else 0


if __name__ == "__main__":
    raise SystemExit(main())
