package personal.knox.npc.own;

/** The engine setDirectionAngle(float) contract is degrees, not atan2 radians. */
public final class OwnNpcBodyAdapterTest {
    public static final class Animator {
        String state; int updates;
        public void setState(String value) { state=value; }
        public void update(float ignored) { updates++; }
    }
    public static final class Body {
        float x,y,z,angle,walkSpeed; boolean moving,running;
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
        public Animator getAdvancedAnimator(){return animator;}
        public void moveUnmodded(float dx,float dy){x+=dx;y+=dy;}
    }
    public static class EnginePlayer {
        final Object cell,desc; final int x,y,z;
        public EnginePlayer(Object cell,Object desc,int x,int y,int z) {
            this.cell=cell;this.desc=desc;this.x=x;this.y=y;this.z=z;
        }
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
        var method=OwnNpcBodyAdapter.class.getDeclaredMethod("move",String.class,Object.class,
                double.class,double.class,double.class,double.class,double.class,double.class);
        method.setAccessible(true);
        var adapter=new OwnNpcBodyAdapter();var body=new Body();
        method.invoke(adapter,"debug#1",body,0d,0d,0d,0d,3d,0d);
        assert Math.abs(body.angle-90)<0.001 && body.moving && body.y>=0.10f && body.y<=0.12f
                : "Starting companions use a smooth bounded engine step and degrees";
        assert "defaultWalk".equals(body.animator.state) && body.animator.updates>0 && body.walkSpeed>0
                : "The shared locomotion path advances the stock walk graph";
        method.invoke(adapter,"debug#1",body,0d,0d,0d,-10d,0d,0d);
        assert Math.abs(Math.abs(body.angle)-180)<0.001 : "Westward movement uses 180 degrees";
        method.invoke(adapter,"debug#1",body,0d,0d,0d,0d,0d,0d);
        assert !body.moving && Math.abs(Math.abs(body.angle)-180)<0.001 : "Idle preserves facing";
        assert "Idle".equals(body.animator.state) && body.walkSpeed==0
                : "Stopping returns the shared body to the stock idle graph";
        System.out.println("Body adapter movement: engine degrees and idle facing verified.");
        } catch (ReflectiveOperationException error) { throw new AssertionError(error); }
    }
}
