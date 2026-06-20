import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.jline.terminal.Attributes;
import org.jline.terminal.Terminal;
import org.jline.terminal.TerminalBuilder;

public class Main {
    static class Job {
        int id;
        long pid;
        String command;
        String status;
        Process process;

        Job(int id, long pid, String command, String status, Process process) {
            this.id = id;
            this.pid = pid;
            this.command = command;
            this.status = status;
            this.process = process;
        }
    }

    public static void main(String[] args) throws Exception {
        Terminal terminal = TerminalBuilder.builder().system(true).build();
        Attributes originalAttributes = terminal.enterRawMode();
        File currentDirectory = new File(System.getProperty("user.dir")).getAbsoluteFile();
        Map<String, String> completionSpecs = new HashMap<>();
        List<Job> jobsList = new ArrayList<>();

        try {
            while (true) {
                String input = readInputLine(terminal, currentDirectory, completionSpecs, jobsList);
                if (input == null) {
                    break;
                }
                List<String> parts = parseArguments(input);
                boolean isBackground = false;
                if (!parts.isEmpty() && parts.get(parts.size() - 1).equals("&")) {
                    isBackground = true;
                    parts.remove(parts.size() - 1);
                }
                File stdoutRedirect = null;
                boolean appendStdout = false;
                File stderrRedirect = null;
                boolean appendStderr = false;

                for (int i = 0; i < parts.size() - 1; i++) {
                    String part = parts.get(i);
                    if (part.equals(">") || part.equals("1>") || part.equals("2>") ||
                        part.equals(">>") || part.equals("1>>") || part.equals("2>>")) {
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

                // Pipeline check must come FIRST so builtins like echo are
                // not dispatched before a | token is detected.
                if (parts.contains("|")) {
                    command = "|";
                }

                if (command.equals("exit")) {
                    break;
                }

                else if (command.equals("echo")) {
                    writeOutput(String.join(" ", parts.subList(1, parts.size())), stdoutRedirect, appendStdout);
                }

                else if (command.equals("pwd")) {
                    writeOutput(currentDirectory.getPath(), stdoutRedirect, appendStdout);
                }

                else if (command.equals("complete")) {
                    if (parts.size() > 2 && parts.get(1).equals("-p")) {
                        String completionCommand = parts.get(2);
                        String completerScript = completionSpecs.get(completionCommand);
                        if (completerScript == null) {
                            writeOutput("complete: " + completionCommand + ": no completion specification", stdoutRedirect, appendStdout);
                        } else {
                            writeOutput("complete -C '" + completerScript + "' " + completionCommand, stdoutRedirect, appendStdout);
                        }
                    } else if (parts.size() > 3 && parts.get(1).equals("-C")) {
                        completionSpecs.put(parts.get(3), parts.get(2));
                    } else if (parts.size() > 2 && parts.get(1).equals("-r")) {
                        completionSpecs.remove(parts.get(2));
                    }
                }

                else if (command.equals("jobs")) {
                    int lastIdx = jobsList.size() - 1;
                    int secondLastIdx = jobsList.size() - 2;
                    List<Job> doneJobs = new ArrayList<>();
                    for (int i = 0; i < jobsList.size(); i++) {
                        Job job = jobsList.get(i);
                        String marker;
                        if (i == lastIdx) marker = "+";
                        else if (i == secondLastIdx) marker = "-";
                        else marker = " ";
                        if (job.process.isAlive()) {
                            try { job.process.waitFor(50, TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) {}
                        }
                        if (job.process.isAlive()) {
                            writeOutput(String.format("[%d]%s  %-24s%s", job.id, marker, "Running", job.command), stdoutRedirect, appendStdout);
                        } else {
                            String doneCommand = job.command.endsWith(" &") ? job.command.substring(0, job.command.length() - 2) : job.command;
                            writeOutput(String.format("[%d]%s  %-24s%s", job.id, marker, "Done", doneCommand), stdoutRedirect, appendStdout);
                            doneJobs.add(job);
                        }
                    }
                    jobsList.removeAll(doneJobs);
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
                    if (arg.equals("echo") || arg.equals("exit") || arg.equals("type") ||
                        arg.equals("pwd") || arg.equals("cd") || arg.equals("complete") || arg.equals("jobs")) {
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

                else if (command.equals("|")) {
                    // Split parts at | tokens into segments
                    List<List<String>> segments = new ArrayList<>();
                    int segStart = 0;
                    for (int i = 0; i < parts.size(); i++) {
                        if (parts.get(i).equals("|")) {
                            segments.add(new ArrayList<>(parts.subList(segStart, i)));
                            segStart = i + 1;
                        }
                    }
                    segments.add(new ArrayList<>(parts.subList(segStart, parts.size())));

                    Set<String> builtinNames = new HashSet<>(Arrays.asList(
                        "echo", "type", "pwd", "cd", "exit", "jobs", "complete"));
                    boolean hasBuiltin = segments.stream()
                        .anyMatch(s -> !s.isEmpty() && builtinNames.contains(s.get(0)));

                    if (!hasBuiltin) {
                        // All external: use OS-level pipeline
                        List<ProcessBuilder> builders = new ArrayList<>();
                        for (int i = 0; i < segments.size(); i++) {
                            List<String> seg = segments.get(i);
                            ProcessBuilder pb = new ProcessBuilder(seg);
                            pb.directory(currentDirectory);
                            if (i == 0) pb.redirectInput(ProcessBuilder.Redirect.INHERIT);
                            if (i == segments.size() - 1) {
                                if (stdoutRedirect == null) pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
                                else if (appendStdout) pb.redirectOutput(ProcessBuilder.Redirect.appendTo(stdoutRedirect));
                                else pb.redirectOutput(stdoutRedirect);
                                if (stderrRedirect == null) pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                                else if (appendStderr) pb.redirectError(ProcessBuilder.Redirect.appendTo(stderrRedirect));
                                else pb.redirectError(stderrRedirect);
                            } else {
                                pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                            }
                            builders.add(pb);
                        }
                        List<Process> procs = ProcessBuilder.startPipeline(builders);
                        procs.get(procs.size() - 1).waitFor();
                    } else {
                        // Mixed pipeline with builtins: thread-based
                        int n = segments.size();
                        PipedInputStream[] pipeIns = new PipedInputStream[n - 1];
                        PipedOutputStream[] pipeOuts = new PipedOutputStream[n - 1];
                        for (int i = 0; i < n - 1; i++) {
                            pipeIns[i] = new PipedInputStream(65536);
                            pipeOuts[i] = new PipedOutputStream(pipeIns[i]);
                        }

                        final File fSR = stdoutRedirect;
                        final boolean fAS = appendStdout;
                        final File fER = stderrRedirect;
                        final boolean fAE = appendStderr;
                        final File fCD = currentDirectory;

                        List<Thread> mainThreads = new ArrayList<>();

                        for (int si = 0; si < n; si++) {
                            final List<String> seg = segments.get(si);
                            final String segCmd = seg.get(0);
                            final boolean segIsBuiltin = builtinNames.contains(segCmd);
                            final InputStream segIn = (si == 0) ? null : pipeIns[si - 1];
                            final OutputStream segOut = (si < n - 1) ? pipeOuts[si] : null;

                            Thread t = new Thread(() -> {
                                try {
                                    if (segIsBuiltin) {
                                        OutputStream outOS = segOut;
                                        if (outOS == null && fSR != null) {
                                            outOS = new java.io.FileOutputStream(fSR, fAS);
                                        }
                                        PrintStream ps = (outOS != null) ? new PrintStream(outOS) : System.out;

                                        // Drain stdin in daemon thread (builtins ignore stdin)
                                        if (segIn != null) {
                                            final InputStream drain = segIn;
                                            Thread drainT = new Thread(() -> {
                                                try {
                                                    byte[] buf = new byte[4096];
                                                    while (drain.read(buf) != -1) {}
                                                    drain.close();
                                                } catch (IOException ignored) {}
                                            });
                                            drainT.setDaemon(true);
                                            drainT.start();
                                        }

                                        if (segCmd.equals("echo")) {
                                            ps.println(String.join(" ", seg.subList(1, seg.size())));
                                        } else if (segCmd.equals("type")) {
                                            if (seg.size() > 1) {
                                                String arg = seg.get(1);
                                                Set<String> bn = new HashSet<>(Arrays.asList(
                                                    "echo", "type", "pwd", "cd", "exit", "jobs", "complete"));
                                                if (bn.contains(arg)) {
                                                    ps.println(arg + " is a shell builtin");
                                                } else {
                                                    String pathEnv = System.getenv("PATH");
                                                    boolean found = false;
                                                    for (String dir : pathEnv.split(File.pathSeparator)) {
                                                        File f = new File(dir + File.separator + arg);
                                                        if (f.exists() && f.canExecute()) {
                                                            ps.println(arg + " is " + f.getPath());
                                                            found = true;
                                                            break;
                                                        }
                                                    }
                                                    if (!found) ps.println(arg + ": not found");
                                                }
                                            }
                                        } else if (segCmd.equals("pwd")) {
                                            ps.println(fCD.getPath());
                                        }

                                        ps.flush();
                                        if (segOut != null) segOut.close();
                                    } else {
                                        // External command in pipeline
                                        ProcessBuilder pb = new ProcessBuilder(seg);
                                        pb.directory(fCD);

                                        if (segIn == null) {
                                            pb.redirectInput(ProcessBuilder.Redirect.INHERIT);
                                        } else {
                                            pb.redirectInput(ProcessBuilder.Redirect.PIPE);
                                        }
                                        if (segOut == null) {
                                            if (fSR == null) pb.redirectOutput(ProcessBuilder.Redirect.INHERIT);
                                            else if (fAS) pb.redirectOutput(ProcessBuilder.Redirect.appendTo(fSR));
                                            else pb.redirectOutput(fSR);
                                            if (fER == null) pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                                            else if (fAE) pb.redirectError(ProcessBuilder.Redirect.appendTo(fER));
                                            else pb.redirectError(fER);
                                        } else {
                                            pb.redirectOutput(ProcessBuilder.Redirect.PIPE);
                                            pb.redirectError(ProcessBuilder.Redirect.INHERIT);
                                        }

                                        Process p = pb.start();

                                        if (segIn != null) {
                                            final InputStream bridgeIn = segIn;
                                            final OutputStream procStdin = p.getOutputStream();
                                            Thread bt = new Thread(() -> {
                                                try {
                                                    byte[] buf = new byte[8192];
                                                    int len;
                                                    while ((len = bridgeIn.read(buf)) != -1) {
                                                        procStdin.write(buf, 0, len);
                                                        procStdin.flush();
                                                    }
                                                    procStdin.close();
                                                } catch (IOException e) {
                                                    try { procStdin.close(); } catch (IOException ex) {}
                                                }
                                            });
                                            bt.setDaemon(true);
                                            bt.start();
                                        }

                                        if (segOut != null) {
                                            final InputStream procOut = p.getInputStream();
                                            final OutputStream bridgeOut = segOut;
                                            Thread bt = new Thread(() -> {
                                                try {
                                                    byte[] buf = new byte[8192];
                                                    int len;
                                                    while ((len = procOut.read(buf)) != -1) {
                                                        bridgeOut.write(buf, 0, len);
                                                    }
                                                    bridgeOut.close();
                                                } catch (IOException e) {
                                                    try { bridgeOut.close(); } catch (IOException ex) {}
                                                }
                                            });
                                            bt.setDaemon(true);
                                            bt.start();
                                        }

                                        p.waitFor();
                                    }
                                } catch (Exception ignored) {}
                            });
                            mainThreads.add(t);
                            t.start();
                        }

                        for (Thread t : mainThreads) t.join();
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
                            if (isBackground) {
                                long pid = process.pid();
                                int jobNumber = jobsList.size() + 1;
                                String commandString = String.join(" ", parts) + " &";
                                jobsList.add(new Job(jobNumber, pid, commandString, "Running", process));
                                System.out.println("[" + jobNumber + "] " + pid);
                            } else {
                                process.waitFor();
                            }

                            break;
                        }
                    }

                    if (!found) {
                        System.out.println(input + ": command not found");
                    }
                }
            }
        } finally {
            terminal.setAttributes(originalAttributes);
        }
    }

    private static void reapJobs(List<Job> jobsList, Terminal terminal) {
        int lastIdx = jobsList.size() - 1;
        int secondLastIdx = jobsList.size() - 2;
        List<Job> doneJobs = new ArrayList<>();
        for (int i = 0; i < jobsList.size(); i++) {
            Job job = jobsList.get(i);
            if (job.process.isAlive()) {
                try { job.process.waitFor(50, TimeUnit.MILLISECONDS); } catch (InterruptedException ignored) {}
            }
            if (!job.process.isAlive()) {
                String marker;
                if (i == lastIdx) marker = "+";
                else if (i == secondLastIdx) marker = "-";
                else marker = " ";
                String doneCommand = job.command.endsWith(" &") ? job.command.substring(0, job.command.length() - 2) : job.command;
                String line = String.format("[%d]%s  %-24s%s", job.id, marker, "Done", doneCommand);
                if (terminal != null) {
                    terminal.writer().println(line);
                    terminal.writer().flush();
                } else {
                    System.out.println(line);
                }
                doneJobs.add(job);
            }
        }
        jobsList.removeAll(doneJobs);
    }

    private static void createOrTruncateFile(File file, boolean append) throws Exception {
        try (PrintStream ignored = new PrintStream(new java.io.FileOutputStream(file, append))) {
        }
    }

    private static String readInputLine(Terminal terminal, File currentDirectory,
            Map<String, String> completionSpecs, List<Job> jobsList) throws Exception {
        StringBuilder input = new StringBuilder();
        String pendingCompletionPrefix = null;
        String pendingFilenamePrefix = null;
        String pendingRegisteredPrefix = null;
        reapJobs(jobsList, terminal);
        terminal.writer().print("$ ");
        terminal.writer().flush();

        while (true) {
            int ch = terminal.reader().read();

            if (ch == -1 || ch == 4) {
                return null;
            } else if (ch == '\r' || ch == '\n') {
                terminal.writer().println();
                terminal.writer().flush();
                return input.toString();
            } else if (ch == '\t') {
                if (containsWhitespace(input)) {
                    String nextRegisteredPrefix = completeRegistered(input, terminal, completionSpecs, pendingRegisteredPrefix);
                    if (nextRegisteredPrefix != null) {
                        pendingRegisteredPrefix = nextRegisteredPrefix;
                        pendingFilenamePrefix = null;
                    } else {
                        pendingFilenamePrefix = completeFilename(input, terminal, currentDirectory, pendingFilenamePrefix);
                        pendingRegisteredPrefix = null;
                    }
                    pendingCompletionPrefix = null;
                } else {
                    pendingCompletionPrefix = completeCommand(input, terminal, pendingCompletionPrefix);
                    pendingFilenamePrefix = null;
                    pendingRegisteredPrefix = null;
                }
            } else if (ch == 127 || ch == 8) {
                if (input.length() > 0) {
                    input.deleteCharAt(input.length() - 1);
                    terminal.writer().print("\b \b");
                    terminal.writer().flush();
                }
                pendingCompletionPrefix = null;
                pendingFilenamePrefix = null;
                pendingRegisteredPrefix = null;
            } else {
                input.append((char) ch);
                terminal.writer().print((char) ch);
                terminal.writer().flush();
                pendingCompletionPrefix = null;
                pendingFilenamePrefix = null;
                pendingRegisteredPrefix = null;
            }
        }
    }

    private static String completeRegistered(StringBuilder input, Terminal terminal,
            Map<String, String> completionSpecs, String pendingRegisteredPrefix) throws Exception {
        String text = input.toString();
        List<String> parts = parseArguments(text);
        if (parts.isEmpty()) {
            return null;
        }

        String completerScript = completionSpecs.get(parts.get(0));
        if (completerScript == null) {
            return null;
        }

        int prefixStart = input.length();
        while (prefixStart > 0 && !Character.isWhitespace(input.charAt(prefixStart - 1))) {
            prefixStart--;
        }
        String currentWord = input.substring(prefixStart);
        String previousWord = "";
        if (!text.endsWith(" ") && parts.size() > 1) {
            previousWord = parts.get(parts.size() - 2);
        } else if (text.endsWith(" ") && parts.size() > 0) {
            previousWord = parts.get(parts.size() - 1);
        }

        ProcessBuilder pb = new ProcessBuilder(completerScript, parts.get(0), currentWord, previousWord);
        Map<String, String> env = pb.environment();
        String compLine = input.toString();
        int compPoint = compLine.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        env.put("COMP_LINE", compLine);
        env.put("COMP_POINT", String.valueOf(compPoint));

        Process process = pb.redirectError(ProcessBuilder.Redirect.INHERIT).start();
        List<String> candidates = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.isEmpty()) {
                    candidates.add(line);
                }
            }
        }
        process.waitFor();

        if (candidates.isEmpty()) {
            terminal.writer().print('\007');
            terminal.writer().flush();
            return "";
        }

        if (candidates.size() == 1) {
            String candidate = candidates.get(0);
            String completion;
            if (candidate.startsWith(currentWord)) {
                completion = candidate.substring(currentWord.length()) + " ";
            } else {
                completion = candidate + " ";
            }
            input.append(completion);
            terminal.writer().print(completion);
            terminal.writer().flush();
            return "";
        }

        String lcp = longestCommonPrefix(candidates);
        if (lcp.startsWith(currentWord) && lcp.length() > currentWord.length()) {
            String completion = lcp.substring(currentWord.length());
            input.append(completion);
            terminal.writer().print(completion);
            terminal.writer().flush();
            return "";
        }

        String token = text;
        if (token.equals(pendingRegisteredPrefix)) {
            Collections.sort(candidates);
            terminal.writer().println();
            terminal.writer().println(String.join("  ", candidates));
            terminal.writer().print("$ " + input);
            terminal.writer().flush();
            return "";
        } else {
            terminal.writer().print('\007');
            terminal.writer().flush();
            return token;
        }
    }

    private static boolean containsWhitespace(StringBuilder input) {
        for (int i = 0; i < input.length(); i++) {
            if (Character.isWhitespace(input.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    private static String completeFilename(StringBuilder input, Terminal terminal,
            File currentDirectory, String pendingFilenamePrefix) {
        int prefixStart = input.length();
        while (prefixStart > 0 && !Character.isWhitespace(input.charAt(prefixStart - 1))) {
            prefixStart--;
        }

        String token = input.substring(prefixStart);
        int pathSeparatorIndex = token.lastIndexOf('/');
        String pathPrefix = "";
        String namePrefix = token;
        File searchDirectory = currentDirectory;

        if (pathSeparatorIndex != -1) {
            pathPrefix = token.substring(0, pathSeparatorIndex + 1);
            namePrefix = token.substring(pathSeparatorIndex + 1);
            searchDirectory = new File(pathPrefix);
            if (!searchDirectory.isAbsolute()) {
                searchDirectory = new File(currentDirectory, pathPrefix);
            }
        }

        File[] files = searchDirectory.listFiles();
        if (files == null) {
            terminal.writer().print('\007');
            terminal.writer().flush();
            return null;
        }

        List<File> matches = new ArrayList<>();
        for (File file : files) {
            if (file.getName().startsWith(namePrefix)) {
                matches.add(file);
            }
        }

        if (matches.isEmpty()) {
            terminal.writer().print('\007');
            terminal.writer().flush();
            return null;
        }

        if (matches.size() > 1) {
            List<String> matchNames = new ArrayList<>();
            for (File file : matches) {
                matchNames.add(file.getName());
            }
            String commonPrefix = longestCommonPrefix(matchNames);
            if (commonPrefix.length() > namePrefix.length()) {
                String completion = commonPrefix.substring(namePrefix.length());
                input.append(completion);
                terminal.writer().print(completion);
                terminal.writer().flush();
                return null;
            }
        }

        if (matches.size() > 1 && token.equals(pendingFilenamePrefix)) {
            List<String> displayNames = new ArrayList<>();
            for (File file : matches) {
                displayNames.add(file.getName() + (file.isDirectory() ? "/" : ""));
            }
            Collections.sort(displayNames);
            terminal.writer().println();
            terminal.writer().println(String.join("  ", displayNames));
            terminal.writer().print("$ " + input);
            terminal.writer().flush();
            return null;
        }

        if (matches.size() > 1) {
            terminal.writer().print('\007');
            terminal.writer().flush();
            return token;
        }

        File match = matches.get(0);
        String completedToken = pathPrefix + match.getName();
        String completion = completedToken.substring(token.length());
        if (match.isDirectory()) {
            completion += "/";
        } else {
            completion += " ";
        }
        input.append(completion);
        terminal.writer().print(completion);
        terminal.writer().flush();
        return null;
    }

    private static String completeCommand(StringBuilder input, Terminal terminal, String pendingCompletionPrefix) {
        if (input.isEmpty()) {
            return null;
        }

        String prefix = input.toString();
        List<String> matches = new ArrayList<>();
        for (String command : completionCandidates()) {
            if (command.startsWith(prefix)) {
                matches.add(command);
            }
        }

        if (matches.size() == 1) {
            String match = matches.get(0);
            String completion = match.substring(prefix.length()) + " ";
            input.append(completion);
            terminal.writer().print(completion);
            terminal.writer().flush();
            return null;
        }

        if (matches.size() > 1) {
            String commonPrefix = longestCommonPrefix(matches);
            if (commonPrefix.length() > prefix.length()) {
                String completion = commonPrefix.substring(prefix.length());
                input.append(completion);
                terminal.writer().print(completion);
                terminal.writer().flush();
                return null;
            }
        }

        if (matches.size() > 1 && prefix.equals(pendingCompletionPrefix)) {
            Collections.sort(matches);
            terminal.writer().println();
            terminal.writer().println(String.join("  ", matches));
            terminal.writer().print("$ " + input);
            terminal.writer().flush();
            return null;
        }

        terminal.writer().print('\007');
        terminal.writer().flush();
        return matches.size() > 1 ? prefix : null;
    }

    private static String longestCommonPrefix(List<String> values) {
        if (values.isEmpty()) {
            return "";
        }
        String prefix = values.get(0);
        for (String value : values) {
            while (!value.startsWith(prefix)) {
                prefix = prefix.substring(0, prefix.length() - 1);
            }
        }
        return prefix;
    }

    private static Set<String> completionCandidates() {
        Set<String> candidates = new LinkedHashSet<>(List.of("echo", "exit"));
        String pathEnv = System.getenv("PATH");
        if (pathEnv == null || pathEnv.isEmpty()) {
            return candidates;
        }
        for (String dir : pathEnv.split(File.pathSeparator)) {
            File directory = new File(dir);
            File[] files = directory.listFiles();
            if (files == null) {
                continue;
            }
            for (File file : files) {
                if (file.isFile() && file.canExecute()) {
                    candidates.add(file.getName());
                }
            }
        }
        return candidates;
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
