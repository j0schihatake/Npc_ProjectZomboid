package personal.knox.alife;

import java.util.List;

public final class AlifeTickSchedulerTest {
    public static void run() {
        var scheduler = new AlifeTickScheduler();
        var ids = List.of("a", "b", "c");
        assert scheduler.take(ids, 2).equals(List.of("a", "b"));
        assert scheduler.take(ids, 2).equals(List.of("c", "a")) : "late record must not starve";
        assert scheduler.take(ids, 0).isEmpty() : "zero budget must not advance the cursor";
        assert scheduler.take(ids, 1).equals(List.of("b"));
        assert scheduler.take(List.of("x", "y"), 3).equals(List.of("x", "y"))
                : "a resized registry remains bounded";
        scheduler.reset();
        assert scheduler.take(ids, 1).equals(List.of("a"));
    }
}
