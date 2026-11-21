package personal.knox.npc.own;

/**
 * Ported Project A-Life companion rules (ALifeCompanionRules.lua), adapted to
 * the PersonalKnox own-NPC model.  Game-object-free decision core; the Lua
 * bridge and body adapter feed positions and execute movement.
 */
public final class OwnNpcSquadPolicyTest {
    public static void run() {
        // --- Orders: known ids resolve, unknown are refused -------------------
        assert OwnNpcSquadPolicy.orderKnown("follow") : "follow is a known order";
        assert OwnNpcSquadPolicy.orderKnown("follow_close") && OwnNpcSquadPolicy.orderKnown("regroup");
        assert !OwnNpcSquadPolicy.orderKnown("no_such_order");

        // --- Presets: balanced/careful/aggressive/quiet ----------------------
        var balanced = OwnNpcSquadPolicy.preset("balanced");
        assert balanced != null && balanced.move().equals("follow") && balanced.spacing() == 3
                : "balanced preset follows at spacing 3";
        var quiet = OwnNpcSquadPolicy.preset("quiet");
        assert quiet.weapons().equals("melee") && quiet.fire().equals("hold") && quiet.stealth()
                : "quiet preset is melee, hold-fire and stealthy";
        assert OwnNpcSquadPolicy.preset(null).name().equals("balanced")
                : "Unknown preset falls back to balanced";

        // --- Preset application changes weapons/fire but keeps a non-follow move
        var state = OwnNpcSquadPolicy.State.fresh("careful");
        assert state.move().equals("follow") && state.spacing() == 1.8;
        assert OwnNpcSquadPolicy.applyPreset(state, "aggressive");
        assert state.weapons().equals("free") && state.pickup().equals("on");
        assert state.spacing() == 1.8 : "Preset switch must not force spacing while not following";

        // --- Order application: movement, point, dedup ----------------------
        long now = 100_000L;
        assert OwnNpcSquadPolicy.applyOrder(state, "hold_there", 10.5, 11.5, 0, now + 500);
        assert state.move().equals("hold") && state.anchorX() == 10.5 && state.anchorY() == 11.5;
        assert !OwnNpcSquadPolicy.applyOrder(state, "hold_there", 10.5, 11.5, 0, now + 600)
                : "Repeat inside the order gap is refused";
        assert OwnNpcSquadPolicy.applyOrder(state, "follow_close", 0, 0, 0, now + 900);
        assert state.move().equals("follow") && state.spacing() == 1.6
                && state.anchorX() == 0 && state.anchorY() == 0
                : "A move order clears a previous anchor";
        try {
            OwnNpcSquadPolicy.applyOrder(state, "go_to", Double.NaN, 0, 0, now + 2000);
            throw new AssertionError("Point order without a point must be refused");
        } catch (IllegalArgumentException expected) { }
        assert !OwnNpcSquadPolicy.applyOrder(state, "no_such", 1, 2, 0, now + 2000)
                : "Unknown order returns false";

        // --- follow slot geometry (Rules.followSlot) --------------------------
        double[] slot = OwnNpcSquadPolicy.followSlot(100, 100, Math.PI, 1, 3, 2.5);
        assert Math.hypot(slot[0] - 100, slot[1] - 100) > 2.0 && Math.hypot(slot[0] - 100, slot[1] - 100) < 4.0
                : "A single follower stands behind the leader inside the spacing band";
        double[] slot2 = OwnNpcSquadPolicy.followSlot(100, 100, 0, 2, 2, 3);
        assert slot2[0] < 100 : "Followers stand behind the facing direction, never ahead";
        double[] slotA = OwnNpcSquadPolicy.followSlot(0, 0, 0, 1, 2, 3);
        double[] slotB = OwnNpcSquadPolicy.followSlot(0, 0, 0, 2, 2, 3);
        assert Math.hypot(slotA[0] - slotB[0], slotA[1] - slotB[1]) > 0.01
                : "Two followers receive different side spread";

        // --- catch-up pace (Rules.catchUp) ------------------------------------
        assert OwnNpcSquadPolicy.catchUp(45, false, false, 45).equals("place")
                : "An unseen far companion is placed, not walked";
        assert OwnNpcSquadPolicy.catchUp(8, false, false, 45).equals("run");
        assert OwnNpcSquadPolicy.catchUp(3, false, false, 45).equals("walk");
        assert OwnNpcSquadPolicy.catchUp(1, false, false, 45).equals("stay");
        assert OwnNpcSquadPolicy.catchUp(50, true, false, 45).equals("run")
                : "A seen companion never teleports";

        // --- once-done release (Rules.onceDone) -------------------------------
        var comeState = OwnNpcSquadPolicy.State.fresh("balanced");
        OwnNpcSquadPolicy.applyOrder(comeState, "come", 0, 0, 0, 500);
        assert OwnNpcSquadPolicy.onceDone(comeState, 2.0, true, 1000)
                : "come is released on arrival";
        var coverState = OwnNpcSquadPolicy.State.fresh("balanced");
        OwnNpcSquadPolicy.applyOrder(coverState, "take_cover", 5, 5, 0, 500);
        assert !OwnNpcSquadPolicy.onceDone(coverState, 5, true, 1000)
                : "take_cover holds during danger";
        assert OwnNpcSquadPolicy.onceDone(coverState, 5, true, 500 + 12_000 + 1)
                : "take_cover releases after the calm gap";

        // --- zombie engagement (Rules.engageZombie) ---------------------------
        var guardState = OwnNpcSquadPolicy.State.fresh("balanced");
        OwnNpcSquadPolicy.applyOrder(guardState, "hold", 0, 0, 0, 1000);
        assert OwnNpcSquadPolicy.engageZombie(guardState, 6.0, 30, 0, 0.9, false)
                : "A holding companion still defends its ground within reach";
        var followState = OwnNpcSquadPolicy.State.fresh("balanced");
        assert !OwnNpcSquadPolicy.engageZombie(followState, 4.5, 30, 0, 0.9, false)
                : "A follower beyond reach ignores a distant zombie";
        assert OwnNpcSquadPolicy.engageZombie(followState, 2.5, 30, 0, 0.9, false)
                : "A follower engages inside zombie reach";
        assert OwnNpcSquadPolicy.engageZombie(followState, 1.0, 30, 4, 0.9, true)
                : "A pinned companion in a crowd engages";
        var lowHp = OwnNpcSquadPolicy.State.fresh("balanced");
        OwnNpcSquadPolicy.applyOrder(lowHp, "retreat", 0, 0, 0, 1000);
        assert OwnNpcSquadPolicy.engageZombie(lowHp, 1.1, 30, 0, 0.2, false)
                : "A disengaging companion still fights at arm's length";

        // --- gun discipline (Rules.gunAllowed) ---------------------------------
        var guns = OwnNpcSquadPolicy.State.fresh("balanced");
        assert !OwnNpcSquadPolicy.gunAllowed(guns, false, 0, 0.9)
                : "needed mode keeps guns away from a lone zombie";
        assert OwnNpcSquadPolicy.gunAllowed(guns, false, 5, 0.9)
                : "needed mode allows guns in a crowd";
        OwnNpcSquadPolicy.applyOrder(guns, "guns_free", 0, 0, 0, 2000);
        assert OwnNpcSquadPolicy.gunAllowed(guns, false, 0, 0.9);
        OwnNpcSquadPolicy.applyOrder(guns, "hold_fire", 0, 0, 0, 3000);
        assert !OwnNpcSquadPolicy.gunAllowed(guns, false, 5, 0.9);

        // --- regroup maps onto the own-NPC layer order enum -------------------
        assert OwnNpcSquadPolicy.orderOf("regroup") == OwnNpcOrder.FOLLOW;
        assert OwnNpcSquadPolicy.orderOf("hold_there") == OwnNpcOrder.HOLD;
        assert OwnNpcSquadPolicy.orderOf("go_to") == OwnNpcOrder.HOLD;
        assert OwnNpcSquadPolicy.orderOf("dismiss") == OwnNpcOrder.HOLD;
        assert OwnNpcSquadPolicy.orderOf("follow") == OwnNpcOrder.FOLLOW;

        System.out.println("Own-NPC squad policy: A-Life orders, presets, slots, catch-up and engagement verified.");
    }
}
