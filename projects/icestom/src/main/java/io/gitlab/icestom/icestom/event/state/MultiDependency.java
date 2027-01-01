package io.gitlab.icestom.icestom.event.state;

import java.util.List;

public class MultiDependency implements Stateful.Transition.Requirement {

    private final List<Stateful.Transition.Requirement> deps;

    public MultiDependency(Stateful.Transition.Requirement... requirements) {
        deps = List.of(requirements);
    }

    @Override
    public boolean satisfied() {
        for (Stateful.Transition.Requirement dep : deps) {
            if (!dep.satisfied()) return false;
        }

        return true;
    }
}
