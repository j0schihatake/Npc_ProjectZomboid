package personal.knox.npc.own;

/** Registers custom B42 CharacterTrait resources before scripts are loaded. */
public final class TraitBootstrap {
    private TraitBootstrap() {}

    public static int register() {
        // Traits are declared only in 42/media/scripts/personalknox/traits.txt.
        // CharacterTrait.register() before ScriptManager produced null definitions.
        return 0;
    }
}
