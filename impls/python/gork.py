#!/usr/bin/env python3
"""gork (python) — full single-file implementation. Config via PyYAML.

The active config is <city-dir>/city.yaml, located by a resolution chain
(SPEC §3.1, first hit wins): GORK_CITY_FILE > GORK_CITY_DIR > CWD discovery
(nearest city.yaml at/above $PWD) > <cities-file> default > XDG fallback.
The legacy GORK_CONFIG is retired.
"""
import json
import os
import re
import sys
import time
import shutil
import subprocess

import yaml

EX_OK, EX_GENERIC, EX_REFUSED, EX_NOTFOUND, EX_DRIFT = 0, 2, 3, 4, 5


class ExitError(Exception):
    def __init__(self, code, msg):
        super().__init__(msg)
        self.code = code


def warn(msg):
    print(f"gork: {msg}", file=sys.stderr)


def sh(argv, env=None, cwd=None):
    """Run argv; return (stdout, returncode). stderr discarded."""
    try:
        r = subprocess.run(argv, capture_output=True, text=True, env=env, cwd=cwd)
        return r.stdout, r.returncode
    except Exception:
        return "", -1


def json_escape(s):
    return s.replace("\\", "\\\\").replace('"', '\\"')


def expand_tilde(p):
    if not p:
        return ""
    return os.environ.get("HOME", "") + p[1:] if p.startswith("~") else p


def env_or(k, default):
    return os.environ.get(k) or default


# --- config topology (SPEC §3.1) ---
def cities_file():
    return os.environ.get("GORK_CITIES_FILE") or os.path.join(
        os.environ.get("XDG_CONFIG_HOME") or (os.environ.get("HOME", "") + "/.config"),
        "gork", "cities.yaml",
    )


def xdg_city_dir():
    return os.path.join(
        os.environ.get("XDG_DATA_HOME") or (os.environ.get("HOME", "") + "/.local/share"),
        "gork",
    )


def discover_city_dir():
    """Walk up from $PWD for the nearest dir holding city.yaml (git-.git-style)."""
    d = os.getcwd()
    while True:
        if os.path.isfile(os.path.join(d, "city.yaml")):
            return d
        if d == "/" or not d:
            return None
        d = os.path.dirname(d)


def _yaml_load(path):
    try:
        with open(path) as f:
            loaded = yaml.safe_load(f)
        return loaded if isinstance(loaded, dict) else {}
    except Exception:
        return {}


def registry_default_dir():
    cf = cities_file()
    if not os.path.isfile(cf):
        return None
    doc = _yaml_load(cf)
    d = doc.get("default")
    if not d:
        return None
    return expand_tilde(str(d))


def resolve_city_dir():
    """Resolve the active city-dir (holds city.yaml + worktrees/ + mirrors/)."""
    f = os.environ.get("GORK_CITY_FILE")
    if f:
        return os.path.dirname(f)
    d = os.environ.get("GORK_CITY_DIR")
    if d:
        return d
    d = discover_city_dir()
    if d:
        return d
    d = registry_default_dir()
    if d:
        return d
    return xdg_city_dir()


def config_file():
    """Resolve the active city.yaml path."""
    f = os.environ.get("GORK_CITY_FILE")
    if f:
        return f
    return os.path.join(resolve_city_dir(), "city.yaml")


_CFG = None
_CFG_PATH = None


def cfg_raw():
    global _CFG, _CFG_PATH
    path = config_file()
    if _CFG is not None and _CFG_PATH == path:
        return _CFG
    _CFG = _yaml_load(path)
    _CFG_PATH = path
    return _CFG


def _nav(root, keys):
    cur = root
    for k in keys:
        if not isinstance(cur, dict):
            return None
        cur = cur.get(k)
    return cur


def _scalar(v):
    if v is None:
        return ""
    if isinstance(v, bool):
        return "true" if v else "false"
    return str(v)


def cfg_get(*keys):
    return _scalar(_nav(cfg_raw(), keys))


def cfg_node(*keys):
    return _nav(cfg_raw(), keys)


def cfg_list(*keys):
    v = _nav(cfg_raw(), keys)
    return [_scalar(x) for x in v] if isinstance(v, list) else []


def cfg_env_lines(*keys):  # map -> KEY=VALUE lines
    v = _nav(cfg_raw(), keys)
    return [f"{k}={_scalar(val)}" for k, val in v.items()] if isinstance(v, dict) else []


def cfg_resolve(cli, default, *keys):
    if cli:
        return cli
    v = cfg_get(*keys)
    return v if v else default


# --- naming ---
def normalize_slug(role, slug):
    pre = role + "_"
    return slug[len(pre):] if slug.startswith(pre) else slug


def session_name(role, slug):
    return f"{role}_{slug}"


def parse_session(s):
    i = s.find("_")
    return (s, "") if i < 0 else (s[:i], s[i + 1:])


# --- tmux ---
def _socket():
    return os.environ.get("GORK_TMUX_SOCKET") or "default"


def t(*args):
    return sh(["tmux", "-L", _socket(), *args])


def city():
    return os.environ.get("GORK_CITY") or cfg_get("city")


def list_windows_raw():
    return t("list-windows", "-t", city(), "-F", "#{window_index}|#{window_name}|#{pane_pid}")[0]


def pane_window_name():
    pane = os.environ.get("TMUX_PANE")
    if not pane:
        return None
    out, rc = sh(["tmux", "display-message", "-p", "-t", pane, "#{window_name}"])
    if rc != 0:
        return None
    return out.strip() or None


def ensure_session():
    if t("has-session", "-t", city())[1] != 0:
        t("new-session", "-d", "-s", city(), "-n", "_placeholder")


def window_exists(name):
    return name in t("list-windows", "-t", city(), "-F", "#{window_name}")[0].split("\n")


def resolve_window(q):
    """Return (name, code): code 0 ok / EX_NOTFOUND none / EX_REFUSED ambiguous."""
    matches = [w for w in t("list-windows", "-t", city(), "-F", "#{window_name}")[0].split("\n") if w == q]
    if not matches:
        return None, EX_NOTFOUND
    if len(matches) > 1:
        return None, EX_REFUSED
    return matches[0], 0


def capture(target):
    return t("capture-pane", "-t", target, "-p")[0]


def paste_inject(target, text):
    t("send-keys", "-t", target, "-l", "--", text)
    time.sleep(0.05)
    t("send-keys", "-t", target, "Enter")


def kill_window(name):
    t("kill-window", "-t", name)


def new_window(name, cwd, env, argv):
    args = ["new-window", "-d", "-t", city(), "-n", name, "-c", cwd]
    for e in env:
        args += ["-e", e]
    args.append(sh_join(argv))
    full = ["tmux", "-L", _socket()] + args
    total = sum(len(a) + 1 for a in full)
    cap = int(os.environ.get("TMUX_COMMAND_MAX_BYTES") or "8192")
    if total > cap:
        raise ExitError(EX_GENERIC, f"tmux new-window command too long ({total} bytes); reduce env/args")
    if sh(full)[1] != 0:
        raise ExitError(EX_GENERIC, "tmux new-window failed")


def sh_quote(s):
    return "''" if s == "" else "'" + s.replace("'", "'\\''") + "'"


def sh_join(argv):
    return " ".join(sh_quote(a) for a in argv)


# --- git ---
def mirror_path(repo):
    return f"{resolve_city_dir()}/mirrors/{repo}"


def ensure_mirror(repo, main):
    m = mirror_path(repo)
    if os.path.exists(m):
        return m
    os.makedirs(os.path.dirname(m), exist_ok=True)
    if sh(["git", "clone", "-q", "--reference", main, main, m])[1] != 0:
        raise ExitError(EX_GENERIC, f"mirror clone failed for {repo} from {main}")
    return m


def ff_check(m, branch):
    if sh(["git", "-C", m, "fetch", "-q", "origin"])[1] != 0 or not branch:
        return
    if sh(["git", "-C", m, "merge-base", "--is-ancestor", branch, f"origin/{branch}"])[1] != 0:
        warn(f"mirror {branch} is not fast-forwardable to origin/{branch} (continuing)")


def worktree_add_detached(m, wt, ref):
    sha = sh(["git", "-C", m, "rev-parse", "--verify", f"{ref}^{{commit}}"])[0].strip()
    if not sha:
        sha = sh(["git", "-C", m, "rev-parse", "--verify", f"origin/{ref}^{{commit}}"])[0].strip()
    if not sha:
        raise ExitError(EX_GENERIC, f"cannot resolve ref: {ref}")
    os.makedirs(os.path.dirname(wt), exist_ok=True)
    if sh(["git", "-C", m, "worktree", "add", "-q", "--detach", wt, sha])[1] != 0:
        raise ExitError(EX_GENERIC, f"git worktree add failed: {wt}")
    got = sh(["git", "-C", wt, "rev-parse", "HEAD"])[0].strip()
    if got != sha:
        raise ExitError(EX_DRIFT, f"worktree HEAD drift: want {sha} got {got}")


def worktree_remove(m, force, wt):
    a = ["git", "-C", m, "worktree", "remove"]
    if force:
        a.append("--force")
    a.append(wt)
    sh(a)
    sh(["git", "-C", m, "worktree", "prune"])


def is_dirty(wt):
    out = sh(["git", "-C", wt, "status", "--porcelain"])[0]
    for line in out.split("\n"):
        if not line.strip():
            continue
        if re.search(r"\.gorkorch(/|$)", line) or line.endswith(".stub-env"):
            continue
        return True
    return False


# --- ${var} interpolation (SPEC §2.1) ---
def ctx_lookup(ctx, k):
    if k in ctx:
        return ctx[k]
    if k in os.environ:
        return os.environ[k]
    return None


def interp(s, ctx):
    """Interpolate ${var}; $$ -> $, $${ -> ${; unknown var aborts (exit 2)."""
    out = []
    i = 0
    n = len(s)
    while i < n:
        ch = s[i]
        if ch == "$":
            nx = s[i + 1] if i + 1 < n else ""
            if nx == "$":
                out.append("$")
                i += 2
                continue
            if nx == "{":
                rest = s[i + 2:]
                if "}" not in rest:
                    raise ExitError(EX_GENERIC, f"unterminated ${{ in: {s}")
                name = rest[:rest.index("}")]
                val = ctx_lookup(ctx, name)
                if val is None:
                    raise ExitError(EX_GENERIC, f"unknown ${{{name}}} in: {s}")
                out.append(val)
                i += 3 + len(name)
                continue
            out.append("$")
            i += 1
            continue
        out.append(ch)
        i += 1
    return "".join(out)


# --- effective runtime (runtime record ⊕ role runtime_overrides; SPEC §2.1) ---
def compute_effective_runtime(runtime, role):
    """scalars/lists replace, maps (extra_env) shallow-merge."""
    base = cfg_node("runtimes", runtime)
    base = dict(base) if isinstance(base, dict) else {}
    ov = cfg_node("roles", role, "runtime_overrides")
    ov = ov if isinstance(ov, dict) else {}
    eff = dict(base)
    for k, v in ov.items():
        if isinstance(v, dict) and isinstance(eff.get(k), dict):
            merged = dict(eff[k])
            merged.update(v)
            eff[k] = merged
        else:
            eff[k] = v
    return eff


def rt_get(eff, key):
    return _scalar(eff.get(key))


def rt_list(eff, key):
    v = eff.get(key)
    return [_scalar(x) for x in v] if isinstance(v, list) else []


def rt_env_lines(eff):
    v = eff.get("extra_env")
    return [(k, _scalar(val)) for k, val in v.items()] if isinstance(v, dict) else []


def runtime_known(name):
    if name in ("claude-code", "cursor", "opencode"):
        return True
    return bool(cfg_get("runtimes", name, "bin"))


# --- hooks (SPEC §2.1) ---
def hook_display(eff, key, ctx):
    """One-line display of a hook (script + interpolated args) for --dry-run."""
    h = eff.get(key)
    if isinstance(h, str):
        return h
    if isinstance(h, dict):
        script = _scalar(h.get("script"))
        out = script
        for a in (h.get("args") or []):
            out += " " + interp(_scalar(a), ctx)
        return out
    return ""


def run_hook(eff, key, cwd, ctx, identity_env):
    """Run a per-runtime hook. Returns the hook's returncode (0 if no hook)."""
    h = eff.get(key)
    env = dict(os.environ)
    env.update(identity_env)
    if isinstance(h, str):
        if not h:
            return 0
        r = subprocess.run(["bash", "-c", h], env=env, cwd=(cwd if os.path.isdir(cwd) else "/"),
                           capture_output=True)
        return r.returncode
    if isinstance(h, dict):
        script = _scalar(h.get("script"))
        if not script:
            return 0
        script = expand_tilde(script)
        hargs = [interp(_scalar(a), ctx) for a in (h.get("args") or [])]
        r = subprocess.run([script] + hargs, env=env, cwd=(cwd if os.path.isdir(cwd) else "/"),
                           capture_output=True)
        return r.returncode
    return 0


# --- prompt composition (SPEC §3.2) ---
def file_exists(p):
    return os.path.isfile(p)


def _layer_file_entry(name):
    """Find a .layer_files array entry by name; returns {path, relative_to} or None."""
    lf = cfg_node("layer_files")
    if isinstance(lf, list):
        for e in lf:
            if isinstance(e, dict) and e.get("name") == name:
                return e
    return None


def layer_path(name, role, roles_dir, worktree):
    """Resolve a layer name to a single file path (which may not exist)."""
    e = _layer_file_entry(name)
    if e is not None and e.get("path"):
        p = _scalar(e.get("path"))
        if p.startswith("/") or p.startswith("~"):
            return expand_tilde(p)
        rel = _scalar(e.get("relative_to"))
        if rel == "worktree":
            base = worktree
        elif rel == "city_dir":
            base = resolve_city_dir()
        elif rel == "role_dir":
            base = f"{roles_dir}/{role}"
        elif rel == "home":
            base = os.environ.get("HOME", "")
        else:  # cwd (and schema-guarded default)
            base = os.getcwd()
        return f"{base}/{p}"
    if name == "role":
        return f"{roles_dir}/{role}/agents.md"
    if name == "repo":
        return f"{worktree}/AGENTS.md"
    if name == "user":
        cfgdir = os.environ.get("XDG_CONFIG_HOME") or (os.environ.get("HOME", "") + "/.config")
        return f"{cfgdir}/gork/user.agents.md"
    if name == "city":
        return f"{resolve_city_dir()}/city.agents.md"
    return ""  # custom layer with no entry -> skipped


def _layers_for(role):
    """Per-role .roles.<role>.layers overrides global .layers (include/exclude)."""
    return cfg_list("roles", role, "layers") or cfg_list("layers")


def compose_plan(role, roles_dir, worktree):
    out = []
    for name in _layers_for(role):
        if not name:
            continue
        p = layer_path(name, role, roles_dir, worktree)
        if p and file_exists(p):
            out.append(f"    {name}|{p}|yes")
        else:
            out.append(f"    {name}|{p or '<none>'}|no")
    return out


def compose_string(role, roles_dir, worktree):
    parts = []
    for name in _layers_for(role):
        if not name:
            continue
        p = layer_path(name, role, roles_dir, worktree)
        if not p or not file_exists(p):
            continue
        with open(p) as f:
            parts.append(f.read())
    return "\n".join(parts)


def compose_prompt(role, roles_dir, worktree, out):
    os.makedirs(os.path.dirname(out), exist_ok=True)
    with open(out, "w") as f:
        f.write(compose_string(role, roles_dir, worktree))


# --- classify (SPEC §2.7) ---
def pane_state(session, runtime):
    runtime = runtime or cfg_get("default_runtime")
    cap = capture(session)
    if not cap.strip():
        return "idle"
    for p in cfg_list("runtimes", runtime, "background_patterns"):
        if p and p in cap:
            return "running"
    for p in cfg_list("runtimes", runtime, "idle_patterns"):
        if p and p in cap:
            return "idle"
    for p in cfg_list("runtimes", runtime, "midturn_patterns"):
        if p and p in cap:
            return "running"
    return "idle"


# --- runtime adapters ---
class Cc:
    def prompt_path(self, wt, eff):
        return f"{wt}/.gorkorch/.spawn/system-prompt.md"

    def write_prompt(self, role, roles_dir, wt, path, eff):
        compose_prompt(role, roles_dir, wt, path)

    def build_argv(self, session, prompt, model, eff):
        binp = rt_get(eff, "bin") or "claude"
        a = [binp, "--dangerously-skip-permissions", "--disallowedTools", "AskUserQuestion"]
        settings = rt_get(eff, "settings")
        if settings:
            a += ["--settings", expand_tilde(settings)]
        a += ["--name", session, "--append-system-prompt-file", prompt]
        if model:
            a += ["--model", model]
        return a

    def env(self, wt, eff):
        return ["CLAUDE_CODE_ENABLE_PROMPT_SUGGESTION=false"]

    def post_spawn(self, session, wt, eff):
        timeout = int(os.environ.get("GORK_AUTOACCEPT_TIMEOUT") or "15")
        for _ in range(timeout * 5):
            cap = capture(session)
            if "bypass permissions" in cap or "Bypass Permissions" in cap or "Do you want to proceed" in cap:
                t("send-keys", "-t", session, "2", "Enter")
                return
            time.sleep(0.2)
        warn(f"claude bypass-permissions dialog not seen within {timeout}s (continuing)")

    def wait_input_ready(self, session, eff):
        pass


class Cursor:
    def prompt_path(self, wt, eff):
        return f"{wt}/.cursor/rules/role.md"

    def write_prompt(self, role, roles_dir, wt, path, eff):
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "w") as f:
            f.write("---\nalwaysApply: true\n---\n\n" + compose_string(role, roles_dir, wt))

    def build_argv(self, session, prompt, model, eff):
        binp = rt_get(eff, "bin") or "cursor-agent"
        a = [binp]
        if model:
            a += ["--model", model]
        return a

    def env(self, wt, eff):
        return []

    def post_spawn(self, session, wt, eff):
        root = env_or("GORK_CURSOR_ROOT", os.environ.get("HOME", "") + "/.cursor")
        san = wt.replace("/", "_").replace(" ", "_")
        try:
            os.makedirs(f"{root}/projects/{san}", exist_ok=True)
            open(f"{root}/projects/{san}/.workspace-trusted", "w").close()
        except Exception:
            pass

    def wait_input_ready(self, session, eff):
        pats = rt_list(eff, "input_ready_patterns")
        if not pats:
            return
        timeout = int(os.environ.get("GORK_INPUT_WAIT_TIMEOUT") or "45")
        for _ in range(timeout * 5):
            cap = capture(session)
            if any(p and p in cap for p in pats):
                return
            time.sleep(0.2)


class Opencode:
    def prompt_path(self, wt, eff):
        role = os.path.basename(wt).split("_", 1)[0]
        return f"{wt}/.opencode/agents/{role}.md"

    def write_prompt(self, role, roles_dir, wt, path, eff):
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "w") as f:
            f.write(compose_string(role, roles_dir, wt))
        with open(f"{wt}/opencode.json", "w") as f:
            f.write('{\n  "permission": { "question": "deny" },\n  "external_directory": []\n}\n')

    def build_argv(self, session, prompt, model, eff):
        binp = rt_get(eff, "bin") or "opencode"
        role = session.split("_", 1)[0]
        a = [binp, "--agent", role]
        if model:
            a += ["--model", model]
        return a

    def env(self, wt, eff):
        return []

    def post_spawn(self, session, wt, eff):
        pass

    def wait_input_ready(self, session, eff):
        pass


class Generic:
    """A runtime defined entirely in config (.runtimes.<name>.{bin,args,prompt_file})."""

    def __init__(self, name):
        self.name = name

    def prompt_path(self, wt, eff):
        pf = rt_get(eff, "prompt_file") or ".gorkorch/.spawn/system-prompt.md"
        return f"{wt}/{pf}"

    def write_prompt(self, role, roles_dir, wt, path, eff):
        compose_prompt(role, roles_dir, wt, path)

    def build_argv(self, session, prompt, model, eff):
        binp = rt_get(eff, "bin") or self.name
        a = [binp]
        a += [x for x in rt_list(eff, "args") if x]
        if model:
            a += ["--model", model]
        return a

    def env(self, wt, eff):
        return []

    def post_spawn(self, session, wt, eff):
        pass

    def wait_input_ready(self, session, eff):
        pass


def adapter_for(name):
    a = {"claude-code": Cc, "cursor": Cursor, "opencode": Opencode}.get(name)
    if a is not None:
        return a()
    if cfg_get("runtimes", name, "bin"):
        return Generic(name)
    raise ExitError(EX_GENERIC, f"unknown runtime: {name}")


# --- config dir locations (frozen vs source) ---
def bundled_config_dir():
    """The config/ dir shipped with the impl (frozen _MEIPASS or beside gork.py)."""
    if getattr(sys, "frozen", False):
        base = getattr(sys, "_MEIPASS", os.path.dirname(sys.executable))
        return os.path.join(base, "config")
    # realpath: when invoked via a PATH symlink, resolve to the real gork.py so
    # config/ is found beside the script, not beside the symlink.
    return os.path.join(os.path.dirname(os.path.realpath(__file__)), "config")


def schema_file(basename):
    return os.path.join(bundled_config_dir(), "schema", basename)


# --- commands ---
def _parse_output(args):
    output = "table"
    i = 0
    while i < len(args):
        if args[i] == "--output" and i + 1 < len(args):
            output = args[i + 1]
            i += 1
        elif args[i].startswith("--output="):
            output = args[i][len("--output="):]
        i += 1
    return output


def cmd_whoami(args):
    output = _parse_output(args)
    ar, asl = os.environ.get("AGENT_ROLE"), os.environ.get("AGENT_SLUG")
    if ar and asl:
        role, slug = ar, asl
        session = os.environ.get("AGENT_SESSION") or session_name(role, slug)
        cty = os.environ.get("AGENT_CITY") or os.environ.get("GORK_CITY") or ""
    else:
        w = pane_window_name()
        if not w or "_" not in w:
            raise ExitError(EX_NOTFOUND, "not inside a managed agent window")
        role, slug = parse_session(w)
        session, cty = w, city()
    if output == "json":
        print(f'{{"role":"{json_escape(role)}","slug":"{json_escape(slug)}",'
              f'"session":"{json_escape(session)}","city":"{json_escape(cty)}"}}')
    else:
        print(f"role={role} slug={slug} session={session} city={cty}")


def cmd_list(args):
    output = _parse_output(args)
    sess = city()
    rows = list_windows_raw().split("\n")
    if output == "json":
        items = []
        for line in rows:
            if not line.strip():
                continue
            f = line.split("|", 2)
            if len(f) < 3 or f[1] == "_placeholder":
                continue
            items.append(f'{{"index":{f[0]},"name":"{json_escape(f[1])}","pid":{f[2]}}}')
        print(f'{{"session":"{json_escape(sess)}","windows":[{",".join(items)}]}}')
    else:
        print(f"session: {sess}")
        for line in rows:
            if not line.strip():
                continue
            f = line.split("|", 2)
            if len(f) < 3 or f[1] == "_placeholder":
                continue
            print("  %-3s %-24s (pid %s)" % (f[0], f[1], f[2]))


def cmd_spawn(args):
    if len(args) < 2 or args[0].startswith("-") or args[1].startswith("-"):
        raise ExitError(EX_GENERIC, "usage: gork spawn <role> <slug>")
    role, slug_in = args[0], args[1]
    if "_" in role:
        raise ExitError(EX_GENERIC, f"role name must not contain '_': {role}")

    cli = {"repo": "", "branch": "", "first": "", "roles_dir": "", "runtime": "", "model": ""}
    dry = reuse = switch_w = False
    cli_envs = []
    i = 2
    while i < len(args):
        a = args[i]

        def nxt():
            nonlocal i
            i += 1
            return args[i] if i < len(args) else ""
        if a == "--repo":
            cli["repo"] = nxt()
        elif a == "--branch":
            cli["branch"] = nxt()
        elif a == "--first-action":
            cli["first"] = nxt()
        elif a == "--roles-dir":
            cli["roles_dir"] = nxt()
        elif a == "--runtime":
            cli["runtime"] = nxt()
        elif a == "--model":
            cli["model"] = nxt()
        elif a == "--input-wait-timeout":
            nxt()
        elif a == "--env":
            cli_envs.append(nxt())
        elif a == "--switch":
            switch_w = True
        elif a == "--dry-run":
            dry = True
        elif a == "--reuse-worktree":
            reuse = True
        else:
            raise ExitError(EX_GENERIC, f"unknown spawn option: {a}")
        i += 1

    slug = normalize_slug(role, slug_in)
    session = session_name(role, slug)

    # Resolve deployment values (cli > config > default).
    repo = cfg_resolve(cli["repo"], "", "default_repo")
    if not repo:
        raise ExitError(EX_GENERIC, "no repo: pass --repo or set .default_repo")
    main = expand_tilde(cfg_get("repos", repo, "path"))
    if not main:
        raise ExitError(EX_GENERIC, f"repo path unknown for: {repo}")
    branch = cfg_resolve(cli["branch"], "master", "repos", repo, "default_branch")
    forge_url = cfg_get("repos", repo, "forge_url")
    runtime = cfg_resolve(cli["runtime"], "", "roles", role, "runtime") or cfg_get("default_runtime")
    if not runtime:
        runtime = cfg_get("fallback_runtime")

    # Model: --model (bare id, OR a <runtime>:<model> tuple that reselects the
    # runtime) > role runtime_overrides.default_model > runtime default_model.
    model_explicit = ""
    cm = cli["model"]
    if ":" in cm:
        mrt = cm.split(":", 1)[0]
        if not runtime_known(mrt):
            raise ExitError(EX_GENERIC, f"unknown runtime in --model: {mrt}")
        runtime = mrt
        model_explicit = cm.split(":", 1)[1]
    elif cm:
        model_explicit = cm

    if not runtime_known(runtime):
        raise ExitError(EX_GENERIC, f"unknown runtime: {runtime}")

    rt = adapter_for(runtime)

    city_dir = resolve_city_dir()
    worktree = f"{city_dir}/worktrees/{session}"
    roles_dir = cli["roles_dir"] or f"{city_dir}/roles"
    mirror = mirror_path(repo)

    eff = compute_effective_runtime(runtime, role)
    model = model_explicit or rt_get(eff, "default_model")

    first_turn = cli["first"] or cfg_get("roles", role, "first_turn") or "Follow your role prompt."

    prompt_path = rt.prompt_path(worktree, eff)

    # Interpolation context for extra_args / extra_env / hook args (SPEC §2.1).
    ctx = {
        "role": role, "slug": slug, "session": session, "city": env_or("GORK_CITY", ""),
        "city_dir": city_dir, "repo": repo, "repo_path": main, "branch": branch,
        "runtime": runtime, "model": model, "worktree": worktree, "mirror": mirror,
        "forge_url": forge_url, "first_action": first_turn, "roles_dir": roles_dir,
    }

    identity_env = {
        "AGENT_ROLE": role, "AGENT_SLUG": slug, "AGENT_SESSION": session,
        "AGENT_CITY": env_or("GORK_CITY", ""),
    }

    # --- collision checks (no session side effects, so --dry-run stays clean) ---
    if window_exists(session):
        raise ExitError(EX_GENERIC, f"tmux window already exists: {session}")
    if os.path.isdir(worktree) and not reuse:
        raise ExitError(EX_GENERIC, f"worktree exists (use --reuse-worktree): {worktree}")

    # --- dry-run: print the plan, touch nothing ---
    if dry:
        print(f"plan: spawn {role} {slug}")
        print(f"  session:    {session}")
        print(f"  repo:       {repo} ({main})")
        print(f"  branch:     {branch}")
        print(f"  worktree:   {worktree}")
        print(f"  runtime:    {runtime}")
        print(f"  model:      {model or '(default)'}")
        print(f"  first turn: {first_turn}")
        print(f"  env:        AGENT_ROLE={role} AGENT_SLUG={slug} "
              f"AGENT_SESSION={session} AGENT_CITY={env_or('GORK_CITY', '')}")
        hs = hook_display(eff, "pre_spawn_hook", ctx)
        if hs:
            print(f"  pre-spawn:  {hs}")
        hr = hook_display(eff, "pre_runtime_hook", ctx)
        if hr:
            print(f"  pre-runtime: {hr}")
        mc = cfg_get("mem_cap")
        if mc:
            print(f"  mem cap:    {mc} (systemd-run)")
        print(f"  prompt ({prompt_path}):")
        print("  prompt layers:")
        for line in compose_plan(role, roles_dir, worktree):
            print(line)
        return

    # --- pre-spawn hook: runs before any side effects; abort -> exit 4 ---
    if run_hook(eff, "pre_spawn_hook", city_dir, ctx, identity_env) != 0:
        raise ExitError(4, "pre-spawn hook aborted")

    # --- create worktree (or reuse) ---
    ensure_mirror(repo, main)
    ff_check(mirror, branch)
    if reuse:
        if not os.path.isdir(worktree):
            raise ExitError(EX_GENERIC, f"no worktree to reuse: {worktree}")
    else:
        try:
            worktree_add_detached(mirror, worktree, branch)
        except ExitError:
            shutil.rmtree(worktree, ignore_errors=True)
            raise

    # --- pre-runtime hook: after worktree add, BEFORE compose; abort removes wt ---
    if run_hook(eff, "pre_runtime_hook", worktree, ctx, identity_env) != 0:
        worktree_remove(mirror, True, worktree)
        raise ExitError(4, "pre-runtime hook aborted")

    # --- compose prompt (runtime decides file format/location) ---
    rt.write_prompt(role, roles_dir, worktree, prompt_path, eff)

    # --- build window: identity env + adapter env + config env, then runtime argv ---
    ensure_session()
    env = [f"{k}={v}" for k, v in identity_env.items()]
    env += rt.env(worktree, eff)
    # Env precedence: city .env < role .env < runtime extra_env < --env.
    env += cfg_env_lines("env")
    env += cfg_env_lines("roles", role, "env")
    for k, v in rt_env_lines(eff):
        env.append(f"{k}={interp(v, ctx)}")
    env += [e for e in cli_envs if e]

    argv = rt.build_argv(session, prompt_path, model, eff)
    # Effective extra_args, ${var}-interpolated, appended to every runtime's argv.
    argv += [interp(x, ctx) for x in rt_list(eff, "extra_args") if x]

    memcap = cfg_get("mem_cap")
    if memcap and shutil.which("systemd-run"):
        argv = ["systemd-run", "--user", "--scope", "-p", f"MemoryMax={memcap}", "--"] + argv

    try:
        new_window(session, worktree, env, argv)
    except ExitError:
        worktree_remove(mirror, False, worktree)
        raise

    if cfg_get("reap_placeholder") == "true":
        kill_window("_placeholder")

    rt.post_spawn(session, worktree, eff)
    rt.wait_input_ready(session, eff)
    paste_inject(session, first_turn)
    if switch_w:
        t("select-window", "-t", session)


def cmd_send(args):
    force = False
    pos = []
    i = 0
    while i < len(args):
        a = args[i]
        if a == "--force-mid-turn":
            force = True
        elif a == "--":
            pos += args[i + 1:]
            break
        elif a.startswith("-"):
            raise ExitError(EX_GENERIC, f"unknown send option: {a}")
        else:
            pos.append(a)
        i += 1
    if len(pos) < 2 or not pos[0] or not pos[1]:
        raise ExitError(EX_GENERIC, "usage: gork send <session> <text>")
    session, text = pos[0], pos[1]
    win, code = resolve_window(session)
    if code != 0:
        raise ExitError(EX_NOTFOUND, f"session not found or ambiguous: {session}")
    role = parse_session(win)[0]
    runtime = cfg_get("roles", role, "runtime") or cfg_get("default_runtime")
    if not force and pane_state(win, runtime) == "running":
        snip = " ".join(capture(win).split("\n")).strip()[-80:]
        raise ExitError(EX_REFUSED, f"refused: {win} is mid-turn ({snip}); use --force-mid-turn")
    paste_inject(win, text)


def cmd_close(args):
    target = args[0] if args else ""
    if target:
        win, code = resolve_window(target)
        if code == EX_NOTFOUND:
            raise ExitError(EX_NOTFOUND, f"session not found: {target}")
        if code != 0:
            raise ExitError(EX_REFUSED, f"ambiguous target: {target}")
    else:
        win = pane_window_name()
        if not win or "_" not in win:
            raise ExitError(EX_REFUSED, "cannot self-resolve calling window ($TMUX_PANE)")
    role = parse_session(win)[0]
    keep = cfg_get("roles", role, "keep_worktree")
    city_dir = resolve_city_dir()
    worktree = f"{city_dir}/worktrees/{win}"
    mirror = mirror_path(cfg_get("default_repo"))
    # chdir out so a self-close isn't standing inside the worktree being removed.
    try:
        os.chdir(city_dir if os.path.isdir(city_dir) else "/")
    except Exception:
        os.chdir("/")
    if keep != "true":
        worktree_remove(mirror, True, worktree)
    kill_window(win)


def cmd_kill(args):
    force = all_stopped = False
    cli_repo = target = ""
    i = 0
    while i < len(args):
        a = args[i]
        if a == "--force":
            force = True
        elif a == "--all-stopped":
            all_stopped = True
        elif a == "--repo":
            if i + 1 < len(args):
                i += 1
                cli_repo = args[i]
        elif a.startswith("-"):
            raise ExitError(EX_GENERIC, f"unknown kill option: {a}")
        else:
            target = a
        i += 1
    repo = cfg_resolve(cli_repo, "", "default_repo")
    mirror = mirror_path(repo)
    city_dir = resolve_city_dir()
    if all_stopped:
        out = t("list-windows", "-t", city(), "-F", "#{window_name}|#{pane_dead}")[0]
        for line in out.split("\n"):
            if not line.strip():
                continue
            f = line.split("|", 1)
            if len(f) < 2 or f[0] == "_placeholder" or f[1] != "1":
                continue
            worktree_remove(mirror, True, f"{city_dir}/worktrees/{f[0]}")
            kill_window(f[0])
        return
    if not target:
        raise ExitError(EX_GENERIC, "usage: gork kill <session> | --all-stopped")
    win, code = resolve_window(target)
    if code == EX_NOTFOUND:
        raise ExitError(EX_NOTFOUND, f"session not found: {target}")
    if code != 0:
        raise ExitError(EX_GENERIC, f"ambiguous target: {target}")
    wt = f"{city_dir}/worktrees/{win}"
    if not force and is_dirty(wt):
        raise ExitError(EX_REFUSED, f"refused: {win} worktree has uncommitted work; use --force")
    worktree_remove(mirror, True, wt)
    kill_window(win)


def cmd_watch(args):
    interval, threshold, reap, win = 5.0, 3, False, ""
    i = 0
    while i < len(args):
        a = args[i]
        if a == "--interval" and i + 1 < len(args):
            i += 1
            interval = float(args[i])
        elif a == "--idle-threshold" and i + 1 < len(args):
            i += 1
            threshold = int(args[i])
        elif a == "--reap":
            reap = True
        elif a.startswith("-"):
            raise ExitError(EX_GENERIC, f"unknown watch option: {a}")
        else:
            win = a
        i += 1
    if not win:
        raise ExitError(EX_GENERIC, "usage: gork watch <window>")
    if not window_exists(win):
        raise ExitError(EX_NOTFOUND, f"window not found at first poll: {win}")
    role = parse_session(win)[0]
    runtime = cfg_get("roles", role, "runtime") or cfg_get("default_runtime")
    idle = 0
    while True:
        if not window_exists(win):
            return
        idle = idle + 1 if pane_state(win, runtime) == "idle" else 0
        if reap and idle >= threshold:
            cmd_close([win])
            return
        time.sleep(interval)


def _pct(s, prefix):
    m = re.search(prefix + r"[^%]*?(\d+)%", s)
    return int(m.group(1)) if m else None


def cmd_usage(args):
    timeout = 10
    i = 0
    while i < len(args):
        if args[i] == "--timeout" and i + 1 < len(args):
            i += 1
            timeout = int(args[i])
        i += 1
    binp = cfg_get("runtimes", "claude-code", "bin") or "claude"
    ensure_session()
    w = f"_usage_probe_{os.getpid()}"
    if t("new-window", "-d", "-t", city(), "-n", w, f"{binp} usage")[1] != 0:
        raise ExitError(EX_REFUSED, "couldn't launch claude for /usage probe")
    cap = ""
    for _ in range(timeout * 5):
        cap = capture(w)
        if "5-hour" in cap or "5h" in cap:
            break
        time.sleep(0.2)
    cap = capture(w)
    kill_window(w)
    if not cap.strip():
        raise ExitError(EX_REFUSED, "couldn't reach Claude (no /usage output)")
    five = _pct(cap, r"5-?h(?:our)?")
    week = _pct(cap, r"[Ww]eek(?:ly)?")
    if five is None or week is None:
        raise ExitError(EX_GENERIC, "/usage format not recognized")
    print(f'{{"five_hour_remaining_pct":{five},"weekly_remaining_pct":{week}}}')


# ===== config command (SPEC §2.9) =====
def _copy_if_absent(src, dst):
    if os.path.exists(dst) or not os.path.exists(src):
        return
    os.makedirs(os.path.dirname(dst), exist_ok=True)
    shutil.copy(src, dst)


def _copy_tree_if_absent(src, dst):
    if not os.path.isdir(src):
        return
    for name in os.listdir(src):
        s, d = os.path.join(src, name), os.path.join(dst, name)
        if os.path.isdir(s):
            os.makedirs(d, exist_ok=True)
            _copy_tree_if_absent(s, d)
        elif not os.path.exists(d):
            _copy_if_absent(s, d)


def deploy_examples(city_dir):
    """Deploy the bundled example configs + role set into a city-dir (idempotent)."""
    cfg_dir = bundled_config_dir()
    if os.path.isfile(f"{cfg_dir}/city.example.yaml"):
        _copy_if_absent(f"{cfg_dir}/city.example.yaml", f"{city_dir}/city.example.yaml")
        _copy_if_absent(f"{cfg_dir}/cities.example.yaml", f"{city_dir}/cities.example.yaml")
        _copy_tree_if_absent(f"{cfg_dir}/roles", f"{city_dir}/roles")
    else:
        warn("no example config to deploy (no config/ beside gork.py)")


def abspath(p):
    p = expand_tilde(p)
    return p if p.startswith("/") else os.path.join(os.getcwd(), p)


def validate_config(doc, schema_basename):
    """Validate a parsed config dict against the embedded draft-07 schema.

    Gated: when jsonschema is unavailable, WARN and return True (skip). On a
    schema error, prints the first errors and returns False.
    """
    schema_path = schema_file(schema_basename)
    if not os.path.isfile(schema_path):
        warn("schema not found; skipping schema validation")
        return True
    try:
        import jsonschema
        from jsonschema import Draft7Validator
    except Exception:
        warn("python jsonschema not installed; skipping schema validation")
        return True
    with open(schema_path) as f:
        schema = json.load(f)
    errs = sorted(Draft7Validator(schema).iter_errors(doc), key=lambda e: list(e.path))
    if errs:
        for e in errs[:5]:
            loc = "/".join(map(str, e.path)) or "(root)"
            warn(f"config: schema: {loc}: {e.message}")
        return False
    return True


def commit_config(target, mutate, schema_basename, dry):
    """Create-or-merge: load existing (or {}), apply mutate(doc), validate, then
    .bak + write. dry=1 prints the merged result and writes nothing."""
    if os.path.isfile(target):
        doc = _yaml_load(target)
    else:
        doc = {}
    mutate(doc)
    if not validate_config(doc, schema_basename):
        raise ExitError(EX_GENERIC, "config: merged config is schema-invalid (not written)")
    rendered = yaml.safe_dump(doc, default_flow_style=False, sort_keys=False)
    if dry:
        print(f"# merged {target} (--dry-run, not written):")
        sys.stdout.write(rendered)
        return
    os.makedirs(os.path.dirname(target) or ".", exist_ok=True)
    if os.path.isfile(target):
        shutil.copy(target, target + ".bak")
    with open(target, "w") as f:
        f.write(rendered)


def registry_add(dir_path, dry):
    """Append a city-dir to <cities-file> .cities (idempotent); set .default if unset."""
    def mutate(doc):
        cities = doc.get("cities")
        if not isinstance(cities, list):
            cities = []
        if dir_path not in cities:
            cities = cities + [dir_path]
        doc["cities"] = cities
        if not doc.get("default"):
            doc["default"] = dir_path
    commit_config(cities_file(), mutate, "cities.schema.json", dry)


def registered_count():
    cf = cities_file()
    if not os.path.isfile(cf):
        return 0
    doc = _yaml_load(cf)
    c = doc.get("cities")
    return len(c) if isinstance(c, list) else 0


def city_dir_by_name(name):
    """Map a city name to its registered city-dir by matching .city in each city.yaml."""
    cf = cities_file()
    if not os.path.isfile(cf):
        raise ExitError(EX_REFUSED, f"no city registry; cannot resolve --city {name}")
    doc = _yaml_load(cf)
    match = None
    for d in (doc.get("cities") or []):
        dd = expand_tilde(str(d))
        c = _yaml_load(os.path.join(dd, "city.yaml")).get("city")
        if c == name:
            match = dd
    if not match:
        raise ExitError(EX_REFUSED, f"no registered city named: {name}")
    return match


def resolve_config_target(cname, cdir):
    """Resolve target city for `config repo`/`config runtime` -> (TARGET_DIR, TARGET_FILE).

    Refuses (exit 3) when 2+ cities are registered and none is pinned by
    --city/--city-dir, env, or CWD discovery.
    """
    if cdir:
        td = abspath(cdir)
        return td, os.path.join(td, "city.yaml")
    if cname:
        td = city_dir_by_name(cname)
        return td, os.path.join(td, "city.yaml")
    f = os.environ.get("GORK_CITY_FILE")
    if f:
        return os.path.dirname(f), f
    d = os.environ.get("GORK_CITY_DIR")
    if d:
        return d, os.path.join(d, "city.yaml")
    d = discover_city_dir()
    if d:
        return d, os.path.join(d, "city.yaml")
    n = registered_count()
    if n >= 2:
        raise ExitError(EX_REFUSED,
                        f"ambiguous target city ({n} registered, none pinned); pass "
                        "--city/--city-dir or set GORK_CITY_DIR/GORK_CITY_FILE")
    if n == 1:
        doc = _yaml_load(cities_file())
        td = expand_tilde(str(doc["cities"][0]))
        return td, os.path.join(td, "city.yaml")
    td = xdg_city_dir()
    return td, os.path.join(td, "city.yaml")


def cmd_config_city(args):
    name = ""
    cli_city_dir = ""
    default_runtime = ""
    no_examples = no_register = force = dry = False
    i = 0
    while i < len(args):
        a = args[i]
        if a in ("-h", "--help"):
            sys.stdout.write(CMD_HELP["config"])
            return
        elif a == "--city-dir" and i + 1 < len(args):
            i += 1
            cli_city_dir = args[i]
        elif a == "--default-runtime" and i + 1 < len(args):
            i += 1
            default_runtime = args[i]
        elif a == "--no-examples":
            no_examples = True
        elif a == "--no-register":
            no_register = True
        elif a == "--force":
            force = True
        elif a == "--dry-run":
            dry = True
        elif a.startswith("-"):
            raise ExitError(EX_GENERIC, f"unknown config city option: {a}")
        else:
            if not name:
                name = a
            else:
                raise ExitError(EX_GENERIC, f"unexpected argument: {a}")
        i += 1
    if not name:
        raise ExitError(EX_GENERIC, "usage: gork config city <name> [--city-dir DIR] "
                        "[--default-runtime NAME] [--no-examples] [--no-register] "
                        "[--force] [--dry-run]")

    city_dir = abspath(cli_city_dir or f"{xdg_city_dir()}/{name}")
    file = os.path.join(city_dir, "city.yaml")

    # Clobber guard: renaming an already-set, differing .city needs --force.
    if os.path.isfile(file):
        cur = _yaml_load(file).get("city")
        if cur and cur != name and not force:
            raise ExitError(EX_REFUSED,
                            f"{file} already names city '{cur}'; use --force to rename to '{name}'")

    def mutate(doc):
        doc["city"] = name
        if default_runtime:
            doc["default_runtime"] = default_runtime

    if dry:
        commit_config(file, mutate, "city.schema.json", True)
        return

    for d in ("mirrors", "worktrees", "roles"):
        os.makedirs(os.path.join(city_dir, d), exist_ok=True)
    if not no_examples:
        deploy_examples(city_dir)
    commit_config(file, mutate, "city.schema.json", False)
    if not no_register:
        registry_add(city_dir, False)
    warn(f"city '{name}' configured at {city_dir}" + (" (unregistered)" if no_register else ""))


def cmd_config_repo(args):
    name = path = branch = forge = cli_city = cli_city_dir = ""
    set_default = no_mirror = dry = False
    i = 0
    while i < len(args):
        a = args[i]
        if a in ("-h", "--help"):
            sys.stdout.write(CMD_HELP["config"])
            return
        elif a == "--path" and i + 1 < len(args):
            i += 1
            path = args[i]
        elif a == "--branch" and i + 1 < len(args):
            i += 1
            branch = args[i]
        elif a == "--forge-url" and i + 1 < len(args):
            i += 1
            forge = args[i]
        elif a == "--default":
            set_default = True
        elif a == "--no-mirror":
            no_mirror = True
        elif a == "--city" and i + 1 < len(args):
            i += 1
            cli_city = args[i]
        elif a == "--city-dir" and i + 1 < len(args):
            i += 1
            cli_city_dir = args[i]
        elif a == "--dry-run":
            dry = True
        elif a.startswith("-"):
            raise ExitError(EX_GENERIC, f"unknown config repo option: {a}")
        else:
            if not name:
                name = a
            else:
                raise ExitError(EX_GENERIC, f"unexpected argument: {a}")
        i += 1
    if not name:
        raise ExitError(EX_GENERIC, "usage: gork config repo <name> --path PATH [--branch NAME] "
                        "[--forge-url URL] [--default] [--no-mirror] "
                        "[--city NAME | --city-dir DIR] [--dry-run]")

    target_dir, file = resolve_config_target(cli_city, cli_city_dir)

    existing = _yaml_load(file) if os.path.isfile(file) else {}
    isnew = not (isinstance(existing.get("repos"), dict) and name in existing["repos"])
    if isnew and not path:
        raise ExitError(EX_REFUSED, f"new repo '{name}' requires --path")

    # Branch: explicit --branch, else (new repo) the checkout HEAD, else master.
    br = branch
    if not br and isnew:
        br = sh(["git", "-C", expand_tilde(path), "symbolic-ref", "--short", "HEAD"])[0].strip()
        if not br:
            br = "master"

    def mutate(doc):
        repos = doc.get("repos")
        if not isinstance(repos, dict):
            repos = {}
            doc["repos"] = repos
        rec = repos.get(name)
        if not isinstance(rec, dict):
            rec = {}
            repos[name] = rec
        if path:
            rec["path"] = expand_tilde(path)
        if br:
            rec["default_branch"] = br
        if forge:
            rec["forge_url"] = forge
        if set_default:
            doc["default_repo"] = name
        elif not doc.get("default_repo"):
            doc["default_repo"] = name

    commit_config(file, mutate, "city.schema.json", dry)
    if dry:
        return

    # Best-effort mirror under the target city-dir (SHOULD; skip with --no-mirror).
    if not no_mirror and path:
        pp = expand_tilde(path)
        if os.path.isdir(pp):
            saved = os.environ.get("GORK_CITY_FILE")
            os.environ["GORK_CITY_FILE"] = file
            try:
                ensure_mirror(name, pp)
            except Exception:
                warn(f"mirror setup failed for {name} (continuing)")
            finally:
                if saved is None:
                    os.environ.pop("GORK_CITY_FILE", None)
                else:
                    os.environ["GORK_CITY_FILE"] = saved
    warn(f"repo '{name}' configured in {file}")


def cmd_config_runtime(args):
    name = binp = model = cli_city = cli_city_dir = ""
    dry = False
    xargs = []
    xenvs = []
    i = 0
    while i < len(args):
        a = args[i]
        if a in ("-h", "--help"):
            sys.stdout.write(CMD_HELP["config"])
            return
        elif a == "--bin" and i + 1 < len(args):
            i += 1
            binp = args[i]
        elif a == "--default-model" and i + 1 < len(args):
            i += 1
            model = args[i]
        elif a == "--extra-arg" and i + 1 < len(args):
            i += 1
            xargs.append(args[i])
        elif a == "--extra-env" and i + 1 < len(args):
            i += 1
            xenvs.append(args[i])
        elif a == "--city" and i + 1 < len(args):
            i += 1
            cli_city = args[i]
        elif a == "--city-dir" and i + 1 < len(args):
            i += 1
            cli_city_dir = args[i]
        elif a == "--dry-run":
            dry = True
        elif a.startswith("-"):
            raise ExitError(EX_GENERIC, f"unknown config runtime option: {a}")
        else:
            if not name:
                name = a
            else:
                raise ExitError(EX_GENERIC, f"unexpected argument: {a}")
        i += 1
    if not name:
        raise ExitError(EX_GENERIC, "usage: gork config runtime <name> [--bin PATH] "
                        "[--default-model ID] [--extra-arg ARG] [--extra-env K=V] "
                        "[--city NAME | --city-dir DIR] [--dry-run]")

    target_dir, file = resolve_config_target(cli_city, cli_city_dir)

    def mutate(doc):
        runtimes = doc.get("runtimes")
        if not isinstance(runtimes, dict):
            runtimes = {}
            doc["runtimes"] = runtimes
        rec = runtimes.get(name)
        if not isinstance(rec, dict):
            rec = {}
            runtimes[name] = rec
        # --bin defaults to the runtime name (read-time), so write bin only when given.
        if binp:
            rec["bin"] = binp
        if model:
            rec["default_model"] = model
        if xargs:
            cur = rec.get("extra_args")
            cur = list(cur) if isinstance(cur, list) else []
            rec["extra_args"] = cur + xargs
        if xenvs:
            ee = rec.get("extra_env")
            if not isinstance(ee, dict):
                ee = {}
                rec["extra_env"] = ee
            for kv in xenvs:
                k, _, v = kv.partition("=")
                ee[k] = v

    commit_config(file, mutate, "city.schema.json", dry)
    if not dry:
        warn(f"runtime '{name}' configured in {file}")


def cmd_config(args):
    noun = args[0] if args else ""
    rest = args[1:]
    if noun in ("-h", "--help"):
        sys.stdout.write(CMD_HELP["config"])
        return
    if noun == "city":
        cmd_config_city(rest)
    elif noun == "repo":
        cmd_config_repo(rest)
    elif noun == "runtime":
        cmd_config_runtime(rest)
    elif noun == "":
        raise ExitError(EX_GENERIC, "usage: gork config {city,repo,runtime} <name> [...]")
    else:
        raise ExitError(EX_GENERIC, f"unknown config target: {noun} (expected city|repo|runtime)")


# ===== help (stdout, exit 0 — explicit help is a success facility, not an error) =====
# Kept byte-identical to the other impls.
TOP_HELP = """usage: gork [-h] {spawn,send,list,kill,close,usage,watch,whoami,config} ...

Spawn and coordinate LLM coding-agent sessions in git worktrees + tmux.

commands (run: gork <command> -h   for details):
  spawn    create a worktree + tmux window + runtime with a composed prompt
  send     send a turn to an agent's pane (refuses mid-turn by default)
  list     list managed windows (--output json is the machine interface)
  kill     kill a window by session, or --all-stopped
  close    self-close the calling agent's own window + worktree
  usage    parse the runtime's /usage block into JSON
  watch    block until a window disappears (optionally --reap when idle)
  whoami   print this pane's managed-agent identity
  config   write/merge config: register a city, repo, or runtime

prompt layers (composed at spawn: plain concatenation, blank-line joined, no templating):
  default order: user -> city -> role -> repo   (override per role via roles.<role>.layers)
    user   ~/.config/gork/user.agents.md        (or layer_files.user)
    city   <city-dir>/city.agents.md            (or layer_files.city)
    role   <roles-dir>/<role>/agents.md         (the shipped role set)
    repo   <worktree>/AGENTS.md                 (read from the agent's worktree; versions with the branch)
  absent layer files are skipped silently; gork spawn --dry-run lists each path and whether it resolved.

environment (active-config resolution, first hit wins):
  GORK_CITY_FILE    a city.yaml path (highest precedence)
  GORK_CITY_DIR     a city-dir (holds city.yaml, worktrees/, mirrors/)
                    else: CWD discovery (nearest city.yaml at/above $PWD)
  GORK_CITIES_FILE  host registry of city-dirs (default ~/.config/gork/cities.yaml;
                    its default city is used last, before the ~/.local/share/gork fallback)

exit codes: 0 ok | 1 reserved (crash) | 2 generic/bad-args | 3 precondition-refused | 4 not-found | 5 worktree-drift
"""

CMD_HELP = {
    "spawn": """usage: gork spawn <role> <slug> [options]

Create a detached-HEAD worktree + tmux window + runtime, with the system prompt
composed from the prompt layers (see: gork -h).

options:
  --repo NAME             target repo (default: config .default_repo)
  --branch NAME           base branch for the worktree
  --first-action TEXT     first user turn to send after spawn
  --roles-dir DIR         override the role-set directory
  --runtime NAME          claude-code | cursor | opencode (default: config)
  --model NAME            model override: a bare id, or a <runtime>:<model> tuple
  --input-wait-timeout N  seconds to wait for the runtime input box
  --env KEY=VAL           extra environment for the runtime (repeatable)
  --switch                switch the tmux client to the new window
  --reuse-worktree        reuse an existing <role>_<slug> worktree
  --dry-run               print the spawn plan (incl. prompt layers) and exit 0

exit codes: 0 ok | 2 generic / name collision / unknown ${var} | 4 hook aborted | 5 worktree drift
""",
    "send": """usage: gork send <session> <text> [--force-mid-turn]

Send a user turn to a managed agent's pane.

options:
  --force-mid-turn   deliver even if the pane is mid-turn (busy)

exit codes: 0 delivered | 2 generic | 3 refused mid-turn | 4 session not found / ambiguous
""",
    "list": """usage: gork list [--output table|json]

List managed tmux windows. --output json is the canonical machine interface:
an object envelope {"session":..,"windows":[{"index","name","pid"}]} (additive-only).

exit codes: 0 ok (windows is empty when no agents are running)
""",
    "kill": """usage: gork kill <session> | --all-stopped [--force] [--repo NAME]

Kill a managed window and its pane.

options:
  --all-stopped   kill every stopped/idle window
  --force         skip precondition checks
  --repo NAME     restrict to one repo's windows

exit codes: 0 ok | 2 generic | 3 refused | 4 not found
""",
    "close": """usage: gork close [<session>]

Self-close the calling agent's own window: chdir out of the worktree, remove the
worktree, then kill the pane. With <session>, close that window instead.

exit codes: 0 ok | 2 generic | 3 refused (dirty worktree / ambiguous target)
""",
    "usage": """usage: gork usage [--timeout SECONDS]

Probe the runtime's /usage block and emit it as JSON.

options:
  --timeout SECONDS   how long to wait for the runtime output (default 10)

exit codes: 0 ok | 2 generic
""",
    "watch": """usage: gork watch <window> [--interval S] [--idle-threshold S] [--reap]

Block until the window disappears (or is reaped).

options:
  --interval S         poll interval, seconds
  --idle-threshold S   idle duration before the window is reap-eligible
  --reap               close the window once it goes idle

exit codes: 0 window gone / reaped | 2 generic
""",
    "whoami": """usage: gork whoami

Print this pane's managed-agent identity (role, slug, session, worktree),
resolved from $TMUX_PANE.

exit codes: 0 ok | 4 not inside a managed agent window
""",
    "config": """usage: gork config city    <name> [--city-dir DIR] [--default-runtime NAME]
                                  [--no-examples] [--no-register] [--force] [--dry-run]
       gork config repo    <name> --path PATH [--branch NAME] [--forge-url URL]
                                  [--default] [--no-mirror] [--city NAME | --city-dir DIR] [--dry-run]
       gork config runtime <name> [--bin PATH] [--default-model ID] [--extra-arg ARG]
                                  [--extra-env K=V] [--city NAME | --city-dir DIR] [--dry-run]

Write/merge config. The sub-noun is the config layer, <name> is the instance.
Every write is create-or-merge (never-delete, idempotent), validated against the
embedded schema, backed up to <file>.bak, and skippable with --dry-run.

  city     create/locate a city-dir, deploy examples, write city.yaml, and
           register the dir in <cities-file> (skip the registry with --no-register)
  repo     write .repos.<name> (path/default_branch/forge_url) + set up its mirror
  runtime  write .runtimes.<name> (bin/default_model/extra_args/extra_env)

repo/runtime target the city resolved like spawn (override: --city / --city-dir);
they refuse (exit 3) when 2+ cities are registered and none is pinned.

exit codes: 0 ok | 2 generic / bad args / schema-invalid | 3 refused
            (ambiguous target city, clobbered .city without --force, new repo missing --path)
""",
}


def main():
    args = sys.argv[1:]
    cmds = {
        "spawn": cmd_spawn, "list": cmd_list, "send": cmd_send, "kill": cmd_kill,
        "close": cmd_close, "usage": cmd_usage, "watch": cmd_watch, "whoami": cmd_whoami,
        "config": cmd_config,
    }
    usage = "usage: gork {spawn,send,list,kill,close,usage,watch,whoami,config} ..."
    if not args:
        print(usage, file=sys.stderr)
        sys.exit(EX_GENERIC)
    cmd, rest = args[0], args[1:]
    # Explicit help is a success facility (stdout, exit 0), not an error. A help
    # flag right after a known command short-circuits before the command runs.
    if cmd in ("-h", "--help"):
        sys.stdout.write(TOP_HELP)
        sys.exit(EX_OK)
    if cmd in CMD_HELP and rest and rest[0] in ("-h", "--help"):
        sys.stdout.write(CMD_HELP[cmd])
        sys.exit(EX_OK)
    fn = cmds.get(cmd)
    if fn is None:
        print(f"gork: unknown command: {cmd}", file=sys.stderr)
        sys.exit(EX_GENERIC)
    try:
        fn(rest)
    except ExitError as e:
        warn(str(e))
        sys.exit(e.code)


if __name__ == "__main__":
    main()
