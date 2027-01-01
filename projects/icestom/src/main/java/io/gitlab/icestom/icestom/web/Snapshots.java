package io.gitlab.icestom.icestom.web;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import io.gitlab.icestom.icestom.IceStom;
import io.gitlab.icestom.icestom.event.EventManager;
import io.gitlab.icestom.icestom.event.EventParticipant;
import io.gitlab.icestom.icestom.event.lua.LuaEvent;
import io.gitlab.icestom.icestom.event.lua.LuaEventInput;
import io.gitlab.icestom.icestom.event.stage.EventStage;
import io.gitlab.icestom.icestom.event.stage.StageOption;
import io.gitlab.icestom.icestom.event.stage.StageSchema;
import io.gitlab.icestom.icestom.event.state.Stateful;
import io.gitlab.icestom.icestom.stages.race.RaceStage;
import io.gitlab.icestom.icestom.util.UsernameCache;
import net.kyori.adventure.key.Key;
import net.minestom.server.MinecraftServer;
import net.minestom.server.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

final class Snapshots {

    private Snapshots() {}

    static JsonObject state() {
        JsonObject root = new JsonObject();

        JsonArray instances = new JsonArray();
        Set<Player> busy = new HashSet<>();

        for (EventManager.EventInstance instance : IceStom.getInstance().getEventManager().getInstances()) {
            instances.add(instance(instance, busy));
        }

        root.add("instances", instances);

        JsonArray players = new JsonArray();

        for (Player player : MinecraftServer.getConnectionManager().getOnlinePlayers()) {
            JsonObject json = new JsonObject();
            json.addProperty("uuid", player.getUuid().toString());
            json.addProperty("name", player.getUsername());
            json.addProperty("inEvent", busy.contains(player));

            players.add(json);
        }

        root.add("players", players);

//        root.add("signups", IceStom.getInstance().getEventManager().readSignups(Snapshots::signups));

        return root;
    }


    private static JsonArray signedPlayers(List<UUID> uuids) {
        JsonArray array = new JsonArray();

        for (UUID uuid : uuids) {
            String name = UsernameCache.getUsernameCached(uuid);

            if (name == null) UsernameCache.getUsername(uuid);

            JsonObject json = new JsonObject();
            json.addProperty("uuid", uuid.toString());
            json.addProperty("name", name == null ? uuid.toString() : name);
            json.addProperty("online", MinecraftServer.getConnectionManager().getOnlinePlayerByUuid(uuid) != null);

            array.add(json);
        }

        return array;
    }

    private static JsonObject instance(EventManager.EventInstance instance, Set<Player> busy) {
        LuaEvent<EventParticipant> event = instance.event();

        JsonObject json = new JsonObject();
        json.addProperty("id", instance.id().toString());
        json.addProperty("definition", instance.definition());
        json.addProperty("name", event.getDescription());
        json.addProperty("started", event.isStarted());
        json.addProperty("running", event.isRunning());
        json.add("inputs", inputs(instance));

        JsonArray stages = new JsonArray();

        for (EventStage stage : event.getLoadedStages()) {
            stages.add(stage(stage, busy));
        }

        json.add("stages", stages);

        return json;
    }

    private static JsonArray inputs(EventManager.EventInstance instance) {
        JsonArray array = new JsonArray();

        instance.event().getInputs().entrySet()
                .forEach(entry -> {
                    LuaEventInput<?> input = entry.getValue();
                    Object value = instance.inputValues().get(entry.getKey());

                    JsonObject json = new JsonObject();
                    json.addProperty("key", entry.getKey());
                    json.addProperty("label", input.name());
                    json.addProperty("description", input.description());
                    json.addProperty("type", input.type().getSimpleName().toLowerCase(java.util.Locale.ROOT));
                    json.addProperty("value", value == null ? null : String.valueOf(value));

                    array.add(json);
                });

        return array;
    }

    private static JsonObject stage(EventStage stage, Set<Player> busy) {
        JsonObject json = new JsonObject();
        json.addProperty("name", stage.getStageName());

        Key type = IceStom.getInstance().getStageRegistry().getKey(stage.getClass());
        json.addProperty("type", type == null ? null : type.asString());

        JsonArray transitions = new JsonArray();

        if (stage instanceof Stateful<?> stateful) {
            Object current = stateful.getState();
            json.addProperty("state", String.valueOf(current));

            for (Stateful.Transition<?> change : stateful.getTransitions()) {
                if (change.before() != current) continue;

                JsonObject transition = new JsonObject();
                transition.addProperty("name", change.name());
                transition.addProperty("to", String.valueOf(change.after()));

                transitions.add(transition);
            }
        } else {
            json.add("state", null);
        }

        json.add("transitions", transitions);

        JsonArray players = new JsonArray();

        for (Player player : stage.getPlayers()) {
            busy.add(player);

            JsonObject entry = new JsonObject();
            entry.addProperty("uuid", player.getUuid().toString());
            entry.addProperty("name", player.getUsername());

            players.add(entry);
        }

        json.add("players", players);

        if (stage instanceof RaceStage race) {
            JsonObject grid = new JsonObject();
            grid.addProperty("editable", race.isGridEditable());

            JsonArray drivers = new JsonArray();

            for (EventParticipant participant : race.getStartOrder()) {
                JsonObject driver = new JsonObject();
                driver.addProperty("participant", participant.getUuid().toString());
                driver.addProperty("name", participant.getCurrentPlayer().getUsername());
                driver.addProperty("ghosted", race.isGhosted(participant.getUuid()));

                drivers.add(driver);
            }

            grid.add("drivers", drivers);
            json.add("grid", grid);
        }

        return json;
    }

    static JsonObject bootstrap(PanelSessions.Session session) {
        JsonObject root = new JsonObject();

        JsonObject server = new JsonObject();
        server.addProperty("version", IceStom.VERSION);
        server.addProperty("brand", MinecraftServer.getBrandName());
        root.add("server", server);

        JsonObject sessionJson = new JsonObject();
        sessionJson.addProperty("owner", session.ownerName());
        sessionJson.addProperty("expiresAt", session.expiresAt().toString());
        root.add("session", sessionJson);

        root.add("stages", stageSchemas());

        JsonArray tracks = new JsonArray();
        IceStom.getInstance().getTrackLibrary().getAvailableTracks()
                .stream()
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .forEach(tracks::add);
        root.add("tracks", tracks);

        JsonArray definitions = new JsonArray();
        for (String name : IceStom.getInstance().getEventManager().getEventDefinitions()) {
            definitions.add(definition(name));
        }
        root.add("definitions", definitions);

        return root;
    }

    static JsonObject definition(String name) {
        JsonObject json = new JsonObject();
        json.addProperty("name", name);

        EventDocument document = documentFor(name);

        json.addProperty("editable", document != null);
        json.add("document", document == null ? null : document.toJson());
        json.addProperty("title", document == null ? name : document.name());

        return json;
    }

    private static @Nullable EventDocument documentFor(String name) {
        try {
            return LuauWriter.read(IceStom.getInstance().getEventManager().readDefinition(name));
        } catch (Exception e) {
            return null;
        }
    }

    private static JsonArray stageSchemas() {
        List<Key> keys = new ArrayList<>(IceStom.getInstance().getStageRegistry().getKeys());
        keys.sort((a, b) -> String.CASE_INSENSITIVE_ORDER.compare(a.asString(), b.asString()));

        JsonArray array = new JsonArray();

        for (Key key : keys) {
            StageSchema schema = IceStom.getInstance().getStageRegistry().getSchema(key);

            if (schema == null) continue;

            JsonObject json = new JsonObject();
            json.addProperty("type", key.asString());
            json.addProperty("label", schema.label());
            json.addProperty("description", schema.description());

            JsonArray options = new JsonArray();

            for (StageOption option : schema.options()) {
                options.add(option(option));
            }

            json.add("options", options);
            array.add(json);
        }

        return array;
    }

    private static JsonObject option(StageOption option) {
        JsonObject json = new JsonObject();
        json.addProperty("name", option.name());
        json.addProperty("type", option.type().name().toLowerCase(java.util.Locale.ROOT));
        json.addProperty("label", option.label());
        json.addProperty("description", option.description());
        json.addProperty("required", option.required());
        json.addProperty("min", option.min());
        json.addProperty("max", option.max());

        if (option.choices() == null) {
            json.add("choices", null);
        } else {
            JsonArray choices = new JsonArray();
            option.choices().forEach(choices::add);
            json.add("choices", choices);
        }

        Object defaultValue = option.defaultValue();

        if (defaultValue instanceof Boolean bool) json.addProperty("default", bool);
        else if (defaultValue instanceof Number number) json.addProperty("default", number);
        else if (defaultValue != null) json.addProperty("default", String.valueOf(defaultValue));
        else json.add("default", null);

        return json;
    }
}