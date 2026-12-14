# -*- coding: utf-8 -*-
"""화면 소개용 캡처 — 예시 문서를 열어 둔 상태로 창을 찍는다 (개발 환경 전용)."""
import os
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
sys.path.insert(0, ROOT)

import app as appmod  # noqa: E402


def main():
    out = sys.argv[1] if len(sys.argv) > 1 else os.path.join(ROOT, "assets", "preview.png")
    docx = sys.argv[2] if len(sys.argv) > 2 else os.path.join(ROOT, "예시_문서.docx")
    app = appmod.App()
    app.geometry("920x820+0+0")
    app.load_file(docx)
    for _ in range(40):
        app.update()
        time.sleep(0.03)
    from PIL import Image, ImageGrab

    im = ImageGrab.grab(xdisplay=os.environ.get("DISPLAY", ":99"))
    x, y = app.winfo_rootx(), app.winfo_rooty()
    shot = im.crop((x, y, x + app.winfo_width(), y + app.winfo_height()))
    shot.save(out)
    print("saved", out, shot.size)
    app.destroy()


if __name__ == "__main__":
    main()
