package gork;

import java.util.ArrayList;
import java.util.List;

/** §349: a runtime defined entirely in config (.runtimes.<name>.{bin,args,prompt_file}). */
public final class Generic implements Adapter {
    private final String name;

    Generic(String name) { this.name = name; }

    public String promptPath(String worktree) {
        String pf = Cfg.get("runtimes", name, "prompt_file");
        if (pf.isEmpty()) pf = ".gorkorch/.spawn/system-prompt.md";
        return worktree + "/" + pf;
    }

    public List<String> buildArgv(String session, String prompt, String model) {
        List<String> a = new ArrayList<>();
        a.add(Cfg.get("runtimes", name, "bin"));
        for (String x : Cfg.list("runtimes", name, "args")) if (!x.isEmpty()) a.add(x);
        if (!model.isEmpty()) { a.add("--model"); a.add(model); }
        return a;
    }
}
