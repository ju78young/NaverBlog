package com.juyoung.naverblogposter;

import java.util.ArrayList;
import java.util.List;

/**
 * DocxParser 결과를 네이버 스마트에디터에 넣을 순서 묶음으로 바꾼다.
 *
 * 그림은 붙여넣기 HTML 로는 올릴 수 없어서, 편집기 커서 자리에 사진 업로드를 따로 걸어야 한다.
 * 그래서 문서를 그림 위치에서 끊어 [글 묶음] → [사진] → [글 묶음] … 형태로 나눈다.
 * 너무 긴 글은 한 번에 넣지 않도록 MAX_HTML 자 단위로 한 번 더 끊는다.
 */
public final class ContentBuilder {

    /** 한 번에 편집기에 넣을 HTML 길이 상한(넘으면 글 묶음을 나눈다). */
    static final int MAX_HTML = 4500;

    public static final class Segment {
        public String html = "";
        public String plain = "";
        public final List<DocxParser.ImageRef> images = new ArrayList<DocxParser.ImageRef>();

        public boolean hasText() {
            return html != null && html.length() > 0;
        }

        public boolean isImage() {
            return !images.isEmpty();
        }
    }

    public static final class Plan {
        public String title = "";
        public final List<Segment> segments = new ArrayList<Segment>();

        public int imageCount() {
            int n = 0;
            for (Segment s : segments) n += s.images.size();
            return n;
        }

        public int textSegmentCount() {
            int n = 0;
            for (Segment s : segments) if (s.hasText()) n++;
            return n;
        }
    }

    private ContentBuilder() {
    }

    public static Plan build(DocxParser.Doc doc) {
        return build(doc, 1);
    }

    /** maxImagesPerSegment 장까지 한 번의 사진 선택으로 묶는다(1이면 한 장씩 — 순서가 가장 안전). */
    public static Plan build(DocxParser.Doc doc, int maxImagesPerSegment) {
        Plan plan = new Plan();
        if (doc == null) return plan;
        plan.title = doc.title == null ? "" : doc.title.trim();
        int perSegment = Math.max(1, maxImagesPerSegment);

        Segment cur = new Segment();
        StringBuilder plain = new StringBuilder();
        List<DocxParser.Block> listCache = new ArrayList<DocxParser.Block>();
        boolean listOrdered = false;
        int listLevel = 0;

        List<DocxParser.Block> blocks = doc.blocks;
        for (int i = 0; i <= blocks.size(); i++) {
            DocxParser.Block b = i < blocks.size() ? blocks.get(i) : null;

            boolean listContinues = b != null && b.type == DocxParser.TYPE_LIST
                    && !listCache.isEmpty() && b.ordered == listOrdered && b.listLevel == listLevel;
            if (!listCache.isEmpty() && !listContinues) {
                String listHtml = listHtml(listCache, listOrdered);
                if (!cur.html.isEmpty() && cur.html.length() + listHtml.length() > MAX_HTML) {
                    plan.segments.add(cur);
                    cur = new Segment();
                    plain = new StringBuilder();
                }
                cur.html += listHtml;
                for (DocxParser.Block it : listCache) {
                    appendPlain(plain, (listOrdered ? "1. " : "- ") + it.plainText());
                }
                cur.plain = plain.toString();
                listCache.clear();
            }

            if (b == null) break;

            switch (b.type) {
                case DocxParser.TYPE_LIST:
                    if (listCache.isEmpty()) {
                        listOrdered = b.ordered;
                        listLevel = b.listLevel;
                    }
                    listCache.add(b);
                    break;
                case DocxParser.TYPE_IMAGE:
                    if (b.image == null) break;
                    if (cur.hasText()) {
                        plan.segments.add(cur);
                        cur = new Segment();
                        plain = new StringBuilder();
                    }
                    Segment last = plan.segments.isEmpty() ? null : plan.segments.get(plan.segments.size() - 1);
                    if (last != null && last.isImage() && last.images.size() < perSegment) {
                        last.images.add(b.image);
                    } else {
                        Segment iseg = new Segment();
                        iseg.images.add(b.image);
                        plan.segments.add(iseg);
                    }
                    break;
                default:
                    String piece;
                    if (b.type == DocxParser.TYPE_TABLE) {
                        piece = tableHtml(b.rows);
                    } else if (b.type == DocxParser.TYPE_HEADING) {
                        int lv = Math.max(1, Math.min(3, b.headingLevel));
                        String tag = lv == 1 ? "h2" : (lv == 2 ? "h3" : "h4");
                        piece = "<" + tag + ">" + spansHtml(b.spans) + "</" + tag + ">";
                    } else {
                        piece = "<p>" + spansHtml(b.spans) + "</p>";
                    }
                    if (!cur.html.isEmpty() && cur.html.length() + piece.length() > MAX_HTML) {
                        plan.segments.add(cur);
                        cur = new Segment();
                        plain = new StringBuilder();
                    }
                    cur.html += piece;
                    appendPlain(plain, b.plainText());
                    cur.plain = plain.toString();
                    break;
            }
        }
        if (cur.hasText()) plan.segments.add(cur);
        return plan;
    }

    private static String listHtml(List<DocxParser.Block> items, boolean ordered) {
        StringBuilder sb = new StringBuilder();
        sb.append(ordered ? "<ol>" : "<ul>");
        for (DocxParser.Block it : items) {
            sb.append("<li>").append(spansHtml(it.spans)).append("</li>");
        }
        sb.append(ordered ? "</ol>" : "</ul>");
        return sb.toString();
    }

    private static void appendPlain(StringBuilder sb, String text) {
        if (sb.length() > 0) sb.append('\n');
        sb.append(text);
    }

    static String spansHtml(List<DocxParser.Span> spans) {
        StringBuilder sb = new StringBuilder();
        for (DocxParser.Span s : spans) {
            String t = escape(s.text).replace("\n", "<br>");
            if (t.isEmpty()) continue;
            if (s.underline) t = "<u>" + t + "</u>";
            if (s.italic) t = "<i>" + t + "</i>";
            if (s.bold) t = "<b>" + t + "</b>";
            sb.append(t);
        }
        return sb.toString();
    }

    static String tableHtml(List<List<String>> rows) {
        StringBuilder sb = new StringBuilder();
        sb.append("<table border=\"1\" style=\"border-collapse:collapse;width:100%\"><tbody>");
        for (List<String> row : rows) {
            sb.append("<tr>");
            for (String cell : row) {
                sb.append("<td>").append(escape(cell).replace("\n", "<br>")).append("</td>");
            }
            sb.append("</tr>");
        }
        sb.append("</tbody></table>");
        return sb.toString();
    }

    static String escape(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length() + 16);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&': sb.append("&amp;"); break;
                case '<': sb.append("&lt;"); break;
                case '>': sb.append("&gt;"); break;
                case '"': sb.append("&quot;"); break;
                default: sb.append(c);
            }
        }
        return sb.toString();
    }
}
