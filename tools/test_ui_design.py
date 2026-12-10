"""Keep native design tokens and their prototype snapshot in sync."""
import json
import re
import unittest
from pathlib import Path


PROJECT = Path(__file__).resolve().parents[1]
UI = PROJECT / "app/src/main/java/dev/usagetime/app"


class NativeDesignTest(unittest.TestCase):
    def test_palette_matches_prototype_tokens(self):
        source = (UI / "HindsightUi.kt").read_text(encoding="utf-8")
        tokens = json.loads((PROJECT / "ui-preview/tokens.json").read_text(encoding="utf-8"))
        for mode in ("light", "dark"):
            block = source.split("val " + mode.title() + "Hindsight = HindsightColors(", 1)[1].split("\n)", 1)[0]
            for key, argb in re.findall(r"(\w+) = Color\(0x([0-9A-F]{8})\)", block):
                css_color = "#" + argb[2:] + (argb[:2] if argb[:2] != "FF" else "")
                self.assertEqual(css_color, tokens[mode][key], key)
        for name, dark, light in re.findall(
            r"AppCategory\.(\w+) -> if \(dark\) Color\(0xFF(\w{6})\) else Color\(0xFF(\w{6})\)", source
        ):
            self.assertEqual("#" + light, tokens["light"]["category"][name.lower()])
            self.assertEqual("#" + dark, tokens["dark"]["category"][name.lower()])

    def test_native_screen_rules(self):
        for path in UI.glob("*.kt"):
            source = path.read_text(encoding="utf-8")
            self.assertNotRegex(source, r"RoundedCornerShape\(\d+(?:\.\d+)?\.dp\)", path.name)
            if path.name.startswith("Widget"):
                continue
            for value in re.findall(r"fontSize\s*=\s*([\d.]+)\.sp", source):
                self.assertGreaterEqual(float(value), 12, path.name)
            if path.stem.endswith("Screen") or path.stem in ("AppChrome", "OverviewInsights"):
                for literal in re.findall(r'"([^"\n]*)"', source):
                    self.assertNotRegex(literal, "resumed|生命周期|未闭合|候选", path.name)


if __name__ == "__main__":
    unittest.main()
