package personal.knox.alife;

public final class AlifeActorRegistryTest {
    public static void run() {
        var registry = new AlifeActorRegistry();
        var first = registry.observe("squad:a", "own", 1, 2, 0);
        assert first.generation() == 1 && first.revision() == 1;
        assert registry.observe("squad:a", "own", 1, 2, 0).equals(first) : "unchanged state must not churn";
        assert registry.transition("squad:a", first.revision(), AlifeActorRecord.Lifecycle.MATERIALIZING);
        var materializing = registry.get("squad:a");
        assert materializing.revision() == 2;
        assert !registry.transition("squad:a", first.revision(), AlifeActorRecord.Lifecycle.ACTIVE)
                : "stale adapter must not overwrite a newer state";
        var moved = registry.observe("squad:a", "own", 3, 2, 0);
        assert moved.lifecycle() == AlifeActorRecord.Lifecycle.MATERIALIZING && moved.revision() == 3;
        assert registry.transition("squad:a", moved.revision(), AlifeActorRecord.Lifecycle.DEAD);
        assert registry.observe("squad:a", "own", 4, 2, 0).lifecycle() == AlifeActorRecord.Lifecycle.DEAD;
        try { registry.observe("squad:a", "other", 3, 2, 0); throw new AssertionError("Faction drift accepted"); }
        catch (IllegalArgumentException expected) { }
    }
}
