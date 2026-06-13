package gork;

import java.util.Arrays;

public final class Main {
    static final String USAGE = "usage: gork {spawn,send,list,kill,close,usage,watch,whoami,setup} ...";

    public static void main(String[] args) {
        try {
            if (args.length == 0) {
                System.err.println(USAGE);
                System.exit(Core.EX_GENERIC);
            }
            String cmd = args[0];
            String[] rest = Arrays.copyOfRange(args, 1, args.length);
            switch (cmd) {
                case "spawn" -> Spawn.run(rest);
                case "list" -> Lst.run(rest);
                case "send" -> Send.run(rest);
                case "kill" -> Kill.run(rest);
                case "close" -> Close.run(rest);
                case "usage" -> Usage.run(rest);
                case "watch" -> Watch.run(rest);
                case "whoami" -> Whoami.run(rest);
                case "setup" -> Setup.run(rest);
                case "-h", "--help" -> {
                    System.err.println(USAGE);
                    System.exit(Core.EX_GENERIC);
                }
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
