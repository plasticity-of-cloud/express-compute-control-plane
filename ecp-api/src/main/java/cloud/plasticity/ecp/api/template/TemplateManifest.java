package cloud.plasticity.ecp.api.template;

import java.time.Instant;
import java.util.Objects;

/**
 * Immutable, tenant-neutral description of a k3s template.
 *
 * <p>The manifest identifies artifacts but contains no tenant identity,
 * credentials, private keys, or per-cluster addresses.</p>
 */
public record TemplateManifest(
        String templateId,
        TemplateMode mode,
        String distribution,
        String kubernetesVersion,
        String architecture,
        String ecpVersion,
        String baseAmiId,
        String dataSnapshotId,
        String sha256,
        int personalizationSchemaVersion,
        Instant createdAt) {

    public TemplateManifest {
        templateId = requireText(templateId, "templateId");
        mode = Objects.requireNonNull(mode, "mode is required");
        distribution = requireText(distribution, "distribution");
        kubernetesVersion = requireText(kubernetesVersion, "kubernetesVersion");
        architecture = requireText(architecture, "architecture");
        ecpVersion = requireText(ecpVersion, "ecpVersion");
        baseAmiId = requireText(baseAmiId, "baseAmiId");
        sha256 = requireText(sha256, "sha256");
        createdAt = Objects.requireNonNull(createdAt, "createdAt is required");

        if (!"k3s".equals(distribution)) {
            throw new IllegalArgumentException("Only k3s templates are supported by this manifest");
        }
        if (!architecture.equals("arm64") && !architecture.equals("x86_64")) {
            throw new IllegalArgumentException("architecture must be arm64 or x86_64");
        }
        if (!sha256.matches("[a-f0-9]{64}")) {
            throw new IllegalArgumentException("sha256 must be a lowercase hexadecimal SHA-256 digest");
        }
        if (personalizationSchemaVersion < 1) {
            throw new IllegalArgumentException("personalizationSchemaVersion must be positive");
        }
        if (mode == TemplateMode.SQLITE_SNAPSHOT && (dataSnapshotId == null || dataSnapshotId.isBlank())) {
            throw new IllegalArgumentException("dataSnapshotId is required for SQLITE_SNAPSHOT templates");
        }
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
        return value;
    }
}
