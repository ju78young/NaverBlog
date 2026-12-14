# -*- coding: utf-8 -*-
""".docx 읽기 — 제목·본문(문단/제목/목록/표)·사진 수를 문서 순서대로 뽑는다.

폰 앱(NaverBlogPoster)의 DocxParser 와 같은 규칙을 따른다.
- 제목: 스타일 Title/제목 → 제목1 → 첫 문단(80자 이하) 순서로 고르고, 고른 문단은 본문에서 뺀다.
- 제목 앞의 '#'·'제목:'·따옴표는 떼어 낸다.
- 표는 행/칸 순서를 그대로, 칸 병합(colspan)도 살린다.
"""
from __future__ import annotations

import os
import re
import zipfile
from dataclasses import dataclass, field
from typing import Iterable

KIND_P = "p"
KIND_HEADING = "heading"
KIND_LIST = "list"
KIND_TABLE = "table"
KIND_IMAGE = "image"


class DocxError(Exception):
    """사용자에게 그대로 보여 줄 수 있는 .docx 읽기 오류."""


@dataclass
class Span:
    text: str
    bold: bool = False
    italic: bool = False
    underline: bool = False


@dataclass
class Cell:
    spans: list[Span] = field(default_factory=list)
    lines: list[list[Span]] = field(default_factory=list)  # 문단별 서식 (여러 줄 칸)
    colspan: int = 1
    header: bool = False

    def plain_text(self) -> str:
        if self.lines:
            return "\n".join(_spans_text(line) for line in self.lines)
        return _spans_text(self.spans)


@dataclass
class Block:
    kind: str
    spans: list[Span] = field(default_factory=list)
    style: str | None = None
    level: int = 0          # 제목 단계 1~3
    list_level: int = 0     # 목록 단계 (0부터)
    ordered: bool = False   # 번호 목록
    rows: list[list[Cell]] = field(default_factory=list)

    def plain_text(self) -> str:
        if self.kind == KIND_TABLE:
            out = []
            for row in self.rows:
                out.append(" | ".join(c.plain_text().replace("\n", " ") for c in row))
            return "\n".join(out)
        return _spans_text(self.spans)


@dataclass
class Doc:
    source_name: str = ""
    title: str = ""
    blocks: list[Block] = field(default_factory=list)
    image_count: int = 0
    paragraph_count: int = 0
    list_count: int = 0
    table_count: int = 0
    heading_count: int = 0
    char_count: int = 0
    warnings: list[str] = field(default_factory=list)

    def body_text(self) -> str:
        lines = []
        for b in self.blocks:
            if b.kind == KIND_IMAGE:
                continue
            t = b.plain_text()
            if b.kind == KIND_LIST:
                t = ("1. " if b.ordered else "- ") + t
            lines.append(t)
        return "\n".join(lines)

    def summary(self) -> str:
        parts = [f"문단 {self.paragraph_count:,}"]
        if self.table_count:
            parts.append(f"표 {self.table_count}")
        if self.list_count:
            parts.append(f"목록 {self.list_count}")
        if self.image_count:
            parts.append(f"사진 {self.image_count}")
        parts.append(f"{self.char_count:,}자")
        return " · ".join(parts)


def _spans_text(spans: Iterable[Span]) -> str:
    return "".join(s.text for s in spans)


# ----------------------------------------------------------------- 제목

def clean_title(raw: str | None) -> str:
    """'# ', '제목:', 따옴표를 떼고 첫 줄만 남긴다."""
    if not raw:
        return ""
    t = raw.replace("\u00a0", " ").strip()
    nl = t.find("\n")
    if nl > 0:
        t = t[:nl].strip()
    # 앞의 #, ##, ### … (마크다운 제목 표시)
    t = re.sub(r"^#{1,6}\s*", "", t).strip()
    # '제목:' '제 목 :' '[제목]' '【제목】' '(제목)' 등
    prev = None
    while prev != t:
        prev = t
        t = re.sub(r"^[\[【(（]?\s*제\s*목\s*[\])】）]?\s*[:：\-–—]\s*", "", t)
        t = re.sub(r"^[\[【(（]\s*제\s*목\s*[\])】）]\s*", "", t)
        t = t.strip()
    if len(t) > 1:
        a, z = t[0], t[-1]
        if a in "\"'“‘" and z in "\"'”’":
            t = t[1:-1].strip()
    if len(t) > 200:
        t = t[:200].rstrip()
    return t


def _heading_level(style_name: str | None) -> int:
    if not style_name:
        return 0
    s = style_name.strip().lower()
    if s.startswith("heading") or s.startswith("제목 ") or re.match(r"^제목\s*\d", s):
        num = re.sub(r"[^0-9]", "", s)
        if not num:
            return 1
        try:
            return max(1, min(3, int(num)))
        except ValueError:
            return 1
    return 0


def _is_title_style(style_name: str | None) -> bool:
    if not style_name:
        return False
    s = style_name.strip().lower()
    return s == "title" or s.replace("  ", " ") == "제목" or s == "subtitle" or s == "부제목"


def pick_title_index(blocks: list[Block]) -> int:
    for i, b in enumerate(blocks):
        if b.kind == KIND_P and _is_title_style(b.style):
            if b.plain_text().strip():
                return i
    # 문서 맨 앞의 '제목:' 처럼 이름표를 단 문단은 제목으로 본다
    seen = 0
    for i, b in enumerate(blocks):
        if b.kind == KIND_IMAGE:
            continue
        if b.kind == KIND_P:
            text = b.plain_text().strip()
            if not text:
                continue
            if re.match(r"^[\[【(（]?\s*제\s*목\s*[\]】）]?\s*[:：\-–—]", text):
                return i
            seen += 1
            if seen >= 2:
                break
    for i, b in enumerate(blocks):
        if b.kind == KIND_HEADING and b.level == 1 and b.plain_text().strip():
            return i
    for i, b in enumerate(blocks):
        if b.kind == KIND_IMAGE:
            continue
        if b.kind in (KIND_P, KIND_HEADING):
            t = b.plain_text().strip()
            if not t:
                continue
            if len(t) > 80 or "\n" in t:
                return -1
            return i
        return -1
    return -1


# ----------------------------------------------------------------- 읽기

def read_docx(path: str) -> Doc:
    name = os.path.basename(path)
    if not os.path.exists(path):
        raise DocxError(f"파일을 찾을 수 없습니다.\n{path}")
    if name.lower().endswith(".doc"):
        raise DocxError(
            "예전 워드(.doc) 파일은 열 수 없습니다.\n"
            "워드에서 [다른 이름으로 저장] → 파일 형식 '.docx'로 저장한 뒤 다시 열어 주세요."
        )
    if not zipfile.is_zipfile(path):
        raise DocxError(
            "이 파일은 .docx 형식이 아닙니다.\n"
            "워드 문서(.docx)인지 확인해 주세요."
        )

    try:
        from docx import Document  # python-docx
    except Exception as exc:  # pragma: no cover - 번들 환경 문제
        raise DocxError(f"문서를 읽는 부품을 불러오지 못했습니다.\n{exc}") from exc

    try:
        document = Document(path)
    except Exception as exc:
        raise DocxError(
            "문서를 열지 못했습니다. 파일이 손상되었거나 암호가 걸려 있을 수 있습니다.\n"
            f"({exc})"
        ) from exc

    doc = Doc(source_name=name)

    numbering = _parse_numbering(document)
    body_blocks = _collect_blocks(document, numbering)
    doc.image_count = _count_images(document)

    if not body_blocks:
        raise DocxError("문서 본문에서 내용을 찾지 못했습니다.")

    title_idx = pick_title_index(body_blocks)
    if title_idx >= 0:
        picked = body_blocks[title_idx]
        doc.title = clean_title(picked.plain_text())
        if doc.title:
            body_blocks = body_blocks[:title_idx] + body_blocks[title_idx + 1:]
            doc.warnings.append(f"문서 첫 부분에서 제목을 뽑았습니다: {doc.title}")
    if not doc.title:
        core = _core_title(document)
        if core:
            doc.title = clean_title(core)
            doc.warnings.append("문서 속성의 제목을 사용했습니다.")

    # 목록 항목이 이어지면 하나로 묶어 준다 (HTML <ul>/<ol> 묶음용 표시는 html_builder 담당)
    for b in body_blocks:
        doc.blocks.append(b)
        if b.kind == KIND_P:
            doc.paragraph_count += 1
        elif b.kind == KIND_HEADING:
            doc.heading_count += 1
            doc.paragraph_count += 1
        elif b.kind == KIND_LIST:
            doc.list_count += 1
            doc.paragraph_count += 1
        elif b.kind == KIND_TABLE:
            doc.table_count += 1

    doc.char_count = count_chars(doc.body_text())
    if not doc.blocks:
        doc.warnings.append("본문이 비어 있습니다. 제목만 복사할 수 있습니다.")
    return doc


def count_chars(text: str) -> int:
    """공백을 뺀 글자 수 (블로그 편집기 글자 수와 같은 기준)."""
    return len(re.sub(r"\s", "", text or ""))


def _core_title(document) -> str:
    try:
        cp = document.core_properties
        return (cp.title or "").strip()
    except Exception:
        return ""


def _count_images(document) -> int:
    try:
        body = document.element.body
        n = len(body.findall(".//" + _qn("w:drawing")))
        n += len(body.findall(".//" + _qn("w:pict")))
        return n
    except Exception:
        return 0


def _qn(tag: str):
    from docx.oxml.ns import qn

    return qn(tag)


def _parse_numbering(document) -> dict:
    """numId → {ilvl: ordered?} — 번호 목록/불릿 목록 구분용."""
    table: dict[str, dict[int, bool]] = {}
    try:
        part = document.part.numbering_part
        root = part.element
    except Exception:
        return table

    abstract: dict[str, dict[int, bool]] = {}
    for an in root.findall(_qn("w:abstractNum")):
        aid = an.get(_qn("w:abstractNumId"))
        levels: dict[int, bool] = {}
        for lvl in an.findall(_qn("w:lvl")):
            ilvl = int(lvl.get(_qn("w:ilvl")) or 0)
            fmt_el = lvl.find(_qn("w:numFmt"))
            fmt = (fmt_el.get(_qn("w:val")) if fmt_el is not None else "") or ""
            levels[ilvl] = fmt.lower() not in ("bullet", "none", "")
        abstract[str(aid)] = levels

    for num in root.findall(_qn("w:num")):
        nid = num.get(_qn("w:numId"))
        ref = num.find(_qn("w:abstractNumId"))
        if ref is None:
            continue
        aid = str(ref.get(_qn("w:val")))
        table[str(nid)] = abstract.get(aid, {})
    return table


def _collect_blocks(document, numbering: dict) -> list[Block]:
    from docx.table import Table
    from docx.text.paragraph import Paragraph

    blocks: list[Block] = []
    for child in document.element.body.iterchildren():
        tag = child.tag
        if tag == _qn("w:p"):
            blocks.extend(_paragraph_blocks(Paragraph(child, document), numbering))
        elif tag == _qn("w:tbl"):
            blocks.append(_table_block(Table(child, document)))
        # w:sectPr 등은 건너뛴다
    return blocks


def _paragraph_blocks(paragraph, numbering: dict) -> list[Block]:
    text = paragraph.text or ""
    if not text.strip() and _paragraph_has_image(paragraph):
        return [Block(kind=KIND_IMAGE)]

    spans = _paragraph_spans(paragraph)
    if not text.strip():
        # 빈 문단도 문단 간격으로 살린다 (연속 빈 줄은 html_builder 가 하나로 줄임)
        return [Block(kind=KIND_P, spans=[], style=_style_name(paragraph))]

    style = _style_name(paragraph)
    level = _heading_level(style)
    ordered, list_level, is_list = _list_info(paragraph, numbering, style)

    if is_list:
        return [Block(kind=KIND_LIST, spans=spans, style=style,
                      ordered=ordered, list_level=list_level)]
    if level:
        return [Block(kind=KIND_HEADING, spans=spans, style=style, level=level)]
    return [Block(kind=KIND_P, spans=spans, style=style)]


def _style_name(paragraph) -> str | None:
    try:
        if paragraph.style is not None and paragraph.style.name:
            return paragraph.style.name
    except Exception:
        pass
    return None


def _paragraph_has_image(paragraph) -> bool:
    p = paragraph._p
    return bool(p.findall(".//" + _qn("w:drawing")) or p.findall(".//" + _qn("w:pict")))


def _list_info(paragraph, numbering: dict, style: str | None):
    p = paragraph._p
    pPr = p.pPr
    if pPr is not None and pPr.numPr is not None:
        numPr = pPr.numPr
        nid = None
        ilvl = 0
        if numPr.numId is not None:
            nid = str(numPr.numId.val)
        if numPr.ilvl is not None:
            ilvl = int(numPr.ilvl.val)
        ordered = numbering.get(nid, {}).get(ilvl, True) if nid else True
        return ordered, ilvl, True

    s = (style or "").lower()
    if "list" in s or "목록" in s:
        ordered = ("number" in s) or ("번호" in s) or ("숫자" in s)
        return ordered, 0, True
    return False, 0, False


def _paragraph_spans(paragraph) -> list[Span]:
    from docx.text.run import Run

    spans: list[Span] = []
    base_bold = False
    try:
        base_bold = bool(paragraph.style.font.bold) if paragraph.style is not None else False
    except Exception:
        base_bold = False

    def add_run(r_el):
        try:
            run = Run(r_el, paragraph)
        except Exception:
            return
        t = run.text or ""
        if not t:
            return
        bold = run.bold if run.bold is not None else base_bold
        italic = bool(run.italic)
        underline = bool(run.underline)
        if spans and spans[-1].bold == bool(bold) and spans[-1].italic == italic \
                and spans[-1].underline == underline:
            spans[-1].text += t
        else:
            spans.append(Span(text=t, bold=bool(bold), italic=italic, underline=underline))

    for child in paragraph._p.iterchildren():
        tag = child.tag
        if tag == _qn("w:r"):
            add_run(child)
        elif tag == _qn("w:hyperlink"):
            for r in child.findall(_qn("w:r")):
                add_run(r)
        elif tag in (_qn("w:ins"), _qn("w:smartTag")):
            for r in child.findall(".//" + _qn("w:r")):
                add_run(r)
    # 탭은 공백으로
    for s in spans:
        s.text = s.text.replace("\t", "    ")
    return spans


def _table_block(table) -> Block:
    """표의 행/칸을 XML 순서대로 읽는다.

    row.cells 는 가로 병합 칸을 여러 번 돌려주고, 세로 병합 칸을 다음 행에도
    되풀이하므로 tr/tc 를 직접 도는 편이 정확하다.
    """
    from docx.table import _Cell

    rows: list[list[Cell]] = []
    for tr in table._tbl.tr_lst:
        cells: list[Cell] = []
        for tc in tr.tc_lst:
            if _vmerge_continue(tc):
                continue
            cells.append(_cell(_Cell(tc, table)))
        if cells:
            rows.append(cells)

    # 첫 줄이 모두 굵으면 머리줄로 본다 (표 머리 음영)
    if rows and rows[0]:
        if all(_cell_all_bold(c) and c.plain_text().strip() for c in rows[0]):
            for c in rows[0]:
                c.header = True
    return Block(kind=KIND_TABLE, rows=rows)


def _vmerge_continue(tc) -> bool:
    tcPr = tc.tcPr
    if tcPr is None:
        return False
    vmerge = tcPr.find(_qn("w:vMerge"))
    if vmerge is None:
        return False
    return (vmerge.get(_qn("w:val")) or "continue") != "restart"


def _cell_all_bold(cell: Cell) -> bool:
    spans = [s for line in (cell.lines or [cell.spans]) for s in line if s.text.strip()]
    return bool(spans) and all(s.bold for s in spans)


def _cell(cell) -> Cell:
    out = Cell()
    colspan = 1
    try:
        tcPr = cell._tc.tcPr
        if tcPr is not None and tcPr.gridSpan is not None:
            colspan = max(1, int(tcPr.gridSpan.val))
    except Exception:
        colspan = 1
    out.colspan = colspan

    for para in cell.paragraphs:
        spans = _paragraph_spans(para)
        text = "".join(s.text for s in spans)
        if text.strip() or out.lines:
            out.lines.append(spans)
        if not text.strip() and not out.lines:
            out.lines.append([])
    # 빈 칸
    if not out.lines:
        out.lines = [[]]
    # 칸 전체 서식도 함께 (표 머리 판정용)
    out.spans = [s for line in out.lines for s in line]
    return out
