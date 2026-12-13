#!/usr/bin/env python3
# 테스트용 .docx 생성기 — 제목/문단/굵게/기울임/번호목록/불릿/표/이미지2장을 문서 순서대로 담는다.
# 사용: python3 make_test_docx.py <출력폴더>
import os, sys, zipfile, struct, zlib, base64

NS = ('xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main" '
      'xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" '
      'xmlns:wp="http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing" '
      'xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" '
      'xmlns:pic="http://schemas.openxmlformats.org/drawingml/2006/picture"')

def png_bytes(w, h, rgb):
    """아주 작은 실제 PNG 생성(픽셀 값으로 이미지별 구분)."""
    raw = b''.join(b'\x00' + bytes(rgb) * w for _ in range(h))
    def chunk(t, d):
        c = t + d
        return struct.pack('>I', len(d)) + c + struct.pack('>I', zlib.crc32(c) & 0xffffffff)
    ihdr = struct.pack('>IIBBBBB', w, h, 8, 2, 0, 0, 0)
    return b'\x89PNG\r\n\x1a\n' + chunk(b'IHDR', ihdr) + chunk(b'IDAT', zlib.compress(raw, 9)) + chunk(b'IEND', b'')

# 실제 64x40 JPEG (Pillow 로 만든 것을 base64 로 담아 둠 — 테스트에 외부 의존 없음)
JPEG_64x40 = base64.b64decode(
    '/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAAoHBwgHBgoICAgLCgoLDhgQDg0NDh0VFhEYIx8lJCIfIiEmKzcvJik0KSEiMEExNDk7Pj4+JS5ESUM8SDc9Pjv/2wBDAQoLCw4NDhwQEBw7KCIo'
    'Ozs7Ozs7Ozs7Ozs7Ozs7Ozs7Ozs7Ozs7Ozs7Ozs7Ozs7Ozs7Ozs7Ozs7Ozs7Ozs7Ozv/wAARCAAoAEADASIAAhEBAxEB/8QAHwAAAQUBAQEBAQEAAAAAAAAAAAECAwQFBgcICQoL/8QAtRAAAgEDAwIEAwUF'
    'BAQAAAF9AQIDAAQRBRIhMUEGE1FhByJxFDKBkaEII0KxwRVS0fAkM2JyggkKFhcYGRolJicoKSo0NTY3ODk6Q0RFRkdISUpTVFVWV1hZWmNkZWZnaGlqc3R1dnd4eXqDhIWGh4iJipKTlJWWl5iZmqKjpKWm'
    'p6ipqrKztLW2t7i5usLDxMXGx8jJytLT1NXW19jZ2uHi4+Tl5ufo6erx8vP09fb3+Pn6/8QAHwEAAwEBAQEBAQEBAQAAAAAAAAECAwQFBgcICQoL/8QAtREAAgECBAQDBAcFBAQAAQJ3AAECAxEEBSEx'
    'BhJBUQdhcRMiMoEIFEKRobHBCSMzUvAVYnLRChYkNOEl8RcYGRomJygpKjU2Nzg5OkNERUZHSElKU1RVVldYWVpjZGVmZ2hpanN0dXZ3eHl6goOEhYaHiImKkpOUlZaXmJmaoqOkpaanqKmqsrO0tba3'
    'uLm6wsPExcbHyMnK0tPU1dbX2Nna4uPk5ebn6Onq8vP09fb3+Pn6/9oADAMBAAIRAxEAPwDJooorxD7oKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigAooooAKKKKACiiigD/2Q==')


def jpeg_bytes(marker):
    """이미지 바이트 보존 검증용 실제 JPEG."""
    return JPEG_64x40

def para(text='', style=None, runs=None, num_id=None, ilvl=0, img=None):
    ppr = ''
    if style:
        ppr += '<w:pStyle w:val="%s"/>' % style
    if num_id is not None:
        ppr += '<w:numPr><w:ilvl w:val="%d"/><w:numId w:val="%d"/></w:numPr>' % (ilvl, num_id)
    xml = '<w:p>'
    if ppr:
        xml += '<w:pPr>%s</w:pPr>' % ppr
    if runs:
        for r in runs:
            rpr = ''
            if r.get('b'):
                rpr += '<w:b/>'
            if r.get('i'):
                rpr += '<w:i/>'
            if r.get('u'):
                rpr += '<w:u w:val="single"/>'
            xml += '<w:r>'
            if rpr:
                xml += '<w:rPr>%s</w:rPr>' % rpr
            xml += '<w:t xml:space="preserve">%s</w:t></w:r>' % esc(r['t'])
    if img:
        xml += ('<w:r><w:drawing><wp:inline distT="0" distB="0" distL="0" distR="0">'
                '<wp:extent cx="1905000" cy="1200000"/><wp:docPr id="%d" name="Picture %d"/>'
                '<a:graphic><a:graphicData uri="http://schemas.openxmlformats.org/drawingml/2006/picture">'
                '<pic:pic><pic:nvPicPr><pic:cNvPr id="%d" name="%s"/><pic:cNvPicPr/></pic:nvPicPr>'
                '<pic:blipFill><a:blip r:embed="%s"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>'
                '<pic:spPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="1905000" cy="1200000"/></a:xfrm>'
                '<a:prstGeom prst="rect"><a:avLst/></a:prstGeom></pic:spPr></pic:pic>'
                '</a:graphicData></a:graphic></wp:inline></w:drawing></w:r>'
                ) % (img['id'], img['id'], img['id'], img['name'], img['rid'])
    if text and not runs:
        xml += '<w:r><w:t xml:space="preserve">%s</w:t></w:r>' % esc(text)
    return xml + '</w:p>'

def esc(s):
    return s.replace('&', '&amp;').replace('<', '&lt;').replace('>', '&gt;')

def table(rows):
    xml = ('<w:tbl><w:tblPr><w:tblStyle w:val="TableGrid"/></w:tblPr><w:tblGrid>'
           + '<w:gridCol w:w="2000"/>' * len(rows[0]) + '</w:tblGrid>')
    for row in rows:
        xml += '<w:tr>'
        for cell in row:
            xml += '<w:tc><w:tcPr><w:tcW w:w="2000" w:type="dxa"/></w:tcPr>%s</w:tc>' % para(cell)
        xml += '</w:tr>'
    return xml + '</w:tbl>'

def build(path):
    img1 = png_bytes(40, 24, (30, 120, 220))  # 40x24
    img2 = jpeg_bytes('NBP-SECOND-IMAGE-MARKER'.encode())
    body = []
    body.append(para(runs=[{'t': '정관 자택 보일러 점검기', 'b': True}], style='Title'))
    body.append(para(runs=[
        {'t': '첫 문단입니다. '},
        {'t': '굵은 글씨', 'b': True},
        {'t': ' 와 '},
        {'t': '기울임 글씨', 'i': True},
        {'t': ' 그리고 특수문자 & <태그> "따옴표" 검증용.'},
    ]))
    body.append(para(img={'id': 1, 'name': 'image1.png', 'rid': 'rId4'}))
    body.append(para('실내기 필터를 청소했다.', num_id=1, ilvl=0))
    body.append(para('분배기를 확인했다.', num_id=1, ilvl=0))
    body.append(para('온도조절기 건전지를 교체했다.', num_id=1, ilvl=0))
    body.append(para('보일러 전원을 껐다 켰다.', num_id=2, ilvl=0))
    body.append(para('룸콘 2번방은 따로 확인해야 한다.', num_id=2, ilvl=0))
    body.append(para('점검 결과 정리', style='Heading1'))
    body.append(table([['항목', '값', '비고'], ['거실 온도', '21도', '정상'], ['온수', '48도', '정상']]))
    body.append(para(img={'id': 2, 'name': 'image2.jpg', 'rid': 'rId5'}))
    body.append(para('마지막 문단 — 사진 아래 설명입니다.'))

    document = ('<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
                '<w:document %s><w:body>%s<w:sectPr/></w:body></w:document>' % (NS, ''.join(body)))
    numbering = ('<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
                 '<w:numbering %s>'
                 '<w:abstractNum w:abstractNumId="0"><w:lvl w:ilvl="0"><w:numFmt w:val="decimal"/>'
                 '<w:lvlText w:val="%%1."/><w:start w:val="1"/></w:lvl></w:abstractNum>'
                 '<w:abstractNum w:abstractNumId="1"><w:lvl w:ilvl="0"><w:numFmt w:val="bullet"/>'
                 '<w:lvlText w:val="•"/></w:lvl></w:abstractNum>'
                 '<w:num w:numId="1"><w:abstractNumId w:val="0"/></w:num>'
                 '<w:num w:numId="2"><w:abstractNumId w:val="1"/></w:num>'
                 '</w:numbering>') % NS
    styles = ('<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
              '<w:styles %s><w:style w:type="paragraph" w:styleId="Title"><w:name w:val="Title"/></w:style>'
              '<w:style w:type="paragraph" w:styleId="Heading1"><w:name w:val="heading 1"/></w:style>'
              '</w:styles>') % NS
    rels = ('<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
            '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">'
            '<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>'
            '<Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/numbering" Target="numbering.xml"/>'
            '<Relationship Id="rId4" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="media/image1.png"/>'
            '<Relationship Id="rId5" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/image" Target="media/image2.jpg"/>'
            '</Relationships>')
    core = ('<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
            '<cp:coreProperties xmlns:cp="http://schemas.openxmlformats.org/package/2006/metadata/core-properties" '
            'xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>코어 문서 제목</dc:title></cp:coreProperties>')
    content_types = ('<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
                     '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">'
                     '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>'
                     '<Default Extension="xml" ContentType="application/xml"/>'
                     '<Default Extension="png" ContentType="image/png"/>'
                     '<Default Extension="jpg" ContentType="image/jpeg"/>'
                     '<Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>'
                     '</Types>')
    root_rels = ('<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
                 '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">'
                 '<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>'
                 '<Relationship Id="rId2" Type="http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties" Target="docProps/core.xml"/>'
                 '</Relationships>')

    with zipfile.ZipFile(path, 'w', zipfile.ZIP_DEFLATED) as z:
        z.writestr('[Content_Types].xml', content_types)
        z.writestr('_rels/.rels', root_rels)
        z.writestr('word/document.xml', document)
        z.writestr('word/_rels/document.xml.rels', rels)
        z.writestr('word/numbering.xml', numbering)
        z.writestr('word/styles.xml', styles)
        z.writestr('word/media/image1.png', img1)
        z.writestr('word/media/image2.jpg', img2)
        z.writestr('docProps/core.xml', core)
    return img1, img2

def build_plain(path):
    """제목 스타일 없는 단순 문서: 첫 문단이 제목, 나머지는 본문."""
    body = [para('일반 문서 제목'), para('본문 첫째 줄'), para('본문 둘째 줄')]
    document = ('<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
                '<w:document %s><w:body>%s<w:sectPr/></w:body></w:document>' % (NS, ''.join(body)))
    root_rels = ('<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
                 '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">'
                 '<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>'
                 '</Relationships>')
    content_types = ('<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
                     '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">'
                     '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>'
                     '<Default Extension="xml" ContentType="application/xml"/>'
                     '<Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>'
                     '</Types>')
    with zipfile.ZipFile(path, 'w', zipfile.ZIP_DEFLATED) as z:
        z.writestr('[Content_Types].xml', content_types)
        z.writestr('_rels/.rels', root_rels)
        z.writestr('word/document.xml', document)

def build_prefix(path):
    """'제목: ' 머리표가 붙은 제목 문서."""
    body = [para('제목: 접두어 문서 제목'), para('본문입니다.')]
    document = ('<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
                '<w:document %s><w:body>%s<w:sectPr/></w:body></w:document>' % (NS, ''.join(body)))
    root_rels = ('<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
                 '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">'
                 '<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>'
                 '</Relationships>')
    content_types = ('<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
                     '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">'
                     '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>'
                     '<Default Extension="xml" ContentType="application/xml"/>'
                     '<Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>'
                     '</Types>')
    with zipfile.ZipFile(path, 'w', zipfile.ZIP_DEFLATED) as z:
        z.writestr('[Content_Types].xml', content_types)
        z.writestr('_rels/.rels', root_rels)
        z.writestr('word/document.xml', document)


def main():
    out = sys.argv[1] if len(sys.argv) > 1 else '.'
    os.makedirs(out, exist_ok=True)
    i1, i2 = build(os.path.join(out, 'test_full.docx'))
    build_plain(os.path.join(out, 'test_plain.docx'))
    build_prefix(os.path.join(out, 'test_prefix.docx'))
    with open(os.path.join(out, 'test_full_image1.png'), 'wb') as f:
        f.write(i1)
    with open(os.path.join(out, 'test_full_image2.jpg'), 'wb') as f:
        f.write(i2)
    with open(os.path.join(out, 'broken.docx'), 'wb') as f:
        f.write(b'not a zip file at all')
    print('generated in', out)

if __name__ == '__main__':
    main()
