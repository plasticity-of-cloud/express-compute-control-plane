# k3s SQLite template materialization

**Status:** Implementation started; template and snapshot validation not yet complete
**Date:** 2026-12-25

## 1. Decision

Do not clone a live tenant's SQLite database and rewrite identity strings. A k3s SQLite datastore contains Kubernetes objects, service-account state, node identity, certificates, and controller state. Blind replacement can leave an old CA, node, token, or IP in the datastore.

The work is split into two tracks:

1. **Prebaked fast bootstrap** — reuse the existing golden AMI and artifacts, but replace the long first-boot installation path with a small identity/configuration materializer. This is the first implementation track.
2. **Sanitized SQLite snapshot** — only after a template can be proven tenant-neutral and every identity can be rotated or reconciled through supported k3s/Kubernetes mechanisms.

The current AMI already proves that k3s can reach `/readyz` in about 11 seconds once the runtime identity and k3s are started. That measurement does not include EC2 launch, tenant setup, CNI, add-ons, or worker readiness. A template must not claim a 30-second full-cluster SLO until those phases are measured.

## 2. Template contract

`cloud.plasticity.ecp.api.template.TemplateManifest` describes a template without embedding tenant state:

| Field | Meaning |
|---|---|
| `templateId` | Immutable template identifier. |
| `distribution` | `k3s` for this design. |
| `kubernetesVersion` | Kubernetes track, such as `1.36`. |
| `architecture` | `arm64` or `x86_64`. |
| `ecpVersion` | ECP compatibility version. |
| `baseAmiId` | AMI containing k3s binaries, images, charts, and boot tooling. |
| `dataSnapshotId` | Optional sanitized data-volume snapshot for the SQLite track. |
| `sha256` | Digest of the template manifest/artifact bundle. |
| `personalizationSchemaVersion` | Version of the launch contract. |
| `createdAt` | UTC creation time. |

`TemplateMode` is explicit:

- `DISABLED`: existing non-template provisioning path.
- `PREBAKED_FAST`: reuse the AMI and pre-staged artifacts with a small boot materializer.
- `SQLITE_SNAPSHOT`: use a sanitized data snapshot only after the safety gates in section 5 pass.

`PersonalizationDocument` is the non-secret, per-launch input. It contains tenant/cluster IDs, node and retained API addresses, VPC/subnet/security-group IDs, region, account, and issue/expiry metadata. It must not contain CA private keys, service-account private keys, SSH keys, tokens, passwords, or credential material.

The document is a transport contract, not proof of authenticity. The production materializer must verify a signature from the tenant provisioning service before applying it. Until that verification is implemented, the script is a prototype and must not be enabled for tenant clusters.

## 3. Required identity model

Every materialized cluster must receive new values for:

- tenant ID and cluster name;
- node private IP and retained API ENI address;
- Kubernetes CA certificate/key;
- service-account signing key and JWKS registration;
- k3s server/agent tokens;
- API server serving certificates and SANs;
- admin/client credentials;
- Karpenter/workload-identity registration.

The retained API ENI address is the stable endpoint for workers and Access VPC clients. The node primary address can change and must be re-read from IMDS before k3s starts.

## 4. Prebaked fast-bootstrap sequence

```text
AMI contains k3s, airgap images, charts, CNI, and boot scripts
  -> tenant-service launches EC2 with a personalization document
  -> ecp-k3s-materializer validates and renders cluster.env
  -> runtime identity service renders current IMDS node IP and endpoint SANs
  -> k3s starts with tenant CA/SA material
  -> pre-staged charts/add-ons are applied without downloading artifacts
  -> readiness and isolation checks complete
```

The materializer must be idempotent. It may rewrite the same tenant's configuration on stop/resume, but it must never copy another tenant's state.

## 5. SQLite snapshot safety gates

A `SQLITE_SNAPSHOT` template cannot be used until all of these are true:

1. The source cluster is stopped cleanly and contains no tenant workload state.
2. Tenant ID, cluster name, node name, node IP, endpoint, CA, SA keys, tokens, and credentials are replaced or rotated through supported mechanisms.
3. No old CA, IP, hostname, tenant ID, account ID, ARN, token, or private key remains in the datastore or filesystem.
4. Service-account tokens and kubeconfig credentials from the template are invalid in the materialized cluster.
5. Two clusters created from one template have different CA/SA fingerprints, tokens, node identities, and credentials, and credentials from one fail against the other.
6. The template and materialization process are versioned and reproducible.
7. Stop/resume of a materialized cluster preserves its state and does not re-run template sanitization.

If these gates cannot be met, keep SQLite snapshot mode disabled and use the prebaked fast-bootstrap track.

## 6. Acceptance tests

| Test | Assertion |
|---|---|
| `TemplateManifestTest` | Required fields and compatibility inputs are validated. |
| `PersonalizationDocumentTest` | Required fields are present; secret-shaped fields are rejected; addresses parse correctly. |
| `ecp-k3s-materializer` shell test | Renders deterministic `cluster.env`, rejects malformed input, and does not write secret material. |
| Template isolation test | Two clusters from one template share no tenant identity, keys, tokens, or node identity. |
| Stop/resume test | EBS state and cluster identity survive; only runtime IP/SAN reconciliation runs. |
| Latency test | EC2 launch, materialize, API ready, add-on ready, and first worker ready are measured separately. |
| Access VPC test | Only TCP 6443 reaches the retained API endpoint; SSH/kubelet/pod access remains blocked. |

## 7. Implementation slices

1. Contract records and materializer input validation.
2. AMI/materializer integration and pre-staged HelmChart/manifests.
3. Tenant-service personalization document generation and signing.
4. Template build/manifest pipeline.
5. Snapshot sanitization research and proof, disabled by default.
6. Two-cluster isolation and latency validation.
