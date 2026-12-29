package me.ddggdd135.slimeae.api.database.v3;

import com.google.gson.Gson;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import me.ddggdd135.slimeae.api.database.v3.CraftTaskPersistence.Suspension;

/** 只在停服仍有未确认写入时使用。正常运行和正常停服均不写本地文件。 */
record CraftTaskRecovery(Path directory) {
    private static final Gson JSON = new Gson();

    static CraftTaskRecovery forDatabase(Path root, Connection connection) throws SQLException {
        // 服务器 UUID 已包含在 root 中。目录名不暴露数据库连接参数，切库时互不重放。
        String url = connection.getMetaData().getURL();
        if (url == null || url.isBlank()) throw new SQLException("Cannot identify craft database");
        String db = url + "|" + connection.getCatalog();
        return new CraftTaskRecovery(root.resolve(UUID.nameUUIDFromBytes(db.getBytes(StandardCharsets.UTF_8)).toString()));
    }

    private Path file(UUID id) {
        return directory.resolve(id + ".json");
    }

    void store(Suspension entry) throws IOException {
        Files.createDirectories(directory);
        Path target = file(entry.snapshot().taskId());
        Path temp = Files.createTempFile(directory, "pending-", ".tmp");
        try {
            try (var writer = Files.newBufferedWriter(temp)) {
                JSON.toJson(entry, writer);
            }
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    void load(Consumer<Suspension> restore, BiConsumer<UUID, Exception> quarantine) throws IOException {
        if (Files.notExists(directory)) return;
        try (var files = Files.newDirectoryStream(directory, "*.json")) {
            for (Path path : files) {
                String name = path.getFileName().toString();
                if (!name.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.json")) continue;
                UUID id = UUID.fromString(name.substring(0, 36));
                Suspension entry;
                try (var reader = Files.newBufferedReader(path)) {
                    entry = JSON.fromJson(reader, Suspension.class);
                    if (entry == null || entry.version() <= 0 || entry.snapshot() == null
                            || !id.equals(entry.snapshot().taskId()) || entry.snapshot().controller() == null
                            || entry.snapshot().storageData() == null || entry.snapshot().recipeData() == null
                            || entry.snapshot().stepsData() == null || entry.snapshot().depsData() == null
                            || entry.snapshot().completedIdx() == null || !file(id).equals(path)) {
                        throw new IOException("Invalid craft recovery file " + path);
                    }
                } catch (IOException | RuntimeException e) {
                    quarantine.accept(id, e);
                    continue;
                }
                restore.accept(entry);
            }
        }
    }

    void remove(UUID id) throws IOException {
        Files.deleteIfExists(file(id));
    }
}
