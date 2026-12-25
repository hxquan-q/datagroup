package com.dati.permission.domain.model;

public enum Permission {
    /** Subject query grant ("可问数") stored in resource_acl; the only permission granted to regular users. */
    VIEW,
    /** Administrative access; only administrators hold EDIT in permission checks. */
    EDIT;

    /** Hierarchical levels: an EDIT grant also covers VIEW, so legacy EDIT rows still allow querying the subject. */
    public boolean covers(Permission required) {
        return this.ordinal() >= required.ordinal();
    }
}
