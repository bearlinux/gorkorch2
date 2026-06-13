package gork;

public final class Lst {
    public static void run(String[] args) {
        String output = "table";
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--output") && i + 1 < args.length) {
                output = args[++i];
            } else if (args[i].startsWith("--output=")) {
                output = args[i].substring("--output=".length());
            }
        }

        String sess = Tmux.city();
        String raw = Tmux.listWindowsRaw();

        if (output.equals("json")) {
            StringBuilder items = new StringBuilder();
            boolean first = true;
            for (String line : raw.split("\n", -1)) {
                if (line.isBlank()) continue;
                String[] f = line.split("\\|", 3);
                if (f.length < 3 || f[1].equals("_placeholder")) continue;
                if (!first) items.append(",");
                first = false;
                items.append(String.format("{\"index\":%s,\"name\":\"%s\",\"pid\":%s}", f[0], Core.jsonEscape(f[1]), f[2]));
            }
            System.out.printf("{\"session\":\"%s\",\"windows\":[%s]}%n", Core.jsonEscape(sess), items);
            return;
        }

        System.out.printf("session: %s%n", sess);
        for (String line : raw.split("\n", -1)) {
            if (line.isBlank()) continue;
            String[] f = line.split("\\|", 3);
            if (f.length < 3 || f[1].equals("_placeholder")) continue;
            System.out.printf("  %-3s %-24s (pid %s)%n", f[0], f[1], f[2]);
        }
    }
}
