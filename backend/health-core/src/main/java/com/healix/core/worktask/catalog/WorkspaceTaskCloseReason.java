package com.healix.core.worktask.catalog;

public enum WorkspaceTaskCloseReason {
    CONDITION,
    FORM,
    EXPIRED,
    CANCEL,
    /** 健管师已核对/跟进办结（评估升级等） */
    REVIEWED;

    public boolean matches(String value) {
        return name().equals(value);
    }
}
