package gork;

import java.io.IOException;
import java.util.List;

public final class Core {
    public static final int EX_OK = 0, EX_GENERIC = 2, EX_REFUSED = 3, EX_NOTFOUND = 4, EX_DRIFT = 5;

    /** Carries the command-contract exit code up to Main. */
    public static final class ExitException extends RuntimeException {
        public final int code;
        public ExitException(int code, String msg) { super(msg); this.code = code; }
    }

    public static String jsonEscape(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    public record Proc(String out, int rc) {}

    /** Run argv; return stdout + exit code. Child stderr is discarded (like 2>/dev/null). */
    public static Proc sh(List<String> argv) {
        try {
            Process p = new ProcessBuilder(argv)
                    .redirectError(ProcessBuilder.Redirect.DISCARD)
                    .start();
            byte[] out = p.getInputStream().readAllBytes();
            int rc = p.waitFor();
            return new Proc(new String(out), rc);
        } catch (IOException | InterruptedException e) {
            return new Proc("", -1);
        }
    }

    public static String shOut(String... argv) { return sh(List.of(argv)).out(); }
}
