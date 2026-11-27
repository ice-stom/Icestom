package io.gitlab.icestom.icestom.event;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;

public class Signups {

    private boolean open;
    private final LinkedHashSet<UUID> drivers = new LinkedHashSet<>();
    private final LinkedHashSet<UUID> reserves = new LinkedHashSet<>();

    public enum Outcome {
        SIGNED,
        UNSIGNED,
        RESERVED,
        UNRESERVED,
        CLOSED,
        ALREADY_SIGNED
    }

    public Outcome toggleDriver(UUID player, boolean bypassClosed) {
        if (drivers.remove(player)) return Outcome.UNSIGNED;
        if (!open && !bypassClosed) return Outcome.CLOSED;

        reserves.remove(player);
        drivers.add(player);

        return Outcome.SIGNED;
    }

    public Outcome toggleReserve(UUID player, boolean moveFromDrivers) {
        if (reserves.remove(player)) return Outcome.UNRESERVED;
        if (drivers.contains(player) && !moveFromDrivers) return Outcome.ALREADY_SIGNED;

        drivers.remove(player);
        reserves.add(player);

        return Outcome.RESERVED;
    }

    public boolean remove(UUID player) {
        return drivers.remove(player) | reserves.remove(player);
    }

    public void clear() {
        drivers.clear();
        reserves.clear();
    }

    public boolean isEmpty() {
        return drivers.isEmpty() && reserves.isEmpty();
    }

    public boolean isOpen() {
        return open;
    }

    public void setOpen(boolean open) {
        this.open = open;
    }

    public List<UUID> getDrivers() {
        return List.copyOf(drivers);
    }

    public List<UUID> getReserves() {
        return List.copyOf(reserves);
    }
}
