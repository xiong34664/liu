#!/usr/bin/env python3
"""Checks for tools/build_cities.py: name priority, filters, seat selection and asset samples."""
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
        # 两字地名（津市/堺市/荣市/芒市）去掉“市”会变成单字，保留原样。
        self.assertEqual("津市", bc.select_chinese_name([("zh", "津市", True, False, False, 1)]))
        self.assertEqual("芒市", bc.select_chinese_name([("zh-CN", "芒市", False, False, False, 1)]))

    def test_untagged_and_cantonese_fallbacks(self):
        entries = [("", "乌兰浩特", False, False, False, 1), ("", "王爷庙", False, False, False, 2)]
        self.assertEqual("乌兰浩特", bc.select_chinese_name(entries, None))
        self.assertEqual("固原", bc.select_chinese_name([("yue", "固原", False, False, False, 1)]))

    def test_division_name_breaks_equal_tie_and_region_names_excluded(self):
        entries = [
            ("zh", "赫山", False, False, False, 1),
            ("zh", "益阳", False, False, False, 2),
            ("zh", "益阳市", False, False, False, 3),
        ]
        # 同等条件下由所属行政区的中文名打破平局（避免选到 赫山 这类旧区名）。
        self.assertEqual("益阳", bc.select_chinese_name(entries, {"益阳"}))
        # 自治州/地区/盟/旗是全行政区名，不作为城市名；应选伊宁。
        entries = [
            ("zh", "伊犁哈萨克自治州", False, False, False, 1),
            ("zh", "伊宁", False, False, False, 2),
        ]
        self.assertEqual("伊宁", bc.select_chinese_name(entries, {"伊犁哈萨克自治州", "伊犁"}))


class FilterRulesTest(unittest.TestCase):
    def test_foreign_capitals_admin_seats_and_major_cities(self):
        self.assertTrue(bc.keep_foreign_city("FR", "PPLC", 10_000))
        self.assertTrue(bc.keep_foreign_city("FR", "PPLA", 10_000))
        self.assertTrue(bc.keep_foreign_city("AE", "PPLA", 3_000_000))
        self.assertTrue(bc.keep_foreign_city("AE", "PPL", 500_000))
        self.assertFalse(bc.keep_foreign_city("AE", "PPL", 499_999))
        self.assertFalse(bc.keep_foreign_city("AE", "PPLX", 3_000_000))
        # 中国及港澳台走 admin2 行政区划选点，不走国外规则。
        for country in ("CN", "HK", "MO", "TW"):
            self.assertFalse(bc.keep_foreign_city(country, "PPLC", 10_000_000))

    def test_division_name_matching(self):
        self.assertTrue(bc.is_name_match("Dalian", "Dalian Shi"))
        self.assertTrue(bc.is_name_match("Tongchuanshi", "Tongchuan Shi"))
        self.assertTrue(bc.is_name_match("New Taipei City", "New Taipei City"))
        self.assertTrue(bc.is_name_match("Pingtung City", "Pingtung"))
        self.assertFalse(bc.is_name_match("Nantou", "Zhongshan Prefecture"))
        self.assertFalse(bc.is_name_match("Pudong", "Shanghai Municipality"))


class BundledAssetTest(unittest.TestCase):
    REQUIRED = {
        "大连", "烟台", "青岛", "苏州", "佛山", "东莞", "无锡", "温州", "泉州",
        "厦门", "上海", "深圳", "香港", "澳门", "迪拜",
        "台北", "新北", "桃园", "台中", "台南", "高雄", "基隆", "新竹", "嘉义", "屏东",
    }
    FORBIDDEN = {"浦东", "南头", "尖沙咀", "板桥区", "桃园区", "凤山区", "风顺堂区", "望德堂区"}
    SAMPLES = [
        ("厦门", 24.4798, 118.0819, "厦门"),
        ("上海浦东", 31.23995, 121.50094, "上海"),
        ("深圳南山", 22.53557, 113.91564, "深圳"),
        ("香港", 22.30, 114.1667, "香港"),
        ("迪拜", 25.2106, 55.27787, "迪拜"),
        ("大连", 38.91222, 121.60222, "大连"),
        ("烟台", 37.47649, 121.44081, "烟台"),
        ("青岛", 36.06488, 120.38042, "青岛"),
        ("苏州", 31.30408, 120.59538, "苏州"),
        ("佛山", 23.02677, 113.13148, "佛山"),
        ("东莞", 23.01797, 113.74866, "东莞"),
        ("无锡", 31.56887, 120.28857, "无锡"),
        ("温州", 27.99942, 120.66682, "温州"),
        ("泉州", 24.91389, 118.58583, "泉州"),
        ("台北", 25.0330, 121.5654, "台北"),
        ("新北", 25.06199, 121.45703, "新北"),
        ("桃园", 24.99368, 121.29696, "桃园"),
        ("基隆", 25.13089, 121.74094, "基隆"),
        ("屏东", 22.66484, 120.48, "屏东"),
    ]

    def test_samples_resolve_to_expected_chinese_cities(self):
        asset = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "app", "src", "main", "assets", "cities15000.tsv")
        if not os.path.exists(asset):
            self.skipTest("asset not built yet")
        rows = []
        names = set()
        with open(asset, encoding="utf-8") as f:
            for line in f:
                lat, lng, name, country, admin1, pop = line.rstrip("\n").split("\t")
                self.assertRegex(name, r"[\u4e00-\u9fff]")
                rows.append((name, float(lat), float(lng), int(pop)))
                names.add(name)
        self.assertLessEqual(os.path.getsize(asset), 1_500_000)
        self.assertTrue(self.REQUIRED <= names, sorted(self.REQUIRED - names))
        self.assertFalse(self.FORBIDDEN & names, sorted(self.FORBIDDEN & names))
        for _label, lat, lng, expected in self.SAMPLES:
            self.assertEqual(expected, bc.nearest_city(rows, lat, lng))
        self.assertIsNone(bc.nearest_city(rows, 0.0, -30.0))


if __name__ == "__main__":
    unittest.main()
