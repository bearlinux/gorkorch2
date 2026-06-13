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

    static Adapter forName(String name) {
        return switch (name) {
            case "claude-code" -> new Cc();
            case "cursor" -> new Cursor();
            case "opencode" -> new Opencode();
            default -> throw new Core.ExitException(Core.EX_GENERIC, "unknown runtime: " + name);
        };
    }
}
