# -*- coding: utf-8 -*-
"""단위 테스트용 .docx 만들기 (python-docx)."""
from __future__ import annotations

from docx import Document
from docx.enum.text import WD_ALIGN_PARAGRAPH
from docx.shared import Pt


def _p(doc, text="", style=None, bold=False, italic=False):
    p = doc.add_paragraph(style=style)
    if text:
        r = p.add_run(text)
        r.bold = bold
        r.italic = italic
    return p


def make_full_docx(path):
    """제목(앞에 '제목:')·빈 줄·머리글·서식 문단·불릿·번호·표(병합) 가 모두 든 문서."""
    doc = Document()
    doc.core_properties.title = ""

    p = doc.add_paragraph()
    r = p.add_run("제목: 2026년 12월 넷째 주 뉴스 정리")
    r.bold = True
    r.font.size = Pt(16)

    _p(doc, "")

    doc.add_heading("이번 주 주요 소식", level=1)

    p = doc.add_paragraph()
    p.add_run("중요: ").bold = True
    p.add_run("송출 시간이 ")
    p.add_run("오후 6시 40분").italic = True
    p.add_run("으로 변경되었습니다. 협조 부탁드립니다.")

    for item in ("큐시트 마감", "영상 자료 확인", "자막 검수"):
        doc.add_paragraph(item, style="List Bullet")
    for item in ("첫째 항목", "둘째 항목"):
        doc.add_paragraph(item, style="List Number")

    table = doc.add_table(rows=3, cols=3)
    table.style = "Table Grid"
    headers = ("구분", "시간", "담당")
    for i, h in enumerate(headers):
        cell = table.cell(0, i)
        cell.text = ""
        run = cell.paragraphs[0].add_run(h)
        run.bold = True
    table.cell(1, 0).merge(table.cell(1, 1))  # 가로 병합
    table.cell(1, 0).text = "스튜디오 점검"
    table.cell(1, 2).text = "김PD"
    table.cell(2, 0).text = "본방송"
    table.cell(2, 1).text = "18:40"
    table.cell(2, 2).text = "이TD"

    long_text = "이 문서는 PC용 블로그 복사기의 동작을 확인하기 위해 만든 시험 문서입니다. " * 3
    p = doc.add_paragraph(long_text)
    p.alignment = WD_ALIGN_PARAGRAPH.LEFT
    doc.save(path)
    return path


def make_title_style_docx(path):
    doc = Document()
    p = doc.add_paragraph("스타일로 정한 제목", style="Title")
    doc.add_paragraph("본문 첫 문단입니다.")
    doc.add_paragraph("본문 둘째 문단입니다.")
    doc.save(path)
    return path


def make_hash_title_docx(path):
    doc = Document()
    doc.add_paragraph("## 정관 아침 풍경")
    doc.add_paragraph("창밖이 하얗다." * 5)
    doc.save(path)
    return path


def make_long_first_docx(path):
    doc = Document()
    doc.core_properties.title = "속성에서 정한 제목"
    doc.add_paragraph("아주 긴 첫 문단입니다. " * 10)  # 80자 초과 → 제목으로 쓰지 않는다
    doc.add_paragraph("두 번째 문단입니다.")
    doc.save(path)
    return path


def make_table_only_docx(path):
    doc = Document()
    table = doc.add_table(rows=2, cols=2)
    table.style = "Table Grid"
    table.cell(0, 0).text = "가"
    table.cell(0, 1).text = "나"
    table.cell(1, 0).text = "다"
    table.cell(1, 1).text = "라"
    doc.save(path)
    return path


def make_empty_docx(path):
    doc = Document()
    doc.add_paragraph("제목만 있는 문서")
    doc.save(path)
    return path


def make_broken_docx(path):
    with open(path, "wb") as fh:
        fh.write(b"this is not a zip file at all")
    return path
