package com.juyoung.naverblogposter;

/**
 * 버전 문자열 비교 — GitHub 릴리즈 태그("v1.3.0", "1.10.2", "1.3")와 앱의 versionName 을
 * 자리수별 숫자로 비교한다. 순수 자바라 JVM 에서 그대로 시험할 수 있다.
 *
 * 예) compare("1.10.0", "1.9.9") &gt; 0, compare("v1.3.0", "1.3") == 0, compare("1.2.20", "1.3.0") &lt; 0
 */
public final class Version {

    private Version() {
    }

    /** "v1.3.0-beta+2" → {1,3,0}. 숫자·점이 아닌 글자가 나오면 거기서 끊는다. */
    public static int[] parts(String v) {
        if (v == null) return new int[0];
        String s = v.trim();
        while (!s.isEmpty() && (s.charAt(0) == 'v' || s.charAt(0) == 'V' || s.charAt(0) == ' ')) {
            s = s.substring(1).trim();
        }
        int end = 0;
        while (end < s.length()) {
            char c = s.charAt(end);
            if ((c >= '0' && c <= '9') || c == '.') end++;
            else break;
        }
        s = s.substring(0, end);
        if (s.isEmpty()) return new int[0];
        String[] raw = s.split("\\.");
        int[] out = new int[raw.length];
        for (int i = 0; i < raw.length; i++) {
            try {
                out[i] = raw[i].isEmpty() ? 0 : Integer.parseInt(raw[i]);
            } catch (NumberFormatException e) {
                out[i] = 0;
            }
        }
        return out;
    }

    /** a 가 b 보다 새 버전이면 1, 같으면 0, 예전이면 -1. 없는 자리는 0 으로 본다("1.3" == "1.3.0"). */
    public static int compare(String a, String b) {
        int[] x = parts(a);
        int[] y = parts(b);
        int n = Math.max(x.length, y.length);
        for (int i = 0; i < n; i++) {
            int p = i < x.length ? x[i] : 0;
            int q = i < y.length ? y[i] : 0;
            if (p != q) return p < q ? -1 : 1;
        }
        return 0;
    }

    public static boolean isNewer(String remote, String current) {
        return compare(remote, current) > 0;
    }

    /** 화면에 보여 줄 이름 — 앞의 v 만 떼고 나머지는 그대로. */
    public static String label(String tag) {
        if (tag == null) return "";
        String s = tag.trim();
        if (s.startsWith("v") || s.startsWith("V")) s = s.substring(1).trim();
        return s;
    }
}
