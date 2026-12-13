# TODO

Follow-ups after the codriverlabs -> plasticity-of-cloud migration (2026-12-09).

## Release / GHCR

- [ ] Grant the `express-compute-control-plane` repo write access to the `plasticity-of-cloud` GHCR packages (`express-compute-auth-proxy`, `express-compute-pod-identity-webhook`, `express-compute-karpenter-support`, and the `helm/*` charts), or allow GitHub Actions to create packages in the org. Release runs fail at push with `403 permission_denied: write_package`; JVM tests and the native image build itself pass.
- [ ] Re-run the `Release` workflow for `v1.3.3` once GHCR access is fixed (and `v1.3.2` only if its assets are still needed).
- [ ] Optionally remove the accidental `1.1.6-SNAPSHOT` artifacts published to the plasticity-of-cloud Maven packages during the migration.

## Later

- [ ] Migrate Maven coordinates from `cloud.plasticity` to `cloud.plasticity` (groupIds, packages, imports) in a coordinated community + pro change.
