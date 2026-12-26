package cloud.plasticity.ecp.api.template;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Non-secret, per-cluster input used by the k3s materializer.
 *
 * <p>This record deliberately has no private-key, token, password, or
 * credential fields. Those values must come from tenant-scoped secret stores,
 * not user data or template metadata.</p>
 */
public record PersonalizationDocument(
        int schemaVersion,
        String tenantId,
        String clusterName,
        String nodePrivateIp,
        String apiEndpointIp,
        String apiEndpoint,
        String vpcId,
        String publicSubnetId,
        String privateSubnetId,
        String securityGroupId,
        String region,
        String accountId,
        String kubernetesVersion,
        Instant issuedAt,
        Instant expiresAt,
        String nonce,
        String signingPayload,
        String signature,
        String signingKeyId) {

    private static final Pattern TENANT_ID = Pattern.compile("[a-f0-9]{8}");
    private static final Pattern CLUSTER_NAME = Pattern.compile("[a-zA-Z][a-zA-Z0-9-]{0,99}");
    private static final Pattern ACCOUNT_ID = Pattern.compile("[0-9]{12}");
    private static final Pattern SECRET_FIELD = Pattern.compile(
            "(?i).*(private[-_]?key|secret[-_]?access[-_]?key|secret[-_]?key|secret|token|password|credential).*" );

    public PersonalizationDocument {
        if (schemaVersion < 1) {
            throw new IllegalArgumentException("schemaVersion must be positive");
        }
        tenantId = requireText(tenantId, "tenantId");
        clusterName = requireText(clusterName, "clusterName");
        nodePrivateIp = requireIpv4(nodePrivateIp, "nodePrivateIp");
        apiEndpointIp = requireIpv4(apiEndpointIp, "apiEndpointIp");
        vpcId = requireText(vpcId, "vpcId");
        publicSubnetId = requireText(publicSubnetId, "publicSubnetId");
        privateSubnetId = requireText(privateSubnetId, "privateSubnetId");
        securityGroupId = requireText(securityGroupId, "securityGroupId");
        region = requireText(region, "region");
        accountId = requireText(accountId, "accountId");
        kubernetesVersion = requireText(kubernetesVersion, "kubernetesVersion");
        issuedAt = Objects.requireNonNull(issuedAt, "issuedAt is required");
        expiresAt = Objects.requireNonNull(expiresAt, "expiresAt is required");
        nonce = requireText(nonce, "nonce");

        if (!TENANT_ID.matcher(tenantId).matches()) {
            throw new IllegalArgumentException("tenantId must be an 8-character lowercase hex ID");
        }
        if (!CLUSTER_NAME.matcher(clusterName).matches()) {
            throw new IllegalArgumentException("clusterName must start with a letter and contain only [a-zA-Z0-9-]");
        }
        if (!ACCOUNT_ID.matcher(accountId).matches()) {
            throw new IllegalArgumentException("accountId must be a 12-digit AWS account ID");
        }
        if (!kubernetesVersion.matches("1\\.[0-9]+")) {
            throw new IllegalArgumentException("kubernetesVersion must look like 1.36");
        }
        if (!expiresAt.isAfter(issuedAt)) {
            throw new IllegalArgumentException("expiresAt must be after issuedAt");
        }
        if (apiEndpoint == null || apiEndpoint.isBlank()) {
            apiEndpoint = "https://" + apiEndpointIp + ":6443";
        }
        boolean hasSignatureMaterial = signingPayload != null || signature != null || signingKeyId != null;
        if (hasSignatureMaterial
                && (signingPayload == null || signingPayload.isBlank()
                    || signature == null || signature.isBlank()
                    || signingKeyId == null || signingKeyId.isBlank())) {
            throw new IllegalArgumentException(
                    "signingPayload, signature, and signingKeyId must be supplied together");
        }
    }

    /**
     * Returns the deterministic payload signed by the tenant service.
     * The materializer must reconstruct this exact value before verifying the
     * KMS signature. Timestamps are represented as epoch seconds to avoid
     * JSON/ISO formatting differences between Java and Python.
     */
    public String canonicalPayload() {
        return "accountId=" + accountId + "\n"
                + "apiEndpoint=" + apiEndpoint + "\n"
                + "apiEndpointIp=" + apiEndpointIp + "\n"
                + "clusterName=" + clusterName + "\n"
                + "expiresAt=" + expiresAt.getEpochSecond() + "\n"
                + "issuedAt=" + issuedAt.getEpochSecond() + "\n"
                + "kubernetesVersion=" + kubernetesVersion + "\n"
                + "nodePrivateIp=" + nodePrivateIp + "\n"
                + "nonce=" + nonce + "\n"
                + "privateSubnetId=" + privateSubnetId + "\n"
                + "publicSubnetId=" + publicSubnetId + "\n"
                + "region=" + region + "\n"
                + "schemaVersion=" + schemaVersion + "\n"
                + "securityGroupId=" + securityGroupId + "\n"
                + "tenantId=" + tenantId + "\n"
                + "vpcId=" + vpcId;
    }

    public PersonalizationDocument withSignature(
            String signingPayload, String signature, String signingKeyId) {
        return new PersonalizationDocument(
                schemaVersion, tenantId, clusterName, nodePrivateIp, apiEndpointIp,
                apiEndpoint, vpcId, publicSubnetId, privateSubnetId, securityGroupId,
                region, accountId, kubernetesVersion, issuedAt, expiresAt, nonce,
                signingPayload, signature, signingKeyId);
    }

    public boolean hasSignature() {
        return signingPayload != null && signature != null && signingKeyId != null;
    }

    /**
     * Rejects secret-shaped keys before a caller turns a JSON object into a
     * personalization document.
     */
    public static void rejectSecretFields(Map<String, ?> fields) {
        Set<String> keys = fields.keySet();
        for (String key : keys) {
            if (SECRET_FIELD.matcher(key).matches()) {
                throw new IllegalArgumentException("Secret-shaped personalization field is forbidden: " + key);
            }
        }
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
        return value;
    }

    private static String requireIpv4(String value, String field) {
        requireText(value, field);
        String[] parts = value.split("\\.", -1);
        if (parts.length != 4) {
            throw new IllegalArgumentException(field + " must be an IPv4 address");
        }
        for (String part : parts) {
            try {
                int octet = Integer.parseInt(part);
                if (octet < 0 || octet > 255 || !Integer.toString(octet).equals(part)) {
                    throw new IllegalArgumentException(field + " must be an IPv4 address");
                }
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException(field + " must be an IPv4 address");
            }
        }
        return value;
    }
}
