package cloud.plasticity.ecp.api.template;

/**
 * Selects how a k3s template is materialized.
 *
 * <p>{@link #DISABLED} is the existing per-cluster provisioning path.
 * {@link #PREBAKED_FAST} reuses tenant-neutral AMI artifacts with a small
 * per-cluster materializer. {@link #SQLITE_SNAPSHOT} is a separate,
 * gated mode for sanitized state snapshots.</p>
 */
public enum TemplateMode {
    DISABLED,
    PREBAKED_FAST,
    SQLITE_SNAPSHOT;

    public static TemplateMode fromString(String value) {
        if (value == null || value.isBlank()) {
            return DISABLED;
        }
        try {
            return valueOf(value.trim().toUpperCase().replace('-', '_'));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unsupported template mode: " + value);
        }
    }
}
