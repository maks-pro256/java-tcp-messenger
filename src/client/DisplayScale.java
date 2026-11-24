package client;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

record DisplayScale(double plasmaScale, double compositorScale) {
    private static final Pattern KDE_DESKTOP = Pattern.compile("(?:^|:)KDE(?:$|:)", Pattern.CASE_INSENSITIVE);
    private static final Pattern ANSI_COLOR = Pattern.compile("\u001b\\[[0-9;]*m");
    private static final Pattern OUTPUT = Pattern.compile("(?m)^Output:");
    private static final Pattern ENABLED = Pattern.compile("\\b(?:enabled|disable unsupported)\\b");
    private static final Pattern CONNECTED = Pattern.compile("\\bconnected\\b");
    private static final Pattern PRIORITY = Pattern.compile("\\bpriority\\h+([1-9][0-9]{0,8})\\b");
    private static final Pattern SCALE = Pattern.compile("(?m)^\\h*Scale:\\h*([0-9]+(?:[.,][0-9]+)?)\\h*$");

    static DisplayScale detect() {
        String desktop = System.getenv("XDG_CURRENT_DESKTOP");
        if (desktop == null || !KDE_DESKTOP.matcher(desktop).find()
                || !"wayland".equals(System.getenv("XDG_SESSION_TYPE"))) {
            return new DisplayScale(0, 1);
        }

        double scale = readPlasmaScale(run("kscreen-doctor", "-o"));
        if (scale > 0) {
            double xwaylandScale = parseFactor(run("kreadconfig6", "--file", "kwinrc",
                    "--group", "Xwayland", "--key", "Scale", "--default", "1"));
            // KWin maps XWayland coordinates to logical units before scaling to the output.
            return new DisplayScale(scale, xwaylandScale > 0 ? scale / xwaylandScale : 1);
        }
        return new DisplayScale(scale, 1);
    }

    double systemFactor(double javaFactor) {
        return plasmaScale > 0 ? plasmaScale : javaFactor;
    }

    static double readPlasmaScale(String output) {
        double selected = 0;
        int bestPriority = Integer.MAX_VALUE;
        String[] displays = OUTPUT.split(ANSI_COLOR.matcher(output).replaceAll(""));
        for (int index = 1; index < displays.length; index++) {
            String display = displays[index];
            String header = display.split("Modes:", 2)[0];
            if (!ENABLED.matcher(header).find() || !CONNECTED.matcher(header).find()) {
                continue;
            }
            var priority = PRIORITY.matcher(header);
            int rank = priority.find() ? Integer.parseInt(priority.group(1)) : Integer.MAX_VALUE;
            var scale = SCALE.matcher(display);
            double factor = scale.find() ? parseFactor(scale.group(1)) : 0;
            if (factor > 0 && (selected == 0 || rank < bestPriority)) {
                selected = factor;
                bestPriority = rank;
            }
        }
        return selected;
    }

    private static double parseFactor(String value) {
        try {
            double factor = Double.parseDouble(value.strip().replace(',', '.'));
            return factor > 0 && Double.isFinite(factor) ? factor : 0;
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private static String run(String... command) {
        Process process = null;
        try {
            ProcessBuilder builder = new ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD);
            builder.environment().put("LC_ALL", "C");
            process = builder.start();
            try (var output = process.getInputStream()) {
                // Drain stdout while the command runs, including long lists of display modes.
                FutureTask<String> read = new FutureTask<>(() -> new String(output.readAllBytes(), StandardCharsets.UTF_8));
                Thread reader = new Thread(read, command[0] + "-output");
                reader.setDaemon(true);
                reader.start();
                if (process.waitFor(2, TimeUnit.SECONDS) && process.exitValue() == 0) {
                    return read.get(1, TimeUnit.SECONDS);
                }
                process.destroyForcibly();
            }
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        } catch (IOException | ExecutionException | TimeoutException ignored) {
            // Java's display scale remains available when KDE tools are unavailable.
        } finally {
            if (process != null && process.isAlive()) {
                process.destroyForcibly();
            }
        }
        return "";
    }
}
