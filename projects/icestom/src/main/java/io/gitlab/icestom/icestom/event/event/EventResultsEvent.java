package io.gitlab.icestom.icestom.event.event;

import io.gitlab.icestom.icestom.event.IceStomEvent;
import io.gitlab.icestom.icestom.event.StageResults;
import net.minestom.server.event.Event;

public record EventResultsEvent(IceStomEvent<?> event, StageResults results) implements Event {}
