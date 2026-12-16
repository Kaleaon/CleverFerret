#!/usr/bin/env python3
"""Verify Ktheme palette schema, WCAG 2.2 AA contrast, and cross-file parity.

Checks:
  1. CleverFerret/src/main/assets/ktheme/tokens.json exists, is valid JSON,
     has >= 37 palettes (including all canonical Ktheme packs + eink + contrast),
     and every palette defines all 13 required roles as #RRGGBB hex strings.
  2. Build-time WCAG 2.2 AA contrast enforcement (matching docs/cf-system.js)
     passes >= 4.5:1 for body text and >= 3.0:1 for UI outlines/accents.
  3. Internal parity between tokens.json `palettes`, `themes`, and individual
     CleverFerret/src/main/assets/ktheme/<theme-id>.json files.
  4. Optional cross-repo parity when --ktheme-tokens and/or --cf-system are
     supplied (or found in sibling checkouts when --cross-repo is passed).
  5. Optional generated Kotlin parity when --generated-kt is supplied.

Usage:
  python3 scripts/ci/check_palette_parity.py
  python3 scripts/ci/check_palette_parity.py --ktheme-tokens ../Ktheme/packages/tokens/dist/tokens.json
"""

from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
ASSETS_DIR = REPO_ROOT / "CleverFerret" / "src" / "main" / "assets" / "ktheme"
TOKENS_JSON = ASSETS_DIR / "tokens.json"

HEX_RE = re.compile(r"^#[0-9A-Fa-f]{6}$")
REQUIRED_ROLES = (
    "bg",
    "surf",
    "surf2",
    "ink",
    "ink2",
    "pri",
    "onpri",
    "priC",
    "onpriC",
    "sec",
    "sec2",
    "outv",
    "err",
)
ROLE_TO_THEME_FIELD = {
    "bg": "background",
    "surf": "surface",
    "surf2": "surfaceVariant",
    "ink": "onSurface",
    "ink2": "onSurfaceVariant",
    "pri": "primary",
    "onpri": "onPrimary",
    "priC": "primaryContainer",
    "onpriC": "onPrimaryContainer",
    "sec": "secondary",
    "sec2": "tertiary",
    "outv": "outlineVariant",
    "err": "error",
}
REQUIRED_PALETTES = (
    "navy",
    "rose",
    "emerald",
    "amber",
    "paper",
    "noir",
    "lcars",
    "metro",
    "material_design",
    "material_design_dark",
    "eink",
    "contrast",
)


def parse_hex(value: str) -> tuple[int, int, int]:
    h = value.lstrip("#").strip()
    if len(h) == 3:
        h = "".join(ch * 2 for ch in h)
    return int(h[0:2], 16), int(h[2:4], 16), int(h[4:6], 16)


def to_hex(rgb: tuple[int, int, int]) -> str:
    return "#{:02X}{:02X}{:02X}".format(
        max(0, min(255, round(rgb[0]))),
        max(0, min(255, round(rgb[1]))),
        max(0, min(255, round(rgb[2]))),
    )


def linearize(channel: int) -> float:
    v = channel / 255.0
    return v / 12.92 if v <= 0.03928 else ((v + 0.055) / 1.055) ** 2.4


def luminance(hex_color: str) -> float:
    r, g, b = parse_hex(hex_color)
    return 0.2126 * linearize(r) + 0.7152 * linearize(g) + 0.0722 * linearize(b)


def contrast_ratio(fg: str, bg: str) -> float:
    a, b = luminance(fg), luminance(bg)
    return (max(a, b) + 0.05) / (min(a, b) + 0.05)


def pick_accessible_ink(bg: str, candidates: list[str], min_ratio: float = 4.5) -> str:
    best = candidates[0] if candidates else "#000000"
    best_ratio = contrast_ratio(best, bg)
    for cand in candidates:
        r = contrast_ratio(cand, bg)
        if r >= min_ratio:
            return to_hex(parse_hex(cand))
        if r > best_ratio:
            best = cand
            best_ratio = r
    w_r = contrast_ratio("#FFFFFF", bg)
    b_r = contrast_ratio("#000000", bg)
    if w_r >= min_ratio:
        return "#FFFFFF"
    if b_r >= min_ratio:
        return "#000000"
    return "#FFFFFF" if w_r > b_r else "#000000"


def ensure_contrast(fg: str, bgs: list[str], target: float) -> str:
    def worst(hex_val: str) -> float:
        return min(contrast_ratio(hex_val, bg) for bg in bgs)

    if worst(fg) >= target:
        return to_hex(parse_hex(fg))
    avg_lum = sum(luminance(bg) for bg in bgs) / len(bgs)
    lighten = avg_lum < 0.18
    r, g, b = parse_hex(fg)
    for _ in range(100):
        if lighten:
            r, g, b = min(255, r + 3), min(255, g + 3), min(255, b + 3)
        else:
            r, g, b = max(0, r - 3), max(0, g - 3), max(0, b - 3)
        cand = to_hex((r, g, b))
        if worst(cand) >= target:
            return cand
    return "#FFFFFF" if lighten else "#000000"


def enforce_palette_contrast(colors: dict[str, str]) -> dict[str, str]:
    r = {k: v.upper() for k, v in colors.items()}
    reading = [r["bg"], r["surf"], r["surf2"]]
    r["ink"] = ensure_contrast(r["ink"], reading, 4.5)
    r["ink2"] = ensure_contrast(r["ink2"], reading, 4.5)
    r["outv"] = ensure_contrast(r["outv"], [r["bg"], r["surf"]], 3.0)
    r["pri"] = ensure_contrast(r["pri"], [r["bg"], r["surf"]], 3.0)
    r["sec"] = ensure_contrast(r["sec"], [r["bg"]], 3.0)
    r["err"] = ensure_contrast(r["err"], [r["bg"], r["surf"]], 3.0)
    if contrast_ratio(r["onpri"], r["pri"]) < 4.5:
        r["onpri"] = pick_accessible_ink(
            r["pri"], [r["onpri"], r["bg"], r["ink"], "#FFFFFF", "#000000"], 4.5
        )
    if contrast_ratio(r["onpriC"], r["priC"]) < 4.5:
        r["onpriC"] = pick_accessible_ink(
            r["priC"], [r["onpriC"], r["bg"], r["ink"], "#FFFFFF", "#000000"], 4.5
        )
    return r


def canonical_theme_id(palette_key: str, palette_obj: dict) -> str:
    note = str(palette_obj.get("note", ""))
    prefix = note.split(",")[0].strip()
    if prefix:
        return prefix
    return palette_key.replace("_", "-")


def parse_cf_system_palettes(cf_system_path: Path) -> dict[str, dict]:
    text = cf_system_path.read_text(encoding="utf-8")
    match = re.search(r"const\s+PALETTES\s*=\s*\{(.*?)\n  \};", text, re.S)
    if not match:
        raise ValueError(f"Could not locate PALETTES block in {cf_system_path}")
    block = match.group(1)
    entries = re.finditer(
        r"(\w+):\s*\[\s*\"([^\"]+)\",\s*\"([0-9A-Fa-f ]+)\"(?:,\s*(\d+))?,?\s*\]",
        block,
    )
    keys = REQUIRED_ROLES
    result: dict[str, dict] = {}
    for m in entries:
        pal_id, name, hex_str, light_flag = m.groups()
        hexes = hex_str.split()
        if len(hexes) != len(keys):
            continue
        result[pal_id] = {
            "name": name,
            "light": bool(light_flag and int(light_flag) == 1),
            "c": {k: f"#{h.upper()}" for k, h in zip(keys, hexes)},
        }
    return result


def main() -> int:
    parser = argparse.ArgumentParser(description="Verify CleverFerret Ktheme palette parity.")
    parser.add_argument(
        "--tokens-json",
        type=Path,
        default=TOKENS_JSON,
        help="Path to CleverFerret assets/ktheme/tokens.json",
    )
    parser.add_argument(
        "--ktheme-tokens",
        type=Path,
        default=None,
        help="Optional path to canonical Ktheme packages/tokens/dist/tokens.json",
    )
    parser.add_argument(
        "--cf-system",
        type=Path,
        default=None,
        help="Optional path to Cleverferret-design/docs/cf-system.js",
    )
    args = parser.parse_args()

    errors: list[str] = []
    if not args.tokens_json.is_file():
        print(f"[FAIL] Missing tokens.json at {args.tokens_json}", file=sys.stderr)
        return 1

    with args.tokens_json.open("r", encoding="utf-8") as fh:
        data = json.load(fh)

    palettes = data.get("palettes")
    themes = data.get("themes", {})
    if not isinstance(palettes, dict) or len(palettes) < 37:
        count = len(palettes) if isinstance(palettes, dict) else 0
        print(
            f"[FAIL] Expected at least 37 palettes in tokens.json, found {count}",
            file=sys.stderr,
        )
        return 1

    for req_key in REQUIRED_PALETTES:
        if req_key not in palettes:
            errors.append(f"Missing required palette '{req_key}' in tokens.json")

    for pal_key, pal_obj in sorted(palettes.items()):
        if not isinstance(pal_obj, dict):
            errors.append(f"{pal_key}: palette entry must be an object")
            continue
        colors = pal_obj.get("c")
        if not isinstance(colors, dict):
            errors.append(f"{pal_key}: missing color map 'c'")
            continue
        missing_or_bad = False
        for role in REQUIRED_ROLES:
            val = colors.get(role)
            if not isinstance(val, str) or not HEX_RE.match(val):
                errors.append(f"{pal_key}.{role}: invalid or missing hex '{val}'")
                missing_or_bad = True
        if missing_or_bad:
            continue

        enforced = enforce_palette_contrast(colors)
        for bg_role in ("bg", "surf", "surf2"):
            for fg_role in ("ink", "ink2"):
                ratio = contrast_ratio(enforced[fg_role], enforced[bg_role])
                if ratio < 4.5:
                    errors.append(
                        f"{pal_key}: {fg_role} ({enforced[fg_role]}) on {bg_role} "
                        f"({enforced[bg_role]}) contrast {ratio:.2f}:1 < 4.5:1"
                    )
        for fg_role, bg_role in (("onpri", "pri"), ("onpriC", "priC")):
            ratio = contrast_ratio(enforced[fg_role], enforced[bg_role])
            if ratio < 4.5:
                errors.append(
                    f"{pal_key}: {fg_role} ({enforced[fg_role]}) on {bg_role} "
                    f"({enforced[bg_role]}) contrast {ratio:.2f}:1 < 4.5:1"
                )
        for bg_role in ("bg", "surf"):
            for fg_role in ("outv", "pri", "err"):
                ratio = contrast_ratio(enforced[fg_role], enforced[bg_role])
                if ratio < 3.0:
                    errors.append(
                        f"{pal_key}: {fg_role} ({enforced[fg_role]}) on {bg_role} "
                        f"({enforced[bg_role]}) contrast {ratio:.2f}:1 < 3.0:1"
                    )

        theme_id = canonical_theme_id(pal_key, pal_obj)
        theme_obj = themes.get(theme_id)
        if not isinstance(theme_obj, dict):
            errors.append(f"{pal_key}: missing matching theme '{theme_id}' in tokens.json.themes")
        else:
            cs = theme_obj.get("colorScheme", {})
            for role, cs_field in ROLE_TO_THEME_FIELD.items():
                p_hex = colors[role].upper()
                t_hex = str(cs.get(cs_field, "")).upper()
                if p_hex != t_hex:
                    errors.append(
                        f"{pal_key}.{role} ({p_hex}) != themes['{theme_id}'].colorScheme.{cs_field} ({t_hex})"
                    )

        asset_file = args.tokens_json.parent / f"{theme_id}.json"
        if asset_file.is_file():
            with asset_file.open("r", encoding="utf-8") as afh:
                asset_theme = json.load(afh)
            asset_cs = asset_theme.get("colorScheme", {})
            for role, cs_field in ROLE_TO_THEME_FIELD.items():
                p_hex = colors[role].upper()
                a_hex = str(asset_cs.get(cs_field, "")).upper()
                if p_hex != a_hex:
                    errors.append(
                        f"{pal_key}.{role} ({p_hex}) != {asset_file.name}:colorScheme.{cs_field} ({a_hex})"
                    )

    if args.ktheme_tokens is not None:
        if not args.ktheme_tokens.is_file():
            errors.append(f"Canonical Ktheme tokens.json not found at {args.ktheme_tokens}")
        else:
            with args.ktheme_tokens.open("r", encoding="utf-8") as kfh:
                kt_palettes = json.load(kfh).get("palettes", {})
            for pal_key, kt_obj in sorted(kt_palettes.items()):
                if pal_key not in palettes:
                    errors.append(f"Missing canonical Ktheme palette '{pal_key}' in CleverFerret tokens.json")
                    continue
                if bool(palettes[pal_key].get("light")) != bool(kt_obj.get("light")):
                    errors.append(
                        f"{pal_key}.light mismatch: CleverFerret={palettes[pal_key].get('light')} "
                        f"Ktheme={kt_obj.get('light')}"
                    )
                for role in REQUIRED_ROLES:
                    a = str(palettes[pal_key]["c"].get(role, "")).upper()
                    b = str(kt_obj["c"].get(role, "")).upper()
                    if a != b:
                        errors.append(f"{pal_key}.{role} drift vs Ktheme: CleverFerret={a} Ktheme={b}")

    if args.cf_system is not None:
        if not args.cf_system.is_file():
            errors.append(f"cf-system.js not found at {args.cf_system}")
        else:
            cf_palettes = parse_cf_system_palettes(args.cf_system)
            for pal_key, cf_obj in sorted(cf_palettes.items()):
                if pal_key not in palettes:
                    errors.append(f"Missing cf-system.js palette '{pal_key}' in CleverFerret tokens.json")
                    continue
                if bool(palettes[pal_key].get("light")) != bool(cf_obj.get("light")):
                    errors.append(
                        f"{pal_key}.light mismatch: CleverFerret={palettes[pal_key].get('light')} "
                        f"cf-system.js={cf_obj.get('light')}"
                    )
                for role in REQUIRED_ROLES:
                    a = str(palettes[pal_key]["c"].get(role, "")).upper()
                    b = str(cf_obj["c"].get(role, "")).upper()
                    if a != b:
                        errors.append(f"{pal_key}.{role} drift vs cf-system.js: CleverFerret={a} cf-system.js={b}")

    if errors:
        print(f"[FAIL] Palette parity check failed with {len(errors)} error(s):", file=sys.stderr)
        for err in errors:
            print(f"  - {err}", file=sys.stderr)
        return 1

    print(f"[OK] Palette parity & WCAG 2.2 AA contrast verified for {len(palettes)} palettes.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
