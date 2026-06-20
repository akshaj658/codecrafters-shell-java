import java.io.File;
import java.util.Scanner;

public class Main {
    public static void main(String[] args) throws Exception {
        Scanner sc = new Scanner(System.in);
        File currentDirectory = new File(System.getProperty("user.dir")).getAbsoluteFile();

        while (true) {
            System.out.print("$ ");
            String input = sc.nextLine();

            if (input.equals("exit")) {
                break;
            }

            else if (input.startsWith("echo ")) {
                System.out.println(input.substring(5));
            }

            else if (input.equals("pwd")) {
                System.out.println(currentDirectory.getPath());
            }

            else if (input.startsWith("cd ")) {
                String arg = input.substring(3);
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

            else if (input.startsWith("type ")) {
                String arg = input.substring(5);

                if (arg.equals("echo") || arg.equals("exit") || arg.equals("type") || arg.equals("pwd") || arg.equals("cd")) {
                    System.out.println(arg + " is a shell builtin");
                } else {
                    String pathEnv = System.getenv("PATH");
                    String[] dirs = pathEnv.split(File.pathSeparator);

                    boolean found = false;

                    for (String dir : dirs) {
                        String fullPath = dir + File.separator + arg;
                        File file = new File(fullPath);

                        if (file.exists() && file.canExecute()) {
                            System.out.println(arg + " is " + fullPath);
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
                String[] parts = input.split(" ");
                String command = parts[0];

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
                        pb.inheritIO();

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
}
