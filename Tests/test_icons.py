"""Validate the checked-in launcher resources before any platform builds."""
import json
from pathlib import Path
import struct
import unittest
from xml.etree import ElementTree


ROOT = Path(__file__).resolve().parents[1]
ANDROID = ROOT / "Mobile/Android"
IOS = ROOT / "Mobile/iOS/Assets.xcassets/AppIcon.appiconset"


class IconTests(unittest.TestCase):
    def check_png(self, file, pixels, alpha):
        with file.open("rb") as image:
            header = image.read(26)
        self.assertEqual(header[:8], b"\x89PNG\r\n\x1a\n", file)
        # IHDR width, height, bit depth, colour type (RGB or RGBA).
        self.assertEqual(struct.unpack_from(">IIBB", header, 16),
                         (pixels, pixels, 8, 6 if alpha else 2), file)

    def test_ios_iphone_ipad_and_store(self):
        slots = {("iphone", pt, scale) for pt in (20, 29, 40, 60) for scale in (2, 3)}
        slots.update(("ipad", pt, scale) for pt in (20, 29, 40, 76) for scale in (1, 2))
        slots.update({("ipad", 83.5, 2), ("ios-marketing", 1024, 1)})
        catalog = json.loads((IOS / "Contents.json").read_text(encoding="utf-8"))
        names = set()
        for icon in catalog["images"]:
            width, height = icon["size"].split("x")
            self.assertEqual(width, height)
            slot = (icon["idiom"], float(width), int(icon["scale"].removesuffix("x")))
            self.assertIn(slot, slots)
            slots.remove(slot)
            names.add(icon["filename"])
            self.check_png(IOS / icon["filename"], int(slot[1] * slot[2]), alpha=False)
        self.assertFalse(slots)
        self.assertEqual(names, {file.name for file in IOS.glob("*.png")})

    def test_android_adaptive_and_legacy(self):
        ns = "{http://schemas.android.com/apk/res/android}"
        app = ElementTree.parse(ANDROID / "Properties/AndroidManifest.xml").find("application")
        self.assertEqual(app.get(ns + "icon"), "@mipmap/awalegado")
        res = ANDROID / "Resources"
        icon = ElementTree.parse(res / "mipmap-anydpi-v26/awalegado.xml").getroot()
        self.assertEqual(icon.tag, "adaptive-icon")
        self.assertEqual(icon.find("background").get(ns + "drawable"), "@color/icon_background")
        colors = ElementTree.parse(res / "values/colors.xml")
        self.assertRegex(colors.findtext("color[@name='icon_background']"), r"^#[\da-fA-F]{6}$")
        for layer in ("foreground", "monochrome"):
            self.assertEqual(icon.find(layer).get(ns + "drawable"), "@drawable/yuntu_foreground")
        for density, factor in zip(("mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi"), (1, 1.5, 2, 3, 4)):
            self.check_png(res / f"mipmap-{density}/awalegado.png", int(48 * factor), alpha=True)
            self.check_png(res / f"drawable-{density}/yuntu_foreground.png", int(108 * factor), alpha=True)

    def test_macos_standard_and_retina(self):
        for name in ("AwALegado.icns", "DmgVolume.icns"):
            data = (ROOT / "assets" / name).read_bytes()
            self.assertEqual(struct.unpack_from(">4sI", data), (b"icns", len(data)))
            chunks = set()
            offset = 8
            while offset < len(data):
                tag, length = struct.unpack_from(">4sI", data, offset)
                self.assertGreater(length, 8)
                chunks.add(tag)
                offset += length
            self.assertEqual(offset, len(data))
            # 16 and 32 pt may be encoded as ARGB or PNG by iconutil.
            self.assertTrue(chunks & {b"ic04", b"icp4"})
            self.assertTrue(chunks & {b"ic05", b"icp5"})
            self.assertTrue({b"ic07", b"ic08", b"ic09", b"ic11", b"ic12", b"ic13", b"ic14", b"ic10"} <= chunks, name)
