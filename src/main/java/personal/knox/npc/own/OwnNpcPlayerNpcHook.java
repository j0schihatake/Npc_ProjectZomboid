package personal.knox.npc.own;

import net.bytebuddy.asm.Advice;

/**
 * Lets only generated PersonalKnox bodies enter IsoPlayer's regular movement
 * update.  B42 otherwise exits that update early for any body with an NPC ECS
 * component, leaving the stock animation graph permanently in idle.
 */
public final class OwnNpcPlayerNpcHook {
    private OwnNpcPlayerNpcHook() { }

    @Advice.OnMethodExit(suppress = Throwable.class)
    public static void exit(@Advice.This Object body, @Advice.Return(readOnly = false) boolean result) {
        if (OwnNpcAnimationIntent.registered(body)) result = false;
    }
}
