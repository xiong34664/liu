#!/usr/bin/env python3
"""Checks for tools/build_cities.py: Chinese name priority rules, filters and sample asset."""
import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import build_cities as bc


class ChineseNameSelectionTest(unittest.TestCase):
    def test_hans_preferred_over_hant_and_zh(self):
        entries = [
            ("zh-Hant", "香港", True, False, False, 1),
            ("zh", "香港", True, False, False, 2),
            ("zh-Hans", "香港", False, False, False, 3),
        ]
        self.assertEqual("香港", bc.select_chinese_name(entries))

    def test_language_tier_before_preferred(self):
        entries = [
            ("zh", "旧称", True, False, False, 1),
            ("zh-Hans", "新称", False, False, False, 2),
        ]
        self.assertEqual("新称", bc.select_chinese_name(entries))

    def test_preferred_wins_within_language(self):
        entries = [
            ("zh-Hans", "普通名", False, False, False, 1),
            ("zh-Hans", "简称", False, True, False, 2),
            ("zh-Hans", "首选名", True, False, False, 3),
        ]
        self.assertEqual("首选名", bc.select_chinese_name(entries))

    def test_short_before_plain(self):
        entries = [
            ("zh-Hans", "普通名", False, False, False, 1),
            ("zh-Hans", "简称", False, True, False, 2),
        ]
        self.assertEqual("简称", bc.select_chinese_name(entries))

    def test_historic_and_non_chinese_ignored(self):
        entries = [
            ("zh-Hans", "北平", True, False, True, 1),
            ("zh-Hans", "Beijing", True, False, False, 2),
            ("zh-Hans", "北京", False, False, False, 3),
        ]
        self.assertEqual("北京", bc.select_chinese_name(entries))

    def test_no_chinese_name_returns_none(self):
        self.assertIsNone(bc.select_chinese_name([]))
        self.assertIsNone(bc.select_chinese_name([("en", "Paris", True, False, False, 1)]))
        self.assertIsNone(bc.select_chinese_name([("zh-Hans", "Paris", True, False, False, 1)]))

    def test_alias_fixes_dubai(self):
        self.assertEqual("迪拜", bc.select_chinese_name([("zh-Hans", "杜拜", True, False, False, 1)]))

    def test_traditional_converted_and_suffix_normalized(self):
        self.assertEqual("纽约", bc.select_chinese_name([("zh", "紐約市", False, False, False, 1)]))
        self.assertEqual("厦门", bc.select_chinese_name([("zh-CN", "厦门市", False, False, False, 1)]))
        self.assertEqual("首尔", bc.select_chinese_name([("zh", "首尔特别市", True, False, False, 1)]))
        # 两字地名（津市/堺市/荣市）去掉“市”会变成单字，保留原样。
        self.assertEqual("津市", bc.select_chinese_name([("zh", "津市", True, False, False, 1)]))


class FilterRulesTest(unittest.TestCase):
    def test_china_keeps_prefecture_level_only(self):
        self.assertTrue(bc.keep_city("CN", "PPLC", 20_000_000))
        self.assertTrue(bc.keep_city("CN", "PPLA", 10_000_000))
        self.assertTrue(bc.keep_city("CN", "PPLA2", 1_000_000))
        self.assertFalse(bc.keep_city("CN", "PPL", 5_000_000))
        self.assertFalse(bc.keep_city("CN", "PPLA3", 5_000_000))
        self.assertFalse(bc.keep_city("CN", "PPLA4", 5_000_000))
        self.assertFalse(bc.keep_city("CN", "PPLX", 5_000_000))

    def test_hk_mo_keep_capital_only(self):
        self.assertTrue(bc.keep_city("HK", "PPLC", 7_000_000))
        self.assertFalse(bc.keep_city("HK", "PPLA", 400_000))
        self.assertTrue(bc.keep_city("MO", "PPLC", 600_000))
        self.assertFalse(bc.keep_city("MO", "PPLA2", 50_000))

    def test_foreign_capitals_admin_seats_and_major_cities(self):
        self.assertTrue(bc.keep_city("FR", "PPLC", 10_000))
        self.assertTrue(bc.keep_city("FR", "PPLA", 10_000))
        self.assertTrue(bc.keep_city("AE", "PPLA", 3_000_000))
        self.assertTrue(bc.keep_city("AE", "PPL", 500_000))
        self.assertFalse(bc.keep_city("AE", "PPL", 499_999))
        self.assertFalse(bc.keep_city("AE", "PPLX", 3_000_000))


class BundledAssetTest(unittest.TestCase):
    def test_samples_resolve_to_expected_chinese_cities(self):
        asset = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "app", "src", "main", "assets", "cities15000.tsv")
        if not os.path.exists(asset):
            self.skipTest("asset not built yet")
        rows = []
        with open(asset, encoding="utf-8") as f:
            for line in f:
                lat, lng, name, country, admin1, pop = line.rstrip("\n").split("\t")
                self.assertRegex(name, r"[\u4e00-\u9fff]")
                rows.append((name, float(lat), float(lng), int(pop)))
        self.assertLessEqual(os.path.getsize(asset), 1_500_000)
        self.assertNotIn("浦东", {r[0] for r in rows})
        self.assertNotIn("南头", {r[0] for r in rows})
        self.assertNotIn("尖沙咀", {r[0] for r in rows})
        self.assertEqual("厦门", bc.nearest_city(rows, 24.4798, 118.0819))
        self.assertEqual("上海", bc.nearest_city(rows, 31.23995, 121.50094))
        self.assertEqual("深圳", bc.nearest_city(rows, 22.53557, 113.91564))
        self.assertEqual("香港", bc.nearest_city(rows, 22.30, 114.1667))
        self.assertEqual("迪拜", bc.nearest_city(rows, 25.2106, 55.27787))
        self.assertIsNone(bc.nearest_city(rows, 0.0, -30.0))


if __name__ == "__main__":
    unittest.main()
