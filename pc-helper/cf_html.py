# -*- coding: utf-8 -*-
"""Windows 클립보드에 CF_HTML(서식 있는 HTML) + 일반 텍스트를 함께 넣는다.

- 외부 패키지 없이 ctypes 로 user32/kernel32 를 직접 부른다 (PyInstaller 번들 부담 없음).
- CF_HTML 헤더의 오프셋은 **글자 수가 아니라 UTF-8 바이트 수**다. 한글이 섞이면
  글자 수와 바이트 수가 달라지므로 반드시 바이트로 계산해야 한다.
- build_cf_html() 은 윈도우가 아니어도 돌아가므로 오프셋 계산을 단위 테스트로 검증한다.
"""
from __future__ import annotations

import re
import sys
import time

CF_HTML_HEADER_KEYS = (
    "Version",
    "StartHTML",
    "EndHTML",
    "StartFragment",
    "EndFragment",
    "StartSelection",
    "EndSelection",
)

HTML_PRE = '<html><head><meta charset="utf-8"></head><body><!--StartFragment-->'
HTML_POST = "<!--EndFragment--></body></html>"

OFFSET_WIDTH = 10  # 자리수를 고정해야 헤더 길이가 변하지 않는다


class ClipboardError(Exception):
    """클립보드에 넣지 못했을 때 (사용자에게 보여 줄 한국어 메시지)."""


def _header_template(source_url: str | None = None) -> str:
    lines = ["Version:1.0"]
    if source_url:
        # 나중에 % 서식으로 채우므로 % 는 두 번 써 둔다
        lines.append("SourceURL:" + source_url.replace("%", "%%"))
    for key in CF_HTML_HEADER_KEYS[1:]:
        lines.append(f"{key}:%0{OFFSET_WIDTH}d")
    return "\r\n".join(lines) + "\r\n"


def build_cf_html(fragment_html: str, source_url: str | None = None) -> bytes:
    """CF_HTML 바이트열을 만든다 (헤더 + <html>…<!--StartFragment-->본문<!--EndFragment-->…).

    오프셋은 모두 '전체 바이트열의 시작'을 0 으로 본 UTF-8 바이트 위치다.
    """
    if fragment_html is None:
        fragment_html = ""
    frag = str(fragment_html).encode("utf-8")
    pre = HTML_PRE.encode("utf-8")
    post = HTML_POST.encode("utf-8")
    html_body = pre + frag + post

    template = _header_template(source_url)
    # 자리수가 10 으로 고정이므로 0 으로 한 번 채워 길이를 재면 그 길이가 변하지 않는다.
    # (SourceURL 에 % 가 있으면 %% 로 적혀 있어 byte 길이가 다르므로 실제로 채워서 잰다)
    header_len = len((template % ((0,) * 6)).encode("utf-8"))

    start_html = header_len
    start_fragment = header_len + len(pre)
    end_fragment = start_fragment + len(frag)
    end_html = header_len + len(html_body)

    header = template % (
        start_html,
        end_html,
        start_fragment,
        end_fragment,
        start_fragment,
        end_fragment,
    )
    data = header.encode("utf-8") + html_body

    problems = validate_cf_html(data)
    if problems:  # pragma: no cover - 계산이 틀리면 바로 드러나게
        raise ClipboardError("복사할 서식 데이터를 만들지 못했습니다: " + "; ".join(problems))
    return data


def parse_cf_html(data: bytes) -> dict[str, str]:
    """헤더 항목을 뽑아 본다 (테스트·검증용)."""
    head = data[:1024]
    out: dict[str, str] = {}
    for raw in head.split(b"\r\n"):
        m = re.match(rb"^([A-Za-z]+):(.*)$", raw)
        if not m:
            continue
        key = m.group(1).decode("ascii", "ignore")
        val = m.group(2).decode("utf-8", "ignore")
        if key and key not in out:
            out[key] = val
    return out


def validate_cf_html(data: bytes) -> list[str]:
    """헤더 오프셋이 실제 바이트 위치와 맞는지 확인하고 문제 목록을 돌려준다."""
    problems: list[str] = []
    fields = parse_cf_html(data)
    if fields.get("Version", "").strip() not in ("0.9", "1.0"):
        problems.append("Version 항목이 없습니다")
    try:
        start_html = int(fields["StartHTML"])
        end_html = int(fields["EndHTML"])
        start_frag = int(fields["StartFragment"])
        end_frag = int(fields["EndFragment"])
    except (KeyError, ValueError):
        return problems + ["Start/End 오프셋 항목이 없거나 숫자가 아닙니다"]

    size = len(data)
    if not (0 < start_html < size):
        problems.append("StartHTML 이 범위를 벗어났습니다")
    if not (start_html < end_html <= size):
        problems.append("EndHTML 이 범위를 벗어났습니다")
    if not (start_html <= start_frag <= end_frag <= end_html):
        problems.append("StartFragment/EndFragment 순서가 맞지 않습니다")
    if start_html < size and not data[start_html:start_html + 5].lower().startswith(b"<html"):
        problems.append("StartHTML 위치가 <html 로 시작하지 않습니다")
    if end_frag < start_frag:
        problems.append("EndFragment 가 StartFragment 보다 앞입니다")
    if start_frag > 0 and data[max(0, start_frag - 24):start_frag].find(b"<!--StartFragment-->") < 0:
        problems.append("StartFragment 앞에 <!--StartFragment--> 표시가 없습니다")
    marker = b"<!--StartFragment-->"
    pos = data.find(marker)
    if pos >= 0 and pos + len(marker) != start_frag:
        problems.append("StartFragment 위치가 표시 끝과 다릅니다")
    end_marker = b"<!--EndFragment-->"
    epos = data.rfind(end_marker)
    if epos >= 0 and epos != end_frag:
        problems.append("EndFragment 위치가 표시 시작과 다릅니다")
    if end_frag < size and not data[end_frag:end_frag + 18].startswith(b"<!--EndFragment-->"):
        problems.append("EndFragment 뒤에 <!--EndFragment--> 표시가 없습니다")
    if end_html > size or not data[end_html - 7:end_html].lower().endswith(b"</html>"):
        problems.append("EndHTML 위치가 </html> 끝이 아닙니다")
    return problems


def extract_fragment(data: bytes) -> bytes:
    """오프셋대로 본문만 잘라 낸다 (테스트용)."""
    f = parse_cf_html(data)
    return data[int(f["StartFragment"]):int(f["EndFragment"])]


# ------------------------------------------------------------------ Windows

GMEM_MOVEABLE = 0x0002
CF_UNICODETEXT = 13
OPEN_RETRIES = 12
OPEN_RETRY_SLEEP = 0.06


def _load_win32():
    import ctypes
    from ctypes import wintypes

    user32 = ctypes.WinDLL("user32", use_last_error=True)
    kernel32 = ctypes.WinDLL("kernel32", use_last_error=True)

    user32.OpenClipboard.argtypes = [wintypes.HWND]
    user32.OpenClipboard.restype = wintypes.BOOL
    user32.EmptyClipboard.argtypes = []
    user32.EmptyClipboard.restype = wintypes.BOOL
    user32.CloseClipboard.argtypes = []
    user32.CloseClipboard.restype = wintypes.BOOL
    user32.SetClipboardData.argtypes = [wintypes.UINT, wintypes.HANDLE]
    user32.SetClipboardData.restype = wintypes.HANDLE
    user32.RegisterClipboardFormatW.argtypes = [wintypes.LPCWSTR]
    user32.RegisterClipboardFormatW.restype = wintypes.UINT
    user32.IsClipboardFormatAvailable.argtypes = [wintypes.UINT]
    user32.IsClipboardFormatAvailable.restype = wintypes.BOOL

    kernel32.GlobalAlloc.argtypes = [wintypes.UINT, ctypes.c_size_t]
    kernel32.GlobalAlloc.restype = wintypes.HGLOBAL
    kernel32.GlobalLock.argtypes = [wintypes.HGLOBAL]
    kernel32.GlobalLock.restype = wintypes.LPVOID
    kernel32.GlobalUnlock.argtypes = [wintypes.HGLOBAL]
    kernel32.GlobalUnlock.restype = wintypes.BOOL
    kernel32.GlobalFree.argtypes = [wintypes.HGLOBAL]
    kernel32.GlobalFree.restype = wintypes.HGLOBAL
    return ctypes, user32, kernel32


def _global_from_bytes(ctypes, kernel32, data: bytes):
    handle = kernel32.GlobalAlloc(GMEM_MOVEABLE, len(data) + 16)
    if not handle:
        raise ClipboardError("클립보드 메모리를 잡지 못했습니다.")
    ptr = kernel32.GlobalLock(handle)
    if not ptr:
        kernel32.GlobalFree(handle)
        raise ClipboardError("클립보드 메모리를 잠그지 못했습니다.")
    try:
        ctypes.memmove(ptr, data, len(data))
        # 넉넉히 잡은 뒤쪽을 0 으로 (텍스트 포맷의 종료 문자 역할)
        ctypes.memset(ptr + len(data), 0, 8)
    finally:
        kernel32.GlobalUnlock(handle)
    return handle


def write_windows_clipboard(fragment_html: str, plain_text: str,
                            source_url: str | None = None) -> None:
    """CF_HTML + CF_UNICODETEXT 를 한 번에 넣는다 (윈도우 전용)."""
    if not sys.platform.startswith("win"):
        raise ClipboardError("이 기능은 윈도우에서만 동작합니다.")

    ctypes, user32, kernel32 = _load_win32()
    cf_html = user32.RegisterClipboardFormatW("HTML Format")
    if not cf_html:
        raise ClipboardError("HTML 형식을 클립보드에 등록하지 못했습니다.")
    data = build_cf_html(fragment_html, source_url)

    opened = False
    for _ in range(OPEN_RETRIES):
        if user32.OpenClipboard(None):
            opened = True
            break
        time.sleep(OPEN_RETRY_SLEEP)
    if not opened:
        raise ClipboardError(
            "다른 프로그램이 클립보드를 쓰고 있어 복사하지 못했습니다.\n"
            "잠시 뒤 다시 눌러 주세요."
        )

    text_bytes = (plain_text or "").encode("utf-16-le") + b"\x00\x00"
    handles = []
    try:
        if not user32.EmptyClipboard():
            raise ClipboardError("클립보드를 비우지 못했습니다.")
        for fmt, payload in ((cf_html, data), (CF_UNICODETEXT, text_bytes)):
            handle = _global_from_bytes(ctypes, kernel32, payload)
            if not user32.SetClipboardData(fmt, handle):
                kernel32.GlobalFree(handle)
                raise ClipboardError("클립보드에 자료를 넣지 못했습니다.")
            handles.append(handle)  # 소유권은 윈도우로 넘어간다
    finally:
        user32.CloseClipboard()


def copy_html(fragment_html: str, plain_text: str, root=None,
              source_url: str | None = None) -> str:
    """서식 있는 본문을 클립보드에 넣는다. 실제로 들어간 형식을 돌려준다.

    돌려주는 값: "html"(서식+글자) 또는 "text"(글자만)
    """
    if sys.platform.startswith("win"):
        write_windows_clipboard(fragment_html, plain_text, source_url)
        return "html"
    if root is None:
        raise ClipboardError("서식 복사는 윈도우에서만 동작합니다.")
    root.clipboard_clear()
    root.clipboard_append(plain_text or "")
    root.update_idletasks()
    return "text"


def copy_text(plain_text: str, root=None) -> str:
    """제목처럼 글자만 복사한다."""
    text = plain_text or ""
    if sys.platform.startswith("win"):
        ctypes, user32, kernel32 = _load_win32()
        opened = False
        for _ in range(OPEN_RETRIES):
            if user32.OpenClipboard(None):
                opened = True
                break
            time.sleep(OPEN_RETRY_SLEEP)
        if not opened:
            raise ClipboardError(
                "다른 프로그램이 클립보드를 쓰고 있어 복사하지 못했습니다.\n잠시 뒤 다시 눌러 주세요."
            )
        try:
            if not user32.EmptyClipboard():
                raise ClipboardError("클립보드를 비우지 못했습니다.")
            data = text.encode("utf-16-le") + b"\x00\x00"
            handle = _global_from_bytes(ctypes, kernel32, data)
            if not user32.SetClipboardData(CF_UNICODETEXT, handle):
                kernel32.GlobalFree(handle)
                raise ClipboardError("클립보드에 글자를 넣지 못했습니다.")
        finally:
            user32.CloseClipboard()
        return "text"
    if root is None:
        raise ClipboardError("복사를 할 수 없습니다.")
    root.clipboard_clear()
    root.clipboard_append(text)
    root.update_idletasks()
    return "text"
