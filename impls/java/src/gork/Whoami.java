package gork;

public final class Whoami {
    public static void run(String[] args) {
        String output = "table";
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--output") && i + 1 < args.length) {
                output = args[++i];
            } else if (args[i].startsWith("--output=")) {
                output = args[i].substring("--output=".length());
            }
        }

        String role, slug, session, city;
        String ar = System.getenv("AGENT_ROLE"), as = System.getenv("AGENT_SLUG");
        if (ar != null && !ar.isEmpty() && as != null && !as.isEmpty()) {
            role = ar;
            slug = as;
            String se = System.getenv("AGENT_SESSION");
            session = (se != null && !se.isEmpty()) ? se : Naming.sessionName(role, slug);
            String ac = System.getenv("AGENT_CITY");
            city = (ac == null) ? "" : ac;
        } else {
            String w = Tmux.paneWindowName();
            if (w == null || !w.contains("_")) {
                throw new Core.ExitException(Core.EX_NOTFOUND, "not inside a managed agent window");
            }
            String[] rs = Naming.parseSession(w);
            role = rs[0];
            slug = rs[1];
            session = w;
            city = Tmux.city();
        }

        if (output.equals("json")) {
            System.out.printf("{\"role\":\"%s\",\"slug\":\"%s\",\"session\":\"%s\",\"city\":\"%s\"}%n",
                    Core.jsonEscape(role), Core.jsonEscape(slug), Core.jsonEscape(session), Core.jsonEscape(city));
        } else {
            System.out.printf("role=%s slug=%s session=%s city=%s%n", role, slug, session, city);
        }
    }
}
