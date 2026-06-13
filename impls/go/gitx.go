package main

import (
	"os"
	"os/exec"
	"path/filepath"
	"strings"
)

func mirrorPath(repo string) string {
	return filepath.Join(os.Getenv("GORK_CITY_DIR"), "mirrors", repo)
}

func gitOut(args ...string) (string, error) {
	out, err := exec.Command("git", args...).Output()
	return strings.TrimSpace(string(out)), err
}

// Clone the main checkout into the city-dir mirror (referencing main's objects).
func ensureMirror(repo, main string) (string, error) {
	m := mirrorPath(repo)
	if _, err := os.Stat(m); err == nil {
		return m, nil
	}
	if err := os.MkdirAll(filepath.Dir(m), 0o755); err != nil {
		return "", errf(exGeneric, "mkdir mirrors: %v", err)
	}
	if err := exec.Command("git", "clone", "-q", "--reference", main, main, m).Run(); err != nil {
		return "", errf(exGeneric, "mirror clone failed for %s from %s", repo, main)
	}
	return m, nil
}

// FF-check the mirror before worktree create (§366): fetch, then verify the
// branch is fast-forwardable to origin; warn (non-fatal) if it diverged.
func ffCheck(m, branch string) {
	if exec.Command("git", "-C", m, "fetch", "-q", "origin").Run() != nil || branch == "" {
		return
	}
	if exec.Command("git", "-C", m, "merge-base", "--is-ancestor", branch, "origin/"+branch).Run() != nil {
		warn("mirror %s is not fast-forwardable to origin/%s (continuing)", branch, branch)
	}
}

// Add a detached-HEAD worktree at the resolved SHA; verify HEAD, raise on drift.
func worktreeAddDetached(m, wt, ref string) error {
	sha, err := gitOut("-C", m, "rev-parse", "--verify", ref+"^{commit}")
	if err != nil || sha == "" {
		sha, err = gitOut("-C", m, "rev-parse", "--verify", "origin/"+ref+"^{commit}")
	}
	if err != nil || sha == "" {
		return errf(exGeneric, "cannot resolve ref: %s", ref)
	}
	_ = os.MkdirAll(filepath.Dir(wt), 0o755)
	if err := exec.Command("git", "-C", m, "worktree", "add", "-q", "--detach", wt, sha).Run(); err != nil {
		return errf(exGeneric, "git worktree add failed: %s", wt)
	}
	got, _ := gitOut("-C", wt, "rev-parse", "HEAD")
	if got != sha {
		return errf(exDrift, "worktree HEAD drift: want %s got %s", sha, got)
	}
	return nil
}

func worktreeRemove(m, force, wt string) {
	args := []string{"-C", m, "worktree", "remove"}
	if force != "" {
		args = append(args, "--force")
	}
	args = append(args, wt)
	_ = exec.Command("git", args...).Run()
	_ = exec.Command("git", "-C", m, "worktree", "prune").Run()
}

// is_dirty equivalent (used by kill in the full impl; defined for parity, unused
// in the vertical). Kept minimal.
func isDirty(wt string) bool {
	out, _ := gitOut("-C", wt, "status", "--porcelain")
	for _, l := range strings.Split(out, "\n") {
		if strings.TrimSpace(l) == "" {
			continue
		}
		if strings.Contains(l, ".gorkorch") || strings.HasSuffix(l, ".stub-env") {
			continue
		}
		return true
	}
	return false
}
