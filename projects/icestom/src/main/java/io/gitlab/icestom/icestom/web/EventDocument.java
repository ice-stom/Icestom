package io.gitlab.icestom.icestom.web;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import io.gitlab.icestom.icestom.IceStom;
import io.gitlab.icestom.icestom.event.stage.StageOption;
import io.gitlab.icestom.icestom.event.stage.StageSchema;
import net.kyori.adventure.key.Key;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public record EventDocument(String name, List<Input> inputs, List<Stage> stages, JsonObject metadata) {

    private static final Pattern INPUT_TOKEN = Pattern.compile("^\\{\\{input\\.([a-zA-Z0-9_]+)\\}\\}$");
    private static final Pattern LUA_IDENTIFIER = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");
    private static final Set<String> LUA_KEYWORDS = Set.of(
            "and", "break", "continue", "do", "else", "elseif", "end", "false", "for", "function", "goto",
            "if", "in", "local", "nil", "not", "or", "repeat", "return", "then", "true", "until", "while"
    );

    public record Input(String key, String type, String label, String description) {}

    public enum HeatMode {
        SINGLE,
        PARALLEL,
        SEQUENTIAL
    }

    public record Stage(String type, String name, Map<String, Object> options, List<Integer> splitBuckets, HeatMode heatMode) {
        public Stage {
            options = Collections.unmodifiableMap(new LinkedHashMap<>(options));
            splitBuckets = Collections.unmodifiableList(new ArrayList<>(splitBuckets));
        }

        public Stage(String type, String name, Map<String, Object> options, List<Integer> splitBuckets) {
            this(type, name, options, splitBuckets, splitBuckets.isEmpty() ? HeatMode.SINGLE : HeatMode.PARALLEL);
        }

        public Stage(String type, String name, Map<String, Object> options) {
            this(type, name, options, List.of(), HeatMode.SINGLE);
        }
    }

    public EventDocument {
        inputs = List.copyOf(inputs);
        stages = List.copyOf(stages);
        metadata = metadata.deepCopy();
    }

    public EventDocument(String name, List<Stage> stages) {
        this(name, List.of(), stages, metadata(name, List.of(), stages));
    }

    public EventDocument(String name, List<Input> inputs, List<Stage> stages) {
        this(name, inputs, stages, metadata(name, inputs, stages));
    }

    public static EventDocument fromJson(JsonObject json) {
        String name = Http.requireString(json, "name");

        if (name.isBlank()) throw new Http.BadRequestException("Event name can't be blank");

        List<Input> inputs = inputsFromJson(json);
        Map<String, Input> inputsByKey = new HashMap<>();
        inputs.forEach(input -> inputsByKey.put(input.key(), input));

        JsonElement stagesElement = json.get("stages");

        if (stagesElement == null || !stagesElement.isJsonArray()) {
            throw new Http.BadRequestException("Missing 'stages' array");
        }

        List<Stage> stages = new ArrayList<>();

        for (JsonElement element : stagesElement.getAsJsonArray()) {
            if (!element.isJsonObject()) throw new Http.BadRequestException("Each stage must be an object");

            stages.add(stageFromJson(element.getAsJsonObject(), inputsByKey));
        }

        if (stages.isEmpty()) throw new Http.BadRequestException("An event needs at least one stage");

        validateStageNames(stages);

        return new EventDocument(name, inputs, stages, json);
    }

    private static List<Input> inputsFromJson(JsonObject json) {
        JsonElement element = json.get("inputs");
        if (element == null || element.isJsonNull()) return List.of();
        if (!element.isJsonArray()) throw new Http.BadRequestException("'inputs' must be an array");

        List<Input> inputs = new ArrayList<>();
        Set<String> names = new HashSet<>();

        for (JsonElement entry : element.getAsJsonArray()) {
            if (!entry.isJsonObject()) throw new Http.BadRequestException("Each input must be an object");

            JsonObject input = entry.getAsJsonObject();
            String key = input.has("key") ? Http.requireString(input, "key") : Http.requireString(input, "name");
            if (!LUA_IDENTIFIER.matcher(key).matches() || LUA_KEYWORDS.contains(key)) {
                throw new Http.BadRequestException("Input key '" + key + "' must be a Lua identifier");
            }
            if (!names.add(key)) throw new Http.BadRequestException("Duplicate input key '" + key + "'");

            String type = Http.requireString(input, "type").toLowerCase(java.util.Locale.ROOT);
            if (type.equals("boolean")) type = "bool";
            if (!Set.of("string", "integer", "number", "bool", "track").contains(type)) {
                throw new Http.BadRequestException("Input '" + key + "' has unsupported type '" + type + "'");
            }

            String label = optionalString(input, "label", key);
            String description = optionalString(input, "description", "");
            if (label.isBlank()) throw new Http.BadRequestException("Input '" + key + "' needs a label");

            inputs.add(new Input(key, type, label, description));
        }

        return List.copyOf(inputs);
    }

    private static String optionalString(JsonObject json, String field, String fallback) {
        JsonElement element = json.get(field);
        if (element == null || element.isJsonNull()) return fallback;
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
            throw new Http.BadRequestException("Field '" + field + "' must be a string");
        }
        return element.getAsString();
    }

    private static Stage stageFromJson(JsonObject json, Map<String, Input> inputs) {
        String type = Http.requireString(json, "type");
        String stageName = Http.requireString(json, "name");

        if (stageName.isBlank()) throw new Http.BadRequestException("Stage name can't be blank");

        Key key;
        try {
            key = Key.key(type);
        } catch (Exception e) {
            throw new Http.BadRequestException("'" + type + "' isn't a valid stage key");
        }

        StageSchema schema = IceStom.getInstance().getStageRegistry().getSchema(key);

        if (schema == null) {
            throw new Http.BadRequestException("Stage type '" + type + "' can't be built from the panel");
        }

        JsonObject rawOptions = json.has("options") && json.get("options").isJsonObject()
                ? json.getAsJsonObject("options")
                : new JsonObject();

        Map<String, Object> options = new LinkedHashMap<>();

        for (StageOption option : schema.options()) {
            JsonElement value = rawOptions.get(option.name());

            if (value == null || value.isJsonNull()) {
                if (option.required()) {
                    throw new Http.BadRequestException(
                            "Stage '" + stageName + "' is missing required option '" + option.name() + "'");
                }

                if (option.defaultValue() != null) options.put(option.name(), option.defaultValue());

                continue;
            }

            options.put(option.name(), coerce(stageName, option, value, inputs));
        }

        List<Integer> splitBuckets = splitBuckets(json);
        return new Stage(key.asString(), stageName, options, splitBuckets, heatMode(json, splitBuckets));
    }

    private static HeatMode heatMode(JsonObject stage, List<Integer> splitBuckets) {
        JsonElement element = stage.get("heatMode");
        if (element == null || element.isJsonNull()) {
            return splitBuckets.isEmpty() ? HeatMode.SINGLE : HeatMode.PARALLEL;
        }
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
            throw new Http.BadRequestException("Stage heat mode must be a string");
        }

        HeatMode mode = switch (element.getAsString().toLowerCase(java.util.Locale.ROOT)) {
            case "single" -> HeatMode.SINGLE;
            case "parallel" -> HeatMode.PARALLEL;
            case "sequential" -> HeatMode.SEQUENTIAL;
            default -> throw new Http.BadRequestException("Stage heat mode must be single, parallel, or sequential");
        };
        if (splitBuckets.isEmpty() != (mode == HeatMode.SINGLE)) {
            throw new Http.BadRequestException("Multiple heat modes need split bucket limits");
        }
        return mode;
    }

    static List<Integer> splitBuckets(JsonObject stage) {
        JsonElement element = stage.get("split");
        if (element == null || element.isJsonNull()) return List.of();
        if (!element.isJsonArray()) throw new Http.BadRequestException("Stage split must be an array of bucket limits");

        JsonArray buckets = element.getAsJsonArray();
        if (buckets.size() < 2 || buckets.size() > 32) {
            throw new Http.BadRequestException("A split needs between 2 and 32 buckets");
        }

        List<Integer> limits = new ArrayList<>();
        int unlimitedBuckets = 0;
        for (int i = 0; i < buckets.size(); i++) {
            JsonElement bucket = buckets.get(i);
            if (bucket == null || bucket.isJsonNull()) {
                if (++unlimitedBuckets > 1) {
                    throw new Http.BadRequestException("At most one split bucket can have no participant limit");
                }
                limits.add(null);
                continue;
            }
            if (!bucket.isJsonPrimitive() || !bucket.getAsJsonPrimitive().isNumber()) {
                throw new Http.BadRequestException("Split bucket limits must be positive integers or null for unlimited");
            }

            try {
                int limit = bucket.getAsBigDecimal().intValueExact();
                if (limit < 1) throw new ArithmeticException();
                limits.add(limit);
            } catch (ArithmeticException e) {
                throw new Http.BadRequestException("Split bucket limits must be positive integers or null for unlimited");
            }
        }

        return limits;
    }

    private static Object coerce(String stageName, StageOption option, JsonElement value, Map<String, Input> inputs) {
        if (!value.isJsonPrimitive()) {
            throw new Http.BadRequestException(
                    "Option '" + option.name() + "' on stage '" + stageName + "' must be a plain value");
        }

        String inputReference = inputReference(stageName, option, value, inputs);
        if (inputReference != null) return inputReference;

        return switch (option.type()) {
            case STRING, TRACK -> {
                String string = value.getAsString();

                if (string.isBlank()) {
                    throw new Http.BadRequestException(
                            "Option '" + option.name() + "' on stage '" + stageName + "' can't be blank");
                }

                if (option.choices() != null && !option.choices().contains(string)) {
                    throw new Http.BadRequestException(
                            "Option '" + option.name() + "' on stage '" + stageName + "' must be one of "
                                    + String.join(", ", option.choices()));
                }

                yield string;
            }
            case BOOLEAN -> {
                if (!value.getAsJsonPrimitive().isBoolean()) {
                    throw new Http.BadRequestException(
                            "Option '" + option.name() + "' on stage '" + stageName + "' must be true or false");
                }

                yield value.getAsBoolean();
            }
            case NUMBER -> {
                if (!value.getAsJsonPrimitive().isNumber()) {
                    throw new Http.BadRequestException(
                            "Option '" + option.name() + "' on stage '" + stageName + "' must be a number");
                }

                double number = value.getAsDouble();

                if (option.min() != null && number < option.min()) {
                    throw new Http.BadRequestException(
                            "Option '" + option.name() + "' on stage '" + stageName + "' must be at least " + option.min());
                }

                if (option.max() != null && number > option.max()) {
                    throw new Http.BadRequestException(
                            "Option '" + option.name() + "' on stage '" + stageName + "' must be at most " + option.max());
                }

                yield number;
            }
        };
    }

    private static String inputReference(
            String stageName,
            StageOption option,
            JsonElement value,
            Map<String, Input> inputs
    ) {
        if (!value.getAsJsonPrimitive().isString()) return null;

        String raw = value.getAsString();
        Matcher matcher = INPUT_TOKEN.matcher(raw);
        if (!matcher.matches()) return null;

        String key = matcher.group(1);
        Input input = inputs.get(key);
        if (input == null) {
            throw new Http.BadRequestException("Stage '" + stageName + "' references unknown input '" + key + "'");
        }

        boolean compatible = switch (option.type()) {
            case STRING -> Set.of("string", "track").contains(input.type());
            case TRACK -> input.type().equals("track");
            case NUMBER -> Set.of("number", "integer").contains(input.type());
            case BOOLEAN -> input.type().equals("bool");
        };

        if (!compatible) {
            throw new Http.BadRequestException("Input '" + key + "' can't be used for option '" + option.name() + "'");
        }

        return raw;
    }

    private static void validateStageNames(List<Stage> stages) {
        Set<String> names = new HashSet<>();
        for (Stage stage : stages) {
            int count = stage.splitBuckets().isEmpty() ? 1 : stage.splitBuckets().size();
            for (int i = 0; i < count; i++) {
                String name = count == 1 ? stage.name() : stage.name() + " " + branchSuffix(i);
                if (!names.add(name.toLowerCase(java.util.Locale.ROOT))) {
                    throw new Http.BadRequestException("Duplicate stage name '" + name + "'");
                }
            }
        }
    }

    private static String branchSuffix(int index) {
        StringBuilder suffix = new StringBuilder();
        int value = index;
        do {
            suffix.insert(0, (char) ('A' + value % 26));
            value = value / 26 - 1;
        } while (value >= 0);
        return suffix.toString();
    }

    public JsonObject toJson() {
        return metadata.deepCopy();
    }

    private static JsonObject metadata(String name, List<Input> inputs, List<Stage> stages) {
        JsonObject json = new JsonObject();
        json.addProperty("name", name);

        JsonArray inputArray = new JsonArray();
        for (Input input : inputs) {
            JsonObject item = new JsonObject();
            item.addProperty("name", input.key());
            item.addProperty("type", input.type());
            item.addProperty("label", input.label());
            item.addProperty("description", input.description());
            inputArray.add(item);
        }
        json.add("inputs", inputArray);

        JsonArray stageArray = new JsonArray();
        for (Stage stage : stages) {
            JsonObject item = new JsonObject();
            item.addProperty("type", stage.type());
            item.addProperty("name", stage.name());

            JsonObject options = new JsonObject();
            stage.options().forEach((key, value) -> options.add(key, Http.GSON.toJsonTree(value)));
            item.add("options", options);

            if (!stage.splitBuckets().isEmpty()) {
                JsonArray buckets = new JsonArray();
                stage.splitBuckets().forEach(limit -> buckets.add(
                        limit == null ? com.google.gson.JsonNull.INSTANCE : new com.google.gson.JsonPrimitive(limit)));
                item.add("split", buckets);
                item.addProperty("heatMode", stage.heatMode().name().toLowerCase(java.util.Locale.ROOT));
            }

            stageArray.add(item);
        }
        json.add("stages", stageArray);

        return json;
    }
}
