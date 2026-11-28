package com.costpilot.auth.repository;

import java.util.UUID;

/** Only non-secret user fields needed to revalidate an authenticated session. */
public interface UserAuthorizationSnapshot {
    UUID getId();

    String getEmail();

    String getFirstName();

    String getLastName();

    String getRole();

    Boolean getActive();
}
