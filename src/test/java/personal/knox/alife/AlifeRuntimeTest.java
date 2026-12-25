package personal.knox.alife;

public final class AlifeRuntimeTest {
    public static void run() {
        var runtime = new AlifeRuntime();
        runtime.submit("s1", "own", 1, 90, 2, "REGROUP", 10, 10, 0, 50, 50);
        assert runtime.squadCount() == 1;
        assert runtime.actorCount() == 1 : "strategic representative must be registered";
        var summary = runtime.tick(1000, 10, 10, 0, 8);
        assert summary.contains("NEAR_SQUAD") : summary;
        runtime.submit("s1", "own", 1, 80, 2, "REGROUP", 12, 12, 0, 50, 50);
        assert runtime.squadCount() == 1;
        assert runtime.actorSnapshot().get(0).revision() == 2 : "position update must be versioned";
        assert runtime.materializing("s1");
        assert runtime.active("s1");
        assert runtime.dormant("s1");
        assert runtime.actorSnapshot().get(0).lifecycle() == AlifeActorRecord.Lifecycle.DORMANT;
        try {
            var directory = java.nio.file.Files.createTempDirectory("personal-knox-alife-actors");
            var database = new personal.knox.db.ModDatabase(directory.resolve("actors.db"));
            assert runtime.persistActors(database) == 1;
            assert database.alifeActors().equals(runtime.actorSnapshot());
        } catch (java.io.IOException failure) { throw new AssertionError("actor persistence", failure); }
        try { runtime.submit("s1", "own", 1, 90, 2, "BAD", 0, 0, 0, 0, 0); }
        catch (RuntimeException unexpected) { throw new AssertionError("Bad task should fall back", unexpected); }
        var far = new AlifeRuntime();
        far.submit("far", "own", 1, 90, 2, "REGROUP", 500, 500, 0, 900, 900);
        far.tick(2000, 0, 0, 0, 8);
        assert far.lastEvents().contains("FAR_MOVE") : far.lastEvents();
        var outpostRuntime = new AlifeRuntime();
        outpostRuntime.outpost("base", "own", 0, 0, 0, 2, 1, true);
        assert outpostRuntime.outpostCount() == 1;
        outpostRuntime.tick(3000, 0, 0, 0, 8);
        assert outpostRuntime.lastEvents().contains("OUTPOST_SILENT") : outpostRuntime.lastEvents();
        var economyRuntime = new AlifeRuntime();
        economyRuntime.economy(1, 1, 0, 0);
        economyRuntime.tick(4000, 0, 0, 0, 8);
        economyRuntime.tick(5000, 0, 0, 0, 8);
        assert economyRuntime.lastEvents().contains("FACTION_STARVING") : economyRuntime.lastEvents();
        System.out.println("A-Life runtime tests passed: submit/update, tick summary and task fallback.");
    }
}
