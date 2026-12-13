package com.juyoung.naverblogposter;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.util.List;

/**
 * 앱 안의 파일을 content:// 로 내보내는 최소 ContentProvider.
 * · images/  : 캐시에 푼 docx 사진 — WebView 파일 선택창(스마트에디터 사진 업로드)에 그대로 넘긴다.
 * · logs/    : 진행 로그 파일
 * · updates/ : 앱 업데이트로 내려받은 APK — 패키지 설치 관리자에 읽기 권한과 함께 넘긴다.
 */
public class SimpleFileProvider extends ContentProvider {

    public static final String AUTHORITY = "com.juyoung.naverblogposter.files";

    @Override
    public boolean onCreate() {
        return true;
    }

    public static Uri uriForImage(Context c, File f) {
        return Uri.parse("content://" + AUTHORITY + "/images/" + Uri.encode(f.getName()));
    }

    public static Uri uriForLog(Context c, String name) {
        return Uri.parse("content://" + AUTHORITY + "/logs/" + Uri.encode(name));
    }

    /** 앱 업데이트로 내려받은 APK — 설치 화면(패키지 설치 관리자)에 넘길 content:// 주소. */
    public static Uri uriForUpdate(Context c, File f) {
        return Uri.parse("content://" + AUTHORITY + "/updates/" + Uri.encode(f.getName()));
    }

    private File resolve(Uri uri) {
        List<String> seg = uri.getPathSegments();
        if (seg == null || seg.size() != 2) return null;
        String kind = seg.get(0);
        String name = seg.get(1);
        if (name == null || name.contains("/") || name.contains("..")) return null;
        Context c = getContext();
        if (c == null) return null;
        File base;
        if ("logs".equals(kind)) base = new File(c.getFilesDir(), "logs");
        else if ("images".equals(kind)) base = new File(c.getCacheDir(), "images");
        else if ("updates".equals(kind)) base = new File(c.getCacheDir(), "updates");
        else return null;
        return new File(base, name);
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File f = resolve(uri);
        if (f == null || !f.isFile()) throw new FileNotFoundException(String.valueOf(uri));
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        File f = resolve(uri);
        if (f == null) return null;
        String n = f.getName().toLowerCase();
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".jpg") || n.endsWith(".jpeg")) return "image/jpeg";
        if (n.endsWith(".gif")) return "image/gif";
        if (n.endsWith(".webp")) return "image/webp";
        if (n.endsWith(".bmp")) return "image/bmp";
        if (n.endsWith(".txt") || n.endsWith(".log")) return "text/plain";
        if (n.endsWith(".apk")) return Updater.MIME_APK;
        return "application/octet-stream";
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        File f = resolve(uri);
        if (f == null) return null;
        String[] cols = projection != null ? projection
                : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor c = new MatrixCursor(cols, 1);
        Object[] row = new Object[cols.length];
        for (int i = 0; i < cols.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) row[i] = f.getName();
            else if (OpenableColumns.SIZE.equals(cols[i])) row[i] = f.length();
            else row[i] = null;
        }
        c.addRow(row);
        return c;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
