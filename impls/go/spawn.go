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

	// Resolve deployment values (cli > config > default).
	repo := cfg.resolve(cliRepo, "", "default_repo")
	if repo == "" {
		return errf(exGeneric, "no repo: pass --repo or set .default_repo")
	}
	main := expandTilde(cfg.get("repos", repo, "path"))
	if main == "" {
		return errf(exGeneric, "repo path unknown for: %s", repo)
	}
	branch := cfg.resolve(cliBranch, "master", "repos", repo, "default_branch")
	forgeURL := cfg.get("repos", repo, "forge_url")
	runtime := cfg.resolve(cliRuntime, "", "roles", role, "runtime")
	if runtime == "" {
		runtime = cfg.get("default_runtime")
	}
	if runtime == "" {
		runtime = cfg.get("fallback_runtime")
	}

	// Model: --model (a bare id, or a <runtime>:<model> tuple that also reselects
	// the runtime) > role override default_model > runtime default_model. (SPEC §2.1)
	modelExplicit := ""
	if i := strings.Index(cliModel, ":"); cliModel != "" && i >= 0 {
		mrt := cliModel[:i]
		if !runtimeKnown(mrt, cfg) {
			return errf(exGeneric, "unknown runtime in --model: %s", mrt)
		}
		runtime = mrt
		modelExplicit = cliModel[i+1:]
	} else if cliModel != "" {
		modelExplicit = cliModel
	}
	if !runtimeKnown(runtime, cfg) {
		return errf(exGeneric, "unknown runtime: %s", runtime)
	}
	rt, err := adapterFor(runtime, cfg)
	if err != nil {
		return err
	}

	cityDir := resolveCityDir()
	worktree := filepath.Join(cityDir, "worktrees", session)
	rolesDir := cliRolesDir
	if rolesDir == "" {
		rolesDir = filepath.Join(cityDir, "roles")
	}
	mirror := mirrorPath(repo)

	// Effective runtime = runtime record ⊕ role runtime_overrides; read by the
	// adapters, hooks, and extra_args/extra_env below.
	sc := &spawnCtx{role: role, eff: computeEffectiveRuntime(cfg, runtime, role)}
	model := modelExplicit
	if model == "" {
		model = sc.effGet("default_model")
	}

	firstTurn := cliFirst
	if firstTurn == "" {
		firstTurn = cfg.get("roles", role, "first_turn")
	}
	if firstTurn == "" {
		firstTurn = "Follow your role prompt."
	}

	// Prompt path (generic runtime may relocate it via prompt_file).
	promptPath := rt.promptPath(worktree)
	if g, ok := rt.(genericAdapter); ok {
		promptPath = g.promptPathFor(worktree, sc)
	}

	// Interpolation context for extra_args / extra_env / hook args (SPEC §2.1).
	sc.vars = map[string]string{
		"role": role, "slug": slug, "session": session, "city": os.Getenv("GORK_CITY"),
		"city_dir": cityDir, "repo": repo, "repo_path": main, "branch": branch,
		"runtime": runtime, "model": model, "worktree": worktree, "mirror": mirror,
		"forge_url": forgeURL, "first_action": firstTurn, "roles_dir": rolesDir,
	}

	// --- collision checks (no session side effects, so --dry-run stays clean) ---
	if windowExists(session) {
		return errf(exGeneric, "tmux window already exists: %s", session)
	}
	if _, err := os.Stat(worktree); err == nil && !reuse {
		return errf(exGeneric, "worktree exists (use --reuse-worktree): %s", worktree)
	}

	// Resolve the hooks early (a bad ${var} in hook args aborts before any work).
	preSpawn, err := sc.resolveHook("pre_spawn_hook")
	if err != nil {
		return err
	}
	preRuntime, err := sc.resolveHook("pre_runtime_hook")
	if err != nil {
		return err
	}

	// --- dry-run: print the plan, touch nothing ---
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
		if d := preSpawn.display(); d != "" {
			fmt.Printf("  pre-spawn:  %s\n", d)
		}
		if d := preRuntime.display(); d != "" {
			fmt.Printf("  pre-runtime: %s\n", d)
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

	cty := os.Getenv("GORK_CITY")

	// --- pre-spawn hook (§2.1): runs before any side effects; abort -> exit 4 ---
	if err := preSpawn.run(cityDir, role, slug, session, cty); err != nil {
		return errf(exNotFound, "pre-spawn hook aborted")
	}

	// --- create worktree (or reuse) ---
	if _, err := ensureMirror(repo, main); err != nil {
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

	// --- pre-runtime hook (§2.1): after worktree add, BEFORE compose (so a
	// hook-generated layer file is included); abort removes the worktree -> exit 4 ---
	if err := preRuntime.run(worktree, role, slug, session, cty); err != nil {
		worktreeRemove(mirror, "force", worktree)
		return errf(exNotFound, "pre-runtime hook aborted")
	}

	// --- compose prompt (runtime decides file format/location) ---
	if err := rt.writePrompt(role, rolesDir, worktree, promptPath, cfg); err != nil {
		return errf(exGeneric, "write prompt: %v", err)
	}

	// --- build window: identity env + adapter env + config env, then runtime argv ---
	ensureSession()
	env := []string{
		"AGENT_ROLE=" + role,
		"AGENT_SLUG=" + slug,
		"AGENT_SESSION=" + session,
		"AGENT_CITY=" + cty,
	}
	env = append(env, rt.env()...)
	// Env precedence (§2.1): city .env < role .env < runtime extra_env < --env.
	env = append(env, cfg.envLines("env")...)
	env = append(env, cfg.envLines("roles", role, "env")...)
	xenv, err := sc.effEnvLines()
	if err != nil {
		worktreeRemove(mirror, "force", worktree)
		return err
	}
	env = append(env, xenv...)
	env = append(env, cliEnvs...)

	argv := rt.buildArgv(session, promptPath, model, sc)
	// Effective extra_args, ${var}-interpolated, appended to every runtime's argv.
	for _, xa := range sc.effList("extra_args") {
		if xa == "" {
			continue
		}
		ia, err := sc.interp(xa)
		if err != nil {
			worktreeRemove(mirror, "force", worktree)
			return err
		}
		argv = append(argv, ia)
	}
	// Optional cgroup memory cap (§381): wrap the launch in systemd-run if available.
	if mc := cfg.get("mem_cap"); mc != "" {
		if _, e := exec.LookPath("systemd-run"); e == nil {
			argv = append([]string{"systemd-run", "--user", "--scope", "-p", "MemoryMax=" + mc, "--"}, argv...)
		}
	}
	if err := newWindow(session, worktree, env, argv); err != nil {
		worktreeRemove(mirror, "", worktree)
		return err
	}

	// Optional: reap the lazy placeholder window once a real agent exists. (§370)
	if cfg.get("reap_placeholder") == "true" {
		_ = tCmd("kill-window", "-t", "_placeholder").Run()
	}

	// --- post-spawn: in-pane trust, wait for input-ready, then deliver first turn ---
	rt.postSpawn(session, worktree)
	if w, ok := rt.(interface {
		waitInputReady(string, *spawnCtx)
	}); ok {
		w.waitInputReady(session, sc)
	}
	pasteInject(session, firstTurn)
	if switchW {
		_ = tCmd("select-window", "-t", session).Run()
	}
	return nil
}
