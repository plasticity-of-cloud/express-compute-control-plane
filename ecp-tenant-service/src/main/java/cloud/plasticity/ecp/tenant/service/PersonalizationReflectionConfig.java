package cloud.plasticity.ecp.tenant.service;

import cloud.plasticity.ecp.api.template.PersonalizationDocument;
import io.quarkus.runtime.annotations.RegisterForReflection;

@RegisterForReflection(targets = PersonalizationDocument.class)
public final class PersonalizationReflectionConfig {
    private PersonalizationReflectionConfig() {}
}
