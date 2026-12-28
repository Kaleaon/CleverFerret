#!/usr/bin/env python3
"""Validate CleverFerret spatial interaction tokens against Ktheme schema & compiled tokens."""

from __future__ import annotations

import json
import re
import sys
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[2]
LOCAL_TOKENS_PATH = REPO_ROOT / "core/design-system/src/main/resources/standards/tokens.json"
DESIGN_TOKENS_KT = (
    REPO_ROOT / "core/design-system/src/main/java/com/cleverferret/core/designsystem/tokens/DesignTokensV1.kt"
)
ADAPTER_KT = (
    REPO_ROOT / "core/design-system/src/main/java/com/cleverferret/core/designsystem/theme/KthemeThemeAdapterV1.kt"
)
CF_TOKENS_KT = (
    REPO_ROOT / "CleverFerret/src/main/java/com/universalmedialibrary/ui/modern/theme/CFTokens.kt"
)
SIBLING_KTHEME_TOKENS = REPO_ROOT.parent / "Ktheme/packages/tokens/dist/tokens.json"
SIBLING_KTHEME_SCHEMA = REPO_ROOT.parent / "Ktheme/schemas/theme.schema.json"

REQUIRED_SPATIAL_KEYS = (
    "touchTargetMinMobile",
    "touchTargetMinDesktop",
    "touchPaddingCompact",
    "touchPaddingCoarse",
)


def parse_px(value: object) -> int:
    if isinstance(value, (int, float)):
        return int(value)
    text = str(value).strip()
    match = re.fullmatch(r"(\d+(?:\.\d+)?)(?:px|dp)?", text)
    if not match:
        raise ValueError(f"Invalid spatial dimension value: {value!r}")
    return int(float(match.group(1)))


def main() -> int:
    errors: list[str] = []

    if not LOCAL_TOKENS_PATH.exists():
        print(f"ERROR: Missing local spatial tokens file: {LOCAL_TOKENS_PATH}", file=sys.stderr)
        return 1

    local_data = json.loads(LOCAL_TOKENS_PATH.read_text(encoding="utf-8"))
    local_spatial = local_data.get("spatial")
    if not isinstance(local_spatial, dict):
        errors.append("core/design-system/src/main/resources/standards/tokens.json missing 'spatial' object")
    else:
        for key in REQUIRED_SPATIAL_KEYS:
            if key not in local_spatial:
                errors.append(f"Missing required spatial token key '{key}' in {LOCAL_TOKENS_PATH}")

        if "touchTargetMinMobile" in local_spatial:
            mobile_dp = parse_px(local_spatial["touchTargetMinMobile"])
            if mobile_dp < 44:
                errors.append(f"touchTargetMinMobile must be >= 44px/dp, got {mobile_dp}")

        if "touchTargetMinDesktop" in local_spatial:
            desktop_dp = parse_px(local_spatial["touchTargetMinDesktop"])
            if desktop_dp != 24:
                errors.append(f"touchTargetMinDesktop must preserve 24px/dp desktop target, got {desktop_dp}")

        if SIBLING_KTHEME_TOKENS.exists():
            ktheme_data = json.loads(SIBLING_KTHEME_TOKENS.read_text(encoding="utf-8"))
            ktheme_spatial = ktheme_data.get("spatial", {})
            for key in REQUIRED_SPATIAL_KEYS:
                if local_spatial.get(key) != ktheme_spatial.get(key):
                    errors.append(
                        f"Spatial token '{key}' mismatch: local={local_spatial.get(key)!r} "
                        f"vs Ktheme={ktheme_spatial.get(key)!r}"
                    )

        if SIBLING_KTHEME_SCHEMA.exists():
            schema_data = json.loads(SIBLING_KTHEME_SCHEMA.read_text(encoding="utf-8"))
            schema_props = (
                schema_data.get("properties", {})
                .get("spatial", {})
                .get("properties", {})
            )
            for key in local_spatial:
                if key not in schema_props:
                    errors.append(f"Spatial token '{key}' is not declared in Ktheme theme.schema.json")

    for kt_path, required_snippet in (
        (DESIGN_TOKENS_KT, "SPATIAL_DP"),
        (ADAPTER_KT, "val spatial: CFSpatialTokens"),
        (CF_TOKENS_KT, "val spatial: CFSpatialTokens"),
    ):
        text = kt_path.read_text(encoding="utf-8")
        if required_snippet not in text:
            errors.append(f"{kt_path.relative_to(REPO_ROOT)} missing expected symbol: {required_snippet}")

    if errors:
        for err in errors:
            print(f"[FAIL] {err}", file=sys.stderr)
        return 1

    print("[PASS] CleverFerret spatial interaction tokens are consistent with Ktheme schema.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
