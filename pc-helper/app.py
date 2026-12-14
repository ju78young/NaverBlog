# -*- coding: utf-8 -*-
"""네이버 블로그 복사기 (PC용) — .docx 의 제목·본문을 클립보드로 옮겨 주는 작은 프로그램.

흐름:
  1) .docx 고르기 (끌어다 놓기 또는 파일 선택)
  2) [1. 제목 복사]  → 네이버 글쓰기 제목칸에서 Ctrl+V
  3) [2. 본문 서식 복사] → 본문칸에서 Ctrl+V  (표·굵게·목록이 그대로)
  4) [3. 블로그 글쓰기 열기]
"""
from __future__ import annotations

import os
import sys
import traceback
import webbrowser
import zipfile

import tkinter as tk
from tkinter import Canvas, filedialog, font as tkfont, messagebox

import cf_html
import docx_reader
import html_builder

APP_NAME = "네이버 블로그 복사기"
VERSION = "1.0.0"
BLOG_ID = "ju78young"
WRITE_URL = f"https://blog.naver.com/{BLOG_ID}?Redirect=Write"

BG = "#ffffff"
PANEL = "#f7f8fa"
LINE = "#dcdfe4"
TEXT = "#1c1f23"
MUTED = "#697077"
ACCENT = "#03c75a"
ACCENT_DARK = "#02b150"
WARN = "#c2410c"
OK = "#0a7d43"

# 끌어다 놓기(가능하면) — tkinterdnd2 가 없거나 tkdnd 를 못 읽으면 파일 선택 버튼만 쓴다
DND_FILES = None
_HAS_DND_MODULE = False
try:  # pragma: no cover - 설치 환경에 따라 달라짐
    from tkinterdnd2 import DND_FILES, TkinterDnD

    _HAS_DND_MODULE = True
except Exception:  # pragma: no cover
    TkinterDnD = None

HAS_DND = False


def pick_font_family(root: tk.Tk) -> str:
    try:
        families = set(tkfont.families(root))
    except Exception:
        families = set()
    for name in ("맑은 고딕", "Malgun Gothic", "Noto Sans KR", "Noto Sans CJK KR",
                 "AppleGothic", "NanumGothic", "Segoe UI"):
        if name in families:
            return name
    return "TkDefaultFont"


def draw_doc_icon(canvas: Canvas, bg: str) -> None:
    """끌어다 놓기 칸의 문서 아이콘 — 폰트에 기대지 않게 직접 그린다."""
    canvas.delete("all")
    canvas.configure(bg=bg)
    page = (14, 3, 50, 62)
    canvas.create_polygon(40, 3, 50, 3, 50, 13, fill="#e6eaef", outline="#b9c0c8")
    canvas.create_rectangle(*page, fill="#ffffff", outline="#9aa3ad", width=2)
    canvas.create_polygon(40, 3, 50, 13, 40, 13, fill="#e6eaef", outline="#9aa3ad")
    for y in (27, 34, 41):
        canvas.create_line(21, y, 43, y, fill="#cbd2d9", width=2)
    canvas.create_line(21, 48, 35, 48, fill="#cbd2d9", width=2)
    canvas.create_rectangle(14, 54, 50, 62, fill=ACCENT, outline="")


class App(tk.Tk):
    def __init__(self) -> None:
        global HAS_DND
        super().__init__()
        if _HAS_DND_MODULE:
            try:
                # 이미 만든 Tk 창에 tkdnd 만 붙인다 (실패하면 끌어다 놓기 없이 계속)
                self.TkdndVersion = TkinterDnD._require(self)
                HAS_DND = True
            except Exception:
                HAS_DND = False
        self.doc = None
        self.path = None
        self._drag_over = False

        self.configure(bg=BG)
        self.title(f"{APP_NAME} v{VERSION}")
        self._place_window()

        family = pick_font_family(self)
        self.f_title = tkfont.Font(root=self, family=family, size=21, weight="bold")
        self.f_sub = tkfont.Font(root=self, family=family, size=11)
        self.f_body = tkfont.Font(root=self, family=family, size=12)
        self.f_body_bold = tkfont.Font(root=self, family=family, size=12, weight="bold")
        self.f_btn = tkfont.Font(root=self, family=family, size=13, weight="bold")
        self.f_btn_big = tkfont.Font(root=self, family=family, size=15, weight="bold")
        self.f_small = tkfont.Font(root=self, family=family, size=10)
        self.f_drop = tkfont.Font(root=self, family=family, size=13)
        self.f_icon = tkfont.Font(root=self, family=family, size=26)

        self._build_ui()
        self._bind_dnd()
        self.bind("<Control-o>", lambda e: self.choose_file())

    # ------------------------------------------------------------ 창 배치
    def _place_window(self) -> None:
        try:
            scaling = float(self.tk.call("tk", "scaling"))
        except Exception:
            scaling = 1.3333
        k = max(1.0, scaling / (96.0 / 72.0))  # 96dpi = 1.0
        sw, sh = self.winfo_screenwidth(), self.winfo_screenheight()
        w = min(int(920 * k), int(sw * 0.96))
        h = min(int(820 * k), int(sh * 0.92))
        x = max(0, (sw - w) // 2)
        y = max(0, (sh - h) // 3)
        # 글꼴이 커지는 배율에서도 미리보기 칸이 남도록 배율을 곱해 최소 크기를 정한다
        self.minsize(int(800 * k), int(640 * k))
        self.geometry(f"{w}x{h}+{x}+{y}")

    # ------------------------------------------------------------ 화면
    def _build_ui(self) -> None:
        outer = tk.Frame(self, bg=BG, padx=22, pady=16)
        outer.pack(fill="both", expand=True)
        outer.columnconfigure(0, weight=1)
        outer.rowconfigure(3, weight=1)

        # 머리말 -------------------------------------------------
        head = tk.Frame(outer, bg=BG)
        head.grid(row=0, column=0, sticky="ew")
        head.columnconfigure(0, weight=1)
        tk.Label(head, text=APP_NAME, font=self.f_title, bg=BG, fg=TEXT,
                 anchor="w").grid(row=0, column=0, sticky="w")
        tk.Label(head, text=f"v{VERSION}", font=self.f_small, bg=BG, fg=MUTED,
                 anchor="e").grid(row=0, column=1, sticky="e", padx=(0, 6))
        tk.Button(head, text="사용법", font=self.f_small, bg=BG, fg=MUTED, bd=0,
                  activebackground=BG, cursor="hand2", command=self.show_help
                  ).grid(row=0, column=2, sticky="e")
        tk.Label(head, text="워드(.docx) 문서의 제목과 본문(표·굵게·목록)을 네이버 블로그 글쓰기에 그대로 옮겨 줍니다.",
                 font=self.f_sub, bg=BG, fg=MUTED, anchor="w").grid(row=1, column=0, columnspan=3,
                                                                   sticky="w", pady=(1, 8))

        # 파일 고르기 --------------------------------------------
        self.drop = tk.Frame(outer, bg=PANEL, highlightbackground=LINE, highlightthickness=2,
                             padx=16, pady=12)
        self.drop.grid(row=1, column=0, sticky="ew")
        self.drop.columnconfigure(1, weight=1)
        self.drop_icon = Canvas(self.drop, width=64, height=72, bg=PANEL, highlightthickness=0)
        self.drop_icon.grid(row=0, column=0, rowspan=2, padx=(0, 16))
        draw_doc_icon(self.drop_icon, PANEL)
        self.drop_hint = tk.Label(
            self.drop,
            text=("여기에 .docx 파일을 끌어다 놓으세요" if HAS_DND
                  else "아래 버튼을 눌러 .docx 파일을 고르세요"),
            font=self.f_drop, bg=PANEL, fg=TEXT, anchor="w", justify="left")
        self.drop_hint.grid(row=0, column=1, sticky="w")
        self.drop_sub = tk.Label(self.drop, text="워드에서 만든 .docx · 이 컴퓨터 안에서만 처리됩니다",
                                 font=self.f_small, bg=PANEL, fg=MUTED, anchor="w")
        self.drop_sub.grid(row=1, column=1, sticky="w", pady=(2, 0))
        self.pick_btn = tk.Button(self.drop, text="파일 선택", font=self.f_btn,
                                  bg="#ffffff", fg=TEXT, bd=1, relief="solid",
                                  activebackground="#eef1f4", cursor="hand2",
                                  padx=24, pady=8, command=self.choose_file)
        self.pick_btn.grid(row=0, column=2, rowspan=2, padx=(16, 0))

        # 파일 정보 (한 줄로 — 미리보기 자리를 남긴다) ------------
        info = tk.Frame(outer, bg=BG, pady=8)
        info.grid(row=2, column=0, sticky="ew")
        self.file_label = tk.Label(info, text="아직 고르지 않았습니다", font=self.f_body_bold, bg=BG,
                                   fg=MUTED, anchor="w")
        self.file_label.pack(side="left")
        self.summary_label = tk.Label(info, text="", font=self.f_body, bg=BG, fg=OK, anchor="w")
        self.summary_label.pack(side="left", padx=(12, 0))
        self.note_label = tk.Label(outer, text="", font=self.f_small, bg=BG, fg=WARN,
                                   anchor="w", justify="left")
        self.note_label.grid(row=2, column=0, sticky="sw")
        self.note_label.grid_remove()

        # 제목 ---------------------------------------------------
        body = tk.Frame(outer, bg=BG)
        body.grid(row=3, column=0, sticky="nsew")
        body.columnconfigure(0, weight=1)
        body.rowconfigure(4, weight=1)

        tk.Label(body, text="제목", font=self.f_body_bold, bg=BG, fg=TEXT, anchor="w"
                 ).grid(row=0, column=0, sticky="w", pady=(4, 4))
        title_row = tk.Frame(body, bg=BG)
        title_row.grid(row=1, column=0, sticky="ew")
        title_row.columnconfigure(0, weight=1)
        self.title_var = tk.StringVar()
        self.title_entry = tk.Entry(title_row, textvariable=self.title_var, font=self.f_body,
                                    bd=1, relief="solid", bg="#ffffff", fg=TEXT,
                                    highlightthickness=0, insertwidth=2)
        self.title_entry.grid(row=0, column=0, sticky="ew", ipady=6)
        self.title_btn = tk.Button(title_row, text="1. 제목 복사", font=self.f_btn, bg="#eef1f4",
                                   fg=TEXT, bd=0, activebackground="#e0e5ea", cursor="hand2",
                                   padx=18, pady=7, command=self.copy_title)
        self.title_btn.grid(row=0, column=1, padx=(8, 0))

        # 본문 미리보기 -------------------------------------------
        prev_head = tk.Frame(body, bg=BG)
        prev_head.grid(row=2, column=0, sticky="ew", pady=(14, 4))
        prev_head.columnconfigure(0, weight=1)
        tk.Label(prev_head, text="본문 미리보기", font=self.f_body_bold, bg=BG, fg=TEXT,
                 anchor="w").grid(row=0, column=0, sticky="w")
        self.count_label = tk.Label(prev_head, text="", font=self.f_small, bg=BG, fg=MUTED, anchor="e")
        self.count_label.grid(row=0, column=1, sticky="e")

        text_wrap = tk.Frame(body, bg=BG, highlightbackground=LINE, highlightthickness=1)
        text_wrap.grid(row=4, column=0, sticky="nsew")
        text_wrap.columnconfigure(0, weight=1)
        text_wrap.rowconfigure(0, weight=1)
        self.preview = tk.Text(text_wrap, font=self.f_body, bg="#ffffff", fg=TEXT, bd=0,
                               wrap="word", padx=12, pady=8, height=6,
                               selectbackground="#cdeedd", cursor="arrow")
        self.preview.grid(row=0, column=0, sticky="nsew")
        scroll = tk.Scrollbar(text_wrap, command=self.preview.yview, width=12)
        scroll.grid(row=0, column=1, sticky="ns")
        self.preview.configure(yscrollcommand=scroll.set)
        self._set_preview("(문서를 고르면 본문이 여기에 보입니다)")

        # 큰 버튼 -------------------------------------------------
        self.body_btn = tk.Button(body, text="2.  본문 서식 복사  (표 · 글자 그대로)",
                                  font=self.f_btn_big, bg=ACCENT, fg="#ffffff", bd=0,
                                  activebackground=ACCENT_DARK, activeforeground="#ffffff",
                                  cursor="hand2", pady=10, command=self.copy_body)
        self.body_btn.grid(row=5, column=0, sticky="ew", pady=(14, 8))
        self.open_btn = tk.Button(body, text="3.  네이버 블로그 글쓰기 열기",
                                  font=self.f_btn_big, bg="#f0f1f3", fg=TEXT, bd=1,
                                  relief="solid", activebackground="#e3e5e8", cursor="hand2",
                                  pady=8, command=self.open_editor)
        self.open_btn.grid(row=6, column=0, sticky="ew")

        # 상태 ---------------------------------------------------
        self.status = tk.Label(outer, text="사용 순서: 문서 고르기 → 1 제목 복사 → 네이버 제목칸 Ctrl+V → "
                                           "2 본문 복사 → 본문칸 Ctrl+V",
                               font=self.f_small, bg=BG, fg=MUTED, anchor="w", justify="left")
        self.status.grid(row=4, column=0, sticky="ew", pady=(12, 0))

        for btn in (self.title_btn, self.body_btn):
            btn.configure(state="disabled")

    def _set_preview(self, text: str) -> None:
        self.preview.configure(state="normal")
        self.preview.delete("1.0", "end")
        self.preview.insert("1.0", text)
        self.preview.configure(state="disabled")

    # ------------------------------------------------------------ 끌어다 놓기
    def _bind_dnd(self) -> None:
        if not HAS_DND:
            return
        for widget in (self, self.drop, self.drop_hint):
            try:
                widget.drop_target_register(DND_FILES)
                widget.dnd_bind("<<Drop>>", self._on_drop)
                widget.dnd_bind("<<DragEnter>>", self._on_drag_enter)
                widget.dnd_bind("<<DragLeave>>", self._on_drag_leave)
            except Exception:
                pass

    def _on_drag_enter(self, event=None):
        self.drop.configure(highlightbackground=ACCENT, bg="#effaf3")
        self.drop_hint.configure(bg="#effaf3", text="여기에 놓으면 열립니다")
        self.drop_sub.configure(bg="#effaf3")
        self.drop_icon.configure(bg="#effaf3")
        draw_doc_icon(self.drop_icon, "#effaf3")

    def _on_drag_leave(self, event=None):
        self.drop.configure(highlightbackground=LINE, bg=PANEL)
        self.drop_hint.configure(bg=PANEL, text="여기에 .docx 파일을 끌어다 놓으세요")
        self.drop_sub.configure(bg=PANEL)
        self.drop_icon.configure(bg=PANEL)
        draw_doc_icon(self.drop_icon, PANEL)

    def _on_drop(self, event):
        self._on_drag_leave()
        try:
            items = self.tk.splitlist(event.data)
        except Exception:
            items = [event.data]
        for item in items:
            path = item.strip("{}").strip()
            if path and os.path.isfile(path):
                self.load_file(path)
                return
        self._set_status("끌어다 놓은 것이 파일이 아닙니다. .docx 파일을 놓아 주세요.", WARN)

    # ------------------------------------------------------------ 파일 열기
    def choose_file(self) -> None:
        path = filedialog.askopenfilename(
            title="워드 문서(.docx) 고르기",
            filetypes=[("워드 문서", "*.docx"), ("모든 파일", "*.*")],
        )
        if path:
            self.load_file(path)

    def load_file(self, path: str) -> None:
        name = os.path.basename(path)
        if not os.path.isfile(path):
            self._set_status(f"파일을 찾을 수 없습니다: {path}", WARN)
            return
        if not path.lower().endswith(".docx") and not zipfile.is_zipfile(path):
            self._set_status("워드 문서(.docx)만 열 수 있습니다. .doc 형식이면 .docx로 저장해 주세요.", WARN)
            messagebox.showwarning(
                "열 수 없는 파일",
                "워드 문서(.docx)만 열 수 있습니다.\n\n"
                "예전 .doc 파일이면 워드에서 [다른 이름으로 저장] → '.docx'로 저장한 뒤 다시 열어 주세요.",
                parent=self)
            return
        try:
            doc = docx_reader.read_docx(path)
        except docx_reader.DocxError as exc:
            self._set_status("문서를 열지 못했습니다.", WARN)
            messagebox.showerror("문서를 열지 못했습니다", str(exc), parent=self)
            return
        except Exception as exc:  # pragma: no cover - 예상치 못한 경우
            self._set_status(f"문서를 읽는 중 문제가 생겼습니다: {exc}", WARN)
            return

        self.doc = doc
        self.path = path
        shown = name if len(name) <= 42 else name[:39] + "..."
        self.file_label.configure(text=shown, fg=TEXT)
        self.summary_label.configure(text=f"· {doc.summary()}")
        note = ""
        if doc.image_count:
            note = (f"사진 {doc.image_count}장은 복사되지 않습니다 — 글쓰기 화면에서 [사진] 버튼으로 "
                    f"넣어 주세요.")
        if doc.warnings and not doc.title:
            note = (note + "\n" if note else "") + "제목을 찾지 못했습니다. 제목칸에 직접 넣어 주세요."
        self.note_label.configure(text=note)
        if note:
            self.note_label.grid()
        else:
            self.note_label.grid_remove()
        self.title_var.set(doc.title)
        self.count_label.configure(text=f"{doc.char_count:,}자 · 표 {doc.table_count}개")
        self._set_preview(html_builder.preview_text(doc))
        self.title_btn.configure(state="normal" if doc.title.strip() else "disabled")
        self.body_btn.configure(state="normal" if doc.blocks else "disabled")
        self._set_status("문서를 열었습니다. 제목을 확인한 뒤 [1. 제목 복사]를 누르세요.", OK)

    # ------------------------------------------------------------ 복사·열기
    def copy_title(self) -> None:
        title = self.title_var.get().strip()
        if not title:
            self._set_status("제목칸이 비어 있습니다. 제목을 넣어 주세요.", WARN)
            self.title_entry.focus_set()
            return
        try:
            cf_html.copy_text(title, self)
        except cf_html.ClipboardError as exc:
            self._set_status(str(exc).replace("\n", " "), WARN)
            messagebox.showerror("복사하지 못했습니다", str(exc), parent=self)
            return
        self._set_status(f"✓ 제목을 복사했습니다 ({len(title)}자) — 네이버 글쓰기 제목칸에서 Ctrl+V", OK)

    def copy_body(self) -> None:
        if not self.doc:
            self._set_status("먼저 .docx 파일을 골라 주세요.", WARN)
            return
        try:
            fragment = html_builder.build_html(self.doc)
            plain = html_builder.build_plain_text(self.doc)
            used = cf_html.copy_html(fragment, plain, self)
        except cf_html.ClipboardError as exc:
            self._set_status(str(exc).replace("\n", " "), WARN)
            messagebox.showerror("복사하지 못했습니다", str(exc), parent=self)
            return
        except Exception as exc:  # pragma: no cover
            self._set_status(f"본문을 만드는 중 문제가 생겼습니다: {exc}", WARN)
            return

        if used == "html":
            extra = f"표 {self.doc.table_count}개 · " if self.doc.table_count else ""
            self._set_status(
                f"✓ 본문을 복사했습니다 ({extra}{self.doc.char_count:,}자) — 글쓰기 본문칸에서 Ctrl+V", OK)
        else:
            self._set_status("본문을 글자만 복사했습니다(이 컴퓨터에서는 서식 복사가 안 됩니다) — 본문칸에서 Ctrl+V",
                             WARN)

    def open_editor(self) -> None:
        try:
            webbrowser.open(WRITE_URL)
        except Exception as exc:
            messagebox.showerror("브라우저를 열지 못했습니다", f"{exc}\n\n주소를 직접 열어 주세요:\n{WRITE_URL}",
                                 parent=self)
            return
        self._set_status("브라우저에서 글쓰기 화면을 열었습니다. 제목칸 → Ctrl+V, 본문칸 → Ctrl+V", OK)

    # ------------------------------------------------------------ 기타
    def _set_status(self, text: str, color: str = MUTED) -> None:
        self.status.configure(text=text, fg=color)

    def show_help(self) -> None:
        messagebox.showinfo(
            f"{APP_NAME} 사용법",
            "1) [📂 파일 선택]을 누르거나 .docx 파일을 창 위로 끌어다 놓습니다.\n"
            "2) 제목칸에서 제목을 확인·수정하고 [1. 제목 복사]를 누릅니다.\n"
            "   → 네이버 글쓰기 화면의 제목칸에서 Ctrl+V\n"
            "3) [2. 본문 서식 복사]를 누릅니다.\n"
            "   → 글쓰기 화면의 본문칸에서 Ctrl+V (표·굵게·목록 그대로)\n"
            "4) [3. 네이버 블로그 글쓰기 열기]로 글쓰기 화면을 엽니다.\n\n"
            "· 사진은 클립보드로 옮길 수 없습니다. 글쓰기 화면에서 [사진] 버튼으로 넣어 주세요.\n"
            "· 서식이 깨지면 본문칸에서 Ctrl+Shift+V(서식 없이 붙여넣기)도 됩니다.\n"
            "· 문서는 이 컴퓨터 밖으로 나가지 않습니다(인터넷 전송 없음).",
            parent=self)


# ---------------------------------------------------------------- 자체 점검

def _force_utf8_streams() -> None:
    """콘솔 인코딩이 cp949/cp1252 여도 한글 출력 때문에 죽지 않게 한다.

    창 없는(--windowed) exe 를 파이프로 실행하면 sys.stdout 인코딩이
    cp1252 로 잡혀 print() 가 UnicodeEncodeError 로 죽는 일이 있다.
    """
    for name in ("stdout", "stderr"):
        stream = getattr(sys, name, None)
        try:
            if stream is not None and hasattr(stream, "reconfigure"):
                stream.reconfigure(encoding="utf-8", errors="replace")
        except Exception:
            pass


def run_selftest(argv: list[str]) -> int:
    """빌드된 exe 가 제대로 묶였는지 확인한다 (창 없이 실행)."""
    _force_utf8_streams()
    docx_path = ""
    out_path = ""
    for i, a in enumerate(argv):
        if a == "--docx" and i + 1 < len(argv):
            docx_path = argv[i + 1]
        if a == "--out" and i + 1 < len(argv):
            out_path = argv[i + 1]

    lines = [f"{APP_NAME} v{VERSION} selftest", f"frozen={getattr(sys, 'frozen', False)}",
             f"python={sys.version.split()[0]}"]
    ok = True

    def step(name, fn):
        nonlocal ok
        try:
            value = fn()
            shown = value
            if name == "docx" and value is not None:
                shown = f"title={value.title!r} {value.summary()}"
            lines.append(f"[OK] {name}: {shown}")
            return value
        except Exception as exc:
            ok = False
            lines.append(f"[FAIL] {name}: {exc}")
            lines.append(traceback.format_exc())
            return None

    def check_tk():
        root = tk.Tk()
        root.withdraw()
        root.update_idletasks()
        info = f"font={pick_font_family(root)} dnd={HAS_DND}"
        root.destroy()
        return info

    step("tkinter", check_tk)
    step("cf_html.build", lambda: (lambda d: f"{len(d)} bytes, fields="
                                   f"{sorted(cf_html.parse_cf_html(d))}")(cf_html.build_cf_html("<p>한글 점검</p>")))
    if docx_path:
        doc = step("docx", lambda: docx_reader.read_docx(docx_path))
        if doc is not None:
            step("html", lambda: f"{len(html_builder.build_html(doc))} chars")
            step("plain", lambda: f"{len(html_builder.build_plain_text(doc))} chars")

    text = "\n".join(lines)
    if out_path:
        try:
            with open(out_path, "w", encoding="utf-8") as fh:
                fh.write(text + "\n")
        except Exception:
            pass
    try:
        print(text)
    except Exception:
        pass  # 창 없는 exe 는 콘솔이 없을 수 있다 (결과는 위 파일에 남는다)
    return 0 if ok else 1


# ---------------------------------------------------------------- 시작

def _install_crash_log() -> None:
    def hook(exc_type, exc, tb):
        text = "".join(traceback.format_exception(exc_type, exc, tb))
        base = os.environ.get("LOCALAPPDATA") or os.path.expanduser("~")
        try:
            folder = os.path.join(base, "NaverBlogHelper")
            os.makedirs(folder, exist_ok=True)
            path = os.path.join(folder, "error.log")
            with open(path, "a", encoding="utf-8") as fh:
                fh.write(text + "\n")
        except Exception:
            path = "(기록 실패)"
        try:
            messagebox.showerror("오류가 발생했습니다",
                                 f"{exc}\n\n프로그램을 다시 시작해 주세요.\n기록: {path}")
        except Exception:
            pass

    sys.excepthook = hook


def _set_dpi_aware() -> None:
    if not sys.platform.startswith("win"):
        return
    try:
        import ctypes

        try:
            ctypes.windll.shcore.SetProcessDpiAwareness(1)  # 시스템 DPI 인식
        except Exception:
            ctypes.windll.user32.SetProcessDPIAware()
    except Exception:
        pass


def main() -> int:
    _force_utf8_streams()
    argv = list(sys.argv[1:])
    if "--selftest" in argv:
        return run_selftest(argv)
    _set_dpi_aware()
    _install_crash_log()
    app = App()
    for arg in argv:
        if os.path.isfile(arg):
            app.load_file(arg)
            break
    app.mainloop()
    return 0


if __name__ == "__main__":
    sys.exit(main())
