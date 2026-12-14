# -*- coding: utf-8 -*-
"""본문 → HTML 조각 + 일반 텍스트.

네이버 스마트에디터 ONE 에 붙여 넣었을 때 표·굵게·기울임·목록 모양이 살아남도록
인라인 스타일만 사용한다(외부 CSS·클래스 없음).
"""
from __future__ import annotations

import html
import re

from docx_reader import KIND_HEADING, KIND_IMAGE, KIND_LIST, KIND_P, KIND_TABLE, Block, Doc, Span

P_STYLE = "margin:0 0 14px 0; line-height:1.8; font-size:16px;"
H_STYLES = {
    1: "margin:26px 0 12px 0; line-height:1.4; font-size:22px; font-weight:bold;",
    2: "margin:22px 0 10px 0; line-height:1.45; font-size:19px; font-weight:bold;",
    3: "margin:18px 0 8px 0; line-height:1.5; font-size:17px; font-weight:bold;",
}
TABLE_STYLE = (
    "border-collapse:collapse; border:1px solid #c8c8c8; width:100%; "
    "margin:8px 0 18px 0; font-size:15px; line-height:1.6;"
)
TD_STYLE = "border:1px solid #c8c8c8; padding:7px 10px; vertical-align:top;"
TH_STYLE = "border:1px solid #c8c8c8; padding:7px 10px; vertical-align:top; " \
           "background-color:#f2f2f2; font-weight:bold;"


def _escape(text: str) -> str:
    return html.escape(text, quote=False)


_LEAD = re.compile(r"^ +")
_MULTI = re.compile(r" {2,}")


def _keep_spaces(text: str) -> str:
    """두 칸 이상 띄어쓰기와 줄 앞 공백을 붙여넣기에서도 살린다.

    HTML 은 연속 공백을 한 칸으로 줄이므로, 두 번째부터를 &nbsp; 로 바꾼다.
    """
    if not text:
        return ""
    text = _MULTI.sub(lambda m: "&nbsp;" * (len(m.group(0)) - 1) + " ", text)
    text = _LEAD.sub(lambda m: "&nbsp;" * len(m.group(0)), text)
    return text.replace("\u00a0", "&nbsp;")


def span_html(span: Span, suppress_bold: bool = False) -> str:
    text = _keep_spaces(_escape(span.text))
    if not text:
        return ""
    if span.bold and not suppress_bold:
        text = f"<strong>{text}</strong>"
    if span.italic:
        text = f"<em>{text}</em>"
    if span.underline:
        text = f"<u>{text}</u>"
    return text


def spans_html(spans: list[Span], suppress_bold: bool = False) -> str:
    return "".join(span_html(s, suppress_bold) for s in spans)


def _dedupe_blank(blocks: list[Block]) -> list[Block]:
    """빈 문단이 두 번 이상 이어지면 한 번만 남긴다."""
    out: list[Block] = []
    blank = 0
    for b in blocks:
        if b.kind == KIND_P and not "".join(s.text for s in b.spans).strip():
            blank += 1
            if blank > 1:
                continue
        else:
            blank = 0
        out.append(b)
    while out and out[0].kind == KIND_P and not "".join(s.text for s in out[0].spans).strip():
        out.pop(0)
    while out and out[-1].kind == KIND_P and not "".join(s.text for s in out[-1].spans).strip():
        out.pop()
    return out


def _list_html(blocks: list[Block]) -> list[str]:
    """이어진 목록 블록들을 <ul>/<ol> 하나로 묶는다."""
    out: list[str] = []
    i = 0
    n = len(blocks)
    while i < n:
        b = blocks[i]
        if b.kind != KIND_LIST:
            i += 1
            continue
        tag = "ol" if b.ordered else "ul"
        level = b.list_level
        margin = f"margin:0 0 6px {24 + level * 22}px; line-height:1.8; font-size:16px;"
        items = [f"<li style=\"{margin}\">{spans_html(b.spans)}</li>"]
        j = i + 1
        while j < n and blocks[j].kind == KIND_LIST and blocks[j].ordered == b.ordered \
                and blocks[j].list_level == level:
            bb = blocks[j]
            items.append(f"<li style=\"{margin}\">{spans_html(bb.spans)}</li>")
            j += 1
        out.append(f"<{tag} style=\"margin:0 0 14px 0; padding-left:0;\">{''.join(items)}</{tag}>")
        i = j
    return out


def _table_html(block: Block) -> str:
    parts = [f"<table style=\"{TABLE_STYLE}\" border=\"1\" cellspacing=\"0\" cellpadding=\"0\">", "<tbody>"]
    for row in block.rows:
        parts.append("<tr>")
        for cell in row:
            style = TH_STYLE if cell.header else TD_STYLE
            span_attr = f' colspan="{cell.colspan}"' if cell.colspan > 1 else ""
            tag = "th" if cell.header else "td"
            lines = cell.lines or [[Span(text=cell.plain_text())]]
            inner = [spans_html(line, suppress_bold=cell.header) for line in lines]
            body = "<br>".join(inner)
            parts.append(f"<{tag}{span_attr} style=\"{style}\">{body}</{tag}>")
        parts.append("</tr>")
    parts.append("</tbody></table>")
    return "".join(parts)


def build_html(doc: Doc) -> str:
    """본문 HTML 조각(CF_HTML 의 StartFragment~EndFragment 사이에 들어갈 내용)."""
    blocks = _dedupe_blank(doc.blocks)
    out: list[str] = []
    i = 0
    n = len(blocks)
    while i < n:
        b = blocks[i]
        if b.kind == KIND_IMAGE:
            i += 1
            continue
        if b.kind == KIND_TABLE:
            out.append(_table_html(b))
            i += 1
            continue
        if b.kind == KIND_HEADING:
            level = max(1, min(3, b.level))
            style = H_STYLES[level]
            out.append(f"<h{level} style=\"{style}\">{spans_html(b.spans, suppress_bold=True)}</h{level}>")
            i += 1
            continue
        if b.kind == KIND_LIST:
            j = i
            while j < n and blocks[j].kind == KIND_LIST:
                j += 1
            out.extend(_list_html(blocks[i:j]))
            i = j
            continue
        text = spans_html(b.spans)
        if not text.strip():
            out.append(f"<p style=\"{P_STYLE}\">&nbsp;</p>")
        else:
            out.append(f"<p style=\"{P_STYLE}\">{text}</p>")
        i += 1
    return "".join(out)


def build_plain_text(doc: Doc, include_title: bool = False) -> str:
    """클립보드에 함께 넣을 일반 텍스트 (서식을 못 받는 곳에 붙일 때)."""
    lines: list[str] = []
    if include_title and doc.title:
        lines.append(doc.title)
        lines.append("")
    blocks = _dedupe_blank(doc.blocks)
    for b in blocks:
        if b.kind == KIND_IMAGE:
            continue
        if b.kind == KIND_TABLE:
            for row in b.rows:
                lines.append(" | ".join(c.plain_text().replace("\n", " ") for c in row))
            lines.append("")
            continue
        text = "".join(s.text for s in b.spans)
        if b.kind == KIND_LIST:
            text = ("1. " if b.ordered else "- ") + text
        lines.append(text)
    while lines and not lines[-1].strip():
        lines.pop()
    return "\n".join(lines)


def preview_text(doc: Doc, limit: int = 1200) -> str:
    """화면 미리보기용 — 표는 [표] 로 줄여 보여 준다."""
    lines: list[str] = []
    for b in _dedupe_blank(doc.blocks):
        if b.kind == KIND_IMAGE:
            continue
        if b.kind == KIND_TABLE:
            rows = len(b.rows)
            cols = max((sum(c.colspan for c in r) for r in b.rows), default=0)
            head = " | ".join(c.plain_text().replace("\n", " ") for c in b.rows[0]) if b.rows else ""
            lines.append(f"[표 {rows}줄 × {cols}칸] {head}")
            continue
        text = re.sub(r"[ \t]+", " ", "".join(s.text for s in b.spans)).strip()
        if b.kind == KIND_HEADING:
            text = "■ " + text
        elif b.kind == KIND_LIST:
            text = ("  1. " if b.ordered else "  • ") + text
        lines.append(text)
    body = "\n".join(lines)
    if len(body) > limit:
        body = body[:limit].rstrip() + "\n\n… (미리보기는 여기까지입니다. 복사는 문서 전체가 됩니다)"
    return body
