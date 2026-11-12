package personal.knox.npc.own;

public final class NpcAlertPolicyTest {
    public static void run() {
        assert NpcAlertPolicy.hears(12, 12);
        assert !NpcAlertPolicy.hears(12.01, 12);
        assert NpcAlertPolicy.speechCooldownMillis(0) == Long.MAX_VALUE;
        assert NpcAlertPolicy.speechCooldownMillis(1) > NpcAlertPolicy.speechCooldownMillis(2);
        assert NpcAlertPolicy.speechCooldownMillis(2) > NpcAlertPolicy.speechCooldownMillis(3);
        try { NpcAlertPolicy.hears(-1, 2); throw new AssertionError("Invalid alert accepted"); }
        catch (IllegalArgumentException expected) { }
        System.out.println("NPC alert policy tests passed: local radius, chatter cooldowns and invalid input.");
    }
}
