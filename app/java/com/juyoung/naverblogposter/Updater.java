package com.juyoung.naverblogposter;

import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;

/**
 * GitHub Releases 기반 앱 내 업데이트 — v1.3.0.
 *
 *  · 공개 저장소 ju78young/NaverBlog 의 최신 릴리즈(tag_name)와 지금 versionName 을 비교한다.
 *  · 새 버전이면 릴리즈에 올린 .apk 자산을 받아 SimpleFileProvider(content://)로 설치 화면에 넘긴다.
 *  · 네트워크·JSON 오류는 조용히 실패하고, 부르는 쪽(MainActivity)이 사용자에게 알린다.
 *  · androidx 를 쓰지 않는다 — HttpURLConnection + org.json + ContentProvider 만 사용.
 */
public final class Updater {

    /** 업데이트를 받아 오는 공개 저장소. */
    public static final String REPO = "ju78young/NaverBlog";
    public static final String API_LATEST = "https://api.github.com/repos/" + REPO + "/releases/latest";
    public static final String RELEASES_PAGE = "https://github.com/" + REPO + "/releases";
    public static final String MIME_APK = "application/vnd.android.package-archive";

    private static final int CONNECT_TIMEOUT_MS = 10000;
    private static final int READ_TIMEOUT_MS = 15000;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private Updater() {
    }

    /** 릴리즈 하나 — 화면에 보여 줄 값과 .apk 자산 위치. */
    public static class Release {
        public String tag;        // v1.3.0
        public String name;       // 릴리즈 제목(없으면 tag)
        public String notes;      // 릴리즈 노트(본문)
        public String pageUrl;    // 릴리즈 페이지 주소
        public String apkName;    // NaverBlogPoster-v1.3.0.apk
        public String apkUrl;     // 브라우저 다운로드 주소
        public long apkSize;      // 바이트(모르면 0)

        public String version() {
            return Version.label(tag);
        }
    }

    /** 확인 결과. error 가 있으면 실패, release 가 null 이면 이미 최신. */
    public static class Check {
        public String error;
        public String currentVersion;
        public Release release;
    }

    public interface CheckCallback {
        void onChecked(Check result);
    }

    public interface ProgressCallback {
        void onProgress(int percent, long done, long total);
    }

    public interface DownloadCallback {
        void onDownloaded(File apk, String error);
    }

    /** 내려받기 취소 손잡이. */
    public static final class Task {
        private volatile boolean cancelled;

        public void cancel() {
            cancelled = true;
        }

        public boolean isCancelled() {
            return cancelled;
        }
    }

    // ────────────────────────── 확인 ──────────────────────────

    /** 백그라운드에서 최신 릴리즈를 조회하고 결과를 메인 스레드로 돌려준다. */
    public static void check(final String currentVersion, final CheckCallback cb) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                final Check r = fetchLatest(currentVersion);
                MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        cb.onChecked(r);
                    }
                });
            }
        }, "nbp-update-check").start();
    }

    private static Check fetchLatest(String currentVersion) {
        Check r = new Check();
        r.currentVersion = currentVersion;
        HttpURLConnection conn = null;
        try {
            URL url = new URL(API_LATEST);
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("User-Agent", "NaverBlogPoster/" + currentVersion);
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            conn.setInstanceFollowRedirects(true);

            int code = conn.getResponseCode();
            if (code == 404) {
                r.error = "아직 공개된 릴리즈가 없습니다.";
                return r;
            }
            if (code == 403 || code == 429) {
                r.error = "GitHub 확인 요청 한도를 넘었습니다. 잠시 뒤 다시 시도해 주세요.";
                return r;
            }
            if (code < 200 || code >= 300) {
                r.error = "GitHub 응답 오류 (HTTP " + code + ")";
                return r;
            }

            String body = readAll(conn.getInputStream());
            JSONObject o = new JSONObject(body);
            Release rel = new Release();
            rel.tag = o.optString("tag_name", "");
            String title = o.optString("name", "");
            rel.name = title.isEmpty() ? rel.tag : title;
            rel.notes = o.optString("body", "");
            rel.pageUrl = o.optString("html_url", RELEASES_PAGE);

            JSONArray assets = o.optJSONArray("assets");
            if (assets != null) {
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject a = assets.optJSONObject(i);
                    if (a == null) continue;
                    String nm = a.optString("name", "");
                    if (!nm.toLowerCase(Locale.US).endsWith(".apk")) continue;
                    rel.apkName = nm;
                    rel.apkUrl = a.optString("browser_download_url", "");
                    rel.apkSize = a.optLong("size", 0);
                    break;
                }
            }

            if (rel.tag.isEmpty()) {
                r.error = "릴리즈 정보를 읽지 못했습니다.";
                return r;
            }
            if (rel.apkUrl == null || rel.apkUrl.isEmpty()) {
                // 새 버전은 있지만 올린 APK 가 없으면 설치할 수 없다 → 최신으로 본다.
                r.error = "";
                r.release = null;
                return r;
            }
            if (Version.isNewer(rel.tag, currentVersion)) {
                r.release = rel;
            }
            return r;
        } catch (Exception e) {
            r.error = "네트워크 오류: " + e.getClass().getSimpleName();
            return r;
        } finally {
            if (conn != null) {
                try {
                    conn.disconnect();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private static String readAll(InputStream in) throws Exception {
        BufferedReader br = new BufferedReader(new InputStreamReader(in, "UTF-8"));
        StringBuilder sb = new StringBuilder();
        char[] buf = new char[4096];
        int n;
        while ((n = br.read(buf)) > 0) sb.append(buf, 0, n);
        br.close();
        return sb.toString();
    }

    // ────────────────────────── 내려받기 ──────────────────────────

    /** 릴리즈 .apk 를 캐시 updates/ 로 내려받는다. 결과는 메인 스레드로 돌려준다. */
    public static Task download(final Context ctx, final Release rel,
                                final ProgressCallback progress, final DownloadCallback done) {
        final Task task = new Task();
        final Context app = ctx.getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                File apk = null;
                String error = null;
                HttpURLConnection conn = null;
                try {
                    File dir = new File(app.getCacheDir(), "updates");
                    if (!dir.isDirectory() && !dir.mkdirs()) {
                        throw new Exception("저장 폴더를 만들지 못했습니다");
                    }
                    // 예전에 받아 둔 파일 정리
                    File[] old = dir.listFiles();
                    if (old != null) {
                        for (File f : old) {
                            if (f.isFile()) f.delete();
                        }
                    }
                    String name = rel.apkName == null || rel.apkName.isEmpty()
                            ? ("NaverBlogPoster-v" + rel.version() + ".apk") : rel.apkName;
                    apk = new File(dir, name);

                    conn = (HttpURLConnection) new URL(rel.apkUrl).openConnection();
                    conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
                    conn.setReadTimeout(READ_TIMEOUT_MS);
                    conn.setRequestProperty("User-Agent", "NaverBlogPoster");
                    conn.setRequestProperty("Accept", "application/octet-stream");
                    conn.setInstanceFollowRedirects(true);
                    int code = conn.getResponseCode();
                    if (code < 200 || code >= 300) {
                        throw new Exception("내려받기 실패 (HTTP " + code + ")");
                    }
                    long total = conn.getContentLength() > 0 ? conn.getContentLength() : rel.apkSize;
                    InputStream in = conn.getInputStream();
                    FileOutputStream out = new FileOutputStream(apk);
                    byte[] buf = new byte[16384];
                    long got = 0;
                    int lastPercent = -1;
                    int n;
                    try {
                        while ((n = in.read(buf)) > 0) {
                            if (task.isCancelled()) break;
                            out.write(buf, 0, n);
                            got += n;
                            if (total > 0) {
                                int percent = (int) (got * 100 / total);
                                if (percent != lastPercent) {
                                    lastPercent = percent;
                                    postProgress(progress, percent, got, total);
                                }
                            }
                        }
                        out.flush();
                    } finally {
                        try {
                            out.close();
                        } catch (Exception ignored) {
                        }
                        try {
                            in.close();
                        } catch (Exception ignored) {
                        }
                    }
                    if (task.isCancelled()) {
                        apk.delete();
                        apk = null;
                        error = "취소했습니다.";
                    } else if (total > 0 && apk.length() != total) {
                        apk.delete();
                        apk = null;
                        error = "내려받은 파일이 잘렸습니다. 다시 시도해 주세요.";
                    } else if (!looksLikeApk(apk)) {
                        apk.delete();
                        apk = null;
                        error = "받은 파일이 APK 가 아닙니다. 다시 시도해 주세요.";
                    } else {
                        postProgress(progress, 100, got, total > 0 ? total : got);
                    }
                } catch (Exception e) {
                    if (apk != null && apk.isFile()) apk.delete();
                    apk = null;
                    if (error == null) error = "내려받기 실패: " + e.getMessage();
                } finally {
                    if (conn != null) {
                        try {
                            conn.disconnect();
                        } catch (Exception ignored) {
                        }
                    }
                }
                final File f = apk;
                final String err = error;
                MAIN.post(new Runnable() {
                    @Override
                    public void run() {
                        done.onDownloaded(f, err);
                    }
                });
            }
        }, "nbp-update-download").start();
        return task;
    }

    private static void postProgress(final ProgressCallback p, final int percent,
                                     final long done, final long total) {
        if (p == null) return;
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                p.onProgress(percent, done, total);
            }
        });
    }

    /** zip(APK) 머리글 'PK' 확인 — 오류 페이지·빈 파일을 걸러 낸다. */
    private static boolean looksLikeApk(File f) {
        if (f == null || !f.isFile() || f.length() < 1024) return false;
        InputStream in = null;
        try {
            in = new java.io.FileInputStream(f);
            int a = in.read();
            int b = in.read();
            return a == 'P' && b == 'K';
        } catch (Exception e) {
            return false;
        } finally {
            if (in != null) try {
                in.close();
            } catch (Exception ignored) {
            }
        }
    }

    // ────────────────────────── 설치 ──────────────────────────

    /** 안드로이드 8.0+ 는 "출처를 알 수 없는 앱 설치" 허용이 켜져 있어야 한다. */
    public static boolean canInstall(Context c) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                return c.getPackageManager().canRequestPackageInstalls();
            } catch (Exception e) {
                return true;
            }
        }
        return true;
    }

    /** 이 앱의 "출처를 알 수 없는 앱" 설정 화면 열기. */
    public static void openInstallSettings(Context c) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + c.getPackageName()));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(i);
                return;
            } catch (Exception ignored) {
            }
        }
        try {
            Intent i = new Intent(Settings.ACTION_SECURITY_SETTINGS);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(i);
        } catch (Exception ignored) {
        }
    }

    /** 받아 둔 APK 를 설치 화면으로 넘긴다(content:// + 읽기 권한). */
    public static boolean install(Context c, File apk) {
        if (apk == null || !apk.isFile()) return false;
        Uri uri = SimpleFileProvider.uriForUpdate(c, apk);

        Intent view = new Intent(Intent.ACTION_VIEW);
        view.setDataAndType(uri, MIME_APK);
        view.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        view.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        view.setClipData(ClipData.newRawUri("apk", uri));
        try {
            c.startActivity(view);
            return true;
        } catch (Exception ignored) {
        }

        try {
            Intent legacy = new Intent(Intent.ACTION_INSTALL_PACKAGE);
            legacy.setData(uri);
            legacy.putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true);
            legacy.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            legacy.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            legacy.setClipData(ClipData.newRawUri("apk", uri));
            c.startActivity(legacy);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
