# -*- coding: utf-8 -*-
import os
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
sys.path.insert(0, ROOT)
sys.path.insert(0, HERE)

import fixtures  # noqa: E402
from docx_reader import (KIND_HEADING, KIND_LIST, KIND_P, KIND_TABLE,  # noqa: E402
                         DocxError, clean_title, count_chars, read_docx)


class CleanTitleTest(unittest.TestCase):
    def test_hash_prefix(self):
        self.assertEqual(clean_title("## 정관 아침 풍경"), "정관 아침 풍경")
        self.assertEqual(clean_title("#제목입니다"), "제목입니다")
        self.assertEqual(clean_title("###   띄어쓰기"), "띄어쓰기")

    def test_title_prefix(self):
        self.assertEqual(clean_title("제목: 12월 정리"), "12월 정리")
        self.assertEqual(clean_title("제 목 : 12월 정리"), "12월 정리")
        self.assertEqual(clean_title("[제목] 12월 정리"), "12월 정리")
        self.assertEqual(clean_title("【제목】12월 정리"), "12월 정리")
        self.assertEqual(clean_title("제목 - 12월 정리"), "12월 정리")

    def test_quotes_and_first_line(self):
        self.assertEqual(clean_title('"따옴표 제목"'), "따옴표 제목")
        self.assertEqual(clean_title("첫 줄 제목\n둘째 줄은 버린다"), "첫 줄 제목")

    def test_empty(self):
        self.assertEqual(clean_title(""), "")
        self.assertEqual(clean_title(None), "")


class CountCharsTest(unittest.TestCase):
    def test_spaces_not_counted(self):
        self.assertEqual(count_chars("가 나 다"), 3)
        self.assertEqual(count_chars("가\n나\t다"), 3)
        self.assertEqual(count_chars(""), 0)


class ReadDocxTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.dir = self.tmp.name

    def tearDown(self):
        self.tmp.cleanup()

    def path(self, name):
        return os.path.join(self.dir, name)

    def test_full_document(self):
        doc = read_docx(fixtures.make_full_docx(self.path("full.docx")))
        self.assertEqual(doc.title, "2026년 12월 넷째 주 뉴스 정리")
        self.assertEqual(doc.table_count, 1)
        self.assertEqual(doc.list_count, 5)
        self.assertEqual(doc.heading_count, 1)
        self.assertGreater(doc.char_count, 50)
        self.assertEqual(doc.source_name, "full.docx")

        kinds = [b.kind for b in doc.blocks if b.kind != KIND_P or b.plain_text().strip()]
        self.assertEqual(kinds[0], KIND_HEADING)
        self.assertIn(KIND_TABLE, kinds)
        self.assertEqual(kinds.count(KIND_LIST), 5)

        # 제목 문단은 본문에서 빠져 있어야 한다
        self.assertNotIn("제목: 2026년", doc.body_text())

    def test_table_cells_and_colspan(self):
        doc = read_docx(fixtures.make_full_docx(self.path("full2.docx")))
        table = [b for b in doc.blocks if b.kind == KIND_TABLE][0]
        self.assertEqual(len(table.rows), 3)
        self.assertEqual(table.rows[0][0].plain_text(), "구분")
        self.assertTrue(table.rows[0][0].header, "첫 줄이 모두 굵으면 머리줄로 본다")
        self.assertEqual(table.rows[1][0].colspan, 2)
        self.assertEqual(table.rows[1][0].plain_text(), "스튜디오 점검")
        self.assertEqual(table.rows[2][1].plain_text(), "18:40")

    def test_bold_italic_spans(self):
        doc = read_docx(fixtures.make_full_docx(self.path("full3.docx")))
        para = [b for b in doc.blocks
                if b.kind == KIND_P and "송출 시간이" in b.plain_text()][0]
        bold = [s.text for s in para.spans if s.bold]
        italic = [s.text for s in para.spans if s.italic]
        self.assertIn("중요: ", bold)
        self.assertIn("오후 6시 40분", italic)

    def test_title_style(self):
        doc = read_docx(fixtures.make_title_style_docx(self.path("style.docx")))
        self.assertEqual(doc.title, "스타일로 정한 제목")
        self.assertNotIn("스타일로 정한 제목", doc.body_text())
        self.assertEqual(doc.paragraph_count, 2)

    def test_hash_title(self):
        doc = read_docx(fixtures.make_hash_title_docx(self.path("hash.docx")))
        self.assertEqual(doc.title, "정관 아침 풍경")

    def test_long_first_paragraph_is_not_title(self):
        doc = read_docx(fixtures.make_long_first_docx(self.path("long.docx")))
        self.assertEqual(doc.title, "속성에서 정한 제목")
        self.assertIn("아주 긴 첫 문단", doc.body_text())

    def test_table_only(self):
        doc = read_docx(fixtures.make_table_only_docx(self.path("table.docx")))
        self.assertEqual(doc.title, "")
        self.assertEqual(doc.table_count, 1)
        self.assertEqual(doc.blocks[0].kind, KIND_TABLE)

    def test_title_only(self):
        doc = read_docx(fixtures.make_empty_docx(self.path("only.docx")))
        self.assertEqual(doc.title, "제목만 있는 문서")
        self.assertEqual(doc.blocks, [])
        self.assertTrue(any("비어" in w for w in doc.warnings))

    def test_broken_file(self):
        with self.assertRaises(DocxError):
            read_docx(fixtures.make_broken_docx(self.path("broken.docx")))

    def test_missing_file(self):
        with self.assertRaises(DocxError):
            read_docx(self.path("없는파일.docx"))

    def test_old_doc_extension(self):
        p = self.path("old.doc")
        with open(p, "wb") as fh:
            fh.write(b"whatever")
        with self.assertRaises(DocxError) as ctx:
            read_docx(p)
        self.assertIn(".docx", str(ctx.exception))

    def test_numbers_are_ordered_lists(self):
        doc = read_docx(fixtures.make_full_docx(self.path("full4.docx")))
        lists = [b for b in doc.blocks if b.kind == KIND_LIST]
        self.assertEqual(len(lists), 5)
        ordered = [b.ordered for b in lists]
        self.assertEqual(ordered.count(True), 2, "번호 목록 2개")
        self.assertEqual(ordered.count(False), 3, "불릿 3개")


if __name__ == "__main__":
    unittest.main()
