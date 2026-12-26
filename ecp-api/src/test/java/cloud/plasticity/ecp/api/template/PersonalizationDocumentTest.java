package cloud.plasticity.ecp.api.template;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PersonalizationDocumentTest {

    @Test
    void acceptsValidDocumentAndDerivesApiEndpoint() {
        PersonalizationDocument doc = new PersonalizationDocument(
                1,
                "a1b2c3d4",
                "demo-cluster",
                "10.0.64.4",
                "10.0.64.5",
                null,
                "vpc-0123456789abcdef0",
                "subnet-public",
                "subnet-private",
                "sg-0123456789abcdef0",
                "us-east-1",
                "123456789012",
                "1.36",
                Instant.parse("2026-12-25T00:00:00Z"),
                Instant.parse("2026-12-25T00:05:00Z"),
                "nonce-1", null, null, null);

        assertEquals("https://10.0.64.5:6443", doc.apiEndpoint());
    }

    @Test
    void rejectsInvalidAddressesAndIdentity() {
        assertThrows(IllegalArgumentException.class, () -> new PersonalizationDocument(
                1, "A1B2C3D4", "demo", "10.0.64.4", "10.0.64.5", null,
                "vpc-1", "subnet-1", "subnet-2", "sg-1", "us-east-1", "123456789012",
                "1.36", Instant.now(), Instant.now().plusSeconds(60), "nonce", null, null, null));
        assertThrows(IllegalArgumentException.class, () -> new PersonalizationDocument(
                1, "a1b2c3d4", "demo", "999.0.64.4", "10.0.64.5", null,
                "vpc-1", "subnet-1", "subnet-2", "sg-1", "us-east-1", "123456789012",
                "1.36", Instant.now(), Instant.now().plusSeconds(60), "nonce", null, null, null));
        assertThrows(IllegalArgumentException.class, () -> new PersonalizationDocument(
                1, "a1b2c3d4", "demo", "10.0.64.4", "10.0.64.5", null,
                "vpc-1", "subnet-1", "subnet-2", "sg-1", "us-east-1", "123456789012",
                "1.36", Instant.now(), Instant.now().minusSeconds(1), "nonce", null, null, null));
    }

    @Test
    void rejectsSecretShapedFields() {
        assertThrows(IllegalArgumentException.class,
                () -> PersonalizationDocument.rejectSecretFields(Map.of("caPrivateKey", "value")));
        assertThrows(IllegalArgumentException.class,
                () -> PersonalizationDocument.rejectSecretFields(Map.of("bootstrapToken", "value")));
        PersonalizationDocument.rejectSecretFields(Map.of("apiEndpointIp", "10.0.64.5"));
    }

    @Test
    void canonicalPayloadIsStableAndSignatureCanBeAttached() {
        PersonalizationDocument doc = new PersonalizationDocument(
                1, "a1b2c3d4", "demo-cluster", "10.0.64.4", "10.0.64.5", null,
                "vpc-1", "subnet-public", "subnet-private", "sg-1", "us-east-1",
                "123456789012", "1.36",
                Instant.parse("2026-12-25T00:00:00Z"),
                Instant.parse("2026-12-25T00:05:00Z"), "nonce-1",
                null, null, null);

        String payload = doc.canonicalPayload();
        PersonalizationDocument signed = doc.withSignature(payload, "c2ln", "key-1");

        assertEquals(payload, signed.signingPayload());
        assertEquals("c2ln", signed.signature());
        assertEquals("key-1", signed.signingKeyId());
        assertEquals(true, signed.hasSignature());
        assertEquals(signed, signed.withSignature(payload, "c2ln", "key-1"));
    }

    @Test
    void rejectsPartialSignatureMaterial() {
        assertThrows(IllegalArgumentException.class, () -> new PersonalizationDocument(
                1, "a1b2c3d4", "demo-cluster", "10.0.64.4", "10.0.64.5", null,
                "vpc-1", "subnet-public", "subnet-private", "sg-1", "us-east-1",
                "123456789012", "1.36",
                Instant.parse("2026-12-25T00:00:00Z"),
                Instant.parse("2026-12-25T00:05:00Z"), "nonce-1",
                "payload", null, null));
    }
}
