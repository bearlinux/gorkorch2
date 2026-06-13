package gork

import java.io.File

object Git {
    fun mirrorPath(repo: String): String = System.getenv("GORK_CITY_DIR") + "/mirrors/" + repo

    fun ensureMirror(repo: String, main: String): String {
        val m = mirrorPath(repo)
        if (File(m).exists()) return m
        File(m).parentFile?.mkdirs()
        if (sh(listOf("git", "clone", "-q", "--reference", main, main, m)).rc != 0)
            throw ExitException(EX_GENERIC, "mirror clone failed for $repo from $main")
        return m
    }

    fun ffCheck(m: String, branch: String) {   // §366
        if (sh(listOf("git", "-C", m, "fetch", "-q", "origin")).rc != 0 || branch.isEmpty()) return
        if (sh(listOf("git", "-C", m, "merge-base", "--is-ancestor", branch, "origin/$branch")).rc != 0)
            warn("mirror $branch is not fast-forwardable to origin/$branch (continuing)")
    }

    fun worktreeAddDetached(m: String, wt: String, ref: String) {
        var sha = sh(listOf("git", "-C", m, "rev-parse", "--verify", "$ref^{commit}")).out.trim()
        if (sha.isEmpty()) sha = sh(listOf("git", "-C", m, "rev-parse", "--verify", "origin/$ref^{commit}")).out.trim()
        if (sha.isEmpty()) throw ExitException(EX_GENERIC, "cannot resolve ref: $ref")
        File(wt).parentFile?.mkdirs()
        if (sh(listOf("git", "-C", m, "worktree", "add", "-q", "--detach", wt, sha)).rc != 0)
            throw ExitException(EX_GENERIC, "git worktree add failed: $wt")
        val got = sh(listOf("git", "-C", wt, "rev-parse", "HEAD")).out.trim()
        if (got != sha) throw ExitException(EX_DRIFT, "worktree HEAD drift: want $sha got $got")
    }

    fun worktreeRemove(m: String, force: Boolean, wt: String) {
        val a = mutableListOf("git", "-C", m, "worktree", "remove")
        if (force) a.add("--force")
        a.add(wt)
        sh(a)
        sh(listOf("git", "-C", m, "worktree", "prune"))
    }

    fun isDirty(wt: String): Boolean =
        sh(listOf("git", "-C", wt, "status", "--porcelain")).out.split("\n").any {
            it.isNotBlank() && !it.contains(".gorkorch") && !it.endsWith(".stub-env")
        }
}
