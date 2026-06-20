import java.io.File;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;
import org.jline.reader.Candidate;
import org.jline.reader.Completer;
import org.jline.reader.CompletingParsedLine;
import org.jline.reader.EndOfFileException;
import org.jline.reader.LineReader;
import org.jline.reader.LineReaderBuilder;
import org.jline.reader.Parser;
import org.jline.reader.Parser.ParseContext;
import org.jline.reader.UserInterruptException;
import org.jline.terminal.Terminal;
import org.jline.terminal.TerminalBuilder;

public class Main {
    public static void main(String[] args) throws Exception {
        Completer builtinCompleter = (reader, line, candidates) -> {
            if (line.wordIndex() != 0) {
                return;
            }

            String word = line.word();
            for (String builtin : List.of("echo", "exit")) {
                if (builtin.startsWith(word)) {
                    candidates.add(new Candidate(builtin, builtin, null, null, " ", null, true));
                }
            }
        };
        Terminal terminal = TerminalBuilder.builder().system(true).build();
        LineReader lineReader = LineReaderBuilder.builder()
                .terminal(terminal)
                .completer(builtinCompleter)
                .parser(new RawParser())
                .build();
        File currentDirectory = new File(System.getProperty("user.dir")).getAbsoluteFile();

        while (true) {
            String input;
            try {
                input = lineReader.readLine("$ ");
            } catch (UserInterruptException e) {
                continue;
            } catch (EndOfFileException e) {
                break;
            }
            List<String> parts = parseArguments(input);
            File stdoutRedirect = null;
            boolean appendStdout = false;
            File stderrRedirect = null;
            boolean appendStderr = false;

            for (int i = 0; i < parts.size() - 1; i++) {
                String part = parts.get(i);
                if (part.equals(">") || part.equals("1>") || part.equals("2>") || part.equals(">>") || part.equals("1>>") || part.equals("2>>")) {
                    File redirectTarget = new File(parts.get(i + 1));
                    if (!redirectTarget.isAbsolute()) {
                        redirectTarget = new File(currentDirectory, parts.get(i + 1));
                    }
                    if (part.equals("2>") || part.equals("2>>")) {
                        stderrRedirect = redirectTarget;
                        appendStderr = part.equals("2>>");
                    } else {
                        stdoutRedirect = redirectTarget;
                        appendStdout = part.equals(">>") || part.equals("1>>");
                    }
                    parts.remove(i + 1);
                    parts.remove(i);
                    i--;
                }
            }

            if (stderrRedirect != null) {
                createOrTruncateFile(stderrRedirect, appendStderr);
            }

            if (parts.isEmpty()) {
                continue;
            }

            String command = parts.get(0);

            if (command.equals("exit")) {
                break;
            }

            else if (command.equals("echo")) {
                writeOutput(String.join(" ", parts.subList(1, parts.size())), stdoutRedirect, appendStdout);
            }

            else if (command.equals("pwd")) {
                writeOutput(currentDirectory.getPath(), stdoutRedirect, appendStdout);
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
                    writeOutput(arg + " is a shell builtin", stdoutRedirect, appendStdout);
                } else {
                    String pathEnv = System.getenv("PATH");
                    String[] dirs = pathEnv.split(File.pathSeparator);

                    boolean found = false;

                    for (String dir : dirs) {
                        String fullPath = dir + File.separator + arg;
                        File file = new File(fullPath);

                        if (file.exists() && file.canExecute()) {
                            writeOutput(arg + " is " + fullPath, stdoutRedirect, appendStdout);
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

                        ProcessBuilder pb = new ProcessBuilder(parts);
                        pb.directory(currentDirectory);
                        pb.redirectInput(ProcessBuilder.Redirect.INHERIT);
                        if (stdoutRedirect == null) {
                            pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
                        } else if (appendStdout) {
                            pb.redirectOutput(ProcessBuilder.Redirect.appendTo(stdoutRedirect));
                        } else {
                            pb.redirectOutput(stdoutRedirect);
                        }
                        if (stderrRedirect == null) {
                            pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                        } else if (appendStderr) {
                            pb.redirectError(ProcessBuilder.Redirect.appendTo(stderrRedirect));
                        } else {
                            pb.redirectError(stderrRedirect);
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

    private static class RawParser implements Parser {
        @Override
        public CompletingParsedLine parse(String line, int cursor, ParseContext context) {
            return new CompletingParsedLine() {
                @Override
                public String word() {
                    int start = wordCursorStart(line, cursor);
                    return line.substring(start, cursor);
                }

                @Override
                public int wordCursor() {
                    return cursor - wordCursorStart(line, cursor);
                }

                @Override
                public int wordIndex() {
                    return line.substring(0, wordCursorStart(line, cursor)).trim().isEmpty() ? 0 : 1;
                }

                @Override
                public List<String> words() {
                    return List.of(word());
                }

                @Override
                public String line() {
                    return line;
                }

                @Override
                public int cursor() {
                    return cursor;
                }

                @Override
                public CharSequence escape(CharSequence candidate, boolean complete) {
                    return candidate;
                }

                @Override
                public int rawWordCursor() {
                    return wordCursor();
                }

                @Override
                public int rawWordLength() {
                    int start = wordCursorStart(line, cursor);
                    int end = cursor;
                    while (end < line.length() && !Character.isWhitespace(line.charAt(end))) {
                        end++;
                    }
                    return end - start;
                }
            };
        }

        private int wordCursorStart(String line, int cursor) {
            int start = cursor;
            while (start > 0 && !Character.isWhitespace(line.charAt(start - 1))) {
                start--;
            }
            return start;
        }
    }

    private static void createOrTruncateFile(File file, boolean append) throws Exception {
        try (PrintStream ignored = new PrintStream(new java.io.FileOutputStream(file, append))) {
        }
    }

    private static void writeOutput(String output, File stdoutRedirect, boolean append) throws Exception {
        if (stdoutRedirect == null) {
            System.out.println(output);
            return;
        }

        try (PrintStream out = new PrintStream(new java.io.FileOutputStream(stdoutRedirect, append))) {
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
