package io.gitlab.icestom.icestom.permission;

import java.util.UUID;

@FunctionalInterface
public interface PermissionHandler {
    TriState query(UUID uuid, String permission);
}
