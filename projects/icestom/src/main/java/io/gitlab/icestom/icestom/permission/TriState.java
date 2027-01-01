package io.gitlab.icestom.icestom.permission;

public enum TriState {
    UNSET,
    DENY,
    ALLOW;

    public boolean defaultAllowed() {
        return this != DENY;
    }

    public boolean explicitlyAllowed() {
        return this == ALLOW;
    }
}
