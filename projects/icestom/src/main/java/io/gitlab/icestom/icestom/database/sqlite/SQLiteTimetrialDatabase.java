package io.gitlab.icestom.icestom.database.sqlite;

import io.gitlab.icestom.icestom.database.PreferenceDatabase;
import io.gitlab.icestom.icestom.database.TimetrialDatabase;
import io.gitlab.icestom.icestom.database.preference.PreferenceKey;
import io.gitlab.icestom.icestom.database.preference.PreferenceSerdeException;
import io.gitlab.icestom.icestom.timetrial.TimeTrialSerializer;
import io.gitlab.icestom.icestom.timetrial.lap.TimeTrialResult;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.*;
import java.util.*;

public class SQLiteTimetrialDatabase implements TimetrialDatabase, PreferenceDatabase, AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(SQLiteTimetrialDatabase.class);
    private final Connection connection;

    public SQLiteTimetrialDatabase(@NotNull Path databasePath) throws SQLException, IOException {
        Files.createDirectories(databasePath);

        this.connection = DriverManager.getConnection("jdbc:sqlite:" + databasePath.resolve("db.sqlite"));

        try (Statement stmt = connection.createStatement()) {
            stmt.execute("PRAGMA journal_mode=WAL;");
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS attempts (
                        id TEXT PRIMARY KEY,
                        player TEXT NOT NULL,
                        track TEXT NOT NULL,
                        time INTEGER NOT NULL,
                        checkpoints INTEGER NOT NULL,
                        splits TEXT NOT NULL,
                        ticks TEXT NOT NULL
                    );
                    """);
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_player_track ON attempts (player, track, time, checkpoints);");
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_track_time ON attempts (track, time);");
            stmt.execute("CREATE INDEX IF NOT EXISTS idx_track_checkpoint ON attempts (track, checkpoints);");
            stmt.execute("""
                    CREATE TABLE IF NOT EXISTS preferences (
                        player TEXT NOT NULL,
                        key TEXT NOT NULL,
                        value TEXT NOT NULL,
                        PRIMARY KEY (player, key)
                    );
                    """);
        }
    }

    @Override
    public @NotNull UUID newAttempt(@NotNull TimeTrialResult result) {
        UUID id = result.uuid();

        try (PreparedStatement ps = connection.prepareStatement("""
                INSERT INTO attempts (id, player, track, time, checkpoints, splits, ticks)
                VALUES (?, ?, ?, ?, ?, ?, ?);
                """)) {
            ps.setString(1, id.toString());
            ps.setString(2, result.player().toString());
            ps.setString(3, result.track());
            ps.setLong(4, result.getTime());
            ps.setLong(5, result.splits().size());
            ps.setString(6, TimeTrialSerializer.encodeSplits(result.splits()));
            ps.setString(7, TimeTrialSerializer.encodeTicks(result.ticks()));
            ps.executeUpdate();
        } catch (SQLException e) {
            log.error("Failed to insert attempt for player {}", result.player(), e);
            throw new RuntimeException("Database error while saving attempt", e);
        }

        return id;
    }

    @Override
    public @Nullable TimeTrialResult getAttempt(@NotNull UUID attempt) {
        try (PreparedStatement ps = connection.prepareStatement("""
                SELECT id, player, track, time, splits, ticks
                FROM attempts
                WHERE id = ?;
                """)) {
            ps.setString(1, attempt.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) return mapRow(rs);
            }
        } catch (SQLException e) {
            log.error("Failed to fetch attempt for player {}", attempt, e);
        }
        return null;
    }

    @Override
    public @Nullable TimeTrialResult getBestAttempt(
            @NotNull UUID player,
            @NotNull String track_id
    ) {
        try (PreparedStatement ps = connection.prepareStatement("""
            SELECT id, player, track, time, checkpoints, splits, ticks
            FROM attempts
            WHERE player = ? AND track = ?
            ORDER BY checkpoints DESC, time ASC, id ASC
            LIMIT 1;
            """)) {

            ps.setString(1, player.toString());
            ps.setString(2, track_id);

            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return mapRow(rs);
                }
            }
        } catch (SQLException e) {
            log.error(
                    "Failed to fetch best attempt for player {} on track {}",
                    player,
                    track_id,
                    e
            );
        }

        return null;
    }

    @Override
    public @NotNull List<TimeTrialResult> getBestAttempts(@NotNull String track_id, int number, int offset) {
        List<TimeTrialResult> results = new ArrayList<>();

        try (PreparedStatement ps = connection.prepareStatement("""
            SELECT id, player, track, time, checkpoints, splits, ticks
            FROM (
                SELECT id, player, track, time, checkpoints, splits, ticks,
                       ROW_NUMBER() OVER (
                           PARTITION BY player
                           ORDER BY checkpoints DESC, time ASC, id ASC
                       ) AS rn
                FROM attempts
                WHERE track = ?
            )
            WHERE rn = 1
            ORDER BY checkpoints DESC, time ASC, id ASC
            LIMIT ? OFFSET ?;
            """)) {
            ps.setString(1, track_id);
            ps.setInt(2, number);
            ps.setInt(3, offset);

            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    results.add(mapRow(rs));
                }
            }
        } catch (SQLException e) {
            log.error("Failed to fetch best attempts for track {}", track_id, e);
        }

        return Collections.unmodifiableList(results);
    }

    @Override
    public void close() {
        try {
            if (connection != null && !connection.isClosed()) {
                connection.close();
            }
        } catch (SQLException e) {
            log.error("Failed to closed SQLite connection", e);
        }
    }

    private @NotNull TimeTrialResult mapRow(@NotNull ResultSet rs) throws SQLException {
        UUID id = UUID.fromString(rs.getString("id"));
        UUID player = UUID.fromString(rs.getString("player"));
        String track = rs.getString("track");

        return new TimeTrialResult(
                id,
                player,
                track,
                TimeTrialSerializer.decodeSplits(rs.getString("splits")),
                TimeTrialSerializer.decodeTicks(rs.getString("ticks"))
        );
    }

    @Override
    public <T> @NotNull T getPreference(UUID player, PreferenceKey<T> key) {
        try (PreparedStatement ps = connection.prepareStatement("""
            SELECT value
            FROM preferences
            WHERE player = ? AND key = ?;
            """)) {
            ps.setString(1, player.toString());
            ps.setString(2, key.key().asString());

            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return key.deserializer().deserialize(rs.getString("value"));
                }
            }
        } catch (SQLException | RuntimeException | PreferenceSerdeException e) {
            log.error("Failed to fetch preference {} for player {}", key.key(), player, e);
        }
        return key.defaultValue();
    }

    @Override
    public <T> void setPreference(UUID player, PreferenceKey<T> key, T v) {
        try (PreparedStatement ps = connection.prepareStatement("""
            INSERT INTO preferences (player, key, value)
            VALUES (?, ?, ?)
            ON CONFLICT(player, key) DO UPDATE SET value = excluded.value;
            """)) {
            ps.setString(1, player.toString());
            ps.setString(2, key.key().asString());
            ps.setString(3, key.serializer().serialize(v));
            ps.executeUpdate();
        } catch (SQLException | PreferenceSerdeException e) {
            log.error("Failed to save preference {} for player {}", key.key(), player, e);
            throw new RuntimeException("Database error while saving preference", e);
        }
    }
}