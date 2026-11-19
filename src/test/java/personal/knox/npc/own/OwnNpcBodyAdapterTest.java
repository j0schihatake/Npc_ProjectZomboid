package personal.knox.npc.own;

/** The engine setDirectionAngle(float) contract is degrees, not atan2 radians. */
public final class OwnNpcBodyAdapterTest {
    public static final class Animator {
        String state; int updates;
        public void setState(String value) { state=value; }
        public void update(float ignored) { updates++; }
        public String getCurrentStateName() { return state; }
    }
    public static class Body {
        float x,y,z,angle,walkSpeed; boolean moving,running,engineMoving;
        int preupdates, engineUpdates, postupdates;
        final Animator animator=new Animator();
        public float getX(){return x;}
        public float getY(){return y;}
        public void setX(float v){x=v;}
        public void setY(float v){y=v;}
        public void setZ(float v){z=v;}
        public void setDirectionAngle(float v){angle=v;}
        public void setMoving(boolean v){moving=v;}
        public void setRunning(boolean v){running=v;}
        public void setAnimated(boolean v){}
        public void setVariable(String key, boolean value){}
        public void setVariable(String key, float value){if ("WalkSpeed".equals(key)) walkSpeed=value;}
        public void preupdate(){preupdates++;}
        public void update(){engineUpdates++;}
        public void postupdate(){postupdates++;}
        public Animator getAdvancedAnimator(){return animator;}
        public void moveUnmodded(float dx,float dy){x+=dx;y+=dy;}
        public boolean isMoving(){return engineMoving;}
        public boolean isPlayerMoving(){return engineMoving;}
        public static final class Clip { public final String name; public Clip(String n){name=n;} }
        public static final class Track {
            Clip clip; float weight;
            public Track(Clip c, float w){clip=c;weight=w;}
            public boolean isRagdoll(){return false;}
            public float getBlendWeight(){return weight;}
            public Clip getClip(){return clip;}
        }
        public static final class MultiTrack {
            final java.util.List<Track> tracks=new java.util.ArrayList<Track>();
            public int getTrackCount(){return tracks.size();}
            public Track getTrackAt(int i){return tracks.get(i);}
        }
        public static final class AnimationPlayer {
            Clip sharedSkeleClip; final MultiTrack multiTrack=new MultiTrack();
            public Clip getAnimationClip(){return sharedSkeleClip;}
            public MultiTrack getMultiTrack(){return multiTrack;}
            public void play(String name, boolean loop){sharedSkeleClip=new Clip(name);}
            public void Update(){}
        }
        private final AnimationPlayer animationPlayer=new AnimationPlayer();
        public AnimationPlayer getAnimationPlayer(){return animationPlayer;}
    }
    public static class EnginePlayer {
        final Object cell,desc; final int x,y,z;
        public EnginePlayer(Object cell,Object desc,int x,int y,int z) {
            this.cell=cell;this.desc=desc;this.x=x;this.y=y;this.z=z;
        }
    }
    /** Mimics the B42 input/update route without accepting a fallback step. */
    public static final class InputMotionBody extends Body {
        int fallbackMoves;
        public void update() {
            var vector = new InputVector();
            OwnNpcInputVectorHook.exit(this, vector);
            x += vector.x * 0.11f;
            y += vector.y * 0.11f;
        }
        @Override public void moveUnmodded(float dx, float dy) {
            fallbackMoves++;
            super.moveUnmodded(dx, dy);
        }
    }
    public static final class InputVector {
        public float x, y;
    }
    /** Small JVM stand-in for B42's public virtual getInputMoveVector callback. */
    public static class InputEnginePlayer {
        public InputEnginePlayer(Object cell,Object desc,int x,int y,int z) { }
        public InputVector getInputMoveVector(InputVector result) {
            result.x = -1f;
            result.y = -1f;
            return result;
        }
    }
    /** Mirrors the protected B42 IsoPlayer field used by isPlayerMoving(). */
    public static class EngineMotionBody {
        protected boolean isPlayerMoving;
    }
    public static void run() {
        try {
        Class<?> type=OwnNpcBodyType.forBase(EnginePlayer.class);
        assert type!=EnginePlayer.class && type.getSuperclass()==EnginePlayer.class
                : "B42 exact-player renderer filter must not discard the NPC";
        assert OwnNpcBodyType.forBase(EnginePlayer.class)==type : "Generate once per engine class";
        Object cell=new Object(),desc=new Object();
        var npc=(EnginePlayer)type.getConstructor(Object.class,Object.class,int.class,int.class,int.class)
                .newInstance(cell,desc,10,20,2);
        assert npc.cell==cell && npc.desc==desc && npc.x==10 && npc.y==20 && npc.z==2
                : "Delegate the engine constructor without replacing its behavior";
        Class<?> inputType=OwnNpcBodyType.forBase(InputEnginePlayer.class);
        var inputBody=(InputEnginePlayer) inputType.getConstructor(Object.class,Object.class,int.class,int.class,int.class)
                .newInstance(cell,desc,10,20,2);
        OwnNpcAnimationIntent.register(inputBody);
        OwnNpcAnimationIntent.setMotion(inputBody, 3f, 4f, true);
        var directVector=new InputVector();
        OwnNpcInputVectorHook.exit(inputBody, directVector);
        assert Math.abs(directVector.x - 0.6f) < 0.001f && Math.abs(directVector.y - 0.8f) < 0.001f
                : "Pending control hook writes a compatible vector";
        assert inputType.getDeclaredMethod("getInputMoveVector", InputVector.class).getDeclaringClass() == inputType
                : "Generated body must override the stock input callback";
        var vector=inputBody.getInputMoveVector(new InputVector());
        assert Math.abs(vector.x - 0.6f) < 0.001f && Math.abs(vector.y - 0.8f) < 0.001f
                : "Generated body feeds Knox-style pending controls through stock input callback";
        OwnNpcAnimationIntent.unregister(inputBody);
        var publishPlayerMotion=OwnNpcBodyAdapter.class.getDeclaredMethod(
                "setEnginePlayerMoving", Object.class, boolean.class);
        publishPlayerMotion.setAccessible(true);
        var engineMotion=new EngineMotionBody();
        OwnNpcAnimationIntent.register(engineMotion);
        publishPlayerMotion.invoke(null, engineMotion, true);
        assert engineMotion.isPlayerMoving
                : "Generated NPC locomotion publishes the B42 player-motion field";
        publishPlayerMotion.invoke(null, engineMotion, false);
        assert !engineMotion.isPlayerMoving
                : "Stopping clears the cached B42 player-motion field";
        OwnNpcAnimationIntent.unregister(engineMotion);
        var controlBody=new Object();
        OwnNpcAnimationIntent.register(controlBody);
        OwnNpcAnimationIntent.setMotion(controlBody, 3f, 4f, true);
        var control=OwnNpcAnimationIntent.motion(controlBody);
        assert control.moving() && control.running()
                && Math.abs(control.x() - 0.6f) < 0.001f && Math.abs(control.y() - 0.8f) < 0.001f
                : "Knox-style pending controls retain a normalized move vector";
        OwnNpcAnimationIntent.setMoving(controlBody, false);
        assert !OwnNpcAnimationIntent.motion(controlBody).moving()
                : "Stopping clears the pending movement control";
        OwnNpcAnimationIntent.unregister(controlBody);
        var method=OwnNpcBodyAdapter.class.getDeclaredMethod("move",String.class,Object.class,
                double.class,double.class,double.class,double.class,double.class,double.class);
        method.setAccessible(true);
        var adapter=new OwnNpcBodyAdapter();var body=new Body();
        method.invoke(adapter,"debug#1",body,0d,0d,0d,0d,3d,0d);
        assert Math.abs(body.angle-90)<0.001 && body.moving && body.y>=0.025f && body.y<=0.12f
                : "Starting companions use a bounded, non-teleporting engine step and degrees";
        assert "movement".equals(body.animator.state) && body.animator.updates>0 && body.walkSpeed>0
                : "The shared locomotion path advances the stock walk graph";
        assert body.preupdates > 0 && body.engineUpdates > 0 && body.postupdates > 0
                : "Generated NPC movement must run the full B42 preupdate/update/postupdate lifecycle";
        method.invoke(adapter,"debug#1",body,0d,0d,0d,-10d,0d,0d);
        assert Math.abs(Math.abs(body.angle)-180)<0.001 : "Westward movement uses 180 degrees";
        method.invoke(adapter,"debug#1",body,0d,0d,0d,0d,0d,0d);
        assert !body.moving && Math.abs(Math.abs(body.angle)-180)<0.001 : "Idle preserves facing";
        assert "idle".equals(body.animator.state) && body.walkSpeed==0
                : "Stopping returns the shared body to the stock idle graph";
        // PK-LOCOMOTION-ANIM acceptance: the Java core owns the walk-clip
        // predicate used by the in-game scenario, so its contract is verified
        // here too (RED before movement, GREEN after a real move()).
        var bodiesField=OwnNpcBodyAdapter.class.getDeclaredField("bodies");
        bodiesField.setAccessible(true);
        @SuppressWarnings("unchecked")
        var bodies=(java.util.Map<String,Object>)bodiesField.get(adapter);
        bodies.put("debug#1", body);
        var summaryMethod=OwnNpcBodyAdapter.class.getDeclaredMethod("locomotionSummary", String.class);
        var partySummaryMethod=OwnNpcBodyAdapter.class.getDeclaredMethod("partyLocomotionSummary");
        var clipMethod=OwnNpcBodyAdapter.class.getDeclaredMethod("walkClipActive", String.class);
        assert Boolean.FALSE.equals(clipMethod.invoke(adapter,"debug#1"))
                : "An idle body must not report an active walk clip";
        assert ((String) partySummaryMethod.invoke(adapter)).contains("id=debug#1")
                : "Party diagnostics must include every visible companion rather than only a leader";
        var fallbackBody = new Body();
        bodies.put("fallback#1", fallbackBody);
        method.invoke(adapter,"fallback#1",fallbackBody,0d,0d,0d,0d,2d,0d);
        var fallbackSummary=(String) summaryMethod.invoke(adapter,"fallback#1");
        assert fallbackSummary.contains("drive=engine-step-fallback")
                : "The diagnostic must reveal when a non-engine mock uses the compatibility step: " + fallbackSummary;
        var fallbackStepMethod=OwnNpcBodyAdapter.class.getDeclaredMethod("fallbackStep", String.class, boolean.class, double.class);
        fallbackStepMethod.setAccessible(true);
        var cadenceAdapter=new OwnNpcBodyAdapter();
        float cadenceFirst=(Float) fallbackStepMethod.invoke(cadenceAdapter,"cadence#1",false,2d);
        float cadenceSecond=(Float) fallbackStepMethod.invoke(cadenceAdapter,"cadence#1",false,2d);
        assert cadenceFirst > 0f && cadenceFirst <= 0.04f && cadenceSecond > 0f && cadenceSecond <= 0.04f
                : "Frame-paced fallback movement must subdivide a later pulse rather than jumping another 50-ms step: first="
                + cadenceFirst + " second=" + cadenceSecond;
        var inputMotion = new InputMotionBody();
        bodies.put("input#1", inputMotion);
        OwnNpcAnimationIntent.register(inputMotion);
        method.invoke(adapter,"input#1",inputMotion,0d,0d,0d,0d,2d,0d);
        assert inputMotion.y > 0.10f && inputMotion.fallbackMoves == 0
                && ((String) summaryMethod.invoke(adapter,"input#1")).contains("drive=stock-input")
                : "Input-first movement must use the pending-vector route without a second engine step";
        OwnNpcAnimationIntent.unregister(inputMotion);
        body.animator.state="movement";
        body.animationPlayer.multiTrack.tracks.add(new Body.Track(new Body.Clip("Bob_Walk"),1f));
        body.animationPlayer.sharedSkeleClip=null;
        body.engineMoving=true;
        var summary=(String)summaryMethod.invoke(adapter,"debug#1");
        assert summary.contains("state=movement") && summary.contains("clip=Bob_Walk")
                && summary.contains("engineMoving=true") && summary.contains("drive=")
                : "The live locomotion summary must expose animator state, clip, engine intent and drive";
        assert Boolean.TRUE.equals(clipMethod.invoke(adapter,"debug#1"))
                : "A walking body must pass the Java walk-clip predicate";
        assert Boolean.FALSE.equals(clipMethod.invoke(adapter,"missing"))
                : "A missing body must fail the predicate";
        System.out.println("Body adapter movement: engine degrees, idle facing and walk-clip predicate verified.");
        } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
    }
}
