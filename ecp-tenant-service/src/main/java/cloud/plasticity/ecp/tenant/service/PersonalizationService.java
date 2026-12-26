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

import java.nio.charset.StandardCharsets;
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

    @ConfigProperty(name = "express-compute.personalization.kms-key-id", defaultValue = "")
    String signingKeyId;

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
}
