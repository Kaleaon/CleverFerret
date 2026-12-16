#!/usr/bin/env python3
"""Sync canonical Ktheme tokens and theme JSONs into CleverFerret assets.

Reads canonical Ktheme build output from ../Ktheme/packages/tokens/dist
(or a path provided via --ktheme-dist) and writes:
  - CleverFerret/src/main/assets/ktheme/tokens.json
      All canonical Ktheme packs plus the two CleverFerret accessibility packs
      (eink -> e-ink, contrast -> high-contrast).
  - CleverFerret/src/main/assets/ktheme/<theme-id>.json
      All canonical Ktheme theme JSONs plus preserved e-ink.json / high-contrast.json.

Usage:
  python3 scripts/sync_ktheme_tokens.py
  python3 scripts/sync_ktheme_tokens.py --check
  python3 scripts/sync_ktheme_tokens.py --ktheme-dist /path/to/Ktheme/packages/tokens/dist
"""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
ASSETS_DIR = REPO_ROOT / "CleverFerret" / "src" / "main" / "assets" / "ktheme"
DEFAULT_KTHEME_DIST = REPO_ROOT.parent / "Ktheme" / "packages" / "tokens" / "dist"

# Accessibility packs matching docs/cf-system.js (Kaleaon/Cleverferret-design)
# and CFTokens.kt monochrome / high-contrast contracts.
ACCESSIBILITY_PALETTES = {
    "eink": {
        "name": "E-Ink Monochrome",
        "note": "e-ink, high contrast monochrome palette optimized for E-Ink displays",
        "light": True,
        "c": {
            "bg": "#FFFFFF",
            "surf": "#FFFFFF",
            "surf2": "#E0E0E0",
            "ink": "#000000",
            "ink2": "#2B2B2B",
            "pri": "#000000",
            "onpri": "#FFFFFF",
            "priC": "#E0E0E0",
            "onpriC": "#000000",
            "sec": "#000000",
            "onsec": "#FFFFFF",
            "sec2": "#4D4D4D",
            "bdg": "#000000",
            "onbdg": "#FFFFFF",
            "info": "#4D4D4D",
            "outv": "#000000",
            "ok": "#000000",
            "err": "#000000",
            "warn": "#000000",
            "sky1": "#FFFFFF",
            "sky2": "#E0E0E0",
            "gnd": "#FFFFFF",
            "gnd2": "#E0E0E0",
        },
    },
    "contrast": {
        "name": "High Contrast",
        "note": "high-contrast, ultra high contrast palette for maximum readability and accessibility",
        "light": False,
        "c": {
            "bg": "#000000",
            "surf": "#000000",
            "surf2": "#1C1C1C",
            "ink": "#FFFFFF",
            "ink2": "#FFFFFF",
            "pri": "#FFFF00",
            "onpri": "#000000",
            "priC": "#FFFF00",
            "onpriC": "#000000",
            "sec": "#00FFFF",
            "onsec": "#000000",
            "sec2": "#FFFFFF",
            "bdg": "#00FFFF",
            "onbdg": "#000000",
            "info": "#00FFFF",
            "outv": "#FFFF00",
            "ok": "#00FF00",
            "err": "#FF6B6B",
            "warn": "#FFFF00",
            "sky1": "#000000",
            "sky2": "#1C1C1C",
            "gnd": "#000000",
            "gnd2": "#000000",
        },
    },
}

ACCESSIBILITY_THEMES = {
    "e-ink": {
        "schemaVersion": 2,
        "metadata": {
            "id": "e-ink",
            "name": "E-Ink Monochrome",
            "description": "High contrast monochrome palette optimized for E-Ink displays",
            "author": "Ktheme",
            "version": "1.0.0",
            "tags": ["e-ink", "monochrome", "light", "accessibility"],
        },
        "darkMode": False,
        "colorScheme": {
            "primary": "#000000",
            "onPrimary": "#FFFFFF",
            "primaryContainer": "#E0E0E0",
            "onPrimaryContainer": "#000000",
            "secondary": "#000000",
            "onSecondary": "#FFFFFF",
            "tertiary": "#4D4D4D",
            "onTertiary": "#FFFFFF",
            "background": "#FFFFFF",
            "onBackground": "#000000",
            "surface": "#FFFFFF",
            "onSurface": "#000000",
            "surfaceVariant": "#E0E0E0",
            "onSurfaceVariant": "#2B2B2B",
            "outline": "#000000",
            "outlineVariant": "#000000",
            "error": "#000000",
            "onError": "#FFFFFF",
        },
        "effects": {
            "metallic": {
                "enabled": False,
                "variant": "MONOCHROME",
                "gradient": {
                    "base": "#000000",
                    "highlight": "#808080",
                    "shadow": "#404040",
                    "shimmer": "#D3D3D3",
                },
                "intensity": 0.0,
            }
        },
    },
    "high-contrast": {
        "schemaVersion": 2,
        "metadata": {
            "id": "high-contrast",
            "name": "High Contrast",
            "description": "Ultra high contrast palette for maximum readability and accessibility",
            "author": "Ktheme",
            "version": "1.0.0",
            "tags": ["accessibility", "high-contrast", "dark"],
        },
        "darkMode": True,
        "colorScheme": {
            "primary": "#FFFF00",
            "onPrimary": "#000000",
            "primaryContainer": "#FFFF00",
            "onPrimaryContainer": "#000000",
            "secondary": "#00FFFF",
            "onSecondary": "#000000",
            "tertiary": "#FFFFFF",
            "onTertiary": "#000000",
            "background": "#000000",
            "onBackground": "#FFFFFF",
            "surface": "#000000",
            "onSurface": "#FFFFFF",
            "surfaceVariant": "#1C1C1C",
            "onSurfaceVariant": "#FFFFFF",
            "outline": "#FFFF00",
            "outlineVariant": "#FFFF00",
            "error": "#FF6B6B",
            "onError": "#000000",
        },
        "effects": {
            "metallic": {
                "enabled": True,
                "variant": "HIGH_CONTRAST",
                "gradient": {
                    "base": "#FFFF00",
                    "highlight": "#FFFFFF",
                    "shadow": "#FFFF00",
                    "shimmer": "#FFFFFF",
                },
                "intensity": 1.0,
            }
        },
    },
}


def format_json(payload: object) -> str:
    return json.dumps(payload, indent=2, ensure_ascii=False) + "\n"


def build_merged_tokens(ktheme_tokens: dict) -> dict:
    palettes = dict(ktheme_tokens.get("palettes", {}))
    for key, val in ACCESSIBILITY_PALETTES.items():
        palettes[key] = val

    themes = dict(ktheme_tokens.get("themes", {}))
    for key, val in ACCESSIBILITY_THEMES.items():
        themes[key] = val

    merged = dict(ktheme_tokens)
    merged["palettes"] = palettes
    merged["themes"] = themes
    return merged


def main() -> int:
    parser = argparse.ArgumentParser(description="Sync Ktheme tokens into CleverFerret assets.")
    parser.add_argument(
        "--ktheme-dist",
        type=Path,
        default=DEFAULT_KTHEME_DIST,
        help="Path to Ktheme/packages/tokens/dist directory",
    )
    parser.add_argument(
        "--check",
        action="store_true",
        help="Check whether assets are up to date without modifying files",
    )
    args = parser.parse_args()

    ktheme_tokens_path = args.ktheme_dist / "tokens.json"
    ktheme_json_dir = args.ktheme_dist / "json"

    if not ktheme_tokens_path.is_file():
        print(
            f"[ERROR] Canonical Ktheme tokens.json not found at {ktheme_tokens_path}",
            file=sys.stderr,
        )
        return 1

    with ktheme_tokens_path.open("r", encoding="utf-8") as fh:
        ktheme_tokens = json.load(fh)

    merged_tokens = build_merged_tokens(ktheme_tokens)
    expected_files: dict[Path, str] = {
        ASSETS_DIR / "tokens.json": format_json(merged_tokens),
    }

    if ktheme_json_dir.is_dir():
        for src in sorted(ktheme_json_dir.glob("*.json")):
            with src.open("r", encoding="utf-8") as fh:
                data = json.load(fh)
            expected_files[ASSETS_DIR / src.name] = format_json(data)

    for theme_id, theme_data in ACCESSIBILITY_THEMES.items():
        expected_files[ASSETS_DIR / f"{theme_id}.json"] = format_json(theme_data)

    drifted: list[Path] = []
    for target_path, expected_content in expected_files.items():
        current = target_path.read_text(encoding="utf-8") if target_path.is_file() else None
        if current != expected_content:
            drifted.append(target_path)
            if not args.check:
                target_path.parent.mkdir(parents=True, exist_ok=True)
                target_path.write_text(expected_content, encoding="utf-8")

    palette_count = len(merged_tokens["palettes"])
    theme_count = len(merged_tokens["themes"])
    if args.check:
        if drifted:
            print(
                f"[FAIL] {len(drifted)} Ktheme asset file(s) out of sync:",
                file=sys.stderr,
            )
            for path in drifted:
                print(f"  - {path.relative_to(REPO_ROOT)}", file=sys.stderr)
            print("Run: python3 scripts/sync_ktheme_tokens.py", file=sys.stderr)
            return 1
        print(f"[OK] Ktheme assets in sync ({palette_count} palettes, {theme_count} themes).")
        return 0

    print(
        f"[OK] Synced {len(drifted)} updated file(s) "
        f"({palette_count} palettes, {theme_count} themes) into {ASSETS_DIR.relative_to(REPO_ROOT)}."
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
