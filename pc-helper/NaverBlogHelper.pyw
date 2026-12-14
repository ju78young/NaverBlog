# -*- coding: utf-8 -*-
"""네이버 블로그 복사기 — 윈도우에서 두 번 눌러 실행하는 시작 파일(.pyw).

파이썬이 설치되어 있으면 이 파일을 두 번 누르는 것만으로 창이 열립니다.
(검은 콘솔 창이 뜨지 않도록 .pyw 로 만들었습니다)
"""
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
if HERE not in sys.path:
    sys.path.insert(0, HERE)
os.chdir(HERE)

from app import main  # noqa: E402

if __name__ == "__main__":
    sys.exit(main())
