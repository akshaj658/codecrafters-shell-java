import java.io.File;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Scanner;

public class Main {
    public static void main(String[] args) throws Exception {
        Scanner sc = new Scanner(System.in);
        File currentDirectory = new File(System.getProperty("user.dir")).getAbsoluteFile();

        while (true) {
            System.out.print("$ ");
            String input = sc.nextLine();
            List<String> parts = parseArguments(input);
            File stdoutRedirect = null;

            for (int i = 0; i < parts.size() - 1; i++) {
                if (parts.get(i).equals(">") || parts.get(i).equals("1>")) {
                    stdoutRedirect = new File(parts.get(i + 1));
                    if (!stdoutRedirect.isAbsolute()) {
                        stdoutRedirect = new File(currentDirectory, parts.get(i + 1));
                    }
                    parts.remove(i + 1);
                    parts.remove(i);
                    break;
                }
            }

            if (parts.isEmpty()) {
                continue;
            }

            String command = parts.get(0);

            if (command.equals("exit")) {
                break;
            }

            else if (command.equals("echo")) {
                writeOutput(String.join(" ", parts.subList(1, parts.size())), stdoutRedirect);
            }

            else if (command.equals("pwd")) {
                writeOutput(currentDirectory.getPath(), stdoutRedirect);
            }

            else if (command.equals("cd") && parts.size() > 1) {
                String arg = parts.get(1);
                File nextDirectory;
                if (arg.equals("~")) {
                    nextDirectory = new File(System.getenv("HOME"));
                } else {
                    nextDirectory = new File(arg);
                }

                if (!nextDirectory.isAbsolute()) {
                    nextDirectory = new File(currentDirectory, arg);
                }

                if (nextDirectory.exists() && nextDirectory.isDirectory()) {
                    currentDirectory = nextDirectory.getCanonicalFile();
                } else {
                    System.out.println("cd: " + arg + ": No such file or directory");
                }
            }

            else if (command.equals("type") && parts.size() > 1) {
                String arg = parts.get(1);

                if (arg.equals("echo") || arg.equals("exit") || arg.equals("type") || arg.equals("pwd") || arg.equals("cd")) {
                    writeOutput(arg + " is a shell builtin", stdoutRedirect);
                } else {
                    String pathEnv = System.getenv("PATH");
                    String[] dirs = pathEnv.split(File.pathSeparator);

                    boolean found = false;

                    for (String dir : dirs) {
                        String fullPath = dir + File.separator + arg;
                        File file = new File(fullPath);

                        if (file.exists() && file.canExecute()) {
                            writeOutput(arg + " is " + fullPath, stdoutRedirect);
                            found = true;
                            break;
                        }
                    }

                    if (!found) {
                        System.out.println(arg + ": not found");
                    }
                }
            }

            else {
                String pathEnv = System.getenv("PATH");
                String[] dirs = pathEnv.split(File.pathSeparator);

                boolean found = false;

                for (String dir : dirs) {
                    String fullPath = dir + File.separator + command;
                    File file = new File(fullPath);

                    if (file.exists() && file.canExecute()) {
                        found = true;

                        List<String> commandParts = new ArrayList<>(parts);
                        commandParts.set(0, fullPath);

                        ProcessBuilder pb = new ProcessBuilder(commandParts);
                        pb.directory(currentDirectory);
                        if (stdoutRedirect == null) {
                            pb.inheritIO();
                        } else {
                            pb.redirectInput(ProcessBuilder.Redirect.INHERIT);
                            pb.redirectOutput(stdoutRedirect);
                            pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                        }

                        Process process = pb.start();
                        process.waitFor();

                        break;
                    }
                }

                if (!found) {
                    System.out.println(input + ": command not found");
                }
            }
        }
    }

    private static void writeOutput(String output, File stdoutRedirect) throws Exception {
        if (stdoutRedirect == null) {
            System.out.println(output);
            return;
        }

        try (PrintStream out = new PrintStream(stdoutRedirect)) {
            out.println(output);
        }
    }

    private static List<String> parseArguments(String input) {
        List<String> parts = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inSingleQuotes = false;
        boolean inDoubleQuotes = false;
        boolean hasCurrent = false;

        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);

            if (c == '\\' && inDoubleQuotes && i + 1 < input.length()
                    && (input.charAt(i + 1) == '"' || input.charAt(i + 1) == '\\')) {
                current.append(input.charAt(i + 1));
                hasCurrent = true;
                i++;
            } else if (c == '\\' && !inSingleQuotes && !inDoubleQuotes && i + 1 < input.length()) {
                current.append(input.charAt(i + 1));
                hasCurrent = true;
                i++;
            } else if (c == '\'' && !inDoubleQuotes) {
                inSingleQuotes = !inSingleQuotes;
                hasCurrent = true;
            } else if (c == '"' && !inSingleQuotes) {
                inDoubleQuotes = !inDoubleQuotes;
                hasCurrent = true;
            } else if (Character.isWhitespace(c) && !inSingleQuotes && !inDoubleQuotes) {
                if (hasCurrent) {
                    parts.add(current.toString());
                    current.setLength(0);
                    hasCurrent = false;
                }
            } else {
                current.append(c);
                hasCurrent = true;
            }
        }

        if (hasCurrent) {
            parts.add(current.toString());
        }

        return parts;
    }
}
