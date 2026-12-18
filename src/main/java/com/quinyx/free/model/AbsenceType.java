package com.quinyx.free.model;

/** The fixed absence types in Quinyx Free. They can't be created or edited. */
public enum AbsenceType {
    SICK("Sickness", false),
    VACATION("Vacation", false),
    OTHER("Other", true);

    private final String label;
    private final boolean commentRequired;

    AbsenceType(String label, boolean commentRequired) {
        this.label = label;
        this.commentRequired = commentRequired;
    }

    public String getLabel() {
        return label;
    }

    public boolean isCommentRequired() {
        return commentRequired;
    }
}
