---
name: pos-authentication
description: Use when editing the POS Harmoni authentication service, login and refresh-token flows, JWT claims, users, roles, permissions, scoped RBAC assignments, authority filters, RBAC audit, or access-control endpoints.
---

# POS Authentication

## Role

Owns authentication and access control for POS Harmoni: login, JWT issuance/refresh, users, roles,
permissions, scoped role assignments, and RBAC audit. Database: `db-harmoni-auth`.

Pair with `pos-platform` for gateway identity headers and cross-service authorization.

## Key areas

```text
src/main/java/com/harmoni/auth/
├── adapter/in             # REST controllers
├── adapter/out            # JWT, password, repository adapters
├── application/port       # use-case and output ports
├── application/usecase    # use cases, RbacGuard, RbacAuditRecorder
├── domain/model           # User, Role, Permission, RefreshToken, assignments
├── infrastructure/...     # MyBatis mappers and repository implementations
├── web/filter             # JwtAuthoritiesFilter, HeaderAuthoritiesFilter
└── config                 # SecurityConfig, HexagonalConfig, DbAuthSQLConfig
```

Reference docs in the repo root: `ARCHITECTURE_SUMMARY.md`, `HEXAGONAL_ARCHITECTURE.md`.

## Build and run

```bash
./mvnw test
./mvnw spring-boot:run
```

## Domain invariants

- Keep dependency direction inward: controllers/adapters depend on use cases; domain has no Spring,
  MyBatis, or transport dependencies.
- Permissions are the unit of enforcement; controllers use authority checks.
- Role assignments are scoped by `BRAND`, `CHAIN`, `STORE`, or `GLOBAL` (`scope_type`/`scope_id`).
- System roles cannot be deleted or have their name/scope/code changed.
- `OWN` and `SYS` assignment is restricted to system administrators.
- RBAC changes must be audited.
- Access tokens carry `sub`, `userId`, `roles`, `permissions`, and `scopes`.

## Workflows

### Add a permission or protected endpoint

1. Add/seed the permission using the existing RBAC data path.
2. Add the endpoint in the appropriate controller.
3. Enforce it with the existing authority mechanism (`@PreAuthorize` or the project convention).
4. Update role mappings only through RBAC-aware use cases, not direct mapper writes.
5. Add tests for allowed and denied cases.
6. Tell downstream/client owners if the new authority affects them.

### Change JWT claims or filters

1. Update token generation and the filters together.
2. Check `JwtAuthoritiesFilter` precedence over `HeaderAuthoritiesFilter`.
3. Update gateway header propagation if the claim-to-header mapping changes.
4. Update client expectations only after the auth service is verified.

## Pitfalls

- Do not bypass `RbacGuard` for privileged role/permission changes.
- Do not treat a 403 as a sign-out in auth flows; 403 is authorization, 401 is authentication.
- Do not add framework annotations to the domain layer.
- Do not change token claim names casually; gateway and clients depend on them.
- Do not expose secrets, password hashes, or raw refresh tokens in logs.

## Verification

- `./mvnw test`
- Login, refresh, and `/api/v1/auth/me/authorities` checks.
- Verify allowed and denied RBAC cases.
- Verify audit rows for role/permission/assignment changes when touched.
