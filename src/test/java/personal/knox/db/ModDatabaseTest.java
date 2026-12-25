package personal.knox.db;

import java.nio.file.Files;

public final class ModDatabaseTest {
    public static void run() throws Exception {
        var dir = Files.createTempDirectory("personal-knox-db");
        var path = dir.resolve("test.db");
        assert ModDatabase.class.getResourceAsStream("/personal/knox/db/schema.sql") != null
                : "SQL schema must ship in the jar";
        assert ModDatabase.class.getResourceAsStream("/personal/knox/db/seed.sql") != null
                : "SQL seed must ship in the jar";
        var db = new ModDatabase(path);
        assert "fallback".equals(db.getSetting("missing", "fallback"));
        db.setSetting("speech", "false");
        db.setSetting("speech", "true");
        assert "true".equals(db.getSetting("speech", "false"));
        db.putData("identity", "npc#1", "Иван|Иванов");
        assert "Иван|Иванов".equals(db.getData("identity", "npc#1", ""));
        assert "Иван|Иванов".equals(db.allData("identity").get("npc#1"));
        assert db.allSettings().contains("speech\ttrue");
        assert "3".equals(db.schemaVersion());
        assert !db.names("ru", "male", "forename").isEmpty() : "RU male forename seed";
        assert !db.names("ru", "female", "forename").isEmpty() : "RU female forename seed";
        assert !db.names("ru", "male", "surname").isEmpty() : "RU surname seed";
        assert !db.names("en", "male", "forename").isEmpty() : "EN forename seed";
        assert db.professionRows().size() >= 10 : "profession seed";
        db.putFaction("own-faction-1", "Выжившие", 25, "guard");
        assert "Выжившие|25".equals(db.faction("own-faction-1", 0)) : "faction round-trip";
        assert db.factions().contains("own-faction-1|Выжившие|25") : "faction list";
        var actor = new personal.knox.alife.AlifeActorRecord("squad:own-1", "own", 1, 2,
                personal.knox.alife.AlifeActorRecord.Lifecycle.ACTIVE, 10, 20, 0);
        db.putAlifeActor(actor);
        assert db.alifeActors().equals(java.util.List.of(actor)) : "actor state round-trip";
        assert db.backupNow() : "backup";
        db.putData("identity", "npc#1", "Новое|Имя");
        assert db.restoreBackup() : "restore";
        assert "Иван|Иванов".equals(db.getData("identity", "npc#1", "")) : "restored data";
        System.out.println("Mod database tests passed: settings upsert, settings dump and data round-trip.");
    }
}
