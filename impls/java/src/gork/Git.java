package gork;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * City-dir mirror + detached agent worktrees (SPEC §4). Agent worktrees are
 * added against the city-dir mirror, never the main checkout, so direct edits in
 * main keep working. The mirror lives under the resolved (or an explicit) city-dir.
 */
public final class Git {
    private Git() {}

    /** Mirror path under the active city-dir. */
    static String mirrorPath(String repo) { return Cfg.resolveCityDir() + "/mirrors/" + repo; }

    static String ensureMirror(String repo, String main) { return ensureMirrorIn(Cfg.resolveCityDir(), repo, main); }

    /** Clone the main checkout into <cityDir>/mirrors/<repo> (referencing main's objects). */
    static String ensureMirrorIn(String cityDir, String repo, String main) {
        String m = cityDir + "/mirrors/" + repo;
        if (new File(m).exists()) return m;
        File parent = new File(m).getParentFile();
        if (parent != null) parent.mkdirs();
        if (Core.sh(List.of("git", "clone", "-q", "--reference", main, main, m)).rc() != 0) {
            throw new Core.ExitException(Core.EX_GENERIC, "mirror clone failed for " + repo + " from " + main);
        }
        return m;
    }

    static void ffCheck(String m, String branch) {
        if (Core.sh(List.of("git", "-C", m, "fetch", "-q", "origin")).rc() != 0 || branch.isEmpty()) return;
        if (Core.sh(List.of("git", "-C", m, "merge-base", "--is-ancestor", branch, "origin/" + branch)).rc() != 0) {
            System.err.println("gork: mirror " + branch + " is not fast-forwardable to origin/" + branch + " (continuing)");
        }
    }

    static void worktreeAddDetached(String m, String wt, String ref) {
        String sha = Core.sh(List.of("git", "-C", m, "rev-parse", "--verify", ref + "^{commit}")).out().strip();
        if (sha.isEmpty()) {
            sha = Core.sh(List.of("git", "-C", m, "rev-parse", "--verify", "origin/" + ref + "^{commit}")).out().strip();
        }
        if (sha.isEmpty()) throw new Core.ExitException(Core.EX_GENERIC, "cannot resolve ref: " + ref);
        File parent = new File(wt).getParentFile();
        if (parent != null) parent.mkdirs();
        if (Core.sh(List.of("git", "-C", m, "worktree", "add", "-q", "--detach", wt, sha)).rc() != 0) {
            throw new Core.ExitException(Core.EX_GENERIC, "git worktree add failed: " + wt);
        }
        String got = Core.sh(List.of("git", "-C", wt, "rev-parse", "HEAD")).out().strip();
        if (!got.equals(sha)) {
            throw new Core.ExitException(Core.EX_DRIFT, "worktree HEAD drift: want " + sha + " got " + got);
        }
    }

    static void worktreeRemove(String m, boolean force, String wt) {
        List<String> a = new ArrayList<>(List.of("git", "-C", m, "worktree", "remove"));
        if (force) a.add("--force");
        a.add(wt);
        Core.sh(a);
        Core.sh(List.of("git", "-C", m, "worktree", "prune"));
    }

    /** Dirty = uncommitted tracked changes or untracked files, excluding gork's own
     *  metadata (.gorkorch/, .stub-env). Used by kill to refuse without --force. */
    static boolean isDirty(String wt) {
        String out = Core.sh(List.of("git", "-C", wt, "status", "--porcelain")).out();
        for (String l : out.split("\n", -1)) {
            if (l.isBlank()) continue;
            if (l.contains(".gorkorch") || l.endsWith(".stub-env")) continue;
            return true;
        }
        return false;
    }
}
