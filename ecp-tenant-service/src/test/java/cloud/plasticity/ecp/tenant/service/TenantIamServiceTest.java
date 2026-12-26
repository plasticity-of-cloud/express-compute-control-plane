package cloud.plasticity.ecp.tenant.service;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TenantIamServiceTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void policyAllowsKmsVerificationForConfiguredPersonalizationKey() throws Exception {
        String policy = invokePolicy("arn:aws:kms:us-east-1:123456789012:key/test");
        JsonNode statements = objectMapper.readTree(policy).get("Statement");
        boolean found = false;
        for (JsonNode statement : statements) {
            if ("PersonalizationSignatureVerify".equals(statement.path("Sid").asText())) {
                found = true;
                assertEquals("kms:Verify", statement.get("Action").asText());
                assertEquals("arn:aws:kms:us-east-1:123456789012:key/test",
                    statement.get("Resource").asText());
            }
        }
        assertTrue(found, "KMS verify statement should be present");
    }

    @Test
    void policyOmitsKmsVerificationWhenKeyIsNotConfigured() throws Exception {
        String policy = invokePolicy("");
        JsonNode statements = objectMapper.readTree(policy).get("Statement");
        for (JsonNode statement : statements) {
            assertTrue(!"PersonalizationSignatureVerify".equals(statement.path("Sid").asText()));
        }
    }

    private static String invokePolicy(String keyArn) throws Exception {
        TenantIamService service = new TenantIamService();
        Method method = TenantIamService.class.getDeclaredMethod(
            "tenantInlinePolicy", String.class, String.class, String.class, String.class, String.class);
        method.setAccessible(true);
        return (String) method.invoke(service, "a1b2c3d4", "demo-cluster", "us-east-1",
            "123456789012", keyArn);
    }
}
