# -*- coding: utf-8 -*-
"""CF_HTML 헤더 오프셋 계산 검증 — 윈도우 없이도 돌아간다."""
import os
import re
import sys
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.dirname(HERE))

import cf_html  # noqa: E402


class CfHtmlBuildTest(unittest.TestCase):
    def test_header_fields_present(self):
        data = cf_html.build_cf_html("<p>본문</p>")
        fields = cf_html.parse_cf_html(data)
        for key in ("Version", "StartHTML", "EndHTML", "StartFragment", "EndFragment",
                    "StartSelection", "EndSelection"):
            self.assertIn(key, fields)
        self.assertIn(fields["Version"], ("0.9", "1.0"))

    def test_offsets_are_byte_positions(self):
        fragment = "<p>한글 본문입니다</p>"
        data = cf_html.build_cf_html(fragment)
        f = cf_html.parse_cf_html(data)
        start_html = int(f["StartHTML"])
        end_html = int(f["EndHTML"])
        start_frag = int(f["StartFragment"])
        end_frag = int(f["EndFragment"])

        self.assertTrue(data[start_html:start_html + 5].lower().startswith(b"<html"))
        self.assertEqual(data[start_frag:end_frag], fragment.encode("utf-8"))
        self.assertEqual(end_html, len(data))
        self.assertTrue(data[end_html - 7:end_html].lower().endswith(b"</html>"))
        self.assertLess(start_html, start_frag)
        self.assertLess(end_frag, end_html)

    def test_byte_not_char_offsets_with_korean(self):
        """한글은 UTF-8 에서 3바이트 — 글자 수로 계산하면 오프셋이 틀린다."""
        fragment = "<p>가나다라마바사</p>"
        data = cf_html.build_cf_html(fragment)
        f = cf_html.parse_cf_html(data)
        start_frag = int(f["StartFragment"])
        end_frag = int(f["EndFragment"])
        self.assertEqual(end_frag - start_frag, len(fragment.encode("utf-8")))
        self.assertNotEqual(end_frag - start_frag, len(fragment))
        self.assertEqual(cf_html.extract_fragment(data), fragment.encode("utf-8"))

    def test_offsets_fixed_width(self):
        small = cf_html.build_cf_html("x")
        big = cf_html.build_cf_html("가" * 5000)
        pat = re.compile(rb"StartFragment:(\d+)\r\n")
        self.assertEqual(len(pat.search(small).group(1)), 10)
        self.assertEqual(len(pat.search(big).group(1)), 10)

    def test_header_length_constant(self):
        a = cf_html.build_cf_html("짧음")
        b = cf_html.build_cf_html("아주 긴 본문 " * 1000)
        self.assertEqual(int(cf_html.parse_cf_html(a)["StartHTML"]),
                         int(cf_html.parse_cf_html(b)["StartHTML"]))

    def test_source_url(self):
        url = "https://blog.naver.com/ju78young?Redirect=Write"
        data = cf_html.build_cf_html("<p>본문</p>", source_url=url)
        f = cf_html.parse_cf_html(data)
        self.assertEqual(f.get("SourceURL"), url)
        self.assertEqual(cf_html.validate_cf_html(data), [])

    def test_source_url_with_percent(self):
        data = cf_html.build_cf_html("<p>본문</p>", source_url="https://ex.com/a%20b")
        self.assertEqual(cf_html.parse_cf_html(data).get("SourceURL"), "https://ex.com/a%20b")
        self.assertEqual(cf_html.validate_cf_html(data), [])

    def test_empty_fragment(self):
        data = cf_html.build_cf_html("")
        self.assertEqual(cf_html.validate_cf_html(data), [])

    def test_validate_detects_bad_offset(self):
        data = cf_html.build_cf_html("<p>본문</p>")
        f = cf_html.parse_cf_html(data)
        wrong = f["StartFragment"]
        bad = data.replace(f"StartFragment:{wrong}".encode(),
                           f"StartFragment:{int(wrong) + 3:010d}".encode(), 1)
        problems = cf_html.validate_cf_html(bad)
        self.assertTrue(any("StartFragment" in p for p in problems))

    def test_validate_detects_missing_marker(self):
        data = cf_html.build_cf_html("<p>본문</p>")
        bad = data.replace(b"<!--StartFragment-->", b"<!--StartFragmenX-->", 1)
        self.assertTrue(cf_html.validate_cf_html(bad))

    def test_nested_table_survives(self):
        from html_builder import TABLE_STYLE, TD_STYLE

        frag = (f'<table style="{TABLE_STYLE}"><tbody><tr><td style="{TD_STYLE}">가</td>'
                f"<td>나</td></tr></tbody></table>")
        data = cf_html.build_cf_html(frag)
        self.assertEqual(cf_html.extract_fragment(data), frag.encode("utf-8"))
        self.assertEqual(cf_html.validate_cf_html(data), [])


class ClipboardGuardTest(unittest.TestCase):
    def test_non_windows_without_root(self):
        if sys.platform.startswith("win"):
            self.skipTest("윈도우에서는 실제 클립보드를 쓴다")
        with self.assertRaises(cf_html.ClipboardError):
            cf_html.copy_html("<p>x</p>", "x", None)
        with self.assertRaises(cf_html.ClipboardError):
            cf_html.copy_text("제목", None)

    def test_windows_writer_refuses_off_windows(self):
        if sys.platform.startswith("win"):
            self.skipTest("윈도우 전용")
        with self.assertRaises(cf_html.ClipboardError):
            cf_html.write_windows_clipboard("<p>x</p>", "x")


if __name__ == "__main__":
    unittest.main()
