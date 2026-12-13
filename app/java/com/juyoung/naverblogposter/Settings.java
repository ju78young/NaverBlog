package com.juyoung.naverblogposter;

import android.content.Context;
import android.content.SharedPreferences;

/** 앱 설정 — 블로그 아이디, 에디터 모드, 발행 옵션. */
public final class Settings {

    public static final String DEFAULT_BLOG_ID = "ju78young";

    private final SharedPreferences sp;

    public Settings(Context c) {
        sp = c.getApplicationContext().getSharedPreferences("nbp-settings", Context.MODE_PRIVATE);
    }

    public String blogId() {
        String v = sp.getString("blogId", DEFAULT_BLOG_ID);
        if (v == null || v.trim().isEmpty()) return DEFAULT_BLOG_ID;
        return v.trim();
    }

    public void setBlogId(String v) {
        sp.edit().putString("blogId", v == null ? DEFAULT_BLOG_ID : v.trim()).apply();
    }

    /** PC 글쓰기 화면(blog.naver.com, 데스크톱 UA) = true, 모바일(m.blog.naver.com) = false. */
    public boolean pcMode() {
        return "pc".equals(sp.getString("editorMode", "pc"));
    }

    public void setPcMode(boolean pc) {
        sp.edit().putString("editorMode", pc ? "pc" : "mobile").apply();
    }

    /** 올리는 방식: draft(임시저장) / private(비공개 발행) / public(공개 발행). */
    public String publishTarget() {
        String v = sp.getString("publishTarget", "draft");
        if ("private".equals(v) || "public".equals(v) || "draft".equals(v)) return v;
        return "draft";
    }

    public void setPublishTarget(String v) {
        sp.edit().putString("publishTarget", v == null ? "draft" : v).apply();
    }

    /** 발행 버튼까지 자동으로 누를지. 기본은 꺼 둔다(입력 완료 후 사용자가 직접 큰 발행 버튼을 누름). */
    public boolean autoPublish() {
        return sp.getBoolean("autoPublishV2", false);
    }

    public void setAutoPublish(boolean v) {
        sp.edit().putBoolean("autoPublishV2", v).apply();
    }

    /** 사진 여러 장을 한 번에 올릴지(콜라주 확인창이 뜰 수 있음). 기본은 한 장씩. */
    public boolean groupImages() {
        return sp.getBoolean("groupImages", false);
    }

    public void setGroupImages(boolean v) {
        sp.edit().putBoolean("groupImages", v).apply();
    }

    // ── 앱 업데이트(v1.3.0) ────────────────────────────────────────────

    /** 마지막으로 업데이트를 확인한 시각(ms). 앱을 켜자마자 매번 조회하지 않도록 쓴다. */
    public long lastUpdateCheck() {
        return sp.getLong("lastUpdateCheck", 0L);
    }

    public void setLastUpdateCheck(long ms) {
        sp.edit().putLong("lastUpdateCheck", ms).apply();
    }

    /** "나중에"를 눌러 건너뛴 버전 — 앱을 켜자마자 같은 버전 안내를 다시 띄우지 않는다. */
    public String skippedUpdateVersion() {
        return sp.getString("skippedUpdateVersion", "");
    }

    public void setSkippedUpdateVersion(String version) {
        sp.edit().putString("skippedUpdateVersion", version == null ? "" : version.trim()).apply();
    }

    public String editorUrl() {
        // v1.2.14 — 네이버 공식 글쓰기 경로(?Redirect=Write) 사용: 발행 토큰/프레임이 정상 동작한다.
        if (pcMode()) return "https://blog.naver.com/" + blogId() + "?Redirect=Write";
        return "https://m.blog.naver.com/GoBlogWrite.naver";
    }

    public String blogHomeUrl() {
        return pcMode()
                ? "https://blog.naver.com/PostList.naver?blogId=" + blogId()
                : "https://m.blog.naver.com/" + blogId();
    }

    public String loginUrl() {
        // v1.2.0 — 로그인 후 www.naver.com 이 아니라 바로 글쓰기 화면으로 돌아오게 한다.
        try {
            String target = java.net.URLEncoder.encode(editorUrl(), "UTF-8");
            return "https://nid.naver.com/nidlogin.login?mode=form&url=" + target;
        } catch (Exception e) {
            return "https://nid.naver.com/nidlogin.login";
        }
    }

    public static final String DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) "
                    + "Chrome/131.0.0.0 Safari/537.36";
}
