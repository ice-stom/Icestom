package io.gitlab.icestom.icestom.event.state;

import org.jetbrains.annotations.NotNull;

public class StatefulDependency<E extends Enum<E>> implements Stateful.Transition.Requirement {

    final @NotNull Stateful<E> stage;

    public StatefulDependency(@NotNull Stateful<E> stage) {
        this.stage = stage;
    }

    @Override
    public boolean satisfied() {
        return stage.isAtEnd();
    }
}
