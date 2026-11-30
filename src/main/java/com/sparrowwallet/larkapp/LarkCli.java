package com.sparrowwallet.larkapp;

import com.beust.jcommander.JCommander;
import com.beust.jcommander.ParameterDescription;
import com.beust.jcommander.ParameterException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sparrowwallet.drongo.*;
import com.sparrowwallet.lark.DeviceException;
import com.sparrowwallet.lark.Lark;
import com.sparrowwallet.larkapp.args.*;
import org.slf4j.Logger;
import org.slf4j.event.Level;

import java.util.*;
import java.util.stream.Collectors;

public class LarkCli {
    private static final Logger log = org.slf4j.LoggerFactory.getLogger(LarkCli.class);

    public static final String APP_NAME = "Lark";
    public static final Version APP_VERSION = new Version("1.1.0");

    public static void main(String[] argv) throws Exception {
        Lark.setConsoleOutput(true);

        List<Command> commands = List.of(
                new EnumerateCommand(),
                new PromptPinCommand(),
                new SendPinCommand(),
                new GetXpubCommand(),
                new GetMasterXpubCommand(),
                new SignTxCommand(),
                new SignMessageCommand(),
                new DisplayAddressCommand(),
                new TogglePassphraseCommand());

        Args args = new Args();
        JCommander.Builder jCommanderBuilder = JCommander.newBuilder()
                .addObject(args)
                .expandAtSign(false)
                .programName(OsType.getCurrent() == OsType.MACOS ? APP_NAME : APP_NAME.toLowerCase(Locale.ROOT));
        for(Command command : commands) {
            jCommanderBuilder.addCommand(command.getName(), command);
        }
        JCommander jCommander = jCommanderBuilder.build();

        try {
            jCommander.parse(isStdinRequested(argv, commands) ? appendStdinArgs(argv) : argv);
        } catch(ParameterException e) {
            showErrorAndExit(e.getMessage());
        }

        if(args.help) {
            jCommander.usage();
            System.exit(0);
        }

        if(args.version) {
            System.out.println(APP_NAME + " " + APP_VERSION.get());
            System.exit(0);
        }

        if(args.level != null) {
            Drongo.setRootLogLevel(args.level);
        } else if(args.debug) {
            Drongo.setRootLogLevel(Level.DEBUG);
        }

        if(args.network != null) {
            Network.set(args.network);
        } else if(args.chain != null) {
            Network.set(args.chain.getNetwork());
        }

        Lark lark = new Lark();
        if(args.passphrase != null) {
            lark.setPassphrase(args.passphrase);
        }

        if(args.emulators) {
            System.err.println("Emulators are not currently supported");
            System.exit(1);
        }

        if(args.walletRegistration != null) {
            if(args.walletDescriptor == null || args.walletName == null) {
                System.err.println("If `--wallet-registration` is provided, `--wallet-descriptor` and `--wallet-name` must also be provided");
                System.exit(1);
            }
            OutputDescriptor walletDescriptor = getWalletDescriptor(args);
            byte[] walletRegistration = getWalletRegistration(args);
            lark.addWalletRegistration(walletDescriptor, args.walletName, walletRegistration);
        } else if(args.walletName != null) {
            if(args.walletDescriptor == null) {
                System.err.println("If `--wallet-name` is provided, `--wallet-descriptor` must also be provided");
                System.exit(1);
            }
            OutputDescriptor walletDescriptor = getWalletDescriptor(args);
            lark.addWalletName(walletDescriptor, args.walletName);
        }

        if(jCommander.getParsedCommand() == null) {
            jCommander.usage();
        } else {
            try {
                for(Command command : commands) {
                    if(command.getName().equals(jCommander.getParsedCommand())) {
                        command.run(jCommander, lark, args);
                    }
                }
            } catch(DeviceException e) {
                showErrorAndExit(e.getMessage());
            }
        }
    }

    /**
     * Determines whether to read further arguments from stdin, considering only the options before the command, and excluding the values of those options.
     * This is done before parsing so that all arguments are parsed together. No values are parsed here, since the passphrase option can prompt for one.
     */
    static boolean isStdinRequested(String[] argv, List<Command> commands) {
        JCommander optionsCommander = JCommander.newBuilder().addObject(new Args()).build();
        optionsCommander.createDescriptions();
        Map<String, ParameterDescription> options = new HashMap<>();
        for(ParameterDescription option : optionsCommander.getParameters()) {
            for(String name : option.getParameter().names()) {
                options.put(name, option);
            }
        }
        Set<String> commandNames = commands.stream().map(Command::getName).collect(Collectors.toSet());

        boolean stdin = false;
        for(int i = 0; i < argv.length; i++) {
            ParameterDescription option = options.get(argv[i]);
            if(option == null) {
                break;
            }

            String name = option.getParameterized().getName();
            if(name.equals("help") || name.equals("version")) {
                return false;
            } else if(name.equals("stdin")) {
                stdin = true;
            } else if(option.getParameter().password()) {
                //The value is optional, and is prompted for if followed by another option or a command
                if(i + 1 < argv.length && !options.containsKey(argv[i + 1]) && !commandNames.contains(argv[i + 1])) {
                    i++;
                }
            } else if(option.getParameterized().getType() != boolean.class) {
                i++;
            }
        }

        return stdin;
    }

    private static String[] appendStdinArgs(String[] argv) {
        List<String> allArgs = new ArrayList<>(Arrays.asList(argv));
        Scanner scanner = new Scanner(System.in);
        while(scanner.hasNextLine()) {
            String line = scanner.nextLine().trim();
            if(line.isEmpty()) {
                break;
            }

            allArgs.addAll(splitArgs(line));
        }

        return allArgs.toArray(new String[0]);
    }

    /**
     * Splits on whitespace, treating a quote as a delimiter only where it starts an argument. Unlike POSIX shell splitting, quotes within an argument are literal,
     * so that an unquoted hardened derivation path such as m/84'/0' is not silently changed to an unhardened one.
     */
    static List<String> splitArgs(String line) {
        List<String> result = new ArrayList<>();
        int i = 0;
        while(i < line.length()) {
            char c = line.charAt(i);
            if(Character.isWhitespace(c)) {
                i++;
                continue;
            }

            if(c == '"' || c == '\'') {
                int end = line.indexOf(c, i + 1);
                if(end < 0) {
                    throw new ParameterException("No closing quotation in stdin arguments");
                }
                if(end + 1 < line.length() && !Character.isWhitespace(line.charAt(end + 1))) {
                    throw new ParameterException("Unexpected text after closing quotation in stdin arguments");
                }
                result.add(line.substring(i + 1, end));
                i = end + 1;
            } else {
                int start = i;
                while(i < line.length() && !Character.isWhitespace(line.charAt(i))) {
                    i++;
                }
                result.add(line.substring(start, i));
            }
        }

        return result;
    }

    private static OutputDescriptor getWalletDescriptor(Args args) {
        try {
            return OutputDescriptor.getOutputDescriptor(args.walletDescriptor);
        } catch(Exception e) {
            System.err.println("Invalid wallet descriptor: " + e.getMessage());
            System.exit(1);
            return null;
        }
    }

    private static byte[] getWalletRegistration(Args args) {
        try {
            return Utils.hexToBytes(args.walletRegistration);
        } catch(Exception e) {
            System.err.println("Invalid wallet registration: " + e.getMessage());
            System.exit(1);
            return null;
        }
    }

    public static void showSuccess(boolean success) {
        try {
            ObjectMapper objectMapper = new ObjectMapper();
            System.out.println(objectMapper.writeValueAsString(new Success(success)));
        } catch(JsonProcessingException e) {
            log.error("Failed to serialize error", e);
        }
    }

    public static void showValue(Object value) {
        try {
            ObjectMapper objectMapper = new ObjectMapper();
            System.out.println(objectMapper.writeValueAsString(value));
        } catch(JsonProcessingException e) {
            log.error("Failed to serialize error", e);
        }
    }

    public static void showErrorAndExit(String errorMessage) {
        try {
            ObjectMapper objectMapper = new ObjectMapper();
            System.err.println(objectMapper.writeValueAsString(new Error(errorMessage)));
            System.exit(1);
        } catch(JsonProcessingException e) {
            log.error("Failed to serialize error", e);
        }
    }

    private record Success(boolean success) {
    }

    private record Error(String error) {
    }
}
