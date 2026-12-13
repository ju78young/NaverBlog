package com.juyoung.naverblogposter;

import android.os.Handler;
import android.os.Looper;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;

/** 화면에 보여 주고 복사할 수 있는 진행·진단 로그. 실기기에서 어디서 막히는지 바로 알기 위한 것. */
public final class Diag {

    public interface Listener {
        void onLog(String line);
    }

    private static final int MAX = 800;
    private static final LinkedList<String> LINES = new LinkedList<String>();
    private static final SimpleDateFormat FMT = new SimpleDateFormat("HH:mm:ss", Locale.KOREA);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static volatile Listener listener;

    private Diag() {
    }

    public static void setListener(Listener l) {
        listener = l;
    }

    public static void log(String tag, String msg) {
        String line = FMT.format(new Date()) + " [" + tag + "] " + msg;
        synchronized (LINES) {
            LINES.addLast(line);
            while (LINES.size() > MAX) LINES.removeFirst();
        }
        final Listener l = listener;
        if (l != null) {
            MAIN.post(new Runnable() {
                @Override
                public void run() {
                    Listener cur = listener;
                    if (cur != null) cur.onLog(line);
                }
            });
        }
    }

    public static void clear() {
        synchronized (LINES) {
            LINES.clear();
        }
    }

    public static List<String> tail(int n) {
        List<String> out = new ArrayList<String>();
        synchronized (LINES) {
            int from = Math.max(0, LINES.size() - n);
            for (int i = from; i < LINES.size(); i++) out.add(LINES.get(i));
        }
        return out;
    }

    public static String dump() {
        StringBuilder sb = new StringBuilder();
        synchronized (LINES) {
            for (String l : LINES) sb.append(l).append('\n');
        }
        return sb.toString();
    }

    public static String tailText(int n) {
        StringBuilder sb = new StringBuilder();
        for (String l : tail(n)) sb.append(l).append('\n');
        return sb.toString();
    }
}
