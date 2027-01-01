package io.gitlab.icestom.lua;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public record LuaTuple(List<?> values) {
    public static LuaTuple of(Object... values) {
        return new LuaTuple(Collections.unmodifiableList(Arrays.asList(values.clone())));
    }

    public static <T> TypedList<T> typedList(Class<T> elementType, List<? extends T> values) {
        return new TypedList<>(elementType, values);
    }

    public record TypedList<T>(Class<T> elementType, List<? extends T> values) {}
}