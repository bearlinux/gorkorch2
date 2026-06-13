package gork;

// Help text. Text blocks are written flush-left (closing """ at column 0) so the
// body indentation is preserved verbatim. Kept byte-identical to the other impls.
public final class Help {
    static final String TOP =
"""
usage: gork [-h] {spawn,send,list,kill,close,usage,watch,whoami,setup} ...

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
""";

    static final String SPAWN =
"""
usage: gork spawn <role> <slug> [options]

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
""";

    static final String SEND =
"""
usage: gork send <session> <text> [--force-mid-turn]

Send a user turn to a managed agent's pane.

options:
  --force-mid-turn   deliver even if the pane is mid-turn (busy)

exit codes: 0 delivered | 2 generic | 3 refused mid-turn | 4 session not found / ambiguous
""";

    static final String LIST =
"""
usage: gork list [--output table|json]

List managed tmux windows. --output json is the canonical machine interface:
an object envelope {"session":..,"windows":[{"index","name","pid"}]} (additive-only).

exit codes: 0 ok (windows is empty when no agents are running)
""";

    static final String KILL =
"""
usage: gork kill <session> | --all-stopped [--force] [--repo NAME]

Kill a managed window and its pane.

options:
  --all-stopped   kill every stopped/idle window
  --force         skip precondition checks
  --repo NAME     restrict to one repo's windows

exit codes: 0 ok | 2 generic | 3 refused | 4 not found
""";

    static final String CLOSE =
"""
usage: gork close [<session>]

Self-close the calling agent's own window: chdir out of the worktree, remove the
worktree, then kill the pane. With <session>, close that window instead.

exit codes: 0 ok | 2 generic | 3 refused (dirty worktree / ambiguous target)
""";

    static final String USAGE =
"""
usage: gork usage [--timeout SECONDS]

Probe the runtime's /usage block and emit it as JSON.

options:
  --timeout SECONDS   how long to wait for the runtime output (default 10)

exit codes: 0 ok | 2 generic
""";

    static final String WATCH =
"""
usage: gork watch <window> [--interval S] [--idle-threshold S] [--reap]

Block until the window disappears (or is reaped).

options:
  --interval S         poll interval, seconds
  --idle-threshold S   idle duration before the window is reap-eligible
  --reap               close the window once it goes idle

exit codes: 0 window gone / reaped | 2 generic
""";

    static final String WHOAMI =
"""
usage: gork whoami

Print this pane's managed-agent identity (role, slug, session, worktree),
resolved from $TMUX_PANE.

exit codes: 0 ok | 4 not inside a managed agent window
""";

    static final String SETUP =
"""
usage: gork setup [--runtime NAME] [--model NAME]

Materialize the example city config and role set into the city dir
(GORK_CITY_DIR, default ~/.local/share/gork). Standalone binaries carry an
embedded copy of the examples; a config/ beside the binary overrides it.

exit codes: 0 ok | 2 generic
""";

    static boolean isFlag(String a) {
        return "-h".equals(a) || "--help".equals(a);
    }

    static boolean known(String cmd) {
        return forCmd(cmd) != null;
    }

    static String forCmd(String cmd) {
        return switch (cmd) {
            case "spawn" -> SPAWN;
            case "send" -> SEND;
            case "list" -> LIST;
            case "kill" -> KILL;
            case "close" -> CLOSE;
            case "usage" -> USAGE;
            case "watch" -> WATCH;
            case "whoami" -> WHOAMI;
            case "setup" -> SETUP;
            default -> null;
        };
    }
}
