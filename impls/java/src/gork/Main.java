package gork;

import java.util.Arrays;

public final class Main {
    static final String USAGE = "usage: gork {spawn,send,list,kill,close,usage,watch,whoami,config} ...";

    public static void main(String[] args) {
        try {
            if (args.length == 0) {
                System.err.println(USAGE);
                System.exit(Core.EX_GENERIC);
            }
            String cmd = args[0];
            String[] rest = Arrays.copyOfRange(args, 1, args.length);
            // Explicit help is a success facility (stdout, exit 0), not an error. A
            // help flag right after a known command short-circuits before it runs.
            if (Help.isFlag(cmd)) {
                System.out.print(Help.TOP);
                System.exit(Core.EX_OK);
            }
            if (Help.known(cmd) && rest.length > 0 && Help.isFlag(rest[0])) {
                System.out.print(Help.forCmd(cmd));
                System.exit(Core.EX_OK);
            }
            switch (cmd) {
                case "spawn" -> Spawn.run(rest);
                case "list" -> Lst.run(rest);
                case "send" -> Send.run(rest);
                case "kill" -> Kill.run(rest);
                case "close" -> Close.run(rest);
                case "usage" -> Usage.run(rest);
                case "watch" -> Watch.run(rest);
                case "whoami" -> Whoami.run(rest);
                case "config" -> Config.run(rest);
                default -> {
                    System.err.println("gork: unknown command: " + cmd);
                    System.exit(Core.EX_GENERIC);
                }
            }
        } catch (Core.ExitException e) {
            System.err.println("gork: " + e.getMessage());
            System.exit(e.code);
        }
    }
}
