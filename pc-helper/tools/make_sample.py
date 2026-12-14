# -*- coding: utf-8 -*-
"""빌드 점검용 .docx 한 개 만들기 — GitHub Actions 자체 점검에서 쓴다.

사용: python pc-helper/tools/make_sample.py <출력경로>
"""
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(os.path.dirname(HERE), "tests"))

import fixtures  # noqa: E402

if __name__ == "__main__":
    out = sys.argv[1] if len(sys.argv) > 1 else "sample.docx"
    fixtures.make_full_docx(out)
    print("saved", out, os.path.getsize(out), "bytes")
