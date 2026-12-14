package com.dsaviz.api.account;

import java.time.Instant;
import java.util.UUID;

/** A signed-in user. Declare a parameter of this type on a controller method to require login. */
public record AuthUser(UUID id, String email, String username, String displayName, Instant createdAt) {}
