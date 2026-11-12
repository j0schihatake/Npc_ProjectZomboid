package personal.knox.npc.own;

public final class OwnNpcGameClockTest {
    public static void run() {
        var clock = new OwnNpcGameClock();
        var world = new Object();
        assert clock.elapsed(world, 100) == 0;
        assert clock.elapsed(world, 100) == 0 : "Pause";
        assert Math.abs(clock.elapsed(world, 100.01) - .01) < 1e-10;
        assert Math.abs(clock.elapsed(world, 100.51) - .5) < 1e-10 : "Fast forward uses game time";
        assert clock.elapsed(world, Double.NaN) == 0;
        assert clock.elapsed(world, 99) == 0 : "Clock rollback";
        assert clock.elapsed(new Object(), 300) == 0 : "New world resets baseline";
        assert clock.elapsed(null, 400) == 0;
        System.out.println("NPC game clock tests passed: initial, paused, accelerated, invalid, rollback and world switch.");
    }
}
