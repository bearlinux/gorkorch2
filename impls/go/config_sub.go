package main

import (
	"os"
	"path/filepath"
)

// --- registry (cities.yaml) helpers ---

// registryAdd appends a city-dir to <cities-file> .cities (idempotent), setting
// .default when unset.
func registryAdd(dir string, dry bool) error {
	return commitConfig(citiesFile(), "cities.schema.json", dry, func(doc map[string]any) {
		var cities []any
		if arr, ok := doc["cities"].([]any); ok {
			cities = arr
		}
		seen := false
		for _, c := range cities {
			if scalar(c) == dir {
				seen = true
				break
			}
		}
		if !seen {
			// append-preserving insertion order (mirrors yq `unique`)
			cities = append(cities, dir)
		}
		doc["cities"] = cities
		if scalar(doc["default"]) == "" {
			doc["default"] = dir
		}
	})
}

// registeredCount counts the registered cities (0 if no registry).
func registeredCount() int {
	cf := citiesFile()
	if !fileExists(cf) {
		return 0
	}
	m := loadYAML(cf)
	if arr, ok := m["cities"].([]any); ok {
		return len(arr)
	}
	return 0
}

// cityDirByName maps a city name to its registered city-dir by matching .city in
// each registered city.yaml.
func cityDirByName(name string) (string, error) {
	cf := citiesFile()
	if !fileExists(cf) {
		return "", errf(exRefused, "no city registry; cannot resolve --city %s", name)
	}
	m := loadYAML(cf)
	arr, _ := m["cities"].([]any)
	match := ""
	for _, c := range arr {
		dd := expandTilde(scalar(c))
		cm := loadYAML(filepath.Join(dd, "city.yaml"))
		if scalar(cm["city"]) == name {
			match = dd
		}
	}
	if match == "" {
		return "", errf(exRefused, "no registered city named: %s", name)
	}
	return match, nil
}

// resolveConfigTarget resolves the target city for `config repo`/`config runtime`
// into (targetDir, targetFile). Refuses (exit 3) when 2+ cities are registered
// and none is pinned by --city/--city-dir, env, or CWD discovery.
func resolveConfigTarget(cname, cdir string) (string, string, error) {
	if cdir != "" {
		d := abspath(cdir)
		return d, filepath.Join(d, "city.yaml"), nil
	}
	if cname != "" {
		d, err := cityDirByName(cname)
		if err != nil {
			return "", "", err
		}
		return d, filepath.Join(d, "city.yaml"), nil
	}
	if f := os.Getenv("GORK_CITY_FILE"); f != "" {
		return filepath.Dir(f), f, nil
	}
	if d := os.Getenv("GORK_CITY_DIR"); d != "" {
		return d, filepath.Join(d, "city.yaml"), nil
	}
	if d, ok := discoverCityDir(); ok {
		return d, filepath.Join(d, "city.yaml"), nil
	}
	n := registeredCount()
	if n >= 2 {
		return "", "", errf(exRefused, "ambiguous target city (%d registered, none pinned); pass --city/--city-dir or set GORK_CITY_DIR/GORK_CITY_FILE", n)
	}
	if n == 1 {
		m := loadYAML(citiesFile())
		arr, _ := m["cities"].([]any)
		d := expandTilde(scalar(arr[0]))
		return d, filepath.Join(d, "city.yaml"), nil
	}
	d := xdgCityDir()
	return d, filepath.Join(d, "city.yaml"), nil
}

// deployExamples deploys the bundled example configs + role set into a city-dir
// (idempotent, absent-only).
func deployExamples(cityDir string) {
	if deployEmbeddedExamples(cityDir) {
		return
	}
	// Fallback: a config/ tree beside the binary (symlinked in dev).
	exe, _ := os.Executable()
	cfgDir := filepath.Join(filepath.Dir(exe), "config")
	if fileExists(filepath.Join(cfgDir, "city.example.yaml")) {
		_ = copyIfAbsent(filepath.Join(cfgDir, "city.example.yaml"), filepath.Join(cityDir, "city.example.yaml"))
		_ = copyIfAbsent(filepath.Join(cfgDir, "cities.example.yaml"), filepath.Join(cityDir, "cities.example.yaml"))
		_ = copyTreeIfAbsent(filepath.Join(cfgDir, "roles"), filepath.Join(cityDir, "roles"))
		return
	}
	warn("no example config to deploy (no config/ beside the gork binary and none embedded)")
}

// --- config city ---

func cmdConfigCity(args []string) error {
	var name, cliCityDir, defaultRuntime string
	noExamples, noRegister, force, dry := false, false, false, false
	for i := 0; i < len(args); i++ {
		a := args[i]
		next := func() string {
			i++
			if i < len(args) {
				return args[i]
			}
			return ""
		}
		switch a {
		case "-h", "--help":
			printCmdHelp("config")
			return nil
		case "--city-dir":
			cliCityDir = next()
		case "--default-runtime":
			defaultRuntime = next()
		case "--no-examples":
			noExamples = true
		case "--no-register":
			noRegister = true
		case "--force":
			force = true
		case "--dry-run":
			dry = true
		default:
			if len(a) > 0 && a[0] == '-' {
				return errf(exGeneric, "unknown config city option: %s", a)
			}
			if name == "" {
				name = a
			} else {
				return errf(exGeneric, "unexpected argument: %s", a)
			}
		}
	}
	if name == "" {
		return errf(exGeneric, "usage: gork config city <name> [--city-dir DIR] [--default-runtime NAME] [--no-examples] [--no-register] [--force] [--dry-run]")
	}

	cityDir := cliCityDir
	if cityDir == "" {
		cityDir = filepath.Join(xdgCityDir(), name)
	}
	cityDir = abspath(cityDir)
	file := filepath.Join(cityDir, "city.yaml")

	// Clobber guard: renaming an already-set, differing .city needs --force.
	if fileExists(file) {
		cur := scalar(loadYAML(file)["city"])
		if cur != "" && cur != name && !force {
			return errf(exRefused, "%s already names city '%s'; use --force to rename to '%s'", file, cur, name)
		}
	}

	mutate := func(doc map[string]any) {
		doc["city"] = name
		if defaultRuntime != "" {
			doc["default_runtime"] = defaultRuntime
		}
	}

	if dry {
		return commitConfig(file, "city.schema.json", true, mutate)
	}

	for _, d := range []string{"mirrors", "worktrees", "roles"} {
		_ = os.MkdirAll(filepath.Join(cityDir, d), 0o755)
	}
	if !noExamples {
		deployExamples(cityDir)
	}
	if err := commitConfig(file, "city.schema.json", false, mutate); err != nil {
		return err
	}
	if !noRegister {
		if err := registryAdd(cityDir, false); err != nil {
			return err
		}
	}
	suffix := ""
	if noRegister {
		suffix = " (unregistered)"
	}
	warn("city '%s' configured at %s%s", name, cityDir, suffix)
	return nil
}

// --- config repo ---

func cmdConfigRepo(args []string) error {
	var name, path, branch, forge, cliCity, cliCityDir string
	setDefault, noMirror, dry := false, false, false
	for i := 0; i < len(args); i++ {
		a := args[i]
		next := func() string {
			i++
			if i < len(args) {
				return args[i]
			}
			return ""
		}
		switch a {
		case "-h", "--help":
			printCmdHelp("config")
			return nil
		case "--path":
			path = next()
		case "--branch":
			branch = next()
		case "--forge-url":
			forge = next()
		case "--default":
			setDefault = true
		case "--no-mirror":
			noMirror = true
		case "--city":
			cliCity = next()
		case "--city-dir":
			cliCityDir = next()
		case "--dry-run":
			dry = true
		default:
			if len(a) > 0 && a[0] == '-' {
				return errf(exGeneric, "unknown config repo option: %s", a)
			}
			if name == "" {
				name = a
			} else {
				return errf(exGeneric, "unexpected argument: %s", a)
			}
		}
	}
	if name == "" {
		return errf(exGeneric, "usage: gork config repo <name> --path PATH [--branch NAME] [--forge-url URL] [--default] [--no-mirror] [--city NAME | --city-dir DIR] [--dry-run]")
	}

	_, file, err := resolveConfigTarget(cliCity, cliCityDir)
	if err != nil {
		return err
	}

	// Is this a NEW repo?
	isNew := true
	if fileExists(file) {
		if repos, ok := loadYAML(file)["repos"].(map[string]any); ok {
			if _, has := repos[name]; has {
				isNew = false
			}
		}
	}
	if isNew && path == "" {
		return errf(exRefused, "new repo '%s' requires --path", name)
	}

	// Branch: explicit --branch, else (new repo) the checkout's HEAD, else master.
	br := branch
	if br == "" && isNew {
		if out, e := gitOut("-C", expandTilde(path), "symbolic-ref", "--short", "HEAD"); e == nil && out != "" {
			br = out
		} else {
			br = "master"
		}
	}

	mutate := func(doc map[string]any) {
		repos := ensureMap(doc, "repos")
		rec := map[string]any{}
		if m, ok := repos[name].(map[string]any); ok {
			rec = m
		}
		if path != "" {
			rec["path"] = expandTilde(path)
		}
		if br != "" {
			rec["default_branch"] = br
		}
		if forge != "" {
			rec["forge_url"] = forge
		}
		repos[name] = rec
		if setDefault {
			doc["default_repo"] = name
		} else if scalar(doc["default_repo"]) == "" {
			doc["default_repo"] = name
		}
	}

	if err := commitConfig(file, "city.schema.json", dry, mutate); err != nil {
		return err
	}
	if dry {
		return nil
	}

	// Best-effort mirror under the target city-dir (SHOULD; skip with --no-mirror).
	if !noMirror && path != "" {
		pp := expandTilde(path)
		if fi, e := os.Stat(pp); e == nil && fi.IsDir() {
			oldFile := os.Getenv("GORK_CITY_FILE")
			_ = os.Setenv("GORK_CITY_FILE", file)
			if _, e := ensureMirror(name, pp); e != nil {
				warn("mirror setup failed for %s (continuing)", name)
			}
			if oldFile == "" {
				_ = os.Unsetenv("GORK_CITY_FILE")
			} else {
				_ = os.Setenv("GORK_CITY_FILE", oldFile)
			}
		}
	}
	warn("repo '%s' configured in %s", name, file)
	return nil
}

// --- config runtime ---

func cmdConfigRuntime(args []string) error {
	var name, bin, model, cliCity, cliCityDir string
	var xargs, xenvs []string
	dry := false
	for i := 0; i < len(args); i++ {
		a := args[i]
		next := func() string {
			i++
			if i < len(args) {
				return args[i]
			}
			return ""
		}
		switch a {
		case "-h", "--help":
			printCmdHelp("config")
			return nil
		case "--bin":
			bin = next()
		case "--default-model":
			model = next()
		case "--extra-arg":
			xargs = append(xargs, next())
		case "--extra-env":
			xenvs = append(xenvs, next())
		case "--city":
			cliCity = next()
		case "--city-dir":
			cliCityDir = next()
		case "--dry-run":
			dry = true
		default:
			if len(a) > 0 && a[0] == '-' {
				return errf(exGeneric, "unknown config runtime option: %s", a)
			}
			if name == "" {
				name = a
			} else {
				return errf(exGeneric, "unexpected argument: %s", a)
			}
		}
	}
	if name == "" {
		return errf(exGeneric, "usage: gork config runtime <name> [--bin PATH] [--default-model ID] [--extra-arg ARG] [--extra-env K=V] [--city NAME | --city-dir DIR] [--dry-run]")
	}

	_, file, err := resolveConfigTarget(cliCity, cliCityDir)
	if err != nil {
		return err
	}

	mutate := func(doc map[string]any) {
		runtimes := ensureMap(doc, "runtimes")
		rec := map[string]any{}
		if m, ok := runtimes[name].(map[string]any); ok {
			rec = m
		}
		// --bin defaults to the runtime name (read-time), so write bin only when given.
		if bin != "" {
			rec["bin"] = bin
		}
		if model != "" {
			rec["default_model"] = model
		}
		if len(xargs) > 0 {
			var ea []any
			if arr, ok := rec["extra_args"].([]any); ok {
				ea = arr
			}
			for _, x := range xargs {
				ea = append(ea, x)
			}
			rec["extra_args"] = ea
		}
		if len(xenvs) > 0 {
			ee := map[string]any{}
			if m, ok := rec["extra_env"].(map[string]any); ok {
				ee = m
			}
			for _, kv := range xenvs {
				k, v := splitKV(kv)
				ee[k] = v
			}
			rec["extra_env"] = ee
		}
		runtimes[name] = rec
	}

	if err := commitConfig(file, "city.schema.json", dry, mutate); err != nil {
		return err
	}
	if !dry {
		warn("runtime '%s' configured in %s", name, file)
	}
	return nil
}

// splitKV splits "K=V" on the first '='.
func splitKV(s string) (string, string) {
	for i := 0; i < len(s); i++ {
		if s[i] == '=' {
			return s[:i], s[i+1:]
		}
	}
	return s, ""
}
