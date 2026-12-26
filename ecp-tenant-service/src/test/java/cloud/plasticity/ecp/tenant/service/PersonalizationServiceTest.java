package cloud.plasticity.ecp.tenant.service;

import cloud.plasticity.ecp.api.template.PersonalizationDocument;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.services.kms.KmsClient;
import software.amazon.awssdk.services.kms.model.MessageType;
import software.amazon.awssdk.services.kms.model.SignRequest;
import software.amazon.awssdk.services.kms.model.SignResponse;
import software.amazon.awssdk.services.kms.model.SigningAlgorithmSpec;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PersonalizationServiceTest {

    @Mock
    KmsClient kms;

    PersonalizationService service;

    @BeforeEach
    void setUp() {
        service = new PersonalizationService();
        service.kms = kms;
        service.objectMapper = new ObjectMapper();
        service.signingKeyId = "arn:aws:kms:us-east-1:123456789012:key/test";
    }

    @Test
    void signsCanonicalPayloadWithRsaSha256() {
        when(kms.sign(any(SignRequest.class))).thenReturn(SignResponse.builder()
            .signature(SdkBytes.fromByteArray(new byte[] {1, 2, 3}))
            .build());

        PersonalizationDocument document = document();
        PersonalizationDocument signed = service.sign(document);

        assertEquals(document.canonicalPayload(), signed.signingPayload());
        assertEquals(service.signingKeyId, signed.signingKeyId());
        assertEquals(Base64.getEncoder().encodeToString(new byte[] {1, 2, 3}), signed.signature());

        ArgumentCaptor<SignRequest> request = ArgumentCaptor.forClass(SignRequest.class);
        verify(kms).sign(request.capture());
        assertEquals(service.signingKeyId, request.getValue().keyId());
        assertEquals(MessageType.RAW, request.getValue().messageType());
        assertEquals(SigningAlgorithmSpec.RSASSA_PKCS1_V1_5_SHA_256,
            request.getValue().signingAlgorithm());
        assertEquals(document.canonicalPayload(),
            new String(request.getValue().message().asByteArray(), StandardCharsets.UTF_8));
    }

    @Test
    void rejectsMissingSigningKeyConfiguration() {
        service.signingKeyId = "";
        assertThrows(IllegalStateException.class, () -> service.sign(document()));
    }

    @Test
    void createsAndSerializesSignedDocument() {
        when(kms.sign(any(SignRequest.class))).thenReturn(SignResponse.builder()
            .signature(SdkBytes.fromByteArray(new byte[] {1, 2, 3}))
            .build());

        PersonalizationDocument signed = service.createAndSign(
            "a1b2c3d4", "demo-cluster", "10.0.64.4", "10.0.64.5",
            "vpc-1", "subnet-public", "subnet-private", "sg-1", "us-east-1",
            "123456789012", "1.36",
            Instant.parse("2026-12-25T00:00:00Z"), java.time.Duration.ofMinutes(5), "nonce-1");

        assertEquals("a1b2c3d4", signed.tenantId());
        assertEquals("https://10.0.64.5:6443", signed.apiEndpoint());
        assertEquals(Instant.parse("2026-12-25T00:05:00Z"), signed.expiresAt());
        String json = service.toJson(signed);
        org.junit.jupiter.api.Assertions.assertTrue(json.contains("\"tenantId\":\"a1b2c3d4\""));
        org.junit.jupiter.api.Assertions.assertTrue(json.contains("\"signature\":\"AQID\""));
        org.junit.jupiter.api.Assertions.assertTrue(
            json.contains("\"signingKeyId\":\"arn:aws:kms:us-east-1:123456789012:key/test\""));
    }

    private static PersonalizationDocument document() {
        return new PersonalizationDocument(
            1, "a1b2c3d4", "demo-cluster", "10.0.64.4", "10.0.64.5", null,
            "vpc-1", "subnet-public", "subnet-private", "sg-1", "us-east-1",
            "123456789012", "1.36",
            Instant.parse("2026-12-25T00:00:00Z"),
            Instant.parse("2026-12-25T00:05:00Z"), "nonce-1",
            null, null, null);
    }
}
