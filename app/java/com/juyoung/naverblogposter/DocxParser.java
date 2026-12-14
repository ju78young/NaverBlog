package com.juyoung.naverblogposter;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * .docx(ZIP) 파서 — word/document.xml 의 문단·목록·표·그림을 문서 순서대로 읽고,
 * word/_rels/document.xml.rels 로 그림 파일을 찾아 word/media 원본 바이트를 그대로 꺼낸다.
 *
 * Android 프레임워크에 의존하지 않는 순수 자바이므로 같은 코드를 JVM 단위 테스트로 검증한다.
 */
public final class DocxParser {

    public static final int TYPE_PARAGRAPH = 0;
    public static final int TYPE_LIST = 1;
    public static final int TYPE_TABLE = 2;
    public static final int TYPE_IMAGE = 3;
    public static final int TYPE_HEADING = 4;

    /** 문단 안의 서식 구간. */
    public static final class Span {
        public final String text;
        public final boolean bold, italic, underline;

        public Span(String text, boolean bold, boolean italic, boolean underline) {
            this.text = text;
            this.bold = bold;
            this.italic = italic;
            this.underline = underline;
        }
    }

    /** 문서에 놓인 그림 한 장. */
    public static final class ImageRef {
        public int index;          // 1부터, 문서에 나온 순서
        public String relId;       // rId4 등
        public String mediaPath;   // word/media/image1.png
        public String fileName;    // img_001.png (앱 캐시에 저장된 이름)
        public File file;          // 저장된 파일 (imageDir 가 null 이면 null)
        public byte[] bytes;       // 원본 바이트
        public String mime;        // image/png 등
        public int width, height;  // 픽셀 (알 수 없으면 0)
        public long size() { return bytes == null ? 0 : bytes.length; }
    }

    /** 문서 순서를 유지하는 본문 블록. */
    public static final class Block {
        public int type;
        public String style;        // pStyle 값 (Title, Heading1 ...), 없으면 null
        public int headingLevel;    // TYPE_HEADING 일 때 1~3
        public int listLevel;       // 목록 단계 (0부터)
        public boolean ordered;     // 번호 목록이면 true
        public List<Span> spans = new ArrayList<Span>();
        public List<List<String>> rows;   // 표: 행 → 칸 텍스트
        public ImageRef image;      // 그림 블록

        public String plainText() {
            if (type == TYPE_IMAGE) return "";
            if (type == TYPE_TABLE && rows != null) {
                StringBuilder sb = new StringBuilder();
                for (List<String> row : rows) {
                    if (sb.length() > 0) sb.append('\n');
                    for (int i = 0; i < row.size(); i++) {
                        if (i > 0) sb.append(" | ");
                        sb.append(row.get(i));
                    }
                }
                return sb.toString();
            }
            StringBuilder sb = new StringBuilder();
            for (Span s : spans) sb.append(s.text);
            return sb.toString();
        }
    }

    /** 파싱 결과. */
    public static final class Doc {
        public String sourceName = "";
        public String title = "";
        public final List<Block> blocks = new ArrayList<Block>();
        public final List<ImageRef> images = new ArrayList<ImageRef>();
        public final List<String> warnings = new ArrayList<String>();
        public int paragraphCount;   // 본문 문단 수(제목으로 뺀 문단 제외)
        public int listItemCount;
        public int tableCount;
        public int headingCount;

        public String plainText() {
            StringBuilder sb = new StringBuilder();
            for (Block b : blocks) {
                String t = b.plainText();
                if (b.type == TYPE_IMAGE) {
                    if (sb.length() > 0) sb.append('\n');
                    sb.append("(사진 ").append(b.image == null ? "?" : String.valueOf(b.image.index)).append(')');
                    continue;
                }
                if (sb.length() > 0) sb.append('\n');
                if (b.type == TYPE_LIST) sb.append(b.ordered ? "1. " : "- ");
                sb.append(t);
            }
            return sb.toString();
        }

        public String preview(int maxChars) {
            String text = plainText();
            if (maxChars > 0 && text.length() > maxChars) {
                return text.substring(0, maxChars) + " …";
            }
            return text;
        }

        public String summary() {
            StringBuilder sb = new StringBuilder();
            sb.append("문단 ").append(paragraphCount);
            if (listItemCount > 0) sb.append(" · 목록 ").append(listItemCount);
            if (tableCount > 0) sb.append(" · 표 ").append(tableCount);
            sb.append(" · 사진 ").append(images.size());
            sb.append(" · ").append(plainText().length()).append("자");
            return sb.toString();
        }
    }

    private DocxParser() {
    }

    // ────────────────────────────── 공개 API ──────────────────────────────

    /** 파일에서 파싱한다. imageDir 가 있으면 그림을 img_001.png 형식으로 그 안에 저장한다. */
    public static Doc parse(File docxFile, File imageDir) throws IOException {
        if (docxFile == null || !docxFile.isFile()) throw new IOException("파일을 찾을 수 없습니다.");
        if (imageDir != null && !imageDir.exists()) imageDir.mkdirs();
        Doc doc = new Doc();
        doc.sourceName = docxFile.getName();

        ZipFile zip;
        try {
            zip = new ZipFile(docxFile);
        } catch (IOException e) {
            throw new IOException("DOCX(ZIP) 형식이 아닙니다: " + e.getMessage(), e);
        }
        try {
            parseZip(zip, doc, imageDir);
        } finally {
            try { zip.close(); } catch (IOException ignored) { }
        }
        doc.title = cleanTitle(fallbackTitle(docxFile.getName()));
        doc.warnings.add("제목은 파일명으로 했습니다: " + doc.title);
        return doc;
    }

    /** 스트림(content:// 등)에서 파싱한다. 임시 파일에 받아 둔 뒤 파싱하고 지운다. */
    public static Doc parse(InputStream in, File imageDir, File tmpDir, String displayName) throws IOException {
        if (tmpDir != null && !tmpDir.exists()) tmpDir.mkdirs();
        File tmp = File.createTempFile("nbp-docx-", ".docx", tmpDir);
        try {
            FileOutputStream out = new FileOutputStream(tmp);
            try {
                byte[] buf = new byte[64 * 1024];
                int n;
                long total = 0;
                while ((n = in.read(buf)) > 0) {
                    total += n;
                    if (total > 150L * 1024 * 1024) throw new IOException("파일이 너무 큽니다(150MB 초과).");
                    out.write(buf, 0, n);
                }
            } finally {
                out.close();
            }
            Doc doc = parse(tmp, imageDir);
            if (displayName != null && !displayName.trim().isEmpty()) {
                doc.sourceName = displayName;
                doc.title = cleanTitle(fallbackTitle(displayName));
            }
            return doc;
        } finally {
            if (!tmp.delete()) tmp.deleteOnExit();
        }
    }

    // ────────────────────────────── 내부 구현 ──────────────────────────────

    private static void parseZip(ZipFile zip, Doc doc, File imageDir) throws IOException {
        byte[] docXml = readEntry(zip, "word/document.xml");
        if (docXml == null) throw new IOException("word/document.xml 이 없습니다. .docx 파일인지 확인하세요.");

        Map<String, String> rels = parseRels(zip);
        Map<Integer, Boolean> numbering = parseNumbering(zip);
        String coreTitle = parseCoreTitle(zip);

        Document dom = parseXml(docXml);
        Element root = dom.getDocumentElement();
        Element body = firstChildElement(root, "w:body");
        if (body == null) throw new IOException("문서 본문(w:body)을 찾지 못했습니다.");

        Ctx ctx = new Ctx();
        ctx.zip = zip;
        ctx.rels = rels;
        ctx.imageDir = imageDir;
        ctx.doc = doc;

        List<Block> raw = new ArrayList<Block>();
        collectBlocks(body, ctx, raw, numbering);

        // 제목은 무조건 파일명으로 한다 (본문에서 제목을 뽑지 않음).
        // 제목은 parse()에서 파일명으로 채우고, 본문 문단은 전부 그대로 둔다.

        if (raw.isEmpty() && doc.images.isEmpty()) {
            doc.warnings.add("본문에서 글자나 사진을 찾지 못했습니다.");
        }
        for (Block b : raw) {
            doc.blocks.add(b);
            if (b.type == TYPE_PARAGRAPH) doc.paragraphCount++;
            else if (b.type == TYPE_LIST) { doc.listItemCount++; doc.paragraphCount++; }
            else if (b.type == TYPE_TABLE) doc.tableCount++;
            else if (b.type == TYPE_HEADING) { doc.headingCount++; doc.paragraphCount++; }
        }
    }

    private static final class Ctx {
        ZipFile zip;
        Map<String, String> rels;
        File imageDir;
        Doc doc;
    }

    private static void collectBlocks(Element parent, Ctx ctx, List<Block> out, Map<Integer, Boolean> numbering) {
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n.getNodeType() != Node.ELEMENT_NODE) continue;
            Element el = (Element) n;
            String tag = el.getTagName();
            if ("w:p".equals(tag)) {
                addParagraph(el, ctx, out, numbering);
            } else if ("w:tbl".equals(tag)) {
                addTable(el, ctx, out, numbering);
            } else if ("w:sdt".equals(tag)) {
                Element content = firstChildElement(el, "w:sdtContent");
                if (content != null) collectBlocks(content, ctx, out, numbering);
            } else if ("w:sectPr".equals(tag) || "w:tblPr".equals(tag)) {
                // 문서 설정/표 속성 — 본문 아님
            }
        }
    }

    private static void addParagraph(Element p, Ctx ctx, List<Block> out, Map<Integer, Boolean> numbering) {
        List<Span> spans = new ArrayList<Span>();
        List<String> imageRelIds = new ArrayList<String>();
        collectRuns(p, spans, imageRelIds);

        String style = null;
        int ilvl = 0;
        Integer numId = null;
        Element pPr = firstChildElement(p, "w:pPr");
        if (pPr != null) {
            Element pStyle = firstChildElement(pPr, "w:pStyle");
            if (pStyle != null) style = attr(pStyle, "w:val");
            Element numPr = firstChildElement(pPr, "w:numPr");
            if (numPr != null) {
                Element lvl = firstChildElement(numPr, "w:ilvl");
                if (lvl != null) {
                    try { ilvl = Integer.parseInt(attr(lvl, "w:val")); } catch (Exception ignored) { }
                }
                Element id = firstChildElement(numPr, "w:numId");
                if (id != null) {
                    try { numId = Integer.valueOf(attr(id, "w:val")); } catch (Exception ignored) { }
                }
            }
        }

        String text = joinSpans(spans);
        int headingLevel = headingLevelOf(style);
        boolean isList = numId != null && numId.intValue() != 0;

        if (!text.trim().isEmpty()) {
            Block b = new Block();
            b.style = style;
            b.spans = trimSpans(spans);
            if (isList) {
                b.type = TYPE_LIST;
                b.listLevel = ilvl;
                Boolean ordered = numbering.get(numId);
                b.ordered = ordered == null ? true : ordered.booleanValue();
            } else if (headingLevel > 0) {
                b.type = TYPE_HEADING;
                b.headingLevel = headingLevel;
            } else {
                b.type = TYPE_PARAGRAPH;
            }
            out.add(b);
        }

        // 문단 안의 그림은 문단 뒤에 문서 순서대로 붙인다
        for (String relId : imageRelIds) {
            ImageRef img = loadImage(relId, ctx);
            if (img == null) continue;
            Block ib = new Block();
            ib.type = TYPE_IMAGE;
            ib.image = img;
            out.add(ib);
        }
    }

    private static void addTable(Element tbl, Ctx ctx, List<Block> out, Map<Integer, Boolean> numbering) {
        List<List<String>> rows = new ArrayList<List<String>>();
        List<String> strayImages = new ArrayList<String>();
        NodeList trs = tbl.getElementsByTagName("w:tr");
        for (int i = 0; i < trs.getLength(); i++) {
            Element tr = (Element) trs.item(i);
            // 중첩 표의 행은 건너뛴다 (바깥 표 행만)
            if (closestAncestor(tr, "w:tbl") != tbl) continue;
            List<String> cells = new ArrayList<String>();
            for (Node c = tr.getFirstChild(); c != null; c = c.getNextSibling()) {
                if (c.getNodeType() != Node.ELEMENT_NODE) continue;
                Element tc = (Element) c;
                if (!"w:tc".equals(tc.getTagName())) continue;
                StringBuilder cellText = new StringBuilder();
                NodeList ps = tc.getElementsByTagName("w:p");
                for (int k = 0; k < ps.getLength(); k++) {
                    Element cp = (Element) ps.item(k);
                    if (closestAncestor(cp, "w:tc") != tc) continue;
                    List<Span> spans = new ArrayList<Span>();
                    List<String> relIds = new ArrayList<String>();
                    collectRuns(cp, spans, relIds);
                    strayImages.addAll(relIds);
                    String t = joinSpans(spans).trim();
                    if (t.isEmpty()) continue;
                    if (cellText.length() > 0) cellText.append('\n');
                    cellText.append(t);
                }
                cells.add(cellText.toString());
            }
            if (!cells.isEmpty()) rows.add(cells);
        }
        if (rows.isEmpty()) return;
        Block b = new Block();
        b.type = TYPE_TABLE;
        b.rows = rows;
        out.add(b);
        for (String relId : strayImages) {
            ImageRef img = loadImage(relId, ctx);
            if (img == null) continue;
            Block ib = new Block();
            ib.type = TYPE_IMAGE;
            ib.image = img;
            out.add(ib);
        }
    }

    /** 문단/셀 안의 런을 문서 순서대로 훑어 텍스트 서식과 그림 rId 를 모은다. */
    private static void collectRuns(Element parent, List<Span> spans, List<String> imageRelIds) {
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n.getNodeType() != Node.ELEMENT_NODE) continue;
            Element el = (Element) n;
            String tag = el.getTagName();
            if ("w:r".equals(tag)) {
                boolean bold = false, italic = false, underline = false;
                Element rPr = firstChildElement(el, "w:rPr");
                if (rPr != null) {
                    Element b = firstChildElement(rPr, "w:b");
                    if (b != null && !"0".equals(attr(b, "w:val")) && !"false".equals(attr(b, "w:val"))) bold = true;
                    Element it = firstChildElement(rPr, "w:i");
                    if (it != null && !"0".equals(attr(it, "w:val")) && !"false".equals(attr(it, "w:val"))) italic = true;
                    Element u = firstChildElement(rPr, "w:u");
                    if (u != null && !"none".equals(attr(u, "w:val"))) underline = true;
                }
                StringBuilder sb = new StringBuilder();
                collectRunText(el, sb);
                if (sb.length() > 0) {
                    String t = sb.toString();
                    if (!spans.isEmpty()) {
                        Span last = spans.get(spans.size() - 1);
                        if (last.bold == bold && last.italic == italic && last.underline == underline) {
                            spans.set(spans.size() - 1, new Span(last.text + t, bold, italic, underline));
                            continue;
                        }
                    }
                    spans.add(new Span(t, bold, italic, underline));
                }
                // 그림
                NodeList blips = el.getElementsByTagName("a:blip");
                for (int i = 0; i < blips.getLength(); i++) {
                    addRelId(imageRelIds, attr((Element) blips.item(i), "r:embed"));
                }
                NodeList imgs = el.getElementsByTagName("v:imagedata");
                for (int i = 0; i < imgs.getLength(); i++) {
                    addRelId(imageRelIds, attr((Element) imgs.item(i), "r:id"));
                }
            } else if ("w:hyperlink".equals(tag) || "w:ins".equals(tag) || "w:smartTag".equals(tag)
                    || "w:sdt".equals(tag) || "w:sdtContent".equals(tag) || "w:fldSimple".equals(tag)
                    || "w:customXml".equals(tag) || "w:moveTo".equals(tag)) {
                collectRuns(el, spans, imageRelIds);
            }
            // w:del / w:delText 는 지워진 내용이므로 무시
        }
    }

    private static void addRelId(List<String> list, String relId) {
        if (relId != null && !relId.trim().isEmpty() && !list.contains(relId)) list.add(relId);
    }

    private static void collectRunText(Element run, StringBuilder sb) {
        for (Node n = run.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n.getNodeType() == Node.TEXT_NODE) {
                if (sb.length() > 0) sb.append(n.getNodeValue());
                continue;
            }
            if (n.getNodeType() != Node.ELEMENT_NODE) continue;
            Element el = (Element) n;
            String tag = el.getTagName();
            if ("w:t".equals(tag)) {
                sb.append(textOf(el));
            } else if ("w:tab".equals(tag)) {
                sb.append('\t');
            } else if ("w:br".equals(tag) || "w:cr".equals(tag)) {
                sb.append('\n');
            } else if ("w:noBreakHyphen".equals(tag)) {
                sb.append('-');
            } else if ("w:delText".equals(tag)) {
                // 삭제된 텍스트 무시
            }
        }
    }

    private static String textOf(Element el) {
        StringBuilder sb = new StringBuilder();
        NodeList kids = el.getChildNodes();
        for (int i = 0; i < kids.getLength(); i++) {
            Node k = kids.item(i);
            if (k.getNodeType() == Node.TEXT_NODE || k.getNodeType() == Node.CDATA_SECTION_NODE) {
                sb.append(k.getNodeValue());
            }
        }
        return sb.toString();
    }

    private static String joinSpans(List<Span> spans) {
        StringBuilder sb = new StringBuilder();
        for (Span s : spans) sb.append(s.text);
        return sb.toString();
    }

    private static List<Span> trimSpans(List<Span> spans) {
        List<Span> out = new ArrayList<Span>();
        for (Span s : spans) {
            String t = s.text;
            if (out.isEmpty()) {
                int i = 0;
                while (i < t.length() && Character.isWhitespace(t.charAt(i))) i++;
                t = t.substring(i);
            }
            out.add(new Span(t, s.bold, s.italic, s.underline));
        }
        // 끝 공백 정리
        for (int i = out.size() - 1; i >= 0; i--) {
            Span s = out.get(i);
            String t = s.text;
            int end = t.length();
            while (end > 0 && Character.isWhitespace(t.charAt(end - 1))) end--;
            t = t.substring(0, end);
            out.set(i, new Span(t, s.bold, s.italic, s.underline));
            if (!t.isEmpty()) break;
        }
        List<Span> cleaned = new ArrayList<Span>();
        for (Span s : out) if (!s.text.isEmpty()) cleaned.add(s);
        return cleaned;
    }

    private static int headingLevelOf(String style) {
        if (style == null) return 0;
        String s = style.toLowerCase(Locale.US);
        if (s.startsWith("heading")) {
            String num = s.replaceAll("[^0-9]", "");
            if (num.isEmpty()) return 1;
            try {
                int v = Integer.parseInt(num);
                return Math.max(1, Math.min(3, v));
            } catch (Exception e) {
                return 1;
            }
        }
        if (s.contains("제목") || s.contains("subtitle") || s.contains("title")) return 1;
        return 0;
    }

    /** 제목으로 쓸 블록의 인덱스 (없으면 -1). */
    private static int pickTitleIndex(List<Block> blocks, String coreTitle) {
        for (int i = 0; i < blocks.size(); i++) {
            Block b = blocks.get(i);
            if (b.type == TYPE_PARAGRAPH && b.style != null) {
                String s = b.style.toLowerCase(Locale.US);
                if ("title".equals(s) || s.contains("제목")) return i;
            }
        }
        // 문서 첫 줄이 짧으면 그게 제목이다(번호 소제목 제외). 뒤쪽 소제목보다 첫 줄을 우선한다.
        for (int i = 0; i < blocks.size(); i++) {
            Block b = blocks.get(i);
            if (b.type == TYPE_IMAGE) continue;
            if (b.type == TYPE_PARAGRAPH || b.type == TYPE_HEADING) {
                String t = b.plainText().trim();
                if (t.isEmpty()) continue;
                if (t.length() <= 80 && !t.contains("\n") && !isNumberedHeading(t)) return i;
                break;   // 첫 줄이 길거나 번호 소제목이면 아래 큰 제목 후보를 본다
            }
            break;
        }
        // 앞부분(처음 10개 블록 안)의 큰 제목 — 번호 소제목은 제외, 뒤쪽 "출처" 같은 제목은 안 잡는다.
        for (int i = 0; i < Math.min(blocks.size(), 10); i++) {
            Block b = blocks.get(i);
            if (b.type == TYPE_HEADING && b.headingLevel == 1
                    && !isNumberedHeading(b.plainText())) return i;
        }
        return -1;
    }

    /** "1. …", "2) …", "제3장 …" 처럼 번호가 붙은 소제목인지. */
    static boolean isNumberedHeading(String text) {
        if (text == null) return false;
        String t = text.trim();
        return t.matches("^\\d{1,3}\\s*[.)]\\s*\\S.*")
                || t.matches("^제\\s*\\d{1,3}\\s*(장|절|편|부)\\b.*")
                || t.matches("^[①-⑳]\\s*\\S.*");
    }

    /** 제목 앞의 '제목:' 같은 머리표와 따옴표를 떼고 첫 줄만 남긴다. */
    static String cleanTitle(String raw) {
        if (raw == null) return "";
        String t = raw.trim();
        int nl = t.indexOf('\n');
        if (nl > 0) t = t.substring(0, nl).trim();
        String prev;
        do {
            prev = t;
            t = t.replaceFirst("^[\\[【(]?\\s*제\\s*목\\s*[\\]】)]?\\s*[:：\\-–—]\\s*", "");
            t = t.replaceFirst("^[\\[【(]?\\s*제\\s*목\\s*[\\]】)]\\s*", "");
            t = t.trim();
        } while (!t.equals(prev));
        if (t.length() > 1) {
            char a = t.charAt(0), z = t.charAt(t.length() - 1);
            boolean qa = a == '"' || a == '\'' || a == '“' || a == '‘';
            boolean qz = z == '"' || z == '\'' || z == '”' || z == '’';
            if (qa && qz) t = t.substring(1, t.length() - 1).trim();
        }
        return t;
    }

    private static String fallbackTitle(String fileName) {
        if (fileName == null) return "제목 없음";
        int dot = fileName.lastIndexOf('.');
        String base = dot > 0 ? fileName.substring(0, dot) : fileName;
        return base.trim().isEmpty() ? "제목 없음" : base.trim();
    }

    // ── ZIP · XML 도우미 ──

    private static byte[] readEntry(ZipFile zip, String name) throws IOException {
        ZipEntry e = zip.getEntry(name);
        if (e == null) return null;
        byte[] buf = new byte[(int) Math.max(1, e.getSize())];
        InputStream in = zip.getInputStream(e);
        try {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(Math.max(1024, (int) e.getSize()));
            byte[] tmp = new byte[16 * 1024];
            int n;
            while ((n = in.read(tmp)) > 0) out.write(tmp, 0, n);
            return out.toByteArray();
        } finally {
            in.close();
        }
    }

    private static Document parseXml(byte[] xml) throws IOException {
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(false);
            f.setExpandEntityReferences(false);
            trySetFeature(f, "http://apache.org/xml/features/disallow-doctype-decl", true);
            trySetFeature(f, "http://xml.org/sax/features/external-general-entities", false);
            trySetFeature(f, "http://xml.org/sax/features/external-parameter-entities", false);
            DocumentBuilder b = f.newDocumentBuilder();
            return b.parse(new ByteArrayInputStream(xml));
        } catch (Exception e) {
            throw new IOException("문서 XML 을 읽지 못했습니다: " + e.getMessage(), e);
        }
    }

    private static void trySetFeature(DocumentBuilderFactory f, String name, boolean value) {
        try { f.setFeature(name, value); } catch (Exception ignored) { }
    }

    private static Map<String, String> parseRels(ZipFile zip) {
        Map<String, String> map = new HashMap<String, String>();
        try {
            byte[] xml = readEntry(zip, "word/_rels/document.xml.rels");
            if (xml == null) return map;
            Document dom = parseXml(xml);
            NodeList rels = dom.getElementsByTagName("Relationship");
            for (int i = 0; i < rels.getLength(); i++) {
                Element r = (Element) rels.item(i);
                String id = r.getAttribute("Id");
                String target = r.getAttribute("Target");
                if (id == null || target == null || target.isEmpty()) continue;
                map.put(id, target);
            }
        } catch (Exception ignored) {
        }
        return map;
    }

    /** numId → 번호(ordered) 여부. 번호 형식이 bullet 이면 false. */
    private static Map<Integer, Boolean> parseNumbering(ZipFile zip) {
        Map<Integer, Boolean> result = new HashMap<Integer, Boolean>();
        try {
            byte[] xml = readEntry(zip, "word/numbering.xml");
            if (xml == null) return result;
            Document dom = parseXml(xml);
            Map<String, Boolean> abstractOrdered = new HashMap<String, Boolean>();
            NodeList abstracts = dom.getElementsByTagName("w:abstractNum");
            for (int i = 0; i < abstracts.getLength(); i++) {
                Element an = (Element) abstracts.item(i);
                String id = attr(an, "w:abstractNumId");
                boolean ordered = true;
                Element lvl = firstChildElement(an, "w:lvl");
                if (lvl != null) {
                    Element fmt = firstChildElement(lvl, "w:numFmt");
                    String val = fmt == null ? "" : attr(fmt, "w:val");
                    if ("bullet".equalsIgnoreCase(val) || "none".equalsIgnoreCase(val)) ordered = false;
                }
                if (id != null) abstractOrdered.put(id, Boolean.valueOf(ordered));
            }
            NodeList nums = dom.getElementsByTagName("w:num");
            for (int i = 0; i < nums.getLength(); i++) {
                Element num = (Element) nums.item(i);
                String numId = attr(num, "w:numId");
                Element ref = firstChildElement(num, "w:abstractNumId");
                if (numId == null || ref == null) continue;
                Boolean ordered = abstractOrdered.get(attr(ref, "w:val"));
                try {
                    result.put(Integer.valueOf(numId), ordered == null ? Boolean.TRUE : ordered);
                } catch (NumberFormatException ignored) { }
            }
        } catch (Exception ignored) {
        }
        return result;
    }

    private static String parseCoreTitle(ZipFile zip) {
        try {
            byte[] xml = readEntry(zip, "docProps/core.xml");
            if (xml == null) return null;
            Document dom = parseXml(xml);
            NodeList list = dom.getElementsByTagName("dc:title");
            if (list.getLength() == 0) return null;
            String t = textOf((Element) list.item(0)).trim();
            return t.isEmpty() ? null : t;
        } catch (Exception e) {
            return null;
        }
    }

    private static ImageRef loadImage(String relId, Ctx ctx) {
        if (relId == null) return null;
        String target = ctx.rels.get(relId);
        if (target == null) {
            ctx.doc.warnings.add("그림 관계(" + relId + ")를 찾지 못했습니다.");
            return null;
        }
        if (target.startsWith("http://") || target.startsWith("https://")) {
            ctx.doc.warnings.add("인터넷 그림은 건너뜁니다: " + target);
            return null;
        }
        String path = resolveMediaPath(target);
        byte[] bytes;
        try {
            bytes = readEntry(ctx.zip, path);
        } catch (IOException e) {
            bytes = null;
        }
        if (bytes == null) {
            ctx.doc.warnings.add("그림 파일을 찾지 못했습니다: " + path);
            return null;
        }
        String mime = mimeOf(path, bytes);
        if (mime == null) {
            ctx.doc.warnings.add("지원하지 않는 그림 형식입니다(EMF/WMF 등): " + path);
            return null;
        }
        String ext = extFor(mime);
        ImageRef img = new ImageRef();
        img.index = ctx.doc.images.size() + 1;
        img.relId = relId;
        img.mediaPath = path;
        img.bytes = bytes;
        img.mime = mime;
        img.fileName = String.format(Locale.US, "img_%03d.%s", img.index, ext);
        int[] wh = imageSize(bytes, mime);
        img.width = wh[0];
        img.height = wh[1];
        if (ctx.imageDir != null) {
            try {
                File f = new File(ctx.imageDir, img.fileName);
                FileOutputStream out = new FileOutputStream(f);
                try { out.write(bytes); } finally { out.close(); }
                img.file = f;
            } catch (IOException e) {
                ctx.doc.warnings.add("그림 저장 실패: " + img.fileName + " (" + e.getMessage() + ")");
            }
        }
        ctx.doc.images.add(img);
        return img;
    }

    private static String resolveMediaPath(String target) {
        String t = target.replace('\\', '/');
        if (t.startsWith("/")) return t.substring(1);
        if (t.startsWith("word/")) return t;
        if (t.startsWith("../")) {
            String rest = t.substring(3);
            while (rest.startsWith("../")) rest = rest.substring(3);
            return rest.startsWith("word/") ? rest : rest;
        }
        return "word/" + t;
    }

    private static String mimeOf(String path, byte[] bytes) {
        String lower = path.toLowerCase(Locale.US);
        if (lower.endsWith(".png")) return "image/png";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
        if (lower.endsWith(".gif")) return "image/gif";
        if (lower.endsWith(".bmp")) return "image/bmp";
        if (lower.endsWith(".webp")) return "image/webp";
        // 확장자가 없거나 낯설면 시그니처로 판별
        if (bytes != null && bytes.length > 8) {
            if ((bytes[0] & 0xFF) == 0x89 && bytes[1] == 'P' && bytes[2] == 'N' && bytes[3] == 'G') return "image/png";
            if ((bytes[0] & 0xFF) == 0xFF && (bytes[1] & 0xFF) == 0xD8) return "image/jpeg";
            if (bytes[0] == 'G' && bytes[1] == 'I' && bytes[2] == 'F') return "image/gif";
            if (bytes[0] == 'B' && bytes[1] == 'M') return "image/bmp";
            if (bytes.length > 12 && bytes[0] == 'R' && bytes[1] == 'I' && bytes[8] == 'W' && bytes[9] == 'E') return "image/webp";
        }
        return null;
    }

    private static String extFor(String mime) {
        if ("image/png".equals(mime)) return "png";
        if ("image/jpeg".equals(mime)) return "jpg";
        if ("image/gif".equals(mime)) return "gif";
        if ("image/bmp".equals(mime)) return "bmp";
        if ("image/webp".equals(mime)) return "webp";
        return "bin";
    }

    /** PNG/JPEG/GIF 헤더에서 픽셀 크기를 읽는다. 모르면 0,0. */
    private static int[] imageSize(byte[] b, String mime) {
        try {
            if ("image/png".equals(mime) && b.length > 24) {
                int w = ((b[16] & 0xFF) << 24) | ((b[17] & 0xFF) << 16) | ((b[18] & 0xFF) << 8) | (b[19] & 0xFF);
                int h = ((b[20] & 0xFF) << 24) | ((b[21] & 0xFF) << 16) | ((b[22] & 0xFF) << 8) | (b[23] & 0xFF);
                return new int[]{w, h};
            }
            if ("image/gif".equals(mime) && b.length > 10) {
                int w = (b[6] & 0xFF) | ((b[7] & 0xFF) << 8);
                int h = (b[8] & 0xFF) | ((b[9] & 0xFF) << 8);
                return new int[]{w, h};
            }
            if ("image/jpeg".equals(mime)) {
                int i = 2;
                while (i + 9 < b.length) {
                    if ((b[i] & 0xFF) != 0xFF) { i++; continue; }
                    int marker = b[i + 1] & 0xFF;
                    int len = ((b[i + 2] & 0xFF) << 8) | (b[i + 3] & 0xFF);
                    if (marker >= 0xC0 && marker <= 0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
                        int h = ((b[i + 5] & 0xFF) << 8) | (b[i + 6] & 0xFF);
                        int w = ((b[i + 7] & 0xFF) << 8) | (b[i + 8] & 0xFF);
                        return new int[]{w, h};
                    }
                    i += 2 + len;
                }
            }
        } catch (Exception ignored) {
        }
        return new int[]{0, 0};
    }

    private static String attr(Element el, String name) {
        String v = el.getAttribute(name);
        return v == null || v.isEmpty() ? null : v;
    }

    private static Element firstChildElement(Element parent, String tag) {
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n.getNodeType() == Node.ELEMENT_NODE && tag.equals(((Element) n).getTagName())) return (Element) n;
        }
        return null;
    }

    private static Element closestAncestor(Element el, String tag) {
        Node n = el.getParentNode();
        while (n != null && n.getNodeType() == Node.ELEMENT_NODE) {
            if (tag.equals(((Element) n).getTagName())) return (Element) n;
            n = n.getParentNode();
        }
        return null;
    }
}
