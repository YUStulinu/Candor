package com.candor.tenancy;

import java.util.UUID;

/** An authenticated principal that owns data. Implemented by the security layer's user principal. */
public interface TenantPrincipal {

    UUID userId();
}
