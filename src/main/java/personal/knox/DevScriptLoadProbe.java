package personal.knox;

import java.nio.file.Files;
import java.nio.file.Path;

/** Bounded startup diagnostics, enabled only by the existing disposable dev scenario. */
final class DevScriptLoadProbe {
    static void start() {
        try {
            Class<?> fsType = Class.forName("zombie.ZomboidFileSystem");
            Object fs = fsType.getField("instance").get(null);
            Path cache = Path.of(String.valueOf(fsType.getMethod("getCacheDir").invoke(fs)));
            if (!Files.isRegularFile(cache.resolve("Lua/PersonalKnox-dev-scenario.txt"))) return;
            Path config = cache.resolve("debuglog.cfg");
            if (Files.isRegularFile(config)) {
                // Engine logging initializes before -cachedir is applied on this build.
                // Reload only the explicit dev-cache profile; do not touch normal userdata.
                Class<?> logType = Class.forName("zombie.debug.DebugLog");
                Object logger = logType.getMethod("getInstance").invoke(null);
                logType.getMethod("loadDebugConfig", String.class).invoke(logger, config.toString());
            }
            Thread probe = new Thread(DevScriptLoadProbe::observe, "PersonalKnox-dev-script-probe");
            probe.setDaemon(true);
            probe.start();
        } catch (ReflectiveOperationException | RuntimeException error) {
            System.out.println("[PersonalKnox][load-probe] unavailable: " + error.getClass().getSimpleName());
        }
    }

    private static void observe() {
        String last = "";
        try {
            // No reflection or polling in the game update loop; at most 20 samples.
            for (int sample = 0; sample < 20; sample++) {
                Thread.sleep(15_000);
                Class<?> type = Class.forName("zombie.scripting.ScriptManager");
                Object manager = type.getField("instance").get(null);
                String file = String.valueOf(type.getField("currentFileName").get(manager));
                if (!"null".equals(file) && !file.isBlank() && !file.equals(last)) {
                    System.out.println("[PersonalKnox][load-probe] currentFile=" + file);
                    inspectInput(type, manager, file);
                    last = file;
                }
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (ReflectiveOperationException | RuntimeException error) {
            System.out.println("[PersonalKnox][load-probe] stopped: " + error.getClass().getSimpleName());
        }
    }

    private static void inspectInput(Class<?> type, Object manager, String file) {
        try {
            Class<?> fsType = Class.forName("zombie.ZomboidFileSystem");
            Object fs = fsType.getField("instance").get(null);
            String resolved = String.valueOf(fsType.getMethod("getString", String.class).invoke(fs, file));
            System.out.println("[PersonalKnox][load-probe] resolvedFile=" + resolved);
            var field = type.getDeclaredField("buf");
            field.setAccessible(true);
            String input = String.valueOf(field.get(manager));
            int opened = 0, closed = 0;
            for (int i = 0; i < input.length(); i++) {
                if (input.charAt(i) == '{') opened++;
                if (input.charAt(i) == '}') closed++;
            }
            String prefix = input.substring(0, Math.min(100, input.length())).replace('\n', ' ');
            String suffix = input.substring(Math.max(0, input.length() - 100)).replace('\n', ' ');
            System.out.println("[PersonalKnox][load-probe] input length=" + input.length()
                    + " braces=" + opened + "/" + closed + " prefix=" + prefix + " suffix=" + suffix);
        } catch (ReflectiveOperationException | RuntimeException error) {
            System.out.println("[PersonalKnox][load-probe] input unavailable: " + error.getClass().getSimpleName());
        }
    }

    private DevScriptLoadProbe() { }
}
