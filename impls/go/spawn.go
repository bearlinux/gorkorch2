package main

import (
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
)

func cmdSpawn(args []string) error {
	if len(args) < 2 || strings.HasPrefix(args[0], "-") || strings.HasPrefix(args[1], "-") {
		return errf(exGeneric, "usage: gork spawn <role> <slug>")
	}
	role, slugIn, rest := args[0], args[1], args[2:]
	if strings.Contains(role, "_") {
		return errf(exGeneric, "role name must not contain '_': %s", role)
	}

	var cliRepo, cliBranch, cliFirst, cliRolesDir, cliRuntime, cliModel string
	dry, reuse, switchW := false, false, false
	var cliEnvs []string
	for i := 0; i < len(rest); i++ {
		a := rest[i]
		next := func() string {
			i++
			if i < len(rest) {
				return rest[i]
			}
			return ""
		}
		switch a {
		case "--repo":
			cliRepo = next()
		case "--branch":
			cliBranch = next()
		case "--first-action":
			cliFirst = next()
		case "--roles-dir":
			cliRolesDir = next()
		case "--runtime":
			cliRuntime = next()
		case "--model":
			cliModel = next()
		case "--input-wait-timeout":
			_ = next()
		case "--env":
			cliEnvs = append(cliEnvs, next())
		case "--switch":
			switchW = true
		case "--dry-run":
			dry = true
		case "--reuse-worktree":
			reuse = true
		default:
			return errf(exGeneric, "unknown spawn option: %s", a)
		}
	}

	cfg := loadConfig()
	slug := normalizeSlug(role, slugIn)
	session := sessionName(role, slug)

	repo := cfg.resolve(cliRepo, "", "default_repo")
	if repo == "" {
		return errf(exGeneric, "no repo: pass --repo or set .default_repo")
	}
	main := expandTilde(cfg.get("repos", repo, "path"))
	if main == "" {
		return errf(exGeneric, "repo path unknown for: %s", repo)
	}
	branch := cfg.resolve(cliBranch, "master", "repos", repo, "default_branch")
	runtime := cfg.resolve(cliRuntime, "", "roles", role, "runtime")
	if runtime == "" {
		runtime = cfg.get("default_runtime")
	}
	if runtime == "" {
		runtime = cfg.get("fallback_runtime")
	}
	rt, err := adapterFor(runtime, cfg)
	if err != nil {
		return err
	}
	modelIn := cliModel
	if modelIn == "" {
		modelIn = cfg.get("roles", role, "model")
	}
	model := ""
	if modelIn != "" {
		if r := cfg.get("models", modelIn); r != "" {
			model = r
		} else {
			model = modelIn
		}
	}
	firstTurn := cliFirst
	if firstTurn == "" {
		firstTurn = cfg.get("roles", role, "first_turn")
	}
	if firstTurn == "" {
		firstTurn = "Follow your role prompt."
	}
	rolesDir := cliRolesDir
	if rolesDir == "" {
		exe, _ := os.Executable()
		rolesDir = filepath.Join(filepath.Dir(exe), "config/roles")
	}
	cityDir := envOr("GORK_CITY_DIR", expandTilde(cfg.get("city_dir")))
	worktree := filepath.Join(cityDir, "worktrees", session)
	promptPath := rt.promptPath(worktree)

	// collision checks (no session side effects, so --dry-run stays clean)
	if windowExists(session) {
		return errf(exGeneric, "tmux window already exists: %s", session)
	}
	if _, err := os.Stat(worktree); err == nil && !reuse {
		return errf(exGeneric, "worktree exists (use --reuse-worktree): %s", worktree)
	}

	if dry {
		fmt.Printf("plan: spawn %s %s\n", role, slug)
		fmt.Printf("  session:    %s\n", session)
		fmt.Printf("  repo:       %s (%s)\n", repo, main)
		fmt.Printf("  branch:     %s\n", branch)
		fmt.Printf("  worktree:   %s\n", worktree)
		fmt.Printf("  runtime:    %s\n", runtime)
		m := model
		if m == "" {
			m = "(default)"
		}
		fmt.Printf("  model:      %s\n", m)
		fmt.Printf("  first turn: %s\n", firstTurn)
		fmt.Printf("  env:        AGENT_ROLE=%s AGENT_SLUG=%s AGENT_SESSION=%s AGENT_CITY=%s\n",
			role, slug, session, os.Getenv("GORK_CITY"))
		if h := cfg.get("pre_spawn_hook"); h != "" {
			fmt.Printf("  pre-spawn:  %s\n", h)
		}
		if mc := cfg.get("mem_cap"); mc != "" {
			fmt.Printf("  mem cap:    %s (systemd-run)\n", mc)
		}
		fmt.Printf("  prompt (%s):\n", promptPath)
		fmt.Printf("  prompt layers:\n")
		for _, l := range composePlan(role, rolesDir, worktree, cfg) {
			fmt.Println(l)
		}
		return nil
	}

	// §337 pre-spawn hook: runs before any side effects; abort -> exit 4.
	if hook := cfg.get("pre_spawn_hook"); hook != "" {
		c := exec.Command("bash", "-c", hook)
		c.Env = append(os.Environ(),
			"AGENT_ROLE="+role, "AGENT_SLUG="+slug, "AGENT_SESSION="+session, "AGENT_CITY="+os.Getenv("GORK_CITY"))
		if c.Run() != nil {
			return errf(4, "pre-spawn hook aborted: %s", hook)
		}
	}

	mirror, err := ensureMirror(repo, main)
	if err != nil {
		return err
	}
	ffCheck(mirror, branch)
	if reuse {
		if _, err := os.Stat(worktree); err != nil {
			return errf(exGeneric, "no worktree to reuse: %s", worktree)
		}
	} else {
		if err := worktreeAddDetached(mirror, worktree, branch); err != nil {
			_ = os.RemoveAll(worktree)
			return err
		}
	}

	if err := rt.writePrompt(role, rolesDir, worktree, promptPath, cfg); err != nil {
		return errf(exGeneric, "write prompt: %v", err)
	}

	ensureSession()
	env := []string{
		"AGENT_ROLE=" + role,
		"AGENT_SLUG=" + slug,
		"AGENT_SESSION=" + session,
		"AGENT_CITY=" + os.Getenv("GORK_CITY"),
	}
	env = append(env, rt.env()...)
	env = append(env, cfg.envLines("env")...)               // §344 city env
	env = append(env, cfg.envLines("roles", role, "env")...) // role env (more specific)
	env = append(env, cliEnvs...)                            // cli wins (applied last)

	argv := rt.buildArgv(session, promptPath, model, cfg)
	if mc := cfg.get("mem_cap"); mc != "" { // §381
		if _, e := exec.LookPath("systemd-run"); e == nil {
			argv = append([]string{"systemd-run", "--user", "--scope", "-p", "MemoryMax=" + mc, "--"}, argv...)
		}
	}
	if err := newWindow(session, worktree, env, argv); err != nil {
		worktreeRemove(mirror, "", worktree)
		return err
	}

	if cfg.get("reap_placeholder") == "true" { // §370
		_ = tCmd("kill-window", "-t", "_placeholder").Run()
	}
	rt.postSpawn(session, worktree)
	if w, ok := rt.(interface{ waitInputReady(string, *config) }); ok { // §358
		w.waitInputReady(session, cfg)
	}
	pasteInject(session, firstTurn)
	if switchW {
		_ = tCmd("select-window", "-t", session).Run()
	}
	return nil
}
