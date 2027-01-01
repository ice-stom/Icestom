package io.gitlab.icestom.icestom.event.state;

import org.jetbrains.annotations.Nullable;

import java.util.List;

public interface Stateful<E extends Enum<E>> {
    E getState();

    E getEndState();

    default boolean isAtEnd() {
        return getState() == getEndState();
    }

    List<Transition<E>> getTransitions();

    record Transition<E>(String name, E before, E after, Runnable doTransition, @Nullable Requirement requirement) {
        @FunctionalInterface
        public interface Requirement {
            boolean satisfied();
        }
    }
}
