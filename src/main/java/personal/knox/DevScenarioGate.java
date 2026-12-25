package personal.knox;

import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Security/performance gate for diagnostics which are meaningful only in the
 * disposable launcher scenario.  The normal game profile never creates this
 * nonce-bearing file, so no world inspection can be reached from Lua there.
 */
final class DevScenarioGate {
    private static final String FILE = "Lua/PersonalKnox-dev-scenario.txt";

    static boolean enabled() {
        try {
            Class<?> fsType = Class.forName("zombie.ZomboidFileSystem");
            Object fs = fsType.getField("instance").get(null);
            Path path = Path.of(String.valueOf(fsType.getMethod("getCacheDir").invoke(fs))).resolve(FILE);
            if (!Files.isRegularFile(path)) return false;
            var lines = Files.readAllLines(path);
            return lines.size() >= 5
                    && "PersonalKnoxDevScenario1".equals(lines.get(0))
                    && lines.get(1).matches("PersonalKnox-scenario-[0-9a-f]+")
                    && lines.get(2).matches("[0-9a-f]{32}")
                    && ("armed".equals(lines.get(4)) || "loading".equals(lines.get(4)));
        } catch (ReflectiveOperationException | RuntimeException | java.io.IOException ignored) {
            return false;
        }
    }

    private DevScenarioGate() { }
}
