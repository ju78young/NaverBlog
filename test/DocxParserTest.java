import com.juyoung.naverblogposter.ContentBuilder;
import com.juyoung.naverblogposter.DocxParser;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * DocxParser / ContentBuilder JVM 단위 테스트.
 * 실행: bash test/run_tests.sh
 */
public class DocxParserTest {

    private static int passed = 0;
    private static final List<String> failures = new ArrayList<String>();
    private static File fixtures;

    public static void main(String[] args) throws Exception {
        fixtures = new File(args.length > 0 ? args[0] : "test/fixtures");
        testTitleAndCounts();
        testBlockOrder();
        testSpanFormatting();
        testLists();
        testTable();
        testImagesBytesAndOrder();
        testPlainDocTitleFallback();
        testTitlePrefixCleanup();
        testBrokenFile();
        testContentBuilderSegments();
        testContentBuilderEscaping();
        testContentBuilderTableAndLists();
        testContentBuilderPlainFallback();
        testMissingImageFileRecordedAsWarning();

        System.out.println();
        System.out.println("통과 " + passed + " / 실패 " + failures.size());
        if (!failures.isEmpty()) {
            for (String f : failures) System.out.println("  ✗ " + f);
            System.exit(1);
        }
        System.out.println("모든 테스트 통과 ✔");
    }

    // ── 테스트 ──

    static void testTitleAndCounts() {
        try {
            DocxParser.Doc doc = parseFull();
            check("제목은 파일명", "test_full", doc.title);
            check("사진 수", 2, doc.images.size());
            check("표 수", 1, doc.tableCount);
            check("목록 수", 5, doc.listItemCount);
            check("소제목 수", 2, doc.headingCount); // 문서 제목 문단 + 소제목
            check("본문 문단 수", 9, doc.paragraphCount); // 제목 문단 + p1 + 목록5 + 소제목1 + 마지막 문단
            checkTrue("요약 문자열", doc.summary().contains("사진 2"));
        } catch (Exception e) {
            fail("testTitleAndCounts", e);
        }
    }

    static void testBlockOrder() {
        try {
            DocxParser.Doc doc = parseFull();
            int[] expect = {
                    DocxParser.TYPE_HEADING,     // 문서 제목 문단(본문에 그대로 남음)
                    DocxParser.TYPE_PARAGRAPH,   // 첫 문단(굵게/기울임)
                    DocxParser.TYPE_IMAGE,       // 이미지1
                    DocxParser.TYPE_LIST, DocxParser.TYPE_LIST, DocxParser.TYPE_LIST,
                    DocxParser.TYPE_LIST, DocxParser.TYPE_LIST,
                    DocxParser.TYPE_HEADING,     // 소제목
                    DocxParser.TYPE_TABLE,       // 표
                    DocxParser.TYPE_IMAGE,       // 이미지2
                    DocxParser.TYPE_PARAGRAPH,   // 마지막 문단
            };
            check("블록 수", expect.length, doc.blocks.size());
            for (int i = 0; i < Math.min(expect.length, doc.blocks.size()); i++) {
                check("블록 " + i + " 종류", expect[i], doc.blocks.get(i).type);
            }
            checkTrue("첫 문단 텍스트", doc.blocks.get(1).plainText().startsWith("첫 문단입니다."));
            checkTrue("마지막 문단 텍스트", doc.blocks.get(doc.blocks.size() - 1).plainText().contains("사진 아래 설명"));
            check("이미지1 순번", 1, doc.blocks.get(2).image.index);
            check("이미지2 순번", 2, doc.blocks.get(10).image.index);
        } catch (Exception e) {
            fail("testBlockOrder", e);
        }
    }

    static void testSpanFormatting() {
        try {
            DocxParser.Doc doc = parseFull();
            DocxParser.Block p = doc.blocks.get(1);
            String bold = null, italic = null;
            for (DocxParser.Span s : p.spans) {
                if (s.bold) bold = s.text;
                if (s.italic) italic = s.text;
            }
            check("굵은 구간", "굵은 글씨", bold);
            check("기울임 구간", "기울임 글씨", italic);
            checkTrue("특수문자 원문 보존", p.plainText().contains("<태그>") && p.plainText().contains("&"));
        } catch (Exception e) {
            fail("testSpanFormatting", e);
        }
    }

    static void testLists() {
        try {
            DocxParser.Doc doc = parseFull();
            List<DocxParser.Block> lists = new ArrayList<DocxParser.Block>();
            for (DocxParser.Block b : doc.blocks) if (b.type == DocxParser.TYPE_LIST) lists.add(b);
            check("목록 개수", 5, lists.size());
            checkTrue("첫 3개는 번호 목록", lists.get(0).ordered && lists.get(1).ordered && lists.get(2).ordered);
            checkTrue("뒤 2개는 불릿", !lists.get(3).ordered && !lists.get(4).ordered);
            check("목록 단계", 0, lists.get(0).listLevel);
            check("첫 목록 텍스트", "실내기 필터를 청소했다.", lists.get(0).plainText());
        } catch (Exception e) {
            fail("testLists", e);
        }
    }

    static void testTable() {
        try {
            DocxParser.Doc doc = parseFull();
            DocxParser.Block t = null;
            for (DocxParser.Block b : doc.blocks) if (b.type == DocxParser.TYPE_TABLE) t = b;
            checkTrue("표 존재", t != null);
            check("표 행 수", 3, t.rows.size());
            check("표 열 수", 3, t.rows.get(0).size());
            check("머리글 1", "항목", t.rows.get(0).get(0));
            check("머리글 3", "비고", t.rows.get(0).get(2));
            check("본문 칸", "21도", t.rows.get(1).get(1));
        } catch (Exception e) {
            fail("testTable", e);
        }
    }

    static void testImagesBytesAndOrder() throws Exception {
        try {
            File dir = Files.createTempDirectory("nbp-images").toFile();
            DocxParser.Doc doc = DocxParser.parse(new File(fixtures, "test_full.docx"), dir);
            check("사진 2장", 2, doc.images.size());
            check("첫 사진 파일명", "img_001.png", doc.images.get(0).fileName);
            check("둘째 사진 파일명", "img_002.jpg", doc.images.get(1).fileName);
            check("첫 사진 MIME", "image/png", doc.images.get(0).mime);
            check("둘째 사진 MIME", "image/jpeg", doc.images.get(1).mime);
            checkTrue("첫 사진 크기 읽기", doc.images.get(0).width == 40 && doc.images.get(0).height == 24);
            checkTrue("둘째 사진 크기 읽기", doc.images.get(1).width == 64 && doc.images.get(1).height == 40);

            byte[] src1 = readAll(new File(fixtures, "test_full_image1.png"));
            byte[] src2 = readAll(new File(fixtures, "test_full_image2.jpg"));
            checkTrue("첫 사진 바이트 일치", Arrays.equals(src1, doc.images.get(0).bytes));
            checkTrue("둘째 사진 바이트 일치", Arrays.equals(src2, doc.images.get(1).bytes));
            checkTrue("첫 사진 캐시 저장", new File(dir, "img_001.png").isFile());
            checkTrue("둘째 사진 캐시 저장", new File(dir, "img_002.jpg").isFile());
            checkTrue("저장 파일 바이트 일치", Arrays.equals(src1, readAll(new File(dir, "img_001.png"))));
            check("문서 순서 = 사진 순서", doc.blocks.get(2).image.fileName, doc.images.get(0).fileName);
            check("문서 순서 = 사진 순서2", doc.blocks.get(10).image.fileName, doc.images.get(1).fileName);
            deleteTree(dir);
        } catch (Exception e) {
            fail("testImagesBytesAndOrder", e);
        }
    }

    static void testPlainDocTitleFallback() {
        try {
            DocxParser.Doc doc = DocxParser.parse(new File(fixtures, "test_plain.docx"), null);
            check("제목은 파일명", "test_plain", doc.title);
            check("본문 문단 3개", 3, doc.blocks.size());
            check("사진 없음", 0, doc.images.size());
            check("본문 첫 줄", "일반 문서 제목", doc.blocks.get(0).plainText());
        } catch (Exception e) {
            fail("testPlainDocTitleFallback", e);
        }
    }

    static void testTitlePrefixCleanup() {
        try {
            DocxParser.Doc doc = DocxParser.parse(new File(fixtures, "test_prefix.docx"), null);
            check("제목은 파일명", "test_prefix", doc.title);
            check("본문은 그대로", 2, doc.blocks.size());
        } catch (Exception e) {
            fail("testTitlePrefixCleanup", e);
        }
    }

    static void testBrokenFile() {
        try {
            DocxParser.parse(new File(fixtures, "broken.docx"), null);
            fail("testBrokenFile: 예외가 나야 하는데 통과함");
        } catch (IOException e) {
            pass("깨진 파일 예외 처리: " + e.getMessage());
        } catch (Exception e) {
            fail("testBrokenFile", e);
        }
    }

    static void testContentBuilderSegments() {
        try {
            DocxParser.Doc doc = parseFull();
            ContentBuilder.Plan plan = ContentBuilder.build(doc, 1);
            check("제목 전달", doc.title, plan.title);
            check("사진 수", 2, plan.imageCount());
            // [글][사진1][글(목록+소제목+표)][사진2][글]
            check("묶음 수", 5, plan.segments.size());
            checkTrue("첫 묶음은 글", plan.segments.get(0).hasText() && !plan.segments.get(0).isImage());
            checkTrue("둘째 묶음은 사진", plan.segments.get(1).isImage() && !plan.segments.get(1).hasText());
            check("둘째 묶음 사진 순번", 1, plan.segments.get(1).images.get(0).index);
            check("셋째 묶음 사진 순번", 2, plan.segments.get(3).images.get(0).index);
            checkTrue("마지막 묶음은 글", plan.segments.get(4).hasText());
            checkTrue("표 HTML 포함", plan.segments.get(2).html.contains("<table"));
            checkTrue("소제목 h2", plan.segments.get(2).html.contains("<h2>점검 결과 정리</h2>"));
            int htmlImages = 0;
            for (ContentBuilder.Segment s : plan.segments) if (s.html.contains("<img")) htmlImages++;
            check("HTML 에 img 태그 없음", 0, htmlImages);
        } catch (Exception e) {
            fail("testContentBuilderSegments", e);
        }
    }

    static void testContentBuilderEscaping() {
        try {
            DocxParser.Doc doc = parseFull();
            ContentBuilder.Plan plan = ContentBuilder.build(doc, 1);
            String html = plan.segments.get(0).html;
            checkTrue("굵게 태그", html.contains("<b>굵은 글씨</b>"));
            checkTrue("기울임 태그", html.contains("<i>기울임 글씨</i>"));
            checkTrue("꺾쇠 이스케이프", html.contains("&lt;태그&gt;"));
            checkTrue("앰퍼샌드 이스케이프", html.contains("&amp;"));
            checkTrue("원문 꺾쇠 없음", !html.contains("<태그>"));
        } catch (Exception e) {
            fail("testContentBuilderEscaping", e);
        }
    }

    static void testContentBuilderTableAndLists() {
        try {
            DocxParser.Doc doc = parseFull();
            ContentBuilder.Plan plan = ContentBuilder.build(doc, 1);
            String listHtml = plan.segments.get(2).html;
            checkTrue("번호 목록 ol", listHtml.contains("<ol>"));
            checkTrue("불릿 목록 ul", listHtml.contains("<ul>"));
            checkTrue("첫 목록 항목", listHtml.contains("<li>실내기 필터를 청소했다.</li>"));
            String tableHtml = plan.segments.get(2).html;
            checkTrue("표 행", tableHtml.contains("<tr><td>거실 온도</td><td>21도</td><td>정상</td></tr>"));
            checkTrue("표 닫힘", tableHtml.contains("</table>"));
        } catch (Exception e) {
            fail("testContentBuilderTableAndLists", e);
        }
    }

    static void testContentBuilderPlainFallback() {
        try {
            DocxParser.Doc doc = parseFull();
            ContentBuilder.Plan plan = ContentBuilder.build(doc, 1);
            for (ContentBuilder.Segment s : plan.segments) {
                if (!s.hasText()) continue;
                checkTrue("평문에 HTML 태그 없음", !s.plain.contains("</") && !s.plain.contains("<p>"));
                checkTrue("평문 비어 있지 않음", s.plain.trim().length() > 0);
            }
            checkTrue("평문에 목록 표시", plan.segments.get(2).plain.contains("1. 실내기 필터를 청소했다."));
        } catch (Exception e) {
            fail("testContentBuilderPlainFallback", e);
        }
    }

    static void testMissingImageFileRecordedAsWarning() {
        try {
            DocxParser.Doc doc = parseFull();
            boolean hasTitleWarning = false;
            for (String w : doc.warnings) if (w.contains("제목")) hasTitleWarning = true;
            checkTrue("제목 안내 남김", hasTitleWarning);
        } catch (Exception e) {
            fail("testMissingImageFileRecordedAsWarning", e);
        }
    }

    // ── 도우미 ──

    private static DocxParser.Doc parseFull() throws IOException {
        return DocxParser.parse(new File(fixtures, "test_full.docx"), null);
    }

    private static byte[] readAll(File f) throws IOException {
        FileInputStream in = new FileInputStream(f);
        try {
            byte[] buf = new byte[(int) f.length()];
            int off = 0;
            while (off < buf.length) {
                int n = in.read(buf, off, buf.length - off);
                if (n < 0) break;
                off += n;
            }
            return buf;
        } finally {
            in.close();
        }
    }

    private static void deleteTree(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        f.delete();
    }

    private static void check(String label, Object expected, Object actual) {
        if (expected == null ? actual == null : expected.equals(actual)) {
            pass(label + " = " + actual);
        } else {
            fail(label + ": 기대 [" + expected + "] 실제 [" + actual + "]");
        }
    }

    private static void checkTrue(String label, boolean cond) {
        if (cond) pass(label);
        else fail(label + ": 조건 불충족");
    }

    private static void pass(String msg) {
        passed++;
        System.out.println("  ✓ " + msg);
    }

    private static void fail(String msg) {
        failures.add(msg);
        System.out.println("  ✗ " + msg);
    }

    private static void fail(String test, Exception e) {
        failures.add(test + " 예외: " + e);
        System.out.println("  ✗ " + test + " 예외: " + e);
        e.printStackTrace(System.out);
    }
}
