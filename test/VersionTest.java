import com.juyoung.naverblogposter.Version;

/** Version(버전 비교) 확인 — 순수 자바라 JVM 에서 바로 돈다. */
public class VersionTest {

    private static int pass = 0;
    private static int fail = 0;

    private static void check(String what, boolean cond) {
        if (cond) {
            pass++;
            System.out.println("  ✓ " + what);
        } else {
            fail++;
            System.out.println("  ✗ " + what);
        }
    }

    public static void main(String[] args) {
        System.out.println("== Version 비교 ==");

        check("1.3.0 == 1.3", Version.compare("1.3.0", "1.3") == 0);
        check("1.3 == 1.3.0", Version.compare("1.3", "1.3.0") == 0);
        check("v1.3.0 == 1.3.0", Version.compare("v1.3.0", "1.3.0") == 0);
        check("V1.3.0 == 1.3.0", Version.compare("V1.3.0", "1.3.0") == 0);
        check("1.2.20 < 1.3.0", Version.compare("1.2.20", "1.3.0") < 0);
        check("1.3.0 > 1.2.20", Version.compare("1.3.0", "1.2.20") > 0);
        check("1.10.0 > 1.9.9 (자리수 비교)", Version.compare("1.10.0", "1.9.9") > 0);
        check("1.2.10 > 1.2.9 (자리수 비교)", Version.compare("1.2.10", "1.2.9") > 0);
        check("2.0 > 1.99.99", Version.compare("2.0", "1.99.99") > 0);
        check("1.3.0-beta 는 1.3.0 과 같게", Version.compare("v1.3.0-beta", "1.3.0") == 0);
        check("1.3.0+2 는 1.3.0 과 같게", Version.compare("1.3.0+2", "1.3.0") == 0);
        check("빈 값은 0.0.0", Version.compare("", "0") == 0);
        check("null 은 0.0.0", Version.compare(null, "0") == 0);
        check("'release' 같은 글자는 0.0.0", Version.compare("release", "0.0") == 0);

        check("isNewer(v1.4.0, 1.3.0)", Version.isNewer("v1.4.0", "1.3.0"));
        check("!isNewer(v1.3.0, 1.3.0)", !Version.isNewer("v1.3.0", "1.3.0"));
        check("!isNewer(v1.2.20, 1.3.0)", !Version.isNewer("v1.2.20", "1.3.0"));
        check("!isNewer(v0.9, 0.9.0)", !Version.isNewer("v0.9", "0.9.0"));

        check("label(v1.3.0) == 1.3.0", "1.3.0".equals(Version.label("v1.3.0")));
        check("label(1.3.0) == 1.3.0", "1.3.0".equals(Version.label("1.3.0")));
        check("label(null) == ''", "".equals(Version.label(null)));

        int[] p = Version.parts("v1.3.0");
        check("parts(v1.3.0) = {1,3,0}",
                p.length == 3 && p[0] == 1 && p[1] == 3 && p[2] == 0);
        check("parts(1) 길이 1", Version.parts("1").length == 1);
        check("parts 공백 허용", Version.compare(" 1.3.0 ", "1.3") == 0);

        System.out.println("\n통과 " + pass + " / 실패 " + fail);
        if (fail > 0) {
            System.out.println("버전 비교 실패 ✗");
            System.exit(1);
        }
        System.out.println("버전 비교 모두 통과 ✔");
    }
}
