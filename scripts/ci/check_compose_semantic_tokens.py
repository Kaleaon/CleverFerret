#!/usr/bin/env python3
"""Fail CI when Compose UI introduces net-new hardcoded colors, dimensions, or text styles.

Supports a checked-in per-file baseline ratchet covering the production UI tree
(CleverFerret/src/main/java/com/universalmedialibrary/ui) and V2 feature modules
(CleverFerretV2/feature), and consolidates hardcoded .dp/.sp dimension reporting.

Usage:
  python3 scripts/ci/check_compose_semantic_tokens.py
  python3 scripts/ci/check_compose_semantic_tokens.py --update-baseline
  python3 scripts/ci/check_compose_semantic_tokens.py --report CleverFerret/build/reports/compose-semantic-tokens-report.txt
"""

from __future__ import annotations

import argparse
import json
import re
import sys
from collections import Counter, defaultdict
from dataclasses import dataclass
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]

DEFAULT_TARGETS = [
    Path("CleverFerret/src/main/java/com/universalmedialibrary/ui"),
    Path("CleverFerretV2/feature"),
]

DEFAULT_BASELINE = Path("scripts/ci/compose_semantic_tokens_baseline.json")

DISALLOWED_PATTERNS = {
    "hardcoded-color": re.compile(
        r"\bColor\s*\(|\bColor\.(?!Transparent\b|Unspecified\b)[A-Z][A-Za-z0-9_]*\b"
    ),
    "hardcoded-dp": re.compile(r"\b\d+(?:\.\d+)?\.dp\b"),
    "hardcoded-sp": re.compile(r"\b\d+(?:\.\d+)?\.sp\b"),
    "hardcoded-text-style": re.compile(r"\bTextStyle\s*\("),
}

# Theme definition packages intentionally define canonical palette and token colors/dimensions.
# Production UI screens and shared components outside these directories must use semantic tokens.
EXEMPT_PATH_SUBSTRINGS = (
    "/ui/theme/",
    "/ui/modern/theme/",
    "/ui/media/theme/",
)

ALLOWLIST_SUBSTRINGS = (
    "DesignTokensV1",
    "KthemeThemeAdapterV1",
    "ComponentCatalogV1",
    "AccessibilityAcceptanceV1",
    "// semtoken-allow",
)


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


def collect_violations(root: Path) -> list[Violation]:
    violations: list[Violation] = []
    if not root.exists():
        return violations

    files = [root] if root.is_file() else sorted(root.rglob("*.kt"))
    for file in files:
        if file.suffix != ".kt":
            continue
        if "build" in file.parts:
            continue
        rel_path = to_repo_posix(file)
        if any(exempt in rel_path for exempt in EXEMPT_PATH_SUBSTRINGS):
            continue
        text = file.read_text(encoding="utf-8")
        for index, line in enumerate(text.splitlines(), start=1):
            if any(allowed in line for allowed in ALLOWLIST_SUBSTRINGS):
                continue
            for rule, pattern in DISALLOWED_PATTERNS.items():
                if pattern.search(line):
                    violations.append(Violation(rel_path, index, rule, line.strip()))
    return violations


def build_baseline_payload(
    targets: list[Path], violations: list[Violation]
) -> dict:
    by_file: dict[str, list[Violation]] = defaultdict(list)
    rule_totals: Counter[str] = Counter()
    for v in violations:
        by_file[v.path].append(v)
        rule_totals[v.rule] += 1

    files_map: dict[str, dict] = {}
    for file_path in sorted(by_file):
        file_violations = by_file[file_path]
        per_rule = Counter(v.rule for v in file_violations)
        files_map[file_path] = {
            "total": len(file_violations),
            "by_rule": {k: per_rule[k] for k in sorted(per_rule)},
        }

    return {
        "schema_version": 1,
        "targets": [to_repo_posix(t) for t in targets],
        "summary": {
            "total_violations": len(violations),
            "files_with_violations": len(files_map),
            "by_rule": {
                rule: rule_totals.get(rule, 0)
                for rule in sorted(DISALLOWED_PATTERNS)
            },
        },
        "files": files_map,
    }


def is_under_targets(file_key: str, target_prefixes: list[str]) -> bool:
    for prefix in target_prefixes:
        clean = prefix.rstrip("/")
        if file_key == clean or file_key.startswith(clean + "/"):
            return True
    return False


def parse_args(argv: list[str]) -> argparse.Namespace:
    parser = argparse.ArgumentParser(
        description="Ratcheted Compose semantic token & hardcoded dimension checker."
    )
    parser.add_argument(
        "targets",
        nargs="*",
        help="Target files or directories to scan (defaults to production UI and V2 feature trees).",
    )
    parser.add_argument(
        "--baseline",
        type=Path,
        default=DEFAULT_BASELINE,
        help=f"Path to per-file baseline ratchet JSON (default: {DEFAULT_BASELINE}).",
    )
    parser.add_argument(
        "--no-baseline",
        action="store_true",
        help="Ignore baseline and fail on any violation.",
    )
    parser.add_argument(
        "--update-baseline",
        action="store_true",
        help="Write current per-file violation counts to the baseline file and exit 0.",
    )
    parser.add_argument(
        "--report",
        type=Path,
        default=None,
        help="Optional path to write a consolidated violation and dimension summary report.",
    )
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    args = parse_args(sys.argv[1:] if argv is None else argv)
    targets = [Path(t) for t in args.targets] if args.targets else DEFAULT_TARGETS
    violations = [v for target in targets for v in collect_violations(target)]

    if args.update_baseline:
        payload = build_baseline_payload(targets, violations)
        args.baseline.parent.mkdir(parents=True, exist_ok=True)
        args.baseline.write_text(
            json.dumps(payload, indent=2, sort_keys=False) + "\n",
            encoding="utf-8",
        )
        print(
            f"Updated Compose semantic token baseline at {args.baseline} "
            f"({payload['summary']['total_violations']} violations across "
            f"{payload['summary']['files_with_violations']} files)."
        )
        return 0

    by_file: dict[str, list[Violation]] = defaultdict(list)
    rule_totals: Counter[str] = Counter()
    for v in violations:
        by_file[v.path].append(v)
        rule_totals[v.rule] += 1

    baseline_files: dict[str, dict] = {}
    if not args.no_baseline:
        if not args.baseline.exists():
            print(
                f"Compose semantic token check failed: baseline file not found at {args.baseline}. "
                "Run with --update-baseline to create it or --no-baseline for strict mode.",
                file=sys.stderr,
            )
            return 1
        baseline_data = json.loads(args.baseline.read_text(encoding="utf-8"))
        baseline_files = baseline_data.get("files", {})

    target_prefixes = [to_repo_posix(t) for t in targets]
    regressions: list[tuple[str, int, int, dict[str, tuple[int, int]], list[Violation]]] = []
    improvements: list[tuple[str, int, int]] = []

    for file_path in sorted(by_file):
        current_violations = by_file[file_path]
        current_count = len(current_violations)
        current_by_rule = Counter(v.rule for v in current_violations)
        baseline_entry = baseline_files.get(file_path, {})
        baseline_count = int(baseline_entry.get("total", 0))
        baseline_by_rule = {
            rule: int(count)
            for rule, count in baseline_entry.get("by_rule", {}).items()
        }

        regressed_rules: dict[str, tuple[int, int]] = {}
        for rule, current_rule_count in sorted(current_by_rule.items()):
            baseline_rule_count = 0 if args.no_baseline else baseline_by_rule.get(rule, 0)
            if args.no_baseline or current_rule_count > baseline_rule_count:
                regressed_rules[rule] = (baseline_rule_count, current_rule_count)

        if regressed_rules:
            regressed_violations = [
                v for v in current_violations if v.rule in regressed_rules
            ]
            regressions.append(
                (file_path, baseline_count, current_count, regressed_rules, regressed_violations)
            )
        elif current_count < baseline_count or any(
            current_by_rule.get(rule, 0) < base_rule_count
            for rule, base_rule_count in baseline_by_rule.items()
        ):
            improvements.append((file_path, baseline_count, current_count))

    if not args.no_baseline:
        for file_path in sorted(baseline_files):
            if file_path not in by_file and is_under_targets(
                file_path, target_prefixes
            ):
                baseline_count = int(baseline_files[file_path].get("total", 0))
                if baseline_count > 0:
                    improvements.append((file_path, baseline_count, 0))

    lines: list[str] = []
    lines.append("Compose Semantic Token & Hardcoded Dimension Audit")
    lines.append(f"Targets: {', '.join(target_prefixes)}")
    lines.append(
        f"Total violations: {len(violations)} across {len(by_file)} files "
        f"(hardcoded-color={rule_totals.get('hardcoded-color', 0)}, "
        f"hardcoded-dp={rule_totals.get('hardcoded-dp', 0)}, "
        f"hardcoded-sp={rule_totals.get('hardcoded-sp', 0)}, "
        f"hardcoded-text-style={rule_totals.get('hardcoded-text-style', 0)})"
    )
    lines.append("")
    lines.append("Top files with hardcoded semantic tokens / dimensions:")
    for file_path, file_violations in sorted(
        by_file.items(), key=lambda kv: (-len(kv[1]), kv[0])
    )[:20]:
        lines.append(f"  {len(file_violations):4d}  {file_path}")

    if improvements:
        lines.append("")
        lines.append(
            f"Legacy token debt reduced in {len(improvements)} file(s)! "
            "Run 'python3 scripts/ci/check_compose_semantic_tokens.py --update-baseline' to ratchet down the baseline:"
        )
        for file_path, old_count, new_count in improvements[:20]:
            lines.append(f"  - {file_path}: {old_count} -> {new_count}")
        if len(improvements) > 20:
            lines.append(f"  ... and {len(improvements) - 20} more file(s)")

    if regressions:
        lines.append("")
        lines.append(
            f"FAILED: Net-new Compose semantic token violations detected in {len(regressions)} file(s). "
            "Replace literals with DesignTokensV1/KthemeThemeAdapterV1 roles:"
        )
        for file_path, old_count, new_count, regressed_rules, file_violations in regressions:
            rule_summary = ", ".join(
                f"{rule}: {old_r} -> {new_r} (+{new_r - old_r})"
                for rule, (old_r, new_r) in sorted(regressed_rules.items())
            )
            lines.append(
                f"\n[{file_path}] baseline={old_count}, current={new_count} ({rule_summary})"
            )
            for v in file_violations:
                lines.append(f"- {v.path}:{v.line} [{v.rule}] {v.snippet}")
    else:
        lines.append("")
        lines.append(
            "PASSED: No net-new Compose semantic token violations introduced."
        )

    report_text = "\n".join(lines) + "\n"
    if args.report is not None:
        args.report.parent.mkdir(parents=True, exist_ok=True)
        args.report.write_text(report_text, encoding="utf-8")

    print(report_text, end="")
    return 1 if regressions else 0


if __name__ == "__main__":
    raise SystemExit(main())
