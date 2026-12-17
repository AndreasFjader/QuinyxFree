package com.quinyx.free.model;

public enum AbsenceStatus {
    PENDING("Waiting for approval"),
    APPROVED("Approved"),
    REJECTED("Rejected");

    private final String label;

    AbsenceStatus(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }
}
