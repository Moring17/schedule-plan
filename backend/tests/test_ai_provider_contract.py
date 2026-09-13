"""Android 直连默认值与后端默认值的跨端契约测试。"""

import re
from pathlib import Path

import pytest

from app.config import AI_PROVIDER_DEFAULTS


def test_android_direct_defaults_match_backend_contract() -> None:
    android_preferences = (
        Path(__file__).resolve().parents[2]
        / "android/app/src/main/java/com/scheduleplan/data/prefs/AiDirectPreferences.kt"
    )
    if not android_preferences.exists():
        pytest.skip("Android sources are not present in this package")

    source = android_preferences.read_text(encoding="utf-8")
    matches = re.findall(
        r'^\s+(?:DEEPSEEK|GLM|GPT)\("([^"]+)",\s*"[^"]+",\s*"([^"]+)",\s*"([^"]+)"\)',
        source,
        flags=re.MULTILINE,
    )
    android_defaults = {
        provider: (base_url, model) for provider, base_url, model in matches
    }

    assert android_defaults == AI_PROVIDER_DEFAULTS
