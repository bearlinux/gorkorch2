#!/usr/bin/env python3
"""gork (python) — full single-file implementation. Config via PyYAML."""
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


def sh(argv):
    """Run argv; return (stdout, returncode). stderr discarded."""
    try:
        r = subprocess.run(argv, capture_output=True, text=True)
        return r.stdout, r.returncode
    except Exception:
        return "", -1


def json_escape(s):
    return s.replace("\\", "\\\\").replace('"', '\\"')


# --- config (PyYAML) ---
_CFG = None


def cfg_raw():
    global _CFG
    if _CFG is not None:
        return _CFG
    path = os.environ.get("GORK_CONFIG") or os.path.join(os.environ.get("HOME", ""), ".config/gork/city.yaml")
    try:
        with open(path) as f:
            loaded = yaml.safe_load(f)
        _CFG = loaded if isinstance(loaded, dict) else {}
    except Exception:
        _CFG = {}
    return _CFG


def _nav(keys):
    cur = cfg_raw()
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
    return _scalar(_nav(keys))


def cfg_list(*keys):
    v = _nav(keys)
    return [_scalar(x) for x in v] if isinstance(v, list) else []


def cfg_env_lines(*keys):  # §344: map -> KEY=VALUE lines
    v = _nav(keys)
    return [f"{k}={_scalar(val)}" for k, val in v.items()] if isinstance(v, dict) else []


def cfg_resolve(cli, default, *keys):
    if cli:
        return cli
    v = cfg_get(*keys)
    return v if v else default


def expand_tilde(p):
    if not p:
        return ""
    return os.environ.get("HOME", "") + p[1:] if p.startswith("~") else p


def env_or(k, default):
    return os.environ.get(k) or default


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


def sh_quote(s):
    return "''" if s == "" else "'" + s.replace("'", "'\\''") + "'"


def sh_join(argv):
    return " ".join(sh_quote(a) for a in argv)


def new_window(name, cwd, env, argv):
    args = ["new-window", "-d", "-t", city(), "-n", name, "-c", cwd]
    for e in env:
        args += ["-e", e]
    args.append(sh_join(argv))
    full = ["tmux", "-L", _socket()] + args
    total = sum(len(a) + 1 for a in full)
    if total > 8192:
        raise ExitError(EX_GENERIC, f"tmux new-window command too long ({total} bytes); reduce env/args")
    sh(full)


# --- git ---
def mirror_path(repo):
    return os.environ.get("GORK_CITY_DIR", "") + "/mirrors/" + repo


def ensure_mirror(repo, main):
    m = mirror_path(repo)
    if os.path.exists(m):
        return m
    os.makedirs(os.path.dirname(m), exist_ok=True)
    if sh(["git", "clone", "-q", "--reference", main, main, m])[1] != 0:
        raise ExitError(EX_GENERIC, f"mirror clone failed for {repo} from {main}")
    return m


def ff_check(m, branch):  # §366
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
        if line.strip() and ".gorkorch" not in line and not line.endswith(".stub-env"):
            return True
    return False


# --- prompt ---
def file_exists(p):
    return os.path.isfile(p)


def layer_path(name, role, roles_dir, worktree):
    if name == "role":
        return f"{roles_dir}/{role}/agents.md"
    if name == "repo":
        return f"{worktree}/AGENTS.md"
    if name == "user":
        p = cfg_get("layer_files", "user")
        return expand_tilde(p) if p else os.environ.get("HOME", "") + "/.config/gork/user.agents.md"
    if name == "city":
        p = cfg_get("layer_files", "city")
        return expand_tilde(p) if p else env_or("GORK_CITY_DIR", ".") + "/city.agents.md"
    p = cfg_get("layer_files", name)
    return expand_tilde(p) if p else ""


# Per-role .roles.<role>.layers overrides global .layers (include by listing,
# exclude by omitting). (SPEC §3.1 selection)
def _layers_for(role):
    return cfg_list("roles", role, "layers") or cfg_list("layers")


def compose_plan(role, roles_dir, worktree):
    out = []
    for name in _layers_for(role):
        p = layer_path(name, role, roles_dir, worktree)
        if p and file_exists(p):
            out.append(f"    {name}|{p}|yes")
        else:
            out.append(f"    {name}|{p or '<none>'}|no")
    return out


def compose_string(role, roles_dir, worktree):
    parts = []
    for name in _layers_for(role):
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


# --- classify ---
def pane_state(session, runtime):
    runtime = runtime or cfg_get("default_runtime")
    cap = capture(session)
    if not cap.strip():
        return "idle"
    for p in cfg_list("runtimes", runtime, "background_patterns"):  # §374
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
    def prompt_path(self, wt):
        return f"{wt}/.gorkorch/.spawn/system-prompt.md"

    def write_prompt(self, role, roles_dir, wt, path):
        compose_prompt(role, roles_dir, wt, path)

    def build_argv(self, session, prompt, model):
        binp = cfg_get("runtimes", "claude-code", "bin") or "claude"
        a = [binp, "--dangerously-skip-permissions", "--disallowedTools", "AskUserQuestion"]
        settings = cfg_get("runtimes", "claude-code", "settings")
        if settings:
            a += ["--settings", expand_tilde(settings)]
        a += ["--name", session, "--append-system-prompt-file", prompt]
        a += [x for x in cfg_list("runtimes", "claude-code", "extra_args") if x]  # §353
        if model:
            a += ["--model", model]
        return a

    def env(self):
        return ["CLAUDE_CODE_ENABLE_PROMPT_SUGGESTION=false"]

    def post_spawn(self, session, wt):
        timeout = int(os.environ.get("GORK_AUTOACCEPT_TIMEOUT") or "15")
        for _ in range(timeout * 5):
            cap = capture(session)
            if "bypass permissions" in cap or "Bypass Permissions" in cap or "Do you want to proceed" in cap:
                t("send-keys", "-t", session, "2", "Enter")
                return
            time.sleep(0.2)
        warn(f"claude bypass-permissions dialog not seen within {timeout}s (continuing)")


class Cursor:
    def prompt_path(self, wt):
        return f"{wt}/.cursor/rules/role.md"

    def write_prompt(self, role, roles_dir, wt, path):
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "w") as f:
            f.write("---\nalwaysApply: true\n---\n\n" + compose_string(role, roles_dir, wt))

    def build_argv(self, session, prompt, model):
        binp = cfg_get("runtimes", "cursor", "bin") or "cursor-agent"
        a = [binp]
        if model:
            a += ["--model", model]
        return a

    def env(self):
        return []

    def post_spawn(self, session, wt):
        root = env_or("GORK_CURSOR_ROOT", os.environ.get("HOME", "") + "/.cursor")
        san = wt.replace("/", "_").replace(" ", "_")
        try:
            os.makedirs(f"{root}/projects/{san}", exist_ok=True)
            open(f"{root}/projects/{san}/.workspace-trusted", "w").close()
        except Exception:
            pass

    def wait_input_ready(self, session):  # §358
        pats = cfg_list("runtimes", "cursor", "input_ready_patterns")
        if not pats:
            return
        timeout = int(os.environ.get("GORK_INPUT_WAIT_TIMEOUT") or "45")
        for _ in range(timeout * 5):
            cap = capture(session)
            if any(p and p in cap for p in pats):
                return
            time.sleep(0.2)


class Opencode:
    def prompt_path(self, wt):
        role = os.path.basename(wt).split("_", 1)[0]
        return f"{wt}/.opencode/agents/{role}.md"

    def write_prompt(self, role, roles_dir, wt, path):
        os.makedirs(os.path.dirname(path), exist_ok=True)
        with open(path, "w") as f:
            f.write(compose_string(role, roles_dir, wt))
        with open(f"{wt}/opencode.json", "w") as f:
            f.write('{\n  "permission": { "question": "deny" },\n  "external_directory": []\n}\n')

    def build_argv(self, session, prompt, model):
        binp = cfg_get("runtimes", "opencode", "bin") or "opencode"
        role = session.split("_", 1)[0]
        a = [binp, "--agent", role]
        if model:
            a += ["--model", model]
        return a

    def env(self):
        return []

    def post_spawn(self, session, wt):
        pass


# §349: a runtime defined entirely in config (.runtimes.<name>.{bin,args,prompt_file}).
class Generic:
    def __init__(self, name):
        self.name = name

    def prompt_path(self, wt):
        pf = cfg_get("runtimes", self.name, "prompt_file") or ".gorkorch/.spawn/system-prompt.md"
        return f"{wt}/{pf}"

    def write_prompt(self, role, roles_dir, wt, path):
        compose_prompt(role, roles_dir, wt, path)

    def build_argv(self, session, prompt, model):
        a = [cfg_get("runtimes", self.name, "bin")]
        a += [x for x in cfg_list("runtimes", self.name, "args") if x]
        if model:
            a += ["--model", model]
        return a

    def env(self):
        return []

    def post_spawn(self, session, wt):
        pass


def adapter_for(name):
    a = {"claude-code": Cc, "cursor": Cursor, "opencode": Opencode}.get(name)
    if a is not None:
        return a()
    if cfg_get("runtimes", name, "bin"):
        return Generic(name)
    raise ExitError(EX_GENERIC, f"unknown runtime: {name}")


def roles_dir_default():
    env = os.environ.get("GORK_ROLES_DIR")
    if env:
        return env
    if getattr(sys, "frozen", False):
        base = getattr(sys, "_MEIPASS", os.path.dirname(sys.executable))
        return os.path.join(base, "config", "roles")
    # realpath (not abspath): when invoked via a PATH symlink, resolve to the real
    # gork.py so config/ is found beside the script, not beside the symlink.
    return os.path.join(os.path.dirname(os.path.realpath(__file__)), "config", "roles")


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
        cty = os.environ.get("AGENT_CITY") or ""
    else:
        w = pane_window_name()
        if not w or "_" not in w:
            raise ExitError(EX_NOTFOUND, "not inside a managed agent window")
        role, slug = parse_session(w)
        session, cty = w, city()
    if output == "json":
        print(f'{{"role":"{json_escape(role)}","slug":"{json_escape(slug)}","session":"{json_escape(session)}","city":"{json_escape(cty)}"}}')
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
    repo = cfg_resolve(cli["repo"], "", "default_repo")
    if not repo:
        raise ExitError(EX_GENERIC, "no repo: pass --repo or set .default_repo")
    main = expand_tilde(cfg_get("repos", repo, "path"))
    if not main:
        raise ExitError(EX_GENERIC, f"repo path unknown for: {repo}")
    branch = cfg_resolve(cli["branch"], "master", "repos", repo, "default_branch")
    runtime = cfg_resolve(cli["runtime"], "", "roles", role, "runtime") or cfg_get("default_runtime") or cfg_get("fallback_runtime")
    rt = adapter_for(runtime)
    model_in = cli["model"] or cfg_get("roles", role, "model")
    model = ""
    if model_in:
        model = cfg_get("models", model_in) or model_in
    first_turn = cli["first"] or cfg_get("roles", role, "first_turn") or "Follow your role prompt."
    roles_dir = cli["roles_dir"] or roles_dir_default()
    city_dir = env_or("GORK_CITY_DIR", expand_tilde(cfg_get("city_dir")))
    worktree = f"{city_dir}/worktrees/{session}"
    prompt_path = rt.prompt_path(worktree)

    if window_exists(session):
        raise ExitError(EX_GENERIC, f"tmux window already exists: {session}")
    if os.path.isdir(worktree) and not reuse:
        raise ExitError(EX_GENERIC, f"worktree exists (use --reuse-worktree): {worktree}")

    if dry:
        print(f"plan: spawn {role} {slug}")
        print(f"  session:    {session}")
        print(f"  repo:       {repo} ({main})")
        print(f"  branch:     {branch}")
        print(f"  worktree:   {worktree}")
        print(f"  runtime:    {runtime}")
        print(f"  model:      {model or '(default)'}")
        print(f"  first turn: {first_turn}")
        print(f"  env:        AGENT_ROLE={role} AGENT_SLUG={slug} AGENT_SESSION={session} AGENT_CITY={env_or('GORK_CITY', '')}")
        if cfg_get("pre_spawn_hook"):
            print(f"  pre-spawn:  {cfg_get('pre_spawn_hook')}")
        if cfg_get("mem_cap"):
            print(f"  mem cap:    {cfg_get('mem_cap')} (systemd-run)")
        print(f"  prompt ({prompt_path}):")
        print("  prompt layers:")
        for line in compose_plan(role, roles_dir, worktree):
            print(line)
        return

    hook = cfg_get("pre_spawn_hook")  # §337
    if hook:
        env_h = dict(os.environ, AGENT_ROLE=role, AGENT_SLUG=slug, AGENT_SESSION=session, AGENT_CITY=env_or("GORK_CITY", ""))
        if subprocess.run(["bash", "-c", hook], env=env_h, capture_output=True).returncode != 0:
            raise ExitError(4, f"pre-spawn hook aborted: {hook}")

    mirror = ensure_mirror(repo, main)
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
    rt.write_prompt(role, roles_dir, worktree, prompt_path)
    ensure_session()
    env = [f"AGENT_ROLE={role}", f"AGENT_SLUG={slug}", f"AGENT_SESSION={session}", f"AGENT_CITY={env_or('GORK_CITY', '')}"]
    env += rt.env()
    env += cfg_env_lines("env")                 # §344 city
    env += cfg_env_lines("roles", role, "env")  # role (more specific)
    env += cli_envs                             # cli wins (applied last)
    argv = rt.build_argv(session, prompt_path, model)
    memcap = cfg_get("mem_cap")                 # §381
    if memcap and shutil.which("systemd-run"):
        argv = ["systemd-run", "--user", "--scope", "-p", f"MemoryMax={memcap}", "--"] + argv
    try:
        new_window(session, worktree, env, argv)
    except ExitError:
        worktree_remove(mirror, False, worktree)
        raise
    if cfg_get("reap_placeholder") == "true":   # §370
        kill_window("_placeholder")
    rt.post_spawn(session, worktree)
    getattr(rt, "wait_input_ready", lambda s: None)(session)   # §358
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
    persistent = cfg_get("roles", role, "persistent")
    city_dir = env_or("GORK_CITY_DIR", expand_tilde(cfg_get("city_dir")))
    worktree = f"{city_dir}/worktrees/{win}"
    mirror = mirror_path(cfg_get("default_repo"))
    if persistent != "true":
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
    city_dir = env_or("GORK_CITY_DIR", expand_tilde(cfg_get("city_dir")))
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


def cmd_setup(args):
    i = 0
    while i < len(args):
        if args[i] in ("--runtime", "--model") and i + 1 < len(args):
            i += 1
        i += 1
    city_dir = env_or("GORK_CITY_DIR", expand_tilde(cfg_get("city_dir"))) or os.environ.get("HOME", "") + "/.local/share/gork"
    for d in ("mirrors", "worktrees", "roles"):
        os.makedirs(f"{city_dir}/{d}", exist_ok=True)
    # frozen binary: cfg_dir is the bundled config (_MEIPASS/config); source: the
    # config/ beside gork.py. Warn if neither has the examples.
    cfg_dir = os.path.dirname(roles_dir_default())
    if os.path.isfile(f"{cfg_dir}/city.example.yaml"):
        _copy_if_absent(f"{cfg_dir}/city.example.yaml", f"{city_dir}/city.example.yaml")
        _copy_if_absent(f"{cfg_dir}/rig.example.yaml", f"{city_dir}/rig.example.yaml")
        _copy_tree_if_absent(f"{cfg_dir}/roles", f"{city_dir}/roles")
    else:
        warn("no example config to deploy (none bundled and no config/ beside gork.py)")
    repo = cfg_get("default_repo")
    if repo:
        main = expand_tilde(cfg_get("repos", repo, "path"))
        if main and os.path.isdir(main):
            ensure_mirror(repo, main)
    warn(f"setup complete in {city_dir}")


# ===== help (stdout, exit 0 — explicit help is a success facility, not an error) =====
# Kept byte-identical to the other impls.
TOP_HELP = """usage: gork [-h] {spawn,send,list,kill,close,usage,watch,whoami,setup} ...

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
  setup    materialize the example city config (embedded in standalone binaries)

prompt layers (composed at spawn: plain concatenation, blank-line joined, no templating):
  default order: user -> city -> role -> repo   (override per role via roles.<role>.layers)
    user   ~/.config/gork/user.agents.md        (or layer_files.user)
    city   <city-dir>/city.agents.md            (or layer_files.city)
    role   <roles-dir>/<role>/agents.md         (the shipped role set)
    repo   <worktree>/AGENTS.md                 (read from the agent's worktree; versions with the branch)
  absent layer files are skipped silently; gork spawn --dry-run lists each path and whether it resolved.

environment:
  GORK_CONFIG    config file (default ~/.config/gork/city.yaml)
  GORK_CITY_DIR  city state dir (worktrees, mirrors, roles)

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
  --model NAME            model override for the runtime
  --input-wait-timeout N  seconds to wait for the runtime input box
  --env KEY=VAL           extra environment for the runtime (repeatable)
  --switch                switch the tmux client to the new window
  --reuse-worktree        reuse an existing <role>_<slug> worktree
  --dry-run               print the spawn plan (incl. prompt layers) and exit 0

exit codes: 0 ok | 2 generic / name collision / model-unknown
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
    "setup": """usage: gork setup [--runtime NAME] [--model NAME]

Materialize the example city config and role set into the city dir
(GORK_CITY_DIR, default ~/.local/share/gork). Standalone binaries carry an
embedded copy of the examples; a config/ beside the binary overrides it.

exit codes: 0 ok | 2 generic
""",
}


def main():
    args = sys.argv[1:]
    cmds = {
        "spawn": cmd_spawn, "list": cmd_list, "send": cmd_send, "kill": cmd_kill,
        "close": cmd_close, "usage": cmd_usage, "watch": cmd_watch, "whoami": cmd_whoami, "setup": cmd_setup,
    }
    usage = "usage: gork {spawn,send,list,kill,close,usage,watch,whoami,setup} ..."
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
