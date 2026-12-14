package com.juyoung.naverblogposter;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 폰에서 .docx 를 열거나 공유하면 제목·본문·사진을 뽑아 네이버 블로그 글쓰기 화면에 자동으로 채우는 앱.
 *
 * v1.2.0 — 두 겹 화면:
 *  · 뒤(webLayer): 스마트에디터 WebView 를 화면 전체 크기로 깔아 두기만 한다(보이지 않음).
 *  · 앞(panelLayer): 앱 화면. 큰 진행률·단계 안내·[⏹ 작성 포기]·[🎉 블로그에서 확인하기] 만 보인다.
 *  · webLayer 는 [🔑 로그인]·[👀 웹 화면 보기] 를 눌렀거나 사진 버튼을 직접 눌러야 할 때만 앞으로 온다.
 */
public class MainActivity extends Activity {

    private static final int REQ_PICK = 1001;
    private static final int REQ_CHOOSER = 1002;

    private static final String MIME_DOCX =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document";

    private Settings settings;
    private Uploader uploader;
    private DocxParser.Doc doc;
    private ContentBuilder.Plan plan;

    private WebView web;
    private LinearLayout webLayer, panelLayer, runCard;
    private ScrollView panel;
    private TextView loginStatus, fileName, summary, preview, stepStatus, stepDetail, logTail, webTitle;
    private EditText titleInput;
    private RadioGroup modeGroup;
    private RadioButton chipDraft, chipPrivate, chipPublic;
    private CheckBox autoPublish;
    private ProgressBar progress;
    private Button btnLogin, btnPick, btnUpload, btnSettings, btnDiag, btnOpenEditor,
            btnWebView, btnReload, btnAbortWeb, btnBackToApp, btnAbortRun, btnOpenPost, btnUpdate;
    private ValueCallback<Uri[]> pendingChooser;
    private String driverJs;

    /** 지금 설치된 앱 버전(versionName) — 업데이트 비교 기준. */
    private String appVersion = "";
    /** 업데이트 확인·내려받기 진행 중인지(중복 클릭 방지). */
    private boolean updateChecking;
    /** "출처를 알 수 없는 앱 설치" 허용을 받은 뒤 이어서 진행할 릴리즈. */
    private Updater.Release pendingInstall;
    /** 내려받기 취소 손잡이. */
    private Updater.Task downloadTask;
    private AlertDialog updateProgressDialog;

    /** 웹 레이어가 앞에 있는지. */
    private boolean webFront;
    /** [🔑 로그인] 으로 로그인 화면을 열었는지 — 로그인 끝나면 앱 화면으로 돌아온다. */
    private boolean awaitingLoginReturn;
    /** 사진 버튼을 직접 눌러야 해서 웹 화면을 자동으로 앞에 띄웠는지. */
    private boolean manualShown;
    /** 입력 완료 후 사용자가 직접 [발행] 버튼을 누르길 기다리는 중인지. */
    private boolean waitingManualPublish;
    /** 완료 후 [🎉 블로그에서 확인하기] 로 열 글 주소. */
    private String lastPostUrl;
    /** 자동 실행 세대 번호 — 새 실행/포기 때 이전 콜백을 무시한다. */
    private int runGen;

    private final Handler ui = new Handler(Looper.getMainLooper());

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        settings = new Settings(this);
        setContentView(R.layout.activity_main);
        bindViews();
        setupWeb();
        Diag.setListener(new Diag.Listener() {
            @Override
            public void onLog(String line) {
                if (logTail != null) logTail.setText(Diag.tailText(3));
            }
        });
        String ver = "1.3.1";
        try {
            ver = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception ignored) { }
        appVersion = ver;
        if (btnUpdate != null) btnUpdate.setText(getString(R.string.check_update) + " · v" + ver);
        Diag.log("앱", "블로그 업로더 v" + ver + " 시작 (화면 숨김·완전 자동)");
        restoreUi();
        updateLoginStatus();
        showPanel();
        loadStartPage();
        handleIntent(getIntent());
        maybeSilentUpdateCheck();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 사용자가 '출처를 알 수 없는 앱 설치'를 허용하고 돌아오면 내려받기를 이어서 진행한다.
        if (pendingInstall != null && Updater.canInstall(this)) {
            Updater.Release rel = pendingInstall;
            pendingInstall = null;
            Diag.log("업데이트", "설치 허용 확인됨 → 이어서 내려받기");
            startUpdate(rel);
        }
    }

    @Override
    protected void onDestroy() {
        Diag.setListener(null);
        if (downloadTask != null) downloadTask.cancel();
        dismissUpdateProgress();
        if (uploader != null) uploader.cancel();
        if (web != null) {
            try {
                CookieManager.getInstance().flush();
            } catch (Exception ignored) { }
            web.destroy();
        }
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (webFront) {
            showPanel();
            return;
        }
        super.onBackPressed();
    }

    // ────────────────────────── 화면 준비 ──────────────────────────

    private void bindViews() {
        webLayer = (LinearLayout) findViewById(R.id.webLayer);
        panelLayer = (LinearLayout) findViewById(R.id.panelLayer);
        runCard = (LinearLayout) findViewById(R.id.runCard);
        panel = (ScrollView) findViewById(R.id.panel);
        loginStatus = (TextView) findViewById(R.id.loginStatus);
        fileName = (TextView) findViewById(R.id.fileName);
        summary = (TextView) findViewById(R.id.summary);
        preview = (TextView) findViewById(R.id.preview);
        stepStatus = (TextView) findViewById(R.id.stepStatus);
        stepDetail = (TextView) findViewById(R.id.stepDetail);
        logTail = (TextView) findViewById(R.id.logTail);
        webTitle = (TextView) findViewById(R.id.webTitle);
        titleInput = (EditText) findViewById(R.id.titleInput);
        modeGroup = (RadioGroup) findViewById(R.id.modeGroup);
        chipDraft = (RadioButton) findViewById(R.id.chipDraft);
        chipPrivate = (RadioButton) findViewById(R.id.chipPrivate);
        chipPublic = (RadioButton) findViewById(R.id.chipPublic);
        autoPublish = (CheckBox) findViewById(R.id.autoPublish);
        progress = (ProgressBar) findViewById(R.id.progress);
        btnLogin = (Button) findViewById(R.id.btnLogin);
        btnPick = (Button) findViewById(R.id.btnPick);
        btnUpload = (Button) findViewById(R.id.btnUpload);
        btnSettings = (Button) findViewById(R.id.btnSettings);
        btnDiag = (Button) findViewById(R.id.btnDiag);
        btnOpenEditor = (Button) findViewById(R.id.btnOpenEditor);
        btnWebView = (Button) findViewById(R.id.btnWebView);
        btnReload = (Button) findViewById(R.id.btnReload);
        btnAbortWeb = (Button) findViewById(R.id.btnAbortWeb);
        btnBackToApp = (Button) findViewById(R.id.btnBackToApp);
        btnAbortRun = (Button) findViewById(R.id.btnAbortRun);
        btnOpenPost = (Button) findViewById(R.id.btnOpenPost);
        btnUpdate = (Button) findViewById(R.id.btnUpdate);
        web = (WebView) findViewById(R.id.web);

        btnPick.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickDocx();
            }
        });
        btnLogin.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (busy()) return;
                awaitingLoginReturn = true;
                showWebLayer();
                webTitle.setText("네이버 로그인");
                web.loadUrl(settings.loginUrl());
                Diag.log("웹", "로그인 화면 열기");
                toast("네이버 아이디·비밀번호로 로그인해 주세요.");
            }
        });
        btnWebView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showWebLayer();
                String url = webUrl();
                if (url == null || url.isEmpty() || "about:blank".equals(url)) {
                    boolean logged = isLoggedIn();
                    awaitingLoginReturn = !logged;
                    web.loadUrl(logged ? settings.editorUrl() : settings.loginUrl());
                    webTitle.setText(logged ? "글쓰기 화면" : "네이버 로그인");
                }
            }
        });
        btnBackToApp.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showPanel();
            }
        });
        btnOpenEditor.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (busy()) return;
                awaitingLoginReturn = false;
                showWebLayer();
                web.loadUrl(settings.editorUrl());
                webTitle.setText("글쓰기 화면");
                Diag.log("웹", "글쓰기 열기: " + settings.editorUrl());
            }
        });
        btnReload.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (busy()) return;
                web.reload();
            }
        });
        btnAbortWeb.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                abortAndReset();
            }
        });
        btnAbortRun.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                abortAndReset();
            }
        });
        btnOpenPost.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String url = lastPostUrl == null
                        ? "https://m.blog.naver.com/PostList.naver?blogId=" + settings.blogId()
                        : lastPostUrl.replace("https://blog.naver.com/", "https://m.blog.naver.com/");
                Diag.log("웹", "외부 앱으로 결과 확인: " + url);
                try {
                    Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                    startActivity(i);
                } catch (Exception e) {
                    showWebLayer();
                    web.loadUrl(url);
                    webTitle.setText(pageLabel(url));
                }
            }
        });
        btnUpload.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startUpload();
            }
        });
        btnSettings.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showSettings();
            }
        });
        btnDiag.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showDiagnostics();
            }
        });
        btnUpdate.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                checkForUpdates(false);
            }
        });
        logTail.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showLog();
            }
        });
    }

    /** 자동 입력 중이면 알려 주고 true — 화면을 다시 열면 넣던 내용이 사라진다. */
    private boolean busy() {
        if (uploader == null || !uploader.isActive()) return false;
        toast("자동 입력 중입니다. 멈추려면 [⏹ 작성 포기]를 눌러 주세요.");
        return true;
    }

    private void restoreUi() {
        String target = settings.publishTarget();
        if ("private".equals(target)) chipPrivate.setChecked(true);
        else if ("public".equals(target)) chipPublic.setChecked(true);
        else chipDraft.setChecked(true);
        autoPublish.setChecked(settings.autoPublish());
    }

    private String currentMode() {
        if (chipPrivate.isChecked()) return "private";
        if (chipPublic.isChecked()) return "public";
        return "draft";
    }

    // ────────────────────────── 두 겹 화면 전환 ──────────────────────────

    /** 웹(스마트에디터) 레이어를 맨 앞으로 — WebView 는 죽이지 않고 늘 전체 크기로 살아 있다. */
    private void showWebLayer() {
        if (!webFront) Diag.log("화면", "웹 화면 앞으로");
        webFront = true;
        if (web != null) {
            web.setFocusable(true);
            web.setFocusableInTouchMode(true);
        }
        if (webLayer != null) webLayer.bringToFront();
    }

    /** 앱(진행률·완료) 레이어를 맨 앞으로. */
    private void showPanel() {
        if (webFront) Diag.log("화면", "앱 화면 앞으로");
        webFront = false;
        if (web != null) {
            web.clearFocus();
            web.setFocusable(false);
            web.setFocusableInTouchMode(false);
        }
        hideSoftKeyboard();
        if (panelLayer != null) panelLayer.bringToFront();
    }

    // ────────────────────────── WebView ──────────────────────────

    private void setupWeb() {
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setTextZoom(100);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(true);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        applyUserAgent();

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(web, true);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
            try {
                WebView.setWebContentsDebuggingEnabled(true);
            } catch (Exception ignored) { }
        }

        web.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, android.view.MotionEvent event) {
                if (uploader != null && uploader.isActive() && !uploader.isManualWait()
                        && !"NBP_TAP".equals(v.getTag())) {
                    return true;
                }
                return false;
            }
        });
        web.addJavascriptInterface(new Bridge(), "NBPAndroid");

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return handleUrl(request.getUrl().toString());
            }

            @SuppressWarnings("deprecation")
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return handleUrl(url);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                injectDriver();
                updateLoginStatus();
                webTitle.setText(pageLabel(url));
                Diag.log("웹", "페이지 열림: " + url);
                if (awaitingLoginReturn && isLoggedIn()) {
                    awaitingLoginReturn = false;
                    showPanel();
                    if (!isEditorUrl(url)) {
                        Diag.log("웹", "로그인 완료 → 글쓰기 화면으로 이동");
                        web.loadUrl(settings.editorUrl());
                    }
                } else if (waitingManualPublish && !isEditorUrl(url)) {
                    waitingManualPublish = false;
                    lastPostUrl = (url != null && url.contains("PostView")) ? url : null;
                    showPanel();
                    btnAbortRun.setText("🔄 초기화 · 새 글 올리기");
                    btnAbortRun.setVisibility(View.VISIBLE);
                    btnOpenPost.setVisibility(View.VISIBLE);
                    stepStatus.setText("🎉 발행 완료!");
                    stepDetail.setText("블로그에 글이 올라갔습니다.\n" + (url == null ? "" : url));
                    toast("블로그에 글이 올라갔어요!");
                }
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                if (uploader != null && uploader.isActive()) {
                    Uri[] auto = uploader.onChooserRequested(
                            params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE);
                    if (auto != null && auto.length > 0) {
                        callback.onReceiveValue(auto);
                        return true;
                    }
                    if (!uploader.isManualWait()) {
                        callback.onReceiveValue(null);   // 자동 입력 중에 시스템 선택창이 튀어나오지 않게
                        return true;
                    }
                }
                // 앞선 선택창에 답하지 않으면 WebView 가 다음 선택창을 열지 않는다.
                if (pendingChooser != null) pendingChooser.onReceiveValue(null);
                pendingChooser = callback;
                try {
                    Intent intent = params.createIntent();
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    startActivityForResult(intent, REQ_CHOOSER);
                    return true;
                } catch (Exception e) {
                    Diag.log("웹", "파일 선택창 열기 실패: " + e);
                    pendingChooser = null;
                    callback.onReceiveValue(null);
                    return false;
                }
            }

            @Override
            public boolean onJsAlert(WebView view, String url, String message,
                                     android.webkit.JsResult result) {
                Diag.log("웹알림", message);
                result.confirm();
                return true;
            }

            @Override
            public boolean onJsConfirm(WebView view, String url, String message,
                                       android.webkit.JsResult result) {
                Diag.log("웹확인", message);
                result.confirm();
                return true;
            }

            @Override
            public boolean onJsBeforeUnload(WebView view, String url, String message,
                                            android.webkit.JsResult result) {
                result.confirm();
                return true;
            }

            @Override
            public boolean onConsoleMessage(android.webkit.ConsoleMessage m) {
                Diag.log("JS", m.message() + " (" + m.lineNumber() + ")");
                return true;
            }
        });
    }

    private boolean handleUrl(String url) {
        if (url == null) return false;
        if (url.startsWith("http://") || url.startsWith("https://") || url.startsWith("about:")) {
            if (uploader != null && uploader.isActive()) {
                if (url.equals("https://www.naver.com/") || url.equals("https://m.naver.com/")
                        || url.startsWith("https://www.naver.com/?") || url.startsWith("https://m.naver.com/?")) {
                    Diag.log("웹", "업로드 중 메인 이동 차단: " + url);
                    return true;
                }
            }
            return false;
        }
        Diag.log("웹", "앱 밖으로 나가는 링크 차단: " + url);
        return true;
    }

    private void applyUserAgent() {
        WebSettings s = web.getSettings();
        if (settings.pcMode()) {
            s.setUserAgentString(Settings.DESKTOP_UA);
        } else {
            s.setUserAgentString(null);
        }
    }

    private void injectDriver() {
        if (driverJs == null) driverJs = readAsset("driver.js");
        if (driverJs == null) return;
        web.evaluateJavascript(driverJs, null);
    }

    private String readAsset(String name) {
        InputStream in = null;
        try {
            in = getAssets().open(name);
            byte[] buf = new byte[in.available()];
            int off = 0;
            while (off < buf.length) {
                int n = in.read(buf, off, buf.length - off);
                if (n < 0) break;
                off += n;
            }
            return new String(buf, 0, off, "UTF-8");
        } catch (Exception e) {
            Diag.log("앱", "assets 읽기 실패: " + name + " " + e);
            return null;
        } finally {
            if (in != null) try { in.close(); } catch (IOException ignored) { }
        }
    }

    private String webUrl() {
        try {
            return web == null ? null : web.getUrl();
        } catch (Exception e) {
            return null;
        }
    }

    private boolean isEditorUrl(String url) {
        return url != null
                && (url.contains("PostWriteForm") || url.contains("postwrite") || url.contains("PostWrite"));
    }

    private String pageLabel(String url) {
        if (url == null || url.isEmpty()) return getString(R.string.web_title);
        if (url.contains("nid.naver.com")) return "네이버 로그인";
        if (isEditorUrl(url)) return "글쓰기 화면";
        if (url.contains("PostView")) return "작성한 글";
        if (url.contains("www.naver.com")) return "네이버 메인";
        if (url.contains("blog.naver.com")) return "내 블로그";
        return getString(R.string.web_title);
    }

    /** 작성 포기 → 자동 입력 중단, 큰 상태 카드 초기화, 새 글쓰기 화면으로. */
    private void hideSoftKeyboard() {
        try {
            android.view.inputmethod.InputMethodManager imm =
                    (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) {
                if (web != null) imm.hideSoftInputFromWindow(web.getWindowToken(), 0);
                if (titleInput != null) imm.hideSoftInputFromWindow(titleInput.getWindowToken(), 0);
            }
        } catch (Exception ignored) { }
    }

    private void abortAndReset() {
        getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        runGen++;
        if (uploader != null) {
            uploader.cancel();
            uploader = null;
        }
        manualShown = false;
        waitingManualPublish = false;
        lastPostUrl = null;
        plan = null;
        fileName.setText(R.string.no_file);
        titleInput.setText("");
        summary.setText("");
        preview.setText("");
        btnUpload.setEnabled(false);
        btnUpload.setText(R.string.upload);
        progress.setProgress(0);
        btnOpenPost.setVisibility(View.GONE);
        runCard.setVisibility(View.GONE);
        btnAbortRun.setVisibility(View.GONE);
        logTail.setVisibility(View.GONE);
        stepStatus.setText(R.string.status_idle);
        stepDetail.setText(R.string.status_detail_idle);
        webTitle.setText("글쓰기 화면");
        showPanel();
        web.loadUrl(settings.editorUrl());
        toast("초기화되었습니다. 새 문서를 선택하세요.");
        Diag.log("앱", "초기화 → 새 글쓰기 준비");
    }

    private void loadStartPage() {
        if (isLoggedIn()) {
            web.loadUrl(settings.editorUrl());
            webTitle.setText("글쓰기 화면");
        } else {
            webTitle.setText(getString(R.string.web_title));
            stepDetail.setText("먼저 [🔑 로그인]으로 네이버에 로그인해 주세요.");
        }
    }

    // ────────────────────────── 로그인 ──────────────────────────

    private boolean isLoggedIn() {
        try {
            String cookie = CookieManager.getInstance().getCookie("https://blog.naver.com");
            return cookie != null && cookie.contains("NID_AUT=");
        } catch (Exception e) {
            return false;
        }
    }

    private void updateLoginStatus() {
        boolean logged = isLoggedIn();
        loginStatus.setText(logged ? "로그인됨" : "로그인 필요");
        loginStatus.setBackgroundResource(logged ? R.drawable.bg_status_ok : R.drawable.bg_status);
        loginStatus.setTextColor(logged ? Color.parseColor("#7CE39A") : Color.parseColor("#9AA3B2"));
        btnLogin.setText(logged ? R.string.relogin : R.string.login);
    }

    // ────────────────────────── 문서 선택·분석 ──────────────────────────

    private void pickDocx() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{MIME_DOCX, "application/msword", "application/octet-stream"});
        try {
            startActivityForResult(i, REQ_PICK);
        } catch (Exception e) {
            toast("파일 선택창을 열 수 없습니다: " + e.getMessage());
        }
    }

    private void handleIntent(Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (Intent.ACTION_VIEW.equals(action)) {
            Uri u = intent.getData();
            if (u != null) loadDocx(u, null);
        } else if (Intent.ACTION_SEND.equals(action)) {
            Uri u = (Uri) intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (u == null) u = intent.getData();
            if (u != null) loadDocx(u, null);
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(action)) {
            ArrayList<Uri> list = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (list != null && !list.isEmpty()) loadDocx(list.get(0), null);
        }
    }

    private void loadDocx(final Uri uri, final String nameHint) {
        if (uploader != null && uploader.isActive()) {
            toast("지금 자동 입력이 진행 중입니다. 끝난 뒤에 다른 문서를 열어 주세요.");
            return;
        }
        showPanel();
        runCard.setVisibility(View.VISIBLE);
        btnAbortRun.setVisibility(View.GONE);
        btnOpenPost.setVisibility(View.GONE);
        logTail.setVisibility(View.GONE);
        stepStatus.setText("📄 문서 읽는 중…");
        stepDetail.setText("잠시만 기다려 주세요.");
        progress.setProgress(2);
        btnUpload.setEnabled(false);
        Diag.log("문서", "읽기 시작: " + uri);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String name = nameHint != null ? nameHint : queryName(uri);
                    File dir = imageDir();
                    clearDir(dir);
                    InputStream in = "file".equals(uri.getScheme())
                            ? new FileInputStream(uri.getPath())
                            : getContentResolver().openInputStream(uri);
                    if (in == null) throw new IOException("파일을 열 수 없습니다.");
                    DocxParser.Doc d;
                    try {
                        d = DocxParser.parse(in, dir, getCacheDir(), name);
                    } finally {
                        try { in.close(); } catch (IOException ignored) { }
                    }
                    final DocxParser.Doc result = d;
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            bindDoc(result);
                        }
                    });
                } catch (final Exception e) {
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            runCard.setVisibility(View.VISIBLE);
                            btnAbortRun.setVisibility(View.GONE);
                            stepStatus.setText("⚠ 문서를 읽지 못했습니다");
                            stepDetail.setText("다른 .docx 파일로 다시 시도해 주세요.");
                            progress.setProgress(0);
                            btnUpload.setEnabled(true);
                            Diag.log("문서", "읽기 실패: " + e);
                            String m = e.getMessage() == null ? "" : e.getMessage();
                            if (m.contains("ZIP") || m.contains(".docx")) {
                                m = m + "\n\n· 워드(.doc) 예전 형식은 지원하지 않습니다. .docx 로 저장해서 다시 시도해 주세요.";
                            }
                            toast("문서 읽기 실패: " + m);
                        }
                    });
                }
            }
        }).start();
    }

    private void bindDoc(DocxParser.Doc d) {
        d.title = d.title == null ? "" : d.title;
        doc = d;
        plan = ContentBuilder.build(d, settings.groupImages() ? 3 : 1);
        fileName.setText(d.sourceName);
        titleInput.setText(d.title);
        summary.setText(d.summary() + (d.warnings.isEmpty() ? "" : " · 안내 " + d.warnings.size() + "건"));
        preview.setText(d.preview(320));
        progress.setProgress(0);
        runCard.setVisibility(View.VISIBLE);
        btnAbortRun.setVisibility(View.GONE);
        btnOpenPost.setVisibility(View.GONE);
        logTail.setVisibility(View.GONE);
        stepStatus.setText("📄 문서 준비 완료");
        stepDetail.setText(d.summary() + "\n제목을 확인하고 [🚀 블로그에 올리기]를 누르면 자동으로 채웁니다.");
        btnUpload.setEnabled(true);
        Diag.log("문서", "파싱 완료 · " + d.summary());
        for (String w : d.warnings) Diag.log("문서", w);
    }

    private File imageDir() {
        File dir = new File(getCacheDir(), "images");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    private void clearDir(File dir) {
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (File k : kids) {
            if (k.isFile()) k.delete();
        }
    }

    private String queryName(Uri uri) {
        Cursor c = null;
        try {
            c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) {
                    String n = c.getString(idx);
                    if (n != null && !n.trim().isEmpty()) return n;
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        String last = uri.getLastPathSegment();
        return last == null ? "document.docx" : last;
    }

    // ────────────────────────── 업로드 ──────────────────────────

    private void startUpload() {
        if (uploader != null && uploader.isActive()) {
            return;
        }
        if (plan == null) {
            toast("먼저 .docx 파일을 선택해 주세요.");
            return;
        }
        String title = titleInput.getText().toString().trim();
        if (title.isEmpty()) {
            toast("제목을 입력해 주세요.");
            titleInput.requestFocus();
            return;
        }
        plan.title = title;
        settings.setPublishTarget(currentMode());
        settings.setAutoPublish(autoPublish.isChecked());

        if (!isLoggedIn()) {
            toast("네이버 로그인을 먼저 해 주세요.");
            awaitingLoginReturn = true;
            showWebLayer();
            webTitle.setText("네이버 로그인");
            web.loadUrl(settings.loginUrl());
            return;
        }

        // 이전 자동 입력이 남긴 내용 위에 덧붙지 않도록 새 글쓰기 화면을 다시 연다.
        // 새 화면이 뜨기 전의 옛 화면에 입력하지 않도록 표시를 남긴다.
        web.evaluateJavascript("window.__nbpStale=1", null);
        web.loadUrl(settings.editorUrl());
        List<Uri> uris = new ArrayList<Uri>();
        for (ContentBuilder.Segment s : plan.segments) {
            for (DocxParser.ImageRef img : s.images) {
                if (img.file != null && img.file.isFile()) {
                    uris.add(SimpleFileProvider.uriForImage(this, img.file));
                }
            }
        }
        Diag.log("자동", "사진 URI 준비 " + uris.size() + "장 / 글 묶음 " + plan.segments.size() + "개");

        final int gen = ++runGen;
        manualShown = false;
        lastPostUrl = null;
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        hideSoftKeyboard();
        showPanel();
        runCard.setVisibility(View.VISIBLE);
        btnAbortRun.setText(R.string.abort_reset);
        btnAbortRun.setVisibility(View.VISIBLE);
        btnOpenPost.setVisibility(View.GONE);
        logTail.setVisibility(View.VISIBLE);
        btnUpload.setEnabled(false);
        btnUpload.setText("■ 진행 중…");
        progress.setProgress(3);
        stepStatus.setText("글쓰기 화면 여는 중…");
        stepDetail.setText("잠시만 기다려 주세요. 화면은 알아서 채웁니다.");

        uploader = new Uploader(web, settings, new Uploader.Listener() {
            @Override
            public void onStatus(String text, int percent) {
                if (gen != runGen) return;
                boolean manual = uploader != null && uploader.isManualWait();
                if (manual && !manualShown) {
                    manualShown = true;
                    showWebLayer();
                } else if (!manual && manualShown) {
                    manualShown = false;
                    showPanel();
                }
                stepStatus.setText(text);
                progress.setProgress(percent);
                if (manual) {
                    stepDetail.setText("아래 사진(🖼) 버튼만 한 번 눌러 주세요. 사진은 앱이 넣습니다.");
                    webTitle.setText("사진 버튼을 눌러 주세요");
                } else {
                    hideSoftKeyboard();
                    stepDetail.setText(uploader == null ? "" : uploader.progressDetail());
                    webTitle.setText(pageLabel(webUrl()));
                }
            }

            @Override
            public void onDone(final boolean ok, final String message) {
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        if (gen != runGen) return;
                        manualShown = false;
                        getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                        hideSoftKeyboard();
                        showPanel();
                        btnUpload.setEnabled(true);
                        btnUpload.setText(R.string.upload);
                        runCard.setVisibility(View.VISIBLE);
                        logTail.setVisibility(View.VISIBLE);
                        progress.setProgress(ok ? 100 : 0);
                        String url = webUrl();
                        // 발행까지 끝나 글 주소(PostView)가 잡혔으면 그 글을, 아니면(임시저장) 블로그 목록을 연다.
                        lastPostUrl = (url != null && url.contains("PostView")) ? url : null;
                        if (ok) {
                            btnAbortRun.setText("🔄 초기화 · 새 글 올리기");
                            btnAbortRun.setVisibility(View.VISIBLE);
                            btnOpenPost.setVisibility(View.VISIBLE);
                            stepStatus.setText("🎉 완료");
                            stepDetail.setText(message + "\n새 문서를 올리려면 위 [📄 DOCX 파일 선택]을 누르세요.");
                            // 자동 발행을 꺼 둔 경우 마지막 [발행] 은 사용자가 눌러야 한다 → 편집기를 앞으로 + 발행 버튼 확대
                            boolean manualPublish = !settings.autoPublish()
                                    && !"draft".equals(settings.publishTarget());
                            if (manualPublish) {
                                waitingManualPublish = true;
                                showWebLayer();
                                webTitle.setText("✅ 입력 완료! 초록색 [발행] 버튼을 눌러주세요");
                                stepDetail.setText("발행 설정 창이 열렸습니다. 아래 화면에서 [발행] 버튼을 눌러 주세요.");
                                ui.postDelayed(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (web == null || !waitingManualPublish) return;
                                        try { web.zoomBy(2.2f); } catch (Throwable ignored) { }
                                        ui.postDelayed(new Runnable() {
                                            @Override
                                            public void run() {
                                                if (web != null && waitingManualPublish) {
                                                    web.scrollTo(web.getWidth() * 2, web.getHeight());
                                                }
                                            }
                                        }, 180);
                                    }
                                }, 200);
                            }
                        } else {
                            btnAbortRun.setVisibility(View.VISIBLE);
                            btnOpenPost.setVisibility(View.GONE);
                            stepStatus.setText("⚠ 확인 필요");
                            stepDetail.setText(message + "\n[⏹ 작성 포기 · 초기화]를 누르면 새 글로 다시 시작합니다.");
                        }
                    }
                });
            }
        }, new Runnable() {
            @Override
            public void run() {
                injectDriver();
            }
        });
        uploader.start(plan, uris);
    }

    // ────────────────────────── 결과·설정·진단 ──────────────────────────

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                Uri uri = data.getData();
                try {
                    getContentResolver().takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (Exception ignored) { }
                loadDocx(uri, queryName(uri));
            }
            return;
        }
        if (requestCode == REQ_CHOOSER) {
            if (pendingChooser != null) {
                Uri[] result = null;
                if (resultCode == RESULT_OK) {
                    result = WebChromeClient.FileChooserParams.parseResult(resultCode, data);
                }
                pendingChooser.onReceiveValue(result);
                pendingChooser = null;
            }
        }
    }

    private void showSettings() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        box.setPadding(pad, dp(8), pad, 0);

        box.addView(label("네이버 블로그 아이디"));
        final EditText blogId = new EditText(this);
        blogId.setSingleLine(true);
        blogId.setText(settings.blogId());
        blogId.setHint("예: ju78young");
        box.addView(blogId);

        box.addView(label("글쓰기 화면"));
        final RadioGroup modes = new RadioGroup(this);
        modes.setOrientation(RadioGroup.HORIZONTAL);
        final RadioButton pc = new RadioButton(this);
        pc.setText("PC 화면(권장)");
        final RadioButton mobile = new RadioButton(this);
        mobile.setText("모바일 화면");
        modes.addView(pc);
        modes.addView(mobile);
        if (settings.pcMode()) pc.setChecked(true);
        else mobile.setChecked(true);
        box.addView(modes);

        final CheckBox group = new CheckBox(this);
        group.setText("사진 여러 장을 한 번에 올리기");
        group.setChecked(settings.groupImages());
        box.addView(group);

        TextView note = new TextView(this);
        note.setTextSize(11);
        note.setTextColor(Color.parseColor("#9AA3B2"));
        note.setText("· PC 화면은 표·목록 서식이 그대로 살아나고, 모바일 화면은 글이 커서 보기 편합니다.\n"
                + "· 어느 쪽이든 에디터 화면은 뒤로 숨겨지고 앞에는 진행률만 보입니다.\n"
                + "· 사진을 한 번에 올리면 네이버가 '콜라주/개별' 선택창을 띄워 순서가 흐트러질 수 있습니다.\n"
                + "· 현재 버전 v" + appVersion + " — 새 버전은 GitHub Releases 에서 받아 [🔄 업데이트 확인]으로 설치합니다.");
        box.addView(note);

        ScrollView sc = new ScrollView(this);
        sc.addView(box);

        new AlertDialog.Builder(this)
                .setTitle("설정")
                .setView(sc)
                .setPositiveButton("저장", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        settings.setBlogId(blogId.getText().toString().trim());
                        settings.setPcMode(pc.isChecked());
                        settings.setGroupImages(group.isChecked());
                        if (busy()) return;   // 입력 중에는 설정만 저장하고 화면은 그대로 둔다
                        applyUserAgent();
                        loadStartPage();
                        toast("설정을 저장했습니다. 블로그: " + settings.blogId());
                    }
                })
                .setNegativeButton("취소", null)
                .show();
    }

    private void showLog() {
        new AlertDialog.Builder(this)
                .setTitle("진행 로그")
                .setMessage(Diag.dump().isEmpty() ? "로그가 없습니다." : Diag.dump())
                .setPositiveButton("복사", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        copy(Diag.dump());
                    }
                })
                .setNegativeButton("닫기", null)
                .show();
    }

    private void showDiagnostics() {
        if (web == null) return;
        String expr = "JSON.stringify((function(){try{return NBP.inspect();}catch(e){return {error:String(e),hasNBP:!!window.NBP};}})())";
        web.evaluateJavascript(expr, new ValueCallback<String>() {
            @Override
            public void onReceiveValue(String value) {
                String pretty = value;
                try {
                    Object o = new org.json.JSONTokener(value).nextValue();
                    if (o instanceof String) pretty = new JSONObject((String) o).toString(2);
                    else if (o instanceof JSONObject) pretty = ((JSONObject) o).toString(2);
                } catch (Exception ignored) { }
                final String body = pretty;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        TextView tv = new TextView(MainActivity.this);
                        tv.setTypeface(Typeface.MONOSPACE);
                        tv.setTextSize(9);
                        tv.setTextColor(Color.parseColor("#C7CEDA"));
                        tv.setText("■ 화면 진단\n" + body + "\n\n■ 로그\n" + Diag.tailText(120));
                        ScrollView sc = new ScrollView(MainActivity.this);
                        sc.setPadding(dp(12), dp(8), dp(12), dp(8));
                        sc.addView(tv);
                        new AlertDialog.Builder(MainActivity.this)
                                .setTitle("진단 정보")
                                .setView(sc)
                                .setPositiveButton("복사", new android.content.DialogInterface.OnClickListener() {
                                    @Override
                                    public void onClick(android.content.DialogInterface dialog, int which) {
                                        copy("■ 화면 진단\n" + body + "\n\n■ 로그\n" + Diag.dump());
                                    }
                                })
                                .setNegativeButton("닫기", null)
                                .show();
                    }
                });
            }
        });
    }

    private void copy(String text) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("블로그 업로더 진단", text));
            toast("복사했습니다. 피클에게 붙여넣어 주세요.");
        }
    }

    // ────────────────────────── 앱 업데이트 (v1.3.0) ──────────────────────────

    /** 앱을 켜면 6시간에 한 번, 조용히 새 버전이 있는지 본다(최신·실패면 아무 말도 하지 않는다). */
    private void maybeSilentUpdateCheck() {
        long last = settings.lastUpdateCheck();
        if (System.currentTimeMillis() - last < 6L * 60L * 60L * 1000L) return;
        checkForUpdates(true);
    }

    /** [🔄 업데이트 확인] — silent=false 면 결과를 사용자에게 직접 알린다. */
    private void checkForUpdates(final boolean silent) {
        if (updateChecking) return;
        updateChecking = true;
        if (!silent) {
            if (btnUpdate != null) {
                btnUpdate.setEnabled(false);
                btnUpdate.setText("🔄 확인 중…");
            }
            toast("새 버전이 있는지 확인하고 있어요…");
        }
        Diag.log("업데이트", "확인 시작 (현재 v" + appVersion + (silent ? ", 조용히" : "") + ")");
        Updater.check(appVersion, new Updater.CheckCallback() {
            @Override
            public void onChecked(Updater.Check r) {
                updateChecking = false;
                settings.setLastUpdateCheck(System.currentTimeMillis());
                if (btnUpdate != null) {
                    btnUpdate.setEnabled(true);
                    btnUpdate.setText(getString(R.string.check_update) + " · v" + appVersion);
                }
                if (r == null) {
                    if (!silent) showUpdateInfo("업데이트 확인 실패", "잠시 뒤 다시 시도해 주세요.");
                    return;
                }
                if (r.error != null && !r.error.isEmpty()) {
                    Diag.log("업데이트", "확인 실패: " + r.error);
                    if (!silent) {
                        showUpdateInfo("업데이트 확인 실패", r.error
                                + "\n\n인터넷 연결을 확인하고 다시 시도해 주세요.");
                    }
                    return;
                }
                if (r.release == null) {
                    Diag.log("업데이트", "이미 최신 버전 (v" + appVersion + ")");
                    if (!silent) {
                        showUpdateInfo("최신 버전입니다", "지금 쓰고 있는 버전은 v" + appVersion + " 입니다.\n"
                                + "새 버전이 나오면 앱을 켤 때 알려 드립니다.");
                    }
                    return;
                }
                final Updater.Release rel = r.release;
                Diag.log("업데이트", "새 버전 있음: " + rel.tag + " (현재 v" + appVersion + ")");
                if (silent && rel.version().equals(settings.skippedUpdateVersion())) {
                    Diag.log("업데이트", "전에 '나중에'를 누른 버전 — 안내 생략: " + rel.version());
                    return;
                }
                showUpdateAvailable(rel);
            }
        });
    }

    private void showUpdateAvailable(final Updater.Release rel) {
        String notes = rel.notes == null ? "" : rel.notes.trim();
        if (notes.length() > 900) notes = notes.substring(0, 900) + "\n…";
        StringBuilder msg = new StringBuilder();
        msg.append("지금 버전: v").append(appVersion).append("\n");
        msg.append("새 버전: v").append(rel.version()).append("\n");
        if (rel.apkSize > 0) msg.append("크기: ").append(mb(rel.apkSize)).append("\n");
        if (!notes.isEmpty()) msg.append("\n■ 바뀐 점\n").append(notes);
        msg.append("\n\n지금 내려받아 설치할까요?");
        new AlertDialog.Builder(this)
                .setTitle("🎉 새 버전이 나왔어요")
                .setMessage(msg.toString())
                .setPositiveButton("지금 업데이트", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        settings.setSkippedUpdateVersion("");
                        startUpdate(rel);
                    }
                })
                .setNegativeButton("나중에", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        settings.setSkippedUpdateVersion(rel.version());
                        toast("나중에 설치할 수 있어요. [🔄 업데이트 확인]으로 언제든 다시 확인됩니다.");
                    }
                })
                .show();
    }

    private void startUpdate(final Updater.Release rel) {
        if (!Updater.canInstall(this)) {
            pendingInstall = rel;
            new AlertDialog.Builder(this)
                    .setTitle("설치 허용이 필요합니다")
                    .setMessage("업데이트를 설치하려면 이 앱의 '출처를 알 수 없는 앱 설치'를 한 번 허용해야 합니다.\n\n"
                            + "[설정 열기]에서 '블로그 업로더'를 허용으로 바꾸고 뒤로 오시면 바로 이어서 설치합니다.")
                    .setPositiveButton("설정 열기", new android.content.DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(android.content.DialogInterface dialog, int which) {
                            Diag.log("업데이트", "알 수 없는 앱 설치 허용 설정 열기");
                            Updater.openInstallSettings(MainActivity.this);
                        }
                    })
                    .setNegativeButton("취소", null)
                    .show();
            return;
        }

        dismissUpdateProgress();
        final ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgress(0);
        final TextView pct = new TextView(this);
        pct.setText("0%");
        pct.setTextSize(12);
        pct.setTextColor(Color.parseColor("#9AA3B2"));
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(10), dp(18), dp(2));
        box.addView(pct);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(10));
        barLp.topMargin = dp(6);
        box.addView(bar, barLp);

        updateProgressDialog = new AlertDialog.Builder(this)
                .setTitle("🔄 새 버전 내려받는 중…")
                .setView(box)
                .setCancelable(false)
                .setNegativeButton("취소", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface dialog, int which) {
                        if (downloadTask != null) downloadTask.cancel();
                    }
                })
                .show();

        Diag.log("업데이트", "내려받기 시작: " + rel.apkUrl);
        downloadTask = Updater.download(this, rel, new Updater.ProgressCallback() {
            @Override
            public void onProgress(int percent, long done, long total) {
                if (pct != null) pct.setText(percent + "%   " + mb(done) + " / " + mb(total));
                if (bar != null) bar.setProgress(percent);
            }
        }, new Updater.DownloadCallback() {
            @Override
            public void onDownloaded(File apk, String error) {
                downloadTask = null;
                dismissUpdateProgress();
                if (apk == null) {
                    Diag.log("업데이트", "내려받기 실패: " + error);
                    if (error == null || !error.contains("취소")) {
                        showUpdateInfo("업데이트 내려받기 실패",
                                (error == null ? "알 수 없는 오류" : error)
                                        + "\n\n잠시 뒤 [🔄 업데이트 확인]으로 다시 시도해 주세요.");
                    }
                    return;
                }
                Diag.log("업데이트", "내려받기 완료: " + apk.getName() + " (" + apk.length() + "B)");
                if (!Updater.install(MainActivity.this, apk)) {
                    showUpdateInfo("설치 화면을 열 수 없습니다",
                            "내려받은 파일: " + apk.getAbsolutePath()
                                    + "\n\n휴대폰 설정에서 이 앱의 '출처를 알 수 없는 앱 설치'를 허용한 뒤 다시 시도해 주세요.");
                } else {
                    toast("설치 화면이 열립니다. [업데이트]를 눌러 주세요.");
                }
            }
        });
    }

    private void dismissUpdateProgress() {
        if (updateProgressDialog != null) {
            try {
                updateProgressDialog.dismiss();
            } catch (Exception ignored) { }
            updateProgressDialog = null;
        }
    }

    private void showUpdateInfo(String title, String message) {
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton("확인", null)
                .show();
    }

    private String mb(long bytes) {
        if (bytes <= 0) return "?";
        return String.format(Locale.KOREA, "%.1f MB", bytes / 1024.0 / 1024.0);
    }

    private TextView label(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(12);
        tv.setTextColor(Color.parseColor("#9AA3B2"));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        tv.setLayoutParams(lp);
        return tv;
    }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
        Diag.log("앱", msg);
    }

    /** 웹페이지 → 앱 로그 */
    private class Bridge {
        @JavascriptInterface
        public void log(String message) {
            Diag.log("WEB", message);
        }
    }
}
