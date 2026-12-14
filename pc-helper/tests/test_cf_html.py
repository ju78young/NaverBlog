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


class _FakeCtypes:
    def __init__(self):
        self.moved = []

    def memmove(self, dst, src, n):
        self.moved.append((dst, bytes(src)[:n]))

    def memset(self, dst, val, n):
        pass


class _FakeKernel:
    def __init__(self):
        self.allocated = []
        self.freed = []

    def GlobalAlloc(self, flags, size):
        h = 1000 + len(self.allocated)
        self.allocated.append((h, size))
        return h

    def GlobalLock(self, h):
        return 5000 + h

    def GlobalUnlock(self, h):
        return 1

    def GlobalFree(self, h):
        self.freed.append(h)
        return 0


class _FakeUser:
    def __init__(self, fail_fmt=None):
        self.set = []
        self.emptied = 0
        self.closed = 0
        self.fail_fmt = fail_fmt

    def EmptyClipboard(self):
        self.emptied += 1
        return 1

    def SetClipboardData(self, fmt, handle):
        if self.fail_fmt == fmt:
            return 0
        self.set.append((fmt, handle))
        return handle

    def CloseClipboard(self):
        self.closed += 1
        return 1


class ClipboardWriteOrderTest(unittest.TestCase):
    """윈도우 없이 클립보드에 넣는 순서·실패 처리를 확인한다."""

    def test_html_then_text(self):
        ct, user, kern = _FakeCtypes(), _FakeUser(), _FakeKernel()
        payloads = [(49161, cf_html.build_cf_html("<p>본문</p>")),
                    (cf_html.CF_UNICODETEXT, "본문".encode("utf-16-le") + b"\x00\x00")]
        cf_html._put_formats(ct, user, kern, payloads)
        self.assertEqual(user.emptied, 1)
        self.assertEqual([f for f, _ in user.set], [49161, cf_html.CF_UNICODETEXT])
        self.assertEqual(len(ct.moved), 2)
        # 넣은 바이트가 그대로 memmove 로 넘어갔는지
        self.assertEqual(ct.moved[0][1], payloads[0][1])

    def test_failure_frees_handle(self):
        ct, user, kern = _FakeCtypes(), _FakeUser(fail_fmt=cf_html.CF_UNICODETEXT), _FakeKernel()
        payloads = [(49161, b"<html>"), (cf_html.CF_UNICODETEXT, b"\x00\x00")]
        with self.assertRaises(cf_html.ClipboardError):
            cf_html._put_formats(ct, user, kern, payloads)
        self.assertEqual(kern.freed, [1001], "실패한 핸들은 메모리를 돌려줘야 한다")

    def test_open_clipboard_retries_then_gives_up(self):
        class Busy:
            def __init__(self):
                self.calls = 0

            def OpenClipboard(self, hwnd):
                self.calls += 1
                return 0

        busy = Busy()
        old = cf_html.OPEN_RETRY_SLEEP
        cf_html.OPEN_RETRY_SLEEP = 0
        try:
            self.assertFalse(cf_html._open_clipboard(busy))
        finally:
            cf_html.OPEN_RETRY_SLEEP = old
        self.assertEqual(busy.calls, cf_html.OPEN_RETRIES)

    def test_open_clipboard_succeeds(self):
        class Ok:
            def OpenClipboard(self, hwnd):
                return 1

        self.assertTrue(cf_html._open_clipboard(Ok()))
