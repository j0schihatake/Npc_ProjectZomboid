package personal.knox;

public final class Main {
    public static void main(String[] args) {
        PersonalKnoxAPI.getInstance();
        DevScriptLoadProbe.start();
        System.out.println("[PersonalKnox] Java core 0.80.1 loaded; directional world reactions ready.");
    }
}
