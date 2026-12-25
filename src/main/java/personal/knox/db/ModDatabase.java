package personal.knox.db;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;

/** SQLite store for settings and mod data; schema/seed live next to the code. */
public final class ModDatabase {
    private static volatile ModDatabase instance;
    private static volatile String activeSave = "";
    private volatile Path path;
    private Connection connection;
    private final java.util.Map<String, String> settingsCache = new java.util.concurrent.ConcurrentHashMap<>();

    public ModDatabase(Path path) { this.path = path; }

    public static ModDatabase getInstance() {
        var save = currentSave();
        var local = instance;
        if (local == null || !save.equals(activeSave)) synchronized (ModDatabase.class) {
            if (instance == null || !save.equals(activeSave)) {
                if (instance != null) instance.close();
                instance = new ModDatabase(pathFor(save));
                activeSave = save;
            }
            local = instance;
        }
        return local;
    }

    private static String currentSave() {
        try {
            var core = Class.forName("zombie.core.Core").getMethod("getInstance").invoke(null);
            var folder = String.valueOf(core.getClass().getMethod("getSaveFolder").invoke(core));
            return folder == null || folder.isBlank() || "null".equals(folder) ? "" : folder;
        } catch (Throwable ignored) { return ""; }
    }

    private static Path pathFor(String save) {
        if (save != null && !save.isBlank()) return Path.of(save, "PersonalKnox.db");
        try {
            var core = Class.forName("zombie.core.Core");
            var dir = String.valueOf(core.getMethod("getLuaCacheDir").invoke(null));
            return Path.of(dir, "PersonalKnox.db");
        } catch (Throwable ignored) {
            return Path.of(System.getProperty("user.home"), "Zomboid", "Lua", "PersonalKnox.db");
        }
    }

    public synchronized void close() {
        try { if (connection != null) connection.close(); } catch (Exception ignored) { }
        connection = null;
    }

    private synchronized Connection connection() throws Exception {
        if (connection != null && !connection.isClosed()) return connection;
        Files.createDirectories(path.getParent());
        Class.forName("org.sqlite.JDBC");
        connection = DriverManager.getConnection("jdbc:sqlite:" + path.toAbsolutePath());
        try (Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA journal_mode=WAL");
        }
        runResource("schema.sql");
        seedOnce();
        migrate();
        return connection;
    }

    private void runResource(String name) throws Exception {
        try (InputStream input = ModDatabase.class.getResourceAsStream("/personal/knox/db/" + name)) {
            if (input == null) return;
            String sql = new String(input.readAllBytes(), StandardCharsets.UTF_8);
            try (Statement statement = connection.createStatement()) {
                for (String part : sql.split(";")) {
                    if (!part.isBlank()) statement.execute(part);
                }
            }
        }
    }

    private void migrate() throws Exception {
        int version = 0;
        try (Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery("SELECT value FROM meta WHERE key='schema_version'")) {
            if (rows.next()) version = Integer.parseInt(rows.getString(1));
        }
        long names = 0;
        try (Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery("SELECT COUNT(*) FROM names")) {
            if (rows.next()) names = rows.getLong(1);
        }
        if (version < 2 || names == 0) {
            if (version < 2) backup(path.resolveSibling(path.getFileName() + ".v1.bak"));
            runResource("seed.sql");
            try (Statement statement = connection.createStatement()) {
                statement.execute("INSERT OR REPLACE INTO meta(key,value) VALUES('schema_version','2')");
            }
            version = 2;
        }
        if (version < 3) {
            backup(path.resolveSibling(path.getFileName() + ".v2.bak"));
            runResource("schema.sql");
            try (Statement statement = connection.createStatement()) {
                statement.execute("INSERT OR REPLACE INTO meta(key,value) VALUES('schema_version','3')");
            }
        }
    }

    private void seedOnce() throws Exception {
        try (Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery("SELECT COUNT(*) FROM settings")) {
            if (rows.next() && rows.getLong(1) > 0) return;
        }
        runResource("seed.sql");
    }

    public synchronized String getSetting(String key, String fallback) {
        if (key == null || key.isBlank()) return fallback;
        var cached = settingsCache.get(key);
        if (cached != null) return cached;
        try (PreparedStatement statement = connection().prepareStatement("SELECT value FROM settings WHERE key=?")) {
            statement.setString(1, key);
            try (ResultSet rows = statement.executeQuery()) {
                if (rows.next()) {
                    var value = rows.getString(1);
                    settingsCache.put(key, value);
                    return value;
                }
            }
        } catch (Exception ignored) { }
        return fallback;
    }

    public synchronized void setSetting(String key, String value) {
        if (key == null || key.isBlank() || value == null) return;
        try (PreparedStatement statement = connection().prepareStatement(
                "INSERT INTO settings(key,value) VALUES(?,?) ON CONFLICT(key) DO UPDATE SET value=excluded.value")) {
            statement.setString(1, key);
            statement.setString(2, value);
            statement.executeUpdate();
            settingsCache.put(key, value);
        } catch (Exception ignored) { }
    }

    public synchronized String counts() {
        try (Statement s = connection().createStatement()) {
            long settings = 0, data = 0, names = 0, professions = 0;
            try (ResultSet rows = s.executeQuery("SELECT COUNT(*) FROM settings")) { if (rows.next()) settings = rows.getLong(1); }
            try (ResultSet rows = s.executeQuery("SELECT COUNT(*) FROM data")) { if (rows.next()) data = rows.getLong(1); }
            try (ResultSet rows = s.executeQuery("SELECT COUNT(*) FROM names")) { if (rows.next()) names = rows.getLong(1); }
            try (ResultSet rows = s.executeQuery("SELECT COUNT(*) FROM professions")) { if (rows.next()) professions = rows.getLong(1); }
            return "settings=" + settings + " data=" + data + " names=" + names + " professions=" + professions;
        } catch (Exception ignored) { return "counts=error"; }
    }

    public synchronized String schemaVersion() {
        try (PreparedStatement s = connection().prepareStatement("SELECT value FROM meta WHERE key='schema_version'")) {
            try (ResultSet rows = s.executeQuery()) { return rows.next() ? rows.getString(1) : "0"; }
        } catch (Exception ignored) { return "0"; }
    }

    public synchronized java.util.List<String> names(String culture, String gender, String kind) {
        var result = new java.util.ArrayList<String>();
        if (culture == null || gender == null || kind == null) return result;
        try (PreparedStatement s = connection().prepareStatement(
                "SELECT value FROM names WHERE culture=? AND gender=? AND kind=? ORDER BY rowid")) {
            s.setString(1, culture); s.setString(2, gender); s.setString(3, kind);
            try (ResultSet rows = s.executeQuery()) { while (rows.next()) result.add(rows.getString(1)); }
        } catch (Exception ignored) { }
        return result;
    }

    public synchronized void putFaction(String id, String name, int relation, String data) {
        if (id == null || id.isBlank() || name == null) return;
        try (PreparedStatement s = connection().prepareStatement(
                "INSERT INTO factions(id,name,relation,data) VALUES(?,?,?,?) "
                        + "ON CONFLICT(id) DO UPDATE SET name=excluded.name,relation=excluded.relation,data=excluded.data")) {
            s.setString(1, id); s.setString(2, name); s.setInt(3, relation); s.setString(4, data == null ? "" : data);
            s.executeUpdate();
        } catch (Exception ignored) { }
    }

    public synchronized String faction(String id, int fallbackRelation) {
        if (id == null) return "";
        try (PreparedStatement s = connection().prepareStatement("SELECT name || '|' || relation FROM factions WHERE id=?")) {
            s.setString(1, id);
            try (ResultSet rows = s.executeQuery()) { return rows.next() ? rows.getString(1) : ""; }
        } catch (Exception ignored) { return ""; }
    }

    public synchronized java.util.List<String> factions() {
        var result = new java.util.ArrayList<String>();
        try (Statement s = connection().createStatement();
             ResultSet rows = s.executeQuery("SELECT id || '|' || name || '|' || relation FROM factions ORDER BY id")) {
            while (rows.next()) result.add(rows.getString(1));
        } catch (Exception ignored) { }
        return result;
    }

    /** Stores an immutable strategic actor snapshot in this save's SQLite database. */
    public synchronized void putAlifeActor(personal.knox.alife.AlifeActorRecord actor) {
        if (actor == null) return;
        try (PreparedStatement s = connection().prepareStatement(
                "INSERT INTO alife_actors(id,faction_id,generation,revision,lifecycle,x,y,z) VALUES(?,?,?,?,?,?,?,?) "
                        + "ON CONFLICT(id) DO UPDATE SET faction_id=excluded.faction_id,generation=excluded.generation,"
                        + "revision=excluded.revision,lifecycle=excluded.lifecycle,x=excluded.x,y=excluded.y,z=excluded.z")) {
            s.setString(1, actor.id());
            s.setString(2, actor.factionId());
            s.setInt(3, actor.generation());
            s.setLong(4, actor.revision());
            s.setString(5, actor.lifecycle().name());
            s.setDouble(6, actor.x());
            s.setDouble(7, actor.y());
            s.setDouble(8, actor.z());
            s.executeUpdate();
        } catch (Exception ignored) { }
    }

    /** Invalid/unknown rows are skipped so one damaged record cannot lose the save. */
    public synchronized java.util.List<personal.knox.alife.AlifeActorRecord> alifeActors() {
        var result = new java.util.ArrayList<personal.knox.alife.AlifeActorRecord>();
        try (Statement s = connection().createStatement();
             ResultSet rows = s.executeQuery("SELECT id,faction_id,generation,revision,lifecycle,x,y,z FROM alife_actors ORDER BY id")) {
            while (rows.next()) try {
                result.add(new personal.knox.alife.AlifeActorRecord(rows.getString(1), rows.getString(2),
                        rows.getInt(3), rows.getLong(4),
                        personal.knox.alife.AlifeActorRecord.Lifecycle.valueOf(rows.getString(5)),
                        rows.getDouble(6), rows.getDouble(7), rows.getDouble(8)));
            } catch (RuntimeException ignored) { }
        } catch (Exception ignored) { }
        return java.util.List.copyOf(result);
    }

    public synchronized java.util.List<String[]> professionRows() {
        var result = new java.util.ArrayList<String[]>();
        try (Statement s = connection().createStatement();
             ResultSet rows = s.executeQuery("SELECT key,label,perks,levels FROM professions ORDER BY key")) {
            while (rows.next()) result.add(new String[]{
                    rows.getString(1), rows.getString(2), rows.getString(3), rows.getString(4)});
        } catch (Exception ignored) { }
        return result;
    }

    public synchronized java.util.List<String> cultures() {
        var result = new java.util.ArrayList<String>();
        try (Statement s = connection().createStatement();
             ResultSet rows = s.executeQuery("SELECT DISTINCT culture FROM names ORDER BY culture")) {
            while (rows.next()) result.add(rows.getString(1));
        } catch (Exception ignored) { }
        return result;
    }

    public synchronized String allSettings() {
        var text = new StringBuilder();
        try (Statement statement = connection().createStatement();
             ResultSet rows = statement.executeQuery("SELECT key,value FROM settings ORDER BY key")) {
            while (rows.next()) text.append(rows.getString(1)).append('\t').append(rows.getString(2)).append('\n');
        } catch (Exception ignored) { }
        return text.toString();
    }

    public synchronized String getData(String kind, String id, String fallback) {
        if (kind == null || id == null) return fallback;
        try (PreparedStatement statement = connection().prepareStatement(
                "SELECT value FROM data WHERE kind=? AND id=?")) {
            statement.setString(1, kind);
            statement.setString(2, id);
            try (ResultSet rows = statement.executeQuery()) { return rows.next() ? rows.getString(1) : fallback; }
        } catch (Exception ignored) { return fallback; }
    }

    public synchronized java.util.Map<String,String> allData(String kind) {
        var result = new java.util.LinkedHashMap<String,String>();
        if (kind == null) return result;
        try (PreparedStatement s = connection().prepareStatement("SELECT id,value FROM data WHERE kind=? ORDER BY id")) {
            s.setString(1, kind);
            try (ResultSet rows = s.executeQuery()) { while (rows.next()) result.put(rows.getString(1), rows.getString(2)); }
        } catch (Exception ignored) { }
        return result;
    }

    public synchronized void putData(String kind, String id, String value) {
        if (kind == null || id == null || value == null) return;
        try (PreparedStatement statement = connection().prepareStatement(
                "INSERT INTO data(kind,id,value) VALUES(?,?,?) ON CONFLICT(kind,id) DO UPDATE SET value=excluded.value")) {
            statement.setString(1, kind);
            statement.setString(2, id);
            statement.setString(3, value);
            statement.executeUpdate();
        } catch (Exception ignored) { }
    }

    public synchronized boolean backupNow() {
        return backup(path.resolveSibling(path.getFileName() + ".bak"));
    }

    public synchronized void useSave(String folder) {
        if (folder == null || folder.isBlank()) return;
        var target = Path.of(folder).resolve("PersonalKnox.db");
        if (!target.isAbsolute()) return;
        if (target.equals(path)) return;
        close();
        path = target;
        activeSave = folder;
        settingsCache.clear();
        System.out.println("[PersonalKnox][db] switch " + target);
        try { connection(); } catch (Exception error) {
            System.out.println("[PersonalKnox][db] switch failed " + error);
        }
    }

    public synchronized boolean restoreBackup() {
        Path backup = path.resolveSibling(path.getFileName() + ".bak");
        if (!Files.exists(backup)) return false;
        try {
            close();
            Files.deleteIfExists(path.resolveSibling(path.getFileName() + "-wal"));
            Files.deleteIfExists(path.resolveSibling(path.getFileName() + "-shm"));
            Files.copy(backup, path, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            connection();
            settingsCache.clear();
            return true;
        } catch (Exception error) {
            System.out.println("[PersonalKnox][db] restore failed " + error);
            try { connection(); } catch (Exception ignored) { }
            return false;
        }
    }

    public synchronized boolean backup(Path target) {
        if (target == null) return false;
        try {
            Files.createDirectories(target.getParent());
            try (Statement checkpoint = connection().createStatement()) {
                checkpoint.execute("PRAGMA wal_checkpoint(TRUNCATE)");
            }
            Files.copy(path, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (Exception ignored) { return false; }
    }

    public Path path() { return path; }
}
