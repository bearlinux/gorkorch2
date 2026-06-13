package gork;

import java.util.List;

/** Runtime adapter. Instantiated directly by name (no reflection -> native-image clean). */
public interface Adapter {
    String promptPath(String worktree);

    List<String> buildArgv(String session, String prompt, String model);

    default void writePrompt(String role, String rolesDir, String worktree, String path) {
        Prompt.composePrompt(role, rolesDir, worktree, path);
    }

    default List<String> env() { return List.of(); }

    default void postSpawn(String session, String worktree) {}

    default void waitInputReady(String session) {}   // §358 (cursor overrides)

    static Adapter forName(String name) {
        switch (name) {
            case "claude-code": return new Cc();
            case "cursor": return new Cursor();
            case "opencode": return new Opencode();
        }
        // §349: a non-built-in runtime is allowed if defined in config (bin present).
        if (!Cfg.get("runtimes", name, "bin").isEmpty()) return new Generic(name);
        throw new Core.ExitException(Core.EX_GENERIC, "unknown runtime: " + name);
    }
}
