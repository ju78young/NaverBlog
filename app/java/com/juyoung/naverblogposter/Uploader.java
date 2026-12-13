package com.juyoung.naverblogposter;

import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.webkit.ValueCallback;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * .docx 내용을 네이버 스마트에디터에 자동으로 채우는 진행기.
 *
 * 순서: 편집기 준비 확인 → 제목 → (글 묶음 → 사진)* → 임시저장/발행
 * 모든 단계는 자바가 JS 드라이버(NBP.*)를 호출해 확인하고, 사진 버튼·저장·발행 버튼은
 * 사용자 제스처가 필요하므로 좌표로 실제 탭(MotionEvent)을 보낸다.
 * 막히면 단계별로 로그를 남기고 다음 단계로 넘어간다(전체를 멈추지 않음).
 */
public class Uploader {

    public interface Listener {
        void onStatus(String text, int percent);

        void onDone(boolean ok, String message);
    }

    private static final int PH_IDLE = 0;
    private static final int PH_WAIT_EDITOR = 1;
    private static final int PH_TITLE = 2;
    private static final int PH_SEG_PRE = 3;
    private static final int PH_SEG_PASTE = 4;
    private static final int PH_SEG_WAIT = 5;
    private static final int PH_SEG_TYPE = 6;
    private static final int PH_IMG_BUTTON = 7;
    private static final int PH_IMG_LAND = 8;
    private static final int PH_IMG_MANUAL = 9;
    private static final int PH_IMG_CONFIRM = 10;
    private static final int PH_SAVE = 11;
    private static final int PH_PUB_OPEN = 12;
    private static final int PH_PUB_VIS = 13;
    private static final int PH_PUB_CONFIRM = 14;
    private static final int PH_SEG_STATS = 16;
    private static final int PH_IMG_FRESH = 17;
    private static final int PH_DONE = 15;

    private interface JsCb {
        void onResult(JSONObject o);
    }

    private final WebView web;
    private final Listener listener;
    private final Settings settings;
    private final Handler h = new Handler(Looper.getMainLooper());

    private ContentBuilder.Plan plan;
    private final ArrayDeque<Uri> images = new ArrayDeque<Uri>();
    private final List<Uri> allImages = new ArrayList<Uri>();

    private int phase = PH_IDLE;
    private long deadline;
    private boolean running;
    private int segIdx;
    private int doneText, doneImages;
    private int baseTextLen, baseImages;
    private boolean typedFallback;
    private boolean chooserSeen;
    private int imgTapRetries;
    private long imgTapAt;
    private int totalText, totalImages;
    /** 글쓰기 화면이 아닌 곳(예: www.naver.com)에 멈춰 있을 때 한 번만 다시 여는 플래그. */
    private boolean editorReloadTried;
    private final Runnable reinjectDriver;
    private long lastWaitLogAt;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            try {
                step();
            } catch (Exception e) {
                Diag.log("자동", "단계 오류: " + e);
                schedule(700);
            }
        }
    };

    private long startAt;

    public Uploader(WebView web, Settings settings, Listener listener, Runnable reinjectDriver) {
        this.web = web;
        this.settings = settings;
        this.listener = listener;
        this.reinjectDriver = reinjectDriver;
    }

    public boolean isActive() {
        return running && phase != PH_IDLE && phase != PH_DONE;
    }

    public boolean isManualWait() {
        return running && phase == PH_IMG_MANUAL;
    }

    /** 앱 화면 큰 상태 카드의 둘째 줄 — "글 1/2 · 사진 0/2 · 8%". */
    public String progressDetail() {
        if (!running) return "";
        return "글 " + doneText + "/" + totalText + " · 사진 " + doneImages + "/" + totalImages
                + " · " + percent() + "%";
    }

    public void start(ContentBuilder.Plan plan, List<Uri> imageUris) {
        this.plan = plan;
        this.images.clear();
        this.allImages.clear();
        if (imageUris != null) {
            for (Uri u : imageUris) {
                images.add(u);
                allImages.add(u);
            }
        }
        segIdx = 0;
        doneText = 0;
        doneImages = 0;
        typedFallback = false;
        chooserSeen = false;
        imgTapRetries = 0;
        imgTapAt = 0;
        editorReloadTried = false;
        lastWaitLogAt = 0;
        startAt = SystemClock.uptimeMillis();
        totalText = Math.max(1, plan == null ? 0 : plan.textSegmentCount());
        totalImages = plan == null ? 0 : plan.imageCount();
        running = true;
        phase = PH_WAIT_EDITOR;
        deadline = SystemClock.uptimeMillis() + 90000;
        status("글쓰기 화면 여는 중…", 3);
        Diag.log("자동", "시작 — 글 묶음 " + totalText + "개, 사진 " + totalImages
                + "장, 방식=" + settings.publishTarget() + ", 자동발행=" + settings.autoPublish());
        schedule(400);
    }

    public void cancel() {
        if (!running) return;
        running = false;
        phase = PH_IDLE;
        h.removeCallbacksAndMessages(null);
        status("중단됨", 0);
        Diag.log("자동", "사용자가 중단했습니다.");
        listener.onDone(false, "중단했습니다.");
    }

    /** WebView 파일 선택창이 열릴 때 호출. 사진 업로드 대기 중일 때만 대기 중인 사진을 순서대로 넘긴다. */
    public Uri[] onChooserRequested() {
        if (!running || images.isEmpty()) return null;
        if (phase != PH_IMG_FRESH && phase != PH_IMG_LAND && phase != PH_IMG_MANUAL && phase != PH_IMG_BUTTON) {
            Diag.log("자동", "사진 단계 외 파일 선택창 무시 (phase=" + phase + ")");
            return null;
        }
        chooserSeen = true;
        Uri next = images.peek();
        Diag.log("자동", "파일 선택창 → 사진 전달: " + (next == null ? "없음" : next.getLastPathSegment()));
        return new Uri[]{next};
    }

    // ────────────────────────── 단계 처리 ──────────────────────────

    private void step() {
        switch (phase) {
            case PH_WAIT_EDITOR:
                if (past()) {
                    if (retryEditorOnce()) return;
                    fail("글쓰기 화면이 준비되지 않았습니다. [글쓰기 열기]로 화면을 연 뒤 다시 시도하세요.");
                    return;
                }
                js("ready()", new JsCb() {
                    @Override
                    public void onResult(JSONObject o) {
                        if (o.optBoolean("login")) {
                            fail("네이버 로그인이 필요합니다. [🔑 로그인]으로 로그인한 뒤 다시 시도하세요.");
                            return;
                        }
                        String err = o.optString("error");
                        if (err.contains("NBP") && reinjectDriver != null) {
                            Diag.log("자동", "드라이버 미주입 감지 → 재주입");
                            reinjectDriver.run();
                            schedule(700);
                            return;
                        }
                        if (o.optBoolean("ok")) {
                            Diag.log("자동", "편집기 준비됨 — frame=" + o.optString("frame")
                                    + ", 제목칸=" + o.optBoolean("hasTitle"));
                            status("제목 넣는 중…", 8);
                            dismissPopupsThenTitle();
                        } else if (isStuckOutsideEditor() && retryEditorOnce()) {
                            return;
                        } else {
                            long now = SystemClock.uptimeMillis();
                            if (now - lastWaitLogAt > 4500) {
                                lastWaitLogAt = now;
                                Diag.log("자동", "편집기 대기 — url=" + o.optString("url")
                                        + " title=" + o.optBoolean("hasTitle")
                                        + " toolbar=" + o.optBoolean("hasToolbar")
                                        + " ifr=" + o.optInt("ifrCount")
                                        + (err.isEmpty() ? "" : " err=" + err));
                                // 임시글 복구 팝업 등이 편집기를 막고 있을 수 있어 먼저 닫아 본다.
                                js("dismissPopups()", null);
                            }
                            if (now - startAt > 15000) {
                                status("글쓰기 화면을 기다리는 중…", 5);
                            }
                            schedule(800);
                        }
                    }
                });
                break;

            case PH_TITLE:
                js("titleTapInfo()", new JsCb() {
                    @Override
                    public void onResult(JSONObject tapObj) {
                        if (tapObj.optBoolean("ok")) tap(tapObj);
                        h.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                js("setTitle(" + quote(plan.title) + ")", new JsCb() {
                                    @Override
                                    public void onResult(JSONObject o) {
                                        if (o.optBoolean("ok")) {
                                            Diag.log("자동", "제목 입력 완료 (" + o.optString("mode")
                                                    + ", ph=" + o.optBoolean("phVisible") + ")");
                                            phase = PH_SEG_PRE;
                                            schedule(450);
                                        } else {
                                            Diag.log("자동", "JS 제목 입력 미반영(" + o.optString("mode")
                                                    + ", ph=" + o.optBoolean("phVisible") + ") → 클립보드 Ctrl+V 시도");
                                            try {
                                                android.content.ClipboardManager cm = (android.content.ClipboardManager)
                                                        web.getContext().getSystemService(android.content.Context.CLIPBOARD_SERVICE);
                                                if (cm != null) {
                                                    cm.setPrimaryClip(android.content.ClipData.newPlainText("title", plan.title));
                                                }
                                                long t = android.os.SystemClock.uptimeMillis();
                                                web.dispatchKeyEvent(new android.view.KeyEvent(t, t, android.view.KeyEvent.ACTION_DOWN,
                                                        android.view.KeyEvent.KEYCODE_V, 0, android.view.KeyEvent.META_CTRL_ON | android.view.KeyEvent.META_CTRL_LEFT_ON));
                                                web.dispatchKeyEvent(new android.view.KeyEvent(t, t + 30, android.view.KeyEvent.ACTION_UP,
                                                        android.view.KeyEvent.KEYCODE_V, 0, android.view.KeyEvent.META_CTRL_ON | android.view.KeyEvent.META_CTRL_LEFT_ON));
                                            } catch (Exception e) {
                                                Diag.log("자동", "클립보드 Ctrl+V 실패: " + e.getMessage());
                                            }
                                            phase = PH_SEG_PRE;
                                            schedule(600);
                                        }
                                    }
                                });
                            }
                        }, 250);
                    }
                });
                break;

            case PH_SEG_PRE:
                nextSegment();
                break;

            case PH_SEG_STATS:
                captureBase();
                break;

            case PH_SEG_PASTE:
                final ContentBuilder.Segment seg = currentSegment();
                if (seg == null) {
                    nextSegment();
                    return;
                }
                js("pasteSegment(" + quote(seg.html) + "," + quote(seg.plain) + ")", new JsCb() {
                    @Override
                    public void onResult(JSONObject o) {
                        Diag.log("자동", "본문 입력(" + o.optString("strategy") + ") ok=" + o.optBoolean("ok")
                                + " 문단 " + o.optJSONObject("before") + " → " + o.optJSONObject("after"));
                        phase = PH_SEG_WAIT;
                        deadline = SystemClock.uptimeMillis() + 16000;
                        schedule(600);
                    }
                });
                break;

            case PH_SEG_WAIT:
                js("stats()", new JsCb() {
                    @Override
                    public void onResult(JSONObject o) {
                        int len = o.optInt("textLength");
                        if (len > baseTextLen + 1) {
                            Diag.log("자동", "본문 " + (segIdx + 1) + "번째 묶음 들어감 (" + len + "자)");
                            doneText++;
                            prog();
                            segIdx++;
                            phase = PH_SEG_PRE;
                            schedule(400);
                        } else if (past()) {
                            if (!typedFallback) {
                                typedFallback = true;
                                phase = PH_SEG_TYPE;
                                schedule(200);
                            } else {
                                Diag.log("자동", "본문 묶음을 넣지 못했습니다 — 건너뜁니다.");
                                typedFallback = false;
                                segIdx++;
                                phase = PH_SEG_PRE;
                                schedule(300);
                            }
                        } else {
                            schedule(700);
                        }
                    }
                });
                break;

            case PH_SEG_TYPE:
                js("typePlain(" + quote(currentSegment() == null ? "" : currentSegment().plain) + ")", new JsCb() {
                    @Override
                    public void onResult(JSONObject o) {
                        Diag.log("자동", "평문 입력 재시도 ok=" + o.optBoolean("ok"));
                        phase = PH_SEG_WAIT;
                        deadline = SystemClock.uptimeMillis() + 16000;
                        schedule(700);
                    }
                });
                break;

            case PH_IMG_BUTTON:
                // 1) 본문 끝에 커서를 두고 사진 버튼을 확인한다(이때 키보드가 올라와 화면이 밀릴 수 있다).
                imgTapRetries = 0;
                js("imageButton()", new JsCb() {
                    @Override
                    public void onResult(JSONObject o) {
                        if (!o.optBoolean("ok")) {
                            Diag.log("자동", "사진 버튼을 찾지 못했습니다: " + o.optString("error"));
                            switchToManual("사진 버튼을 자동으로 누르지 못했습니다. 화면에서 사진(🖼) 버튼을 눌러 주세요.");
                            return;
                        }
                        phase = PH_IMG_FRESH;
                        schedule(700);
                    }
                });
                break;

            case PH_IMG_FRESH:
                // 2) 좌표를 다시 재서 바로 누른다.
                phase = PH_IMG_LAND;
                deadline = SystemClock.uptimeMillis() + 70000;
                chooserSeen = false;
                imgTapAt = SystemClock.uptimeMillis();
                js("imageRectOnly()", new JsCb() {
                    @Override
                    public void onResult(JSONObject o) {
                        if (!o.optBoolean("ok")) {
                            switchToManual("사진 버튼을 자동으로 누르지 못했습니다. 화면에서 사진(🖼) 버튼을 눌러 주세요.");
                            return;
                        }
                        boolean tapped = tap(o);
                        imgTapAt = SystemClock.uptimeMillis();
                        Diag.log("자동", "사진 버튼 탭(" + (imgTapRetries + 1) + ") " + (tapped ? "보냄" : "실패")
                                + " sel=" + o.optString("sel") + " rect=" + o.optJSONObject("rect"));
                        if (!tapped) switchToManual("화면에서 사진 버튼을 직접 눌러 주세요.");
                        schedule(900);
                    }
                });
                break;

            case PH_IMG_LAND:
                js("stats()", new JsCb() {
                    @Override
                    public void onResult(JSONObject o) {
                        int now = Math.max(o.optInt("imageComponents"), 0);
                        if (now > baseImages) {
                            Diag.log("자동", "사진 " + (doneImages + 1) + "장 올라감 (사진 요소 " + now + "개)");
                            phase = PH_IMG_CONFIRM;
                            schedule(300);
                            return;
                        }
                        if (!chooserSeen && SystemClock.uptimeMillis() - imgTapAt > 3800) {
                            if (imgTapRetries < 2) {
                                imgTapRetries++;
                                Diag.log("자동", "사진 선택창 미반응 — 스크롤 정리 후 재시도 (" + imgTapRetries + "/2)");
                                phase = PH_IMG_FRESH;
                                schedule(400);
                            } else {
                                switchToManual("사진 선택창이 열리지 않았습니다. 화면에서 사진(🖼) 버튼을 직접 눌러 주세요.");
                            }
                            return;
                        }
                        if (past()) {
                            Diag.log("자동", "사진 업로드 대기 시간 초과 — 다음으로 넘어갑니다.");
                            finishImage();
                            return;
                        }
                        schedule(900);
                    }
                });
                break;

            case PH_IMG_MANUAL:
                js("stats()", new JsCb() {
                    @Override
                    public void onResult(JSONObject o) {
                        int now = Math.max(o.optInt("imageComponents"), 0);
                        if (now > baseImages) {
                            Diag.log("자동", "직접 누른 사진 버튼으로 사진이 들어갔습니다.");
                            phase = PH_IMG_CONFIRM;
                            schedule(300);
                            return;
                        }
                        if (past()) {
                            Diag.log("자동", "사진을 건너뜁니다.");
                            finishImage();
                            return;
                        }
                        status("사진 " + (doneImages + 1) + "/" + totalImages + " — 화면에서 사진 버튼을 눌러 주세요", percent());
                        schedule(1200);
                    }
                });
                break;

            case PH_IMG_CONFIRM:
                js("confirmImagePopup()", new JsCb() {
                    @Override
                    public void onResult(JSONObject o) {
                        if (o.optBoolean("ok")) tap(o);
                        Diag.log("자동", "사진 첨부 확인 " + (o.optBoolean("ok") ? "탭" : "팝업 없음"));
                        finishImage();
                    }
                });
                break;

            case PH_SAVE:
                status("임시저장 중…", 94);
                js("saveButton()", new JsCb() {
                    @Override
                    public void onResult(JSONObject o) {
                        boolean tapped = o.optBoolean("ok") && tap(o);
                        Diag.log("자동", "임시저장 " + (tapped ? "탭 완료" : ("실패: " + o.optString("error"))));
                        phase = PH_DONE;
                        h.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                done(tapped, tapped
                                        ? "임시저장을 눌렀습니다. 아래 화면에서 저장 여부를 확인해 주세요."
                                        : "임시저장 버튼을 찾지 못했습니다. 화면에서 직접 저장해 주세요.");
                            }
                        }, 4000);
                    }
                });
                break;

            case PH_PUB_OPEN:
                status("발행 설정 여는 중…", 95);
                js("publishButton()", new JsCb() {
                    @Override
                    public void onResult(JSONObject o) {
                        boolean tapped = o.optBoolean("ok") && tap(o);
                        Diag.log("자동", "발행 패널 열기 " + (tapped ? "탭" : ("실패: " + o.optString("error"))));
                        phase = PH_PUB_VIS;
                        schedule(2500);
                    }
                });
                break;

            case PH_PUB_VIS:
                final boolean priv = "private".equals(settings.publishTarget());
                status("공개 범위 고르는 중…", 96);
                js("chooseVisibility(" + priv + ")", new JsCb() {
                    @Override
                    public void onResult(JSONObject o) {
                        boolean ok = o.optBoolean("ok");
                        if (ok) tap(o);
                        Diag.log("자동", "공개 범위(" + (priv ? "비공개" : "전체공개") + ") "
                                + (ok ? "선택 탭" : "항목 못 찾음 — 기본값 유지"));
                        phase = PH_PUB_CONFIRM;
                        schedule(1500);
                    }
                });
                break;

            case PH_PUB_CONFIRM:
                if (!settings.autoPublish()) {
                    phase = PH_DONE;
                    Diag.log("자동", "자동 발행이 꺼져 있어 발행 확인 버튼은 사용자가 누릅니다.");
                    done(true, "발행 설정 창을 열었습니다. 내용을 확인하고 아래 화면에서 [발행] 버튼을 눌러 주세요.");
                    return;
                }
                status("발행 버튼 누르는 중…", 97);
                js("confirmPublish()", new JsCb() {
                    @Override
                    public void onResult(JSONObject o) {
                        boolean ok = o.optBoolean("ok");
                        boolean tapped = ok && tap(o);
                        Diag.log("자동", "발행 확인 버튼 (" + o.optString("sel") + " / " + o.optString("btnText")
                                + ") dis=" + o.optBoolean("disabled", false) + " tap=" + tapped);
                        String lyr = o.optString("layer", "");
                        if (!lyr.isEmpty()) Diag.log("자동", "발행 패널: " + lyr);
                        phase = PH_DONE;
                        // v1.2.18 — 바깥 주소(?Redirect=Write)는 발행 뒤에도 그대로라서 성공을 실패로 잘못 판단했다.
                        // 안쪽 글쓰기 창(mainFrame)의 주소를 함께 보고, 긴 글을 위해 최대 40초 기다린다.
                        pollPublish(SystemClock.uptimeMillis());
                    }
                });
                break;

            default:
                break;
        }
    }

    private void dismissPopupsThenTitle() {
        js("dismissPopups()", new JsCb() {
            @Override
            public void onResult(JSONObject o) {
                String clicked = o.optString("clicked");
                if (clicked != null && !clicked.isEmpty() && !"null".equals(clicked) && !"[]".equals(clicked)) {
                    Diag.log("자동", "팝업 닫음: " + clicked);
                }
                h.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (!running) return;
                        js("dismissPopups()", new JsCb() {
                            @Override
                            public void onResult(JSONObject o2) {
                                phase = PH_TITLE;
                                schedule(500);
                            }
                        });
                    }
                }, 700);
            }
        });
    }

    private void nextSegment() {
        if (plan == null || segIdx >= plan.segments.size()) {
            finishAll();
            return;
        }
        ContentBuilder.Segment seg = plan.segments.get(segIdx);
        phase = PH_SEG_STATS;
        if (seg.isImage()) {
            status("사진 " + (doneImages + 1) + "/" + totalImages + " 올리는 중…", percent());
            Diag.log("자동", "사진 단계 — " + imgName());
        } else if (!seg.hasText()) {
            segIdx++;
            phase = PH_SEG_PRE;
            schedule(100);
            return;
        }
        schedule(50);
    }

    /** 다음 묶음을 넣기 전에 지금 편집기 상태(글자 수·사진 수)를 기준값으로 잡는다. */
    private void captureBase() {
        js("stats()", new JsCb() {
            @Override
            public void onResult(JSONObject o) {
                baseTextLen = o.optInt("textLength");
                baseImages = Math.max(o.optInt("imageComponents"), 0);
                ContentBuilder.Segment seg = currentSegment();
                if (seg != null && seg.isImage()) {
                    phase = PH_IMG_BUTTON;
                } else {
                    typedFallback = false;
                    phase = PH_SEG_PASTE;
                    status("본문 넣는 중…", percent());
                }
                schedule(120);
            }
        });
    }

    private void finishImage() {
        doneImages++;
        if (!images.isEmpty()) images.poll();
        prog();
        segIdx++;
        typedFallback = false;
        phase = PH_SEG_PRE;
        schedule(500);
    }

    /**
     * 화면이 글쓰기 화면도, 로그인 화면도 아닌 곳(예: www.naver.com)에 멈춰 있는지.
     * 처음 몇 초는 편집기가 로딩 중일 수 있으므로 8초 뒤부터 판단하다.
     */
    private boolean isStuckOutsideEditor() {
        String url = currentUrl();
        if (url == null || url.isEmpty()) return false;
        if (url.contains("nid.naver.com")) return false;
        if (isEditorPage(url)) return false;
        return SystemClock.uptimeMillis() - startAt > 8000;
    }

    /** v1.2.18 — 발행된 글 주소인지 (…/PostView…, …logNo=…, blog.naver.com/아이디/글번호) */
    private static boolean isPublishedUrl(String u) {
        if (u == null || u.isEmpty()) return false;
        if (u.contains("PostView") || u.contains("logNo=")) return true;
        return u.matches("^https?://(m\\.)?blog\\.naver\\.com/[^/?#]+/\\d{6,}.*");
    }

    private static String joinPopups(JSONArray a) {
        if (a == null || a.length() == 0) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < a.length(); i++) {
            String s = a.optString(i, "");
            if (s.isEmpty()) continue;
            if (sb.length() > 0) sb.append(" / ");
            sb.append(s);
        }
        return sb.toString();
    }

    /** v1.2.18 — 발행 버튼을 누른 뒤 1.5초마다 결과를 확인한다(최대 40초). 자동으로 다시 누르지는 않는다(중복 발행 방지). */
    private void pollPublish(final long startedAt) {
        h.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!running) return;
                final long elapsed = SystemClock.uptimeMillis() - startedAt;
                final String topUrl = currentUrl();
                if (isPublishedUrl(topUrl)
                        || (topUrl != null && topUrl.startsWith("http") && !isEditorPage(topUrl)
                            && !topUrl.contains("nid.naver.com"))) {
                    Diag.log("자동", "발행 완료 — " + topUrl);
                    done(true, "발행이 완료되었습니다.\n" + topUrl);
                    return;
                }
                js("publishState()", new JsCb() {
                    @Override
                    public void onResult(JSONObject st) {
                        if (!running) return;
                        String main = st.optString("main", "");
                        boolean layerOpen = st.optBoolean("layerOpen");
                        String err = joinPopups(st.optJSONArray("popups"));
                        if (isPublishedUrl(main) || (main.startsWith("http") && !isEditorPage(main))) {
                            Diag.log("자동", "발행 완료 — 안쪽 화면 " + main);
                            done(true, "발행이 완료되었습니다.\n" + main);
                            return;
                        }
                        if (!err.isEmpty() && elapsed >= 3000) {
                            Diag.log("자동", "발행 후 안내 문구: " + err);
                            done(false, "네이버가 발행을 끝내지 못했습니다: " + err
                                    + "\n[👀 웹 화면 보기]에서 확인해 주세요.");
                            return;
                        }
                        if (elapsed >= 40000) {
                            Diag.log("자동", "발행 확인 시간 초과: main=" + main + " layerOpen=" + layerOpen
                                    + " top=" + topUrl);
                            done(false, layerOpen
                                    ? "발행 설정 창이 아직 열려 있습니다. [👀 웹 화면 보기]에서 [발행]을 직접 눌러 주세요."
                                    : "발행 완료를 확인하지 못했습니다. 글이 이미 올라갔을 수 있으니 블로그의 글 목록을 먼저 확인해 주세요(다시 실행하면 중복 발행될 수 있습니다).");
                            return;
                        }
                        pollPublish(startedAt);
                    }
                });
            }
        }, 1500);
    }

    private static boolean isEditorPage(String url) {
        return url != null && (url.contains("PostWriteForm") || url.contains("postwrite")
                || url.contains("PostWrite") || url.contains("Redirect=Write")
                || url.contains("GoBlogWrite") || url.contains("blog.editor.naver.com"));
    }

    /**
     * v1.2.0 — 로그인 뒤 www.naver.com 등에 머물러 사진 버튼을 못 찾던 문제 보강.
     * 글쓰기 화면을 한 번만 다시 열고, 기다리는 시간을 늘린다(연속 리로드 방지).
     */
    private boolean retryEditorOnce() {
        if (editorReloadTried) return false;
        editorReloadTried = true;
        Diag.log("자동", "글쓰기 화면이 아닙니다(" + currentUrl() + ") → 글쓰기 화면을 다시 엽니다");
        status("글쓰기 화면 다시 여는 중…", 4);
        try {
            if (web == null) return false;
            web.loadUrl(settings.editorUrl());
        } catch (Exception e) {
            Diag.log("자동", "글쓰기 화면 다시 열기 실패: " + e);
            return false;
        }
        deadline = SystemClock.uptimeMillis() + 60000;
        schedule(1500);
        return true;
    }

    private String currentUrl() {
        try {
            return web == null ? null : web.getUrl();
        } catch (Exception e) {
            return null;
        }
    }

    private void switchToManual(String message) {
        phase = PH_IMG_MANUAL;
        deadline = SystemClock.uptimeMillis() + 120000;
        status(message, percent());
        Diag.log("자동", message);
    }

    private void finishAll() {
        phase = PH_DONE;
        status("마무리 중…", 92);
        String target = settings.publishTarget();
        if ("draft".equals(target)) {
            phase = PH_SAVE;
            schedule(400);
        } else {
            phase = PH_PUB_OPEN;
            schedule(400);
        }
    }

    private ContentBuilder.Segment currentSegment() {
        if (plan == null || segIdx < 0 || segIdx >= plan.segments.size()) return null;
        return plan.segments.get(segIdx);
    }

    private String imgName() {
        if (images.isEmpty()) return "?";
        Uri u = images.peek();
        String n = u == null ? "?" : u.getLastPathSegment();
        return n == null ? "?" : n;
    }

    // ────────────────────────── 도우미 ──────────────────────────

    private void status(String text, int percent) {
        if (listener != null) listener.onStatus(text, percent);
    }

    private int percent() {
        int total = totalText + totalImages;
        int done = doneText + doneImages;
        if (total <= 0) return 10;
        int p = 5 + (done * 85) / total;
        return Math.min(90, p);
    }

    private void prog() {
        status(statusText(), percent());
    }

    private String statusText() {
        return "제목·본문 넣는 중… (글 " + doneText + "/" + totalText + ", 사진 " + doneImages + "/" + totalImages + ")";
    }

    private boolean past() {
        return SystemClock.uptimeMillis() > deadline;
    }

    private void schedule(long ms) {
        if (!running) return;
        h.removeCallbacks(tick);
        h.postDelayed(tick, ms);
    }

    private void done(boolean ok, String msg) {
        running = false;
        h.removeCallbacksAndMessages(null);
        status(ok ? "완료" : "확인 필요", ok ? 100 : percent());
        Diag.log("자동", "끝: " + msg);
        if (listener != null) listener.onDone(ok, msg);
    }

    private void fail(String msg) {
        running = false;
        h.removeCallbacksAndMessages(null);
        status("멈춤 — " + msg, 0);
        Diag.log("자동", "실패: " + msg);
        if (listener != null) listener.onDone(false, msg);
    }

    private void js(final String fn, final JsCb cb) {
        if (web == null) {
            if (cb != null) cb.onResult(new JSONObject());
            return;
        }
        String expr = "JSON.stringify((function(){try{return NBP." + fn
                + ";}catch(e){return {ok:false,error:('JS: '+e)};}})())";
        web.evaluateJavascript(expr, new ValueCallback<String>() {
            @Override
            public void onReceiveValue(String value) {
                JSONObject o = parseObject(value);
                if (cb != null) cb.onResult(o == null ? new JSONObject() : o);
            }
        });
    }

    private static JSONObject parseObject(String value) {
        if (value == null || "null".equals(value)) return null;
        try {
            Object o = new JSONTokener(value).nextValue();
            if (o instanceof String) return new JSONObject((String) o);
            if (o instanceof JSONObject) return (JSONObject) o;
        } catch (Exception e) {
            Diag.log("자동", "JS 결과 해석 실패: " + e.getMessage());
        }
        return null;
    }

    private static String quote(String s) {
        if (s == null) return "\"\"";
        return JSONObject.quote(s)
                .replace("\u2028", "\\u2028")
                .replace("\u2029", "\\u2029");
    }

    /** JS 가 알려준 요소 사각형을 실제 화면 좌표로 바꿔 탭을 보낸다(파일 선택창은 사용자 제스처가 필요). */
    private boolean tap(JSONObject o) {
        JSONObject r = o.optJSONObject("rect");
        if (r == null) {
            if (o.optBoolean("clicked")) return true;
            return false;
        }
        double x = r.optDouble("x", -1);
        double y = r.optDouble("y", -1);
        double w = r.optDouble("w", 0);
        double h = r.optDouble("h", 0);
        if (x < 0 || y < 0) return false;
        double vw = o.optDouble("vw", 0);
        double scale = 1.0;
        if (vw > 0 && web.getWidth() > 0) {
            // 데스크톱 축소 뷰에서도 CSS 좌표를 실제 WebView 픽셀 좌표로 정확히 변환
            scale = (double) web.getWidth() / vw;
        } else {
            float sc = 1f;
            try { sc = web.getScale(); } catch (Exception ignored) { }
            scale = sc > 0 ? sc : web.getResources().getDisplayMetrics().density;
        }
        float px = (float) ((x + w / 2.0) * scale);
        float py = (float) ((y + h / 2.0) * scale);
        long t0 = SystemClock.uptimeMillis();
        try {
            web.setTag("NBP_TAP");
            MotionEvent down = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, px, py, 0);
            web.dispatchTouchEvent(down);
            down.recycle();
            MotionEvent up = MotionEvent.obtain(t0, t0 + 60, MotionEvent.ACTION_UP, px, py, 0);
            web.dispatchTouchEvent(up);
            up.recycle();
            web.setTag(null);
            Diag.log("자동", String.format(java.util.Locale.US, "탭 (%.0f, %.0f) scale=%.2f (vw=%.0f, W=%d)", px, py, scale, vw, web.getWidth()));
            return true;
        } catch (Exception e) {
            web.setTag(null);
            Diag.log("자동", "탭 실패: " + e);
            return false;
        }
    }
}
