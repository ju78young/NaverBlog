#!/usr/bin/env python3
"""레이아웃·리소스 정적 검증.

앱이 켜지자마자 죽는 원인(레이아웃 XML 에 layout_width/layout_height 누락,
코드가 찾는 R.id / R.string / R.drawable / R.layout 이 실제로 없음)을
빌드 전에 잡아낸다.

사용: python3 test/check_layout.py app
"""
import os
import re
import sys
import xml.etree.ElementTree as ET

NS = "{http://schemas.android.com/apk/res/android}"
R_REF = re.compile(r"(?<!android\.)\bR\.(id|string|drawable|layout|color)\.([A-Za-z_][A-Za-z0-9_]*)")

ok_count = 0
fails = []


def ok(msg):
    global ok_count
    ok_count += 1
    print("  ✓ " + msg)


def fail(msg):
    fails.append(msg)
    print("  ✗ " + msg)


def main():
    if len(sys.argv) < 2:
        print("사용: python3 test/check_layout.py <app 디렉터리>")
        return 2
    app = sys.argv[1]
    res = os.path.join(app, "res")
    java_dir = os.path.join(app, "java")

    # ── 1-1. v1.2.0 두 겹 구조 확인 (웹=뒤, 앱=앞) ────────────────────
    main_layout = os.path.join(res, "layout", "activity_main.xml")
    if os.path.isfile(main_layout):
        root = ET.parse(main_layout).getroot()
        root_tag = root.tag.split("}")[-1]
        if root_tag == "FrameLayout":
            ok("activity_main.xml 루트 = FrameLayout")
        else:
            fail("activity_main.xml 루트가 FrameLayout 이 아님 (%s)" % root_tag)
        kids = [c for c in list(root) if c.tag.split("}")[-1] not in ("requestFocus",)]
        order = []
        for c in kids:
            ident = (c.get(NS + "id") or "").replace("@+id/", "")
            order.append(ident)
        if "webLayer" in order and "panelLayer" in order:
            if order.index("webLayer") < order.index("panelLayer"):
                ok("레이어 순서 = webLayer(뒤) → panelLayer(앞)")
            else:
                fail("레이어 순서가 뒤집힘: %s" % order)
        else:
            fail("webLayer/panelLayer 가 루트 바로 아래에 없음: %s" % order)
        web_el = None
        web_layer = None
        for el in root.iter():
            ident = (el.get(NS + "id") or "")
            if ident == "@+id/web":
                web_el = el
            if ident == "@+id/webLayer":
                web_layer = el
        if web_el is not None and web_layer is not None:
            if any(e is web_el for e in web_layer.iter()):
                ok("WebView 는 webLayer 안(패널 뒤, 전체 크기 레이어)")
            else:
                fail("WebView 가 webLayer 밖에 있음")
            if (web_el.get(NS + "layout_width") or "").strip() == "match_parent":
                ok("WebView 너비 = match_parent (에디터 정상 뷰포트)")
            else:
                fail("WebView 너비가 match_parent 가 아님")
        else:
            fail("web 또는 webLayer 를 찾지 못함")

    # ── 1. 레이아웃 XML: 모든 뷰에 layout_width / layout_height ──────────
    layout_files = sorted(
        os.path.join(res, "layout", f)
        for f in os.listdir(os.path.join(res, "layout"))
        if f.endswith(".xml")
    )
    ids = {}
    for path in layout_files:
        name = os.path.basename(path)
        try:
            tree = ET.parse(path)
        except ET.ParseError as e:
            fail("%s XML 문법 오류 — %s" % (name, e))
            continue
        views = 0
        for el in tree.iter():
            tag = el.tag.split("}")[-1]
            if tag in ("include", "merge", "requestFocus", "fragment"):
                # include/merge 는 크기 속성이 없어도 되는 예외
                continue
            views += 1
            ident = el.get(NS + "id") or "(id 없음)"
            w = el.get(NS + "layout_width")
            h = el.get(NS + "layout_height")
            if not w or not h:
                missing = []
                if not w:
                    missing.append("layout_width")
                if not h:
                    missing.append("layout_height")
                fail("%s — <%s> %s 에 %s 빠짐" % (name, tag, ident, ", ".join(missing)))
            else:
                # 값이 비었거나 공백만 있는 경우도 잡는다
                if not w.strip() or not h.strip():
                    fail("%s — <%s> %s 크기 값이 비었음" % (name, tag, ident))
        ok("%s — 뷰 %d개 크기 속성 검사" % (name, views))

        for el in tree.iter():
            ident = el.get(NS + "id")
            if ident and ident.startswith("@+id/"):
                key = ident[len("@+id/"):]
                if key in ids:
                    fail("%s — id '%s' 중복(먼저 %s)" % (name, key, ids[key]))
                else:
                    ids[key] = name
            elif ident and ident.startswith("@id/"):
                pass

    # ── 2. 리소스 이름 목록 ─────────────────────────────────────────────
    strings = set()
    colors = set()
    sp = os.path.join(res, "values", "strings.xml")
    if os.path.isfile(sp):
        for el in ET.parse(sp).iter("string"):
            strings.add(el.get("name"))
    cp = os.path.join(res, "values", "colors.xml")
    if os.path.isfile(cp):
        for el in ET.parse(cp).iter("color"):
            colors.add(el.get("name"))

    drawables = set()
    for d in sorted(os.listdir(res)):
        if d.startswith("drawable"):
            for f in os.listdir(os.path.join(res, d)):
                drawables.add(f.split(".")[0])

    layouts = {os.path.basename(p).split(".")[0] for p in layout_files}

    # ── 3. Java 코드가 찾는 리소스가 실제로 있는지 ─────────────────────
    known = {"id": set(ids), "string": strings, "drawable": drawables,
             "layout": layouts, "color": colors}
    used = 0
    missing_refs = 0
    for root, _dirs, files in os.walk(java_dir):
        for f in sorted(files):
            if not f.endswith(".java"):
                continue
            path = os.path.join(root, f)
            with open(path, encoding="utf-8") as fh:
                src = fh.read()
            for kind, name in R_REF.findall(src):
                used += 1
                if name not in known[kind]:
                    missing_refs += 1
                    fail("%s — R.%s.%s 이(가) res 에 없음" % (f, kind, name))
    if used and not missing_refs:
        ok("Java 가 찾는 리소스 %d개 모두 res 에 있음" % used)

    if fails:
        print("\n실패 %d건" % len(fails))
        for f in fails:
            print("  - " + f)
        return 1
    print("\n레이아웃·리소스 검사 %d건 통과 (실패 0건)" % ok_count)
    return 0


if __name__ == "__main__":
    sys.exit(main())
