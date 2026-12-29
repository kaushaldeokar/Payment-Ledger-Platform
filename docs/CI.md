# CI/CD: Container Image Publishing

This project uses separate GitHub Actions workflows per service, all calling reusable `/.github/workflows/ci.yml`.

## Purpose

- Build service JARs and container images on each push.
- Publish images to GitHub Container Registry (GHCR).
- Keep a repository version in `VERSION` and auto-bump patch on pushes to `main`.

## Workflow files and triggers

- `/.github/workflows/version-bump.yml`
  - Trigger: push to `main` (ignores `VERSION`-only commits) and manual dispatch.
  - Purpose: bump patch version in `VERSION`.
- `/.github/workflows/ci-auth-service.yml`
- `/.github/workflows/ci-payment-service.yml`
- `/.github/workflows/ci-ledger-service.yml`
- `/.github/workflows/ci-reconciliation-service.yml`
- `/.github/workflows/ci-api-gateway.yml`
- `/.github/workflows/ci-ui.yml`
  - Trigger: push to `main`, tags `v*`, and manual dispatch.
  - Purpose: publish one image each.
- `/.github/workflows/ci.yml`
  - Trigger: `workflow_call` only (reusable workflow template).

## Permissions and registry destination

```yaml
env:
  REGISTRY: ghcr.io
permissions:
  contents: read
  packages: write
```

- Per-service publish workflows use `contents: read` and `packages: write`.
- `version-bump.yml` uses `contents: write` because it commits `VERSION`.
- `packages: write` is required to push images to GHCR.
- Destination registry is `ghcr.io`.

## Jobs and flow

### 1) Version bump workflow (`version-bump.yml`)

Responsibilities:
- Read `VERSION`.
- Validate SemVer format `x.y.z`.
- On push to `main`, bump patch version (e.g. `1.0.0` -> `1.0.1`).
- Commit and push updated `VERSION` using `github-actions[bot]`.
- Commit and push updated `VERSION` using `github-actions[bot]`.

Rules:
- If `VERSION` is empty, it starts from `0.0.0` before bump logic.
- If format is invalid, workflow fails fast.

### 2) Per-service publish workflows (`ci-*.yml`)

Each service workflow calls reusable `ci.yml` with service-specific inputs (module, image name, Dockerfile, context, port).

- Backend workflows build per-service JAR:

```bash
mvn -B -q -pl <service> -am package -DskipTests
```

- Reusable `ci.yml` then builds and pushes one image using the provided Dockerfile/context and build args:
  - `PORT`
  - `VERSION` (read from `VERSION` file)

The UI workflow also calls `ci.yml`, but skips Maven packaging (`build_jar: false`).

## Tag output strategy

Each published image includes tags from `docker/metadata-action`:

- Explicit version from `VERSION` (example: `1.0.1`)
- Branch name (example: `main`)
- Git tag (example: `v1.0.1`)
- Commit SHA (example: `sha-abc1234`)
- `latest` (default branch only)

## Image names (GHCR destination)

- `ghcr.io/<owner>/payment-ledger-auth-service`
- `ghcr.io/<owner>/payment-ledger-payment-service`
- `ghcr.io/<owner>/payment-ledger-ledger-service`
- `ghcr.io/<owner>/payment-ledger-reconciliation-service`
- `ghcr.io/<owner>/payment-ledger-api-gateway`
- `ghcr.io/<owner>/payment-ledger-ui`

`<owner>` is your GitHub org/user (`github.repository_owner`).

## Expected outputs per run

- A separate workflow run per service (plus UI), each publishing one image.
- Updated `VERSION` commit on `main` pushes from `version-bump.yml`.
- New container images in GHCR with the tag set described above.
- Build logs and metadata visible in GitHub Actions run page.

## Notes

- Tests are currently skipped for image publishing (`-DskipTests`).
- If you want strict PR validation, add a separate `ci.yml` workflow for `mvn verify`.

