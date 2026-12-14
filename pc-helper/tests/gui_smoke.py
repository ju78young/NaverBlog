# -*- coding: utf-8 -*-
"""GUI 스모크 테스트 — 창을 실제로 띄워 파일 열기·복사 버튼이 도는지 보고 화면을 찍는다.

리눅스 개발 환경에서 Xvfb 로만 돌린다(윈도우 빌드에는 들어가지 않는다).
사용: python3 tests/gui_smoke.py <out_dir> [WxH]
"""
import json
import os
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
sys.path.insert(0, ROOT)
sys.path.insert(0, HERE)

import fixtures  # noqa: E402
import app as appmod  # noqa: E402


def main():
    out_dir = sys.argv[1] if len(sys.argv) > 1 else "/workspace/work/naver-blog-pc-helper/_shots"
    size = sys.argv[2] if len(sys.argv) > 2 else "900x780"
    os.makedirs(out_dir, exist_ok=True)
    result = {"ok": True, "checks": []}

    docx_path = os.path.join(out_dir, "_fixture.docx")
    fixtures.make_full_docx(docx_path)

    app = appmod.App()
    w, h = (int(v) for v in size.split("x"))
    app.geometry(f"{w}x{h}+0+0")

    opened = {}

    def fake_open(url):
        opened["url"] = url
        return True

    appmod.webbrowser.open = fake_open

    for _ in range(30):
        app.update()
        time.sleep(0.03)

    def check(name, cond, detail=""):
        result["checks"].append({"name": name, "pass": bool(cond), "detail": str(detail)})
        if not cond:
            result["ok"] = False

    check("창 제목", appmod.APP_NAME in app.title(), app.title())
    check("처음엔 복사 버튼 꺼짐", str(app.body_btn["state"]) == "disabled", app.body_btn["state"])

    app.load_file(docx_path)
    for _ in range(20):
        app.update()
        time.sleep(0.02)

    check("문서 열림", app.doc is not None)
    check("제목 채워짐", app.title_var.get().startswith("2026년 12월"), app.title_var.get())
    check("요약 표시", "문단" in app.summary_label.cget("text"), app.summary_label.cget("text"))
    preview = app.preview.get("1.0", "end").strip()
    check("미리보기 있음", len(preview) > 40, preview[:60])
    check("본문 버튼 켜짐", str(app.body_btn["state"]) == "normal", app.body_btn["state"])
    check("제목 버튼 켜짐", str(app.title_btn["state"]) == "normal", app.title_btn["state"])

    app.copy_title()
    app.update()
    check("제목 복사됨", app.clipboard_get() == app.title_var.get(), app.clipboard_get())
    check("제목 상태문구", app.status.cget("text").startswith("✓"), app.status.cget("text"))

    app.copy_body()
    app.update()
    clip = app.clipboard_get()
    check("본문 복사됨", "이번 주 주요 소식" in clip, clip[:60])
    check("본문 상태문구", "본문" in app.status.cget("text"), app.status.cget("text"))

    app.open_editor()
    app.update()
    check("글쓰기 주소", opened.get("url") == appmod.WRITE_URL, opened.get("url"))

    for _ in range(10):
        app.update()
        time.sleep(0.02)

    try:
        from PIL import ImageGrab

        im = ImageGrab.grab(xdisplay=os.environ.get("DISPLAY", ":99"))
        x, y = app.winfo_rootx(), app.winfo_rooty()
        shot = os.path.join(out_dir, f"ui_{size}.png")
        im.crop((x, y, x + app.winfo_width(), y + app.winfo_height())).save(shot)
        result["screenshot"] = shot
    except Exception as exc:  # pragma: no cover
        result["screenshot_error"] = str(exc)

    app.destroy()

    with open(os.path.join(out_dir, "gui_result.json"), "w", encoding="utf-8") as fh:
        json.dump(result, fh, ensure_ascii=False, indent=1)

    failed = [c for c in result["checks"] if not c["pass"]]
    for c in result["checks"]:
        print(("PASS " if c["pass"] else "FAIL ") + c["name"] + ("" if c["pass"] else f"  -> {c['detail']}"))
    print("screenshot:", result.get("screenshot"), result.get("screenshot_error", ""))
    print("RESULT", "OK" if result["ok"] else "FAIL")
    return 0 if result["ok"] else 1


if __name__ == "__main__":
    sys.exit(main())
