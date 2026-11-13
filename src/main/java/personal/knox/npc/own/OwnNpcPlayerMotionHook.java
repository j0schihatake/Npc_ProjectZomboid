package personal.knox.npc.own;

import net.bytebuddy.asm.Advice;

/** Supplies movement intent to B42 only for PersonalKnox generated bodies. */
public final class OwnNpcPlayerMotionHook {
    private OwnNpcPlayerMotionHook() { }

    @Advice.OnMethodExit(suppress = Throwable.class)
    public static void exit(@Advice.This Object body, @Advice.Return(readOnly = false) boolean result) {
        if (OwnNpcAnimationIntent.registered(body)) {
            result = OwnNpcAnimationIntent.moving(body);
        }
    }
}
