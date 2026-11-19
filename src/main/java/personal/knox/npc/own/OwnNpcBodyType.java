package personal.knox.npc.own;

import net.bytebuddy.ByteBuddy;
import net.bytebuddy.asm.Advice;
import net.bytebuddy.dynamic.loading.ClassLoadingStrategy;
import net.bytebuddy.dynamic.scaffold.subclass.ConstructorStrategy;
import net.bytebuddy.implementation.SuperMethodCall;
import net.bytebuddy.implementation.StubMethod;
import net.bytebuddy.implementation.MethodDelegation;
import net.bytebuddy.matcher.ElementMatchers;

/** Engine-only subtype, generated once: B42 FBO skips exact IsoPlayer instances.
 * It inherits engine behavior and constructors; all decisions stay in our Java core.
 * Resolving the engine at runtime keeps the addon build independent of Java 25 classes.
 */
final class OwnNpcBodyType {
    private static final ClassValue<Class<?>> TYPES = new ClassValue<>() {
        @Override protected Class<?> computeValue(Class<?> base) {
            synchronized (OwnNpcBodyType.class) {
                String name="personal.knox.npc.own.generated.PersonalKnoxNpc_"+base.getSimpleName()+"_"+Integer.toHexString(base.getName().hashCode());
                try {
                    Class<?> existing=Class.forName(name,false,base.getClassLoader());
                    if(existing.getSuperclass()!=base) throw new IllegalStateException("Unexpected NPC body type: "+name);
                    return existing;
                } catch(ClassNotFoundException missing) {
                    return new ByteBuddy()
                            .subclass(base,ConstructorStrategy.Default.IMITATE_SUPER_CLASS_PUBLIC)
                            .name(name)
                            // B42's IsoGameCharacter.isMoving() deliberately
                            // returns false for every IsoPlayer.  The player
                            // animator's defaultWalk graph reads that method,
                            // while input code also reads isPlayerMoving().
                            // Our generated body has no keyboard input, so
                            // provide the computed Java intent for both only
                            // on this dedicated subtype.
                            .method(ElementMatchers.named("isPlayerMoving")
                                    .or(ElementMatchers.named("isMoving")))
                            .intercept(Advice.to(OwnNpcPlayerMotionHook.class)
                                    .wrap(SuperMethodCall.INSTANCE))
                            // B42's private updateMovementFromInput() calls
                            // this public virtual method.  Feeding our pending
                            // Java vector here lets the stock player movement
                            // and animation path run, mirroring Knox's own
                            // pending-controls architecture without patching
                            // the game class or touching real-player input.
                            .method(ElementMatchers.named("getInputMoveVector")
                                    .and(ElementMatchers.takesArguments(1)))
                            .intercept(MethodDelegation.to(OwnNpcInputVectorHook.class))
                            .method(ElementMatchers.named("isNpc"))
                            .intercept(Advice.to(OwnNpcPlayerNpcHook.class)
                                    .wrap(SuperMethodCall.INSTANCE))
                            .method(ElementMatchers.named("updateLOS").or(ElementMatchers.named("updateAlpha")))
                            .intercept(StubMethod.INSTANCE)
                            .make()
                            .load(OwnNpcBodyType.class.getClassLoader(),ClassLoadingStrategy.Default.INJECTION)
                            .getLoaded();
                }
            }
        }
    };
    static Class<?> forBase(Class<?> base) { return TYPES.get(base); }
    private OwnNpcBodyType() { }
}
