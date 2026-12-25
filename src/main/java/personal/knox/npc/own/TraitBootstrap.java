package personal.knox.npc.own;

/**
 * Retains the Java bootstrap boundary for saved character data.
 *
 * B42's development-cache ScriptManager constructs an invalid absolute path
 * for mod-local {@code media/scripts/*.txt}; starting companions therefore use
 * Mod Options, while Lua registry entries preserve legacy saved trait ids.
 */
public final class TraitBootstrap {
    private TraitBootstrap() {}

    public static int register() {
        // Do not add a mod-local script definition here: it aborts ScriptManager
        // before the game reaches the world.  registries.lua owns legacy ids.
        return 0;
    }
}
