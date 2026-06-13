package gork;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** opencode adapter: prompt as a generated agent definition + opencode.json
 *  (permission.question: deny + external dir allowlist); opencode --agent <role>. */
public final class Opencode implements Adapter {
    public String promptPath(String worktree) {
        String role = Naming.parseSession(new File(worktree).getName())[0];
        return worktree + "/.opencode/agents/" + role + ".md";
    }

    public void writePrompt(String role, String rolesDir, String worktree, String path) {
        try {
            File p = new File(path).getParentFile();
            if (p != null) p.mkdirs();
            Files.writeString(Path.of(path), Prompt.composeString(role, rolesDir, worktree));
            Files.writeString(Path.of(worktree, "opencode.json"),
                    "{\n  \"permission\": { \"question\": \"deny\" },\n  \"external_directory\": []\n}\n");
        } catch (Exception e) {
            throw new Core.ExitException(Core.EX_GENERIC, "opencode prompt: " + e.getMessage());
        }
    }

    public List<String> buildArgv(String session, String prompt, String model) {
        String bin = Cfg.get("runtimes", "opencode", "bin");
        if (bin.isEmpty()) bin = "opencode";
        String role = Naming.parseSession(session)[0];
        List<String> a = new ArrayList<>(List.of(bin, "--agent", role));
        if (!model.isEmpty()) { a.add("--model"); a.add(model); }
        return a;
    }
}
