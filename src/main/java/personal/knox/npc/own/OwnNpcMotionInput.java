package personal.knox.npc.own;

import java.lang.reflect.Field;
import java.util.concurrent.Callable;
import net.bytebuddy.implementation.bind.annotation.Argument;
import net.bytebuddy.implementation.bind.annotation.RuntimeType;
import net.bytebuddy.implementation.bind.annotation.SuperCall;
import net.bytebuddy.implementation.bind.annotation.This;

/**
 * One-tick movement input for generated IsoPlayer subclasses.
 *
 * B42's normal player update owns both movement and the walk/run animation
 * variables, but deliberately skips that input branch for isNpc() bodies. The
 * body adapter temporarily supplies an AI vector while running the stock
 * update, so rendering uses the same locomotion pipeline as a player. The
 * value is thread-local and cleared in finally: it cannot leak to a player or
 * to another NPC.
 */
final class OwnNpcMotionInput {
    private record Intent(Object body, float x, float y) { }
    private record VectorFields(Field x, Field y) { }
    private static final ThreadLocal<Intent> ACTIVE = new ThreadLocal<>();
    private static final ClassValue<VectorFields> VECTOR_FIELDS = new ClassValue<>() {
        @Override protected VectorFields computeValue(Class<?> type) {
            try {
                Field x = type.getField("x");
                Field y = type.getField("y");
                return new VectorFields(x, y);
            } catch (ReflectiveOperationException error) {
                throw new IllegalStateException("Unsupported movement vector " + type.getName(), error);
            }
        }
    };

    static void begin(Object body, float x, float y) { ACTIVE.set(new Intent(body, x, y)); }
    static void clear() { ACTIVE.remove(); }

    @RuntimeType
    public static Object getInputMoveVector(@This Object body, @Argument(0) Object result,
            @SuperCall Callable<Object> superCall) throws Exception {
        Intent intent = ACTIVE.get();
        if (intent == null || intent.body() != body) return superCall.call();
        VectorFields fields = VECTOR_FIELDS.get(result.getClass());
        fields.x().setFloat(result, intent.x());
        fields.y().setFloat(result, intent.y());
        return result;
    }

    private OwnNpcMotionInput() { }
}
