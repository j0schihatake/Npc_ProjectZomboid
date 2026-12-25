package personal.knox.alife;

/** Immutable identity and lifecycle snapshot for one strategic A-Life actor. */
public record AlifeActorRecord(String id, String factionId, int generation, long revision,
                               Lifecycle lifecycle, double x, double y, double z) {
    public enum Lifecycle { DORMANT, MATERIALIZING, ACTIVE, DEAD }

    public AlifeActorRecord {
        if (id == null || id.isBlank() || factionId == null || factionId.isBlank())
            throw new IllegalArgumentException("Missing actor identity");
        if (generation < 1 || revision < 1 || lifecycle == null || !Double.isFinite(x + y + z))
            throw new IllegalArgumentException("Invalid actor state");
    }

    AlifeActorRecord next(Lifecycle nextLifecycle, double nextX, double nextY, double nextZ) {
        return new AlifeActorRecord(id, factionId, generation, revision + 1, nextLifecycle,
                nextX, nextY, nextZ);
    }
}
