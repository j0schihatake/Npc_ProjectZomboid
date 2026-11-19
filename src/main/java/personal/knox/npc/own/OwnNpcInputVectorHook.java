package personal.knox.npc.own;

import java.lang.reflect.Field;
import java.util.concurrent.Callable;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.implementation.bytecode.assign.Assigner;
import net.bytebuddy.implementation.bind.annotation.Argument;
import net.bytebuddy.implementation.bind.annotation.RuntimeType;
import net.bytebuddy.implementation.bind.annotation.SuperCall;
import net.bytebuddy.implementation.bind.annotation.This;

/**
 * Supplies the pending Java motion vector through B42's ordinary player input
 * callback.  It touches only a generated PersonalKnox body; real players and
 * every foreign NPC keep their original input path.
 */
public final class OwnNpcInputVectorHook {
    private static final ClassValue<java.util.Optional<Field[]>> VECTOR_FIELDS = new ClassValue<>() {
        @Override protected java.util.Optional<Field[]> computeValue(Class<?> type) {
            try {
                Field x = type.getField("x");
                Field y = type.getField("y");
                if (x.getType() == float.class && y.getType() == float.class) {
                    return java.util.Optional.of(new Field[]{x, y});
                }
            } catch (Throwable ignored) { }
            return java.util.Optional.empty();
        }
    };

    private OwnNpcInputVectorHook() { }

    /**
     * Delegation rather than Advice for this callback: the engine returns the
     * same mutable Vector2 it receives, and B42's generated bridge needs to
     * preserve that exact return object after the original implementation.
     */
    @RuntimeType
    public static Object intercept(@This Object body,
            @Argument(0) Object suppliedVector, @SuperCall Callable<?> original) {
        Object result;
        try {
            result = original.call();
        } catch (Exception error) {
            throw new IllegalStateException("Stock input callback failed", error);
        }
        exit(body, result == null ? suppliedVector : result);
        return result;
    }

    @Advice.OnMethodExit(suppress = Throwable.class)
    public static void exit(@Advice.This Object body,
            @Advice.Argument(value = 0, typing = Assigner.Typing.DYNAMIC) Object vector) {
        if (vector == null || !OwnNpcAnimationIntent.registered(body)) return;
        OwnNpcAnimationIntent.Motion motion = OwnNpcAnimationIntent.motion(body);
        if (!motion.moving()) return;
        var fields = VECTOR_FIELDS.get(vector.getClass());
        if (fields.isEmpty()) return;
        try {
            fields.get()[0].setFloat(vector, motion.x());
            fields.get()[1].setFloat(vector, motion.y());
        } catch (IllegalAccessException ignored) {
            // An unknown engine vector is simply left to its original input.
        }
    }
}
