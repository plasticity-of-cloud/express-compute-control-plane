package cloud.plasticity.ecp.tenant.service;

import cloud.plasticity.ecp.api.template.PersonalizationDocument;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.services.kms.KmsClient;
import software.amazon.awssdk.services.kms.model.MessageType;
import software.amazon.awssdk.services.kms.model.SignRequest;
import software.amazon.awssdk.services.kms.model.SignResponse;
import software.amazon.awssdk.services.kms.model.SigningAlgorithmSpec;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;

/**
 * Signs the deterministic personalization payload with the platform KMS key.
 *
 * <p>The signature proves the document was issued by the tenant service. It
 * does not encrypt the document and does not make secret material safe to
 * include in user data.</p>
 */
@ApplicationScoped
public class PersonalizationService {

    @Inject
    KmsClient kms;

    @Inject
    ObjectMapper objectMapper;

    @ConfigProperty(name = "express-compute.personalization.kms-key-id", defaultValue = "")
    String signingKeyId;

    public PersonalizationDocument createAndSign(
            String tenantId, String clusterName, String nodePrivateIp, String apiEndpointIp,
            String vpcId, String publicSubnetId, String privateSubnetId, String securityGroupId,
            String region, String accountId, String kubernetesVersion,
            Instant issuedAt, Duration validFor, String nonce) {
        PersonalizationDocument document = new PersonalizationDocument(
            1, tenantId, clusterName, nodePrivateIp, apiEndpointIp, null,
            vpcId, publicSubnetId, privateSubnetId, securityGroupId, region, accountId,
            kubernetesVersion, issuedAt, issuedAt.plus(validFor), nonce,
            null, null, null);
        return sign(document);
    }

    public PersonalizationDocument sign(PersonalizationDocument document) {
        if (signingKeyId == null || signingKeyId.isBlank()) {
            throw new IllegalStateException("Personalization signing KMS key is not configured");
        }
        String payload = document.canonicalPayload();
        SignResponse response = kms.sign(SignRequest.builder()
            .keyId(signingKeyId)
            .message(SdkBytes.fromByteArray(payload.getBytes(StandardCharsets.UTF_8)))
            .messageType(MessageType.RAW)
            .signingAlgorithm(SigningAlgorithmSpec.RSASSA_PKCS1_V1_5_SHA_256)
            .build());
        String signature = Base64.getEncoder().encodeToString(response.signature().asByteArray());
        return document.withSignature(payload, signature, signingKeyId);
    }

    public String toJson(PersonalizationDocument document) {
        try {
            return objectMapper.writeValueAsString(document);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize personalization document", e);
        }
    }
}
