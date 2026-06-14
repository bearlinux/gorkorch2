package gork;

import java.util.List;

/** Runtime adapter. Instantiated directly by name (no reflection -> native-image clean).
 *  Reads runtime attributes from the effective runtime (SpawnCtx), which is the
 *  selected runtime merged with the role's runtime_overrides (SPEC §2.1). */
public interface Adapter {
    String promptPath(String worktree);

    List<String> buildArgv(SpawnCtx ctx, String session, String prompt, String model);

    default void writePrompt(String role, String rolesDir, String worktree, String path) {
        Prompt.composePrompt(role, rolesDir, worktree, path);
    }

    default List<String> env() { return List.of(); }

    default void postSpawn(String session, String worktree) {}

    default void waitInputReady(SpawnCtx ctx, String session) {}   // cursor overrides

    /** True if name is a built-in adapter or a config-defined runtime (bin present). */
    static boolean known(String name) {
        return switch (name) {
            case "claude-code", "cursor", "opencode" -> true;
            default -> Cfg.runtimeBinSet(name);
        };
    }

    static Adapter forName(String name) {
        switch (name) {
            case "claude-code": return new Cc();
            case "cursor": return new Cursor();
            case "opencode": return new Opencode();
        }
        if (Cfg.runtimeBinSet(name)) return new Generic(name);
        throw new Core.ExitException(Core.EX_GENERIC, "unknown runtime: " + name);
    }
}
