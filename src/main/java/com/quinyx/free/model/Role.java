package com.quinyx.free.model;

public enum Role {
    MANAGER("Manager"),
    ADMIN("Admin"),
    USER("User");

    private final String label;

    Role(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
