# -*- coding: utf-8 -*-
import os
import re
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
sys.path.insert(0, ROOT)
sys.path.insert(0, HERE)

import docx_reader  # noqa: E402
import fixtures  # noqa: E402
import html_builder  # noqa: E402


class HtmlBuilderTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.TemporaryDirectory()
        path = fixtures.make_full_docx(os.path.join(cls.tmp.name, "full.docx"))
        cls.doc = docx_reader.read_docx(path)
        cls.html = html_builder.build_html(cls.doc)
        cls.plain = html_builder.build_plain_text(cls.doc)

    @classmethod
    def tearDownClass(cls):
        cls.tmp.cleanup()

    def test_table_markup(self):
        self.assertIn("<table", self.html)
        self.assertIn('border="1"', self.html)
        self.assertIn("border-collapse:collapse", self.html)
        self.assertIn("<tbody>", self.html)
        self.assertIn("</table>", self.html)
        self.assertIn('colspan="2"', self.html, "가로 병합이 살아 있어야 한다")
        self.assertIn("<th", self.html, "굵은 첫 줄은 머리칸으로")

    def test_table_cell_text(self):
        self.assertIn("스튜디오 점검", self.html)
        self.assertIn("18:40", self.html)

    def test_inline_formatting(self):
        self.assertIn("<strong>", self.html)
        self.assertIn("<em>", self.html)
        self.assertIn("중요: ", self.html)

    def test_lists(self):
        self.assertIn("<ul", self.html)
        self.assertIn("<ol", self.html)
        self.assertEqual(len(re.findall(r"<ul[ >]", self.html)), 1, "불릿은 한 덩어리")
        self.assertEqual(len(re.findall(r"<ol[ >]", self.html)), 1, "번호 목록은 한 덩어리")
        self.assertEqual(self.html.count("<li"), 5)

    def test_heading(self):
        self.assertIn("<h1", self.html)
        self.assertIn("이번 주 주요 소식", self.html)

    def test_no_classes_or_scripts(self):
        self.assertNotIn("class=", self.html)
        self.assertNotIn("<script", self.html)
        self.assertNotIn("<style", self.html)

    def test_plain_text(self):
        self.assertIn(" | ", self.plain, "표는 칸을 | 로 이어 글자만 남긴다")
        self.assertIn("- 큐시트 마감", self.plain)
        self.assertIn("1. 첫째 항목", self.plain)
        self.assertNotIn("<", self.plain)

    def test_preview_is_short(self):
        preview = html_builder.preview_text(self.doc, limit=600)
        self.assertLess(len(preview), 900)
        self.assertIn("[표 3줄", preview)


class HtmlEdgeTest(unittest.TestCase):
    def test_escaping(self):
        from docx_reader import Block, Doc, KIND_P, Span

        doc = Doc(blocks=[Block(kind=KIND_P, spans=[Span(text="<b>태그</b> & \"따옴표\"")])])
        html = html_builder.build_html(doc)
        self.assertIn("&lt;b&gt;태그&lt;/b&gt;", html)
        self.assertIn("&amp;", html)
        self.assertNotIn("<b>태그</b>", html)

    def test_multi_space_kept(self):
        from docx_reader import Block, Doc, KIND_P, Span

        doc = Doc(blocks=[Block(kind=KIND_P, spans=[Span(text="가     나")])])
        html = html_builder.build_html(doc)
        self.assertIn("&nbsp;", html)

    def test_blank_lines_collapse(self):
        from docx_reader import Block, Doc, KIND_P, Span

        doc = Doc(blocks=[Block(kind=KIND_P, spans=[]),
                          Block(kind=KIND_P, spans=[]),
                          Block(kind=KIND_P, spans=[Span("본문")]),
                          Block(kind=KIND_P, spans=[]),
                          Block(kind=KIND_P, spans=[])])
        html = html_builder.build_html(doc)
        self.assertEqual(html.count("&nbsp;"), 0, "앞뒤 빈 문단은 없앤다")
        self.assertTrue(html.startswith("<p"))
        self.assertNotIn("&nbsp;", html)

    def test_underline_span(self):
        from docx_reader import Block, Doc, KIND_P, Span

        doc = Doc(blocks=[Block(kind=KIND_P, spans=[Span(text="밑줄", underline=True)])])
        self.assertIn("<u>밑줄</u>", html_builder.build_html(doc))


if __name__ == "__main__":
    unittest.main()
