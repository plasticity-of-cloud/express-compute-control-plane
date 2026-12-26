package cloud.plasticity.ecp.tenant.service;

import cloud.plasticity.ecp.api.template.PersonalizationDocument;
import cloud.plasticity.ecp.model.Distribution;
import cloud.plasticity.ecp.tenant.InfraNaming;
import cloud.plasticity.ecp.tenant.TenantNaming;
import jakarta.enterprise.context.ApplicationScoped;
import org.jboss.logging.Logger;
import software.amazon.awssdk.services.ec2.Ec2Client;
import software.amazon.awssdk.services.ec2.model.BlockDeviceMapping;
import software.amazon.awssdk.services.ec2.model.EbsBlockDevice;
import software.amazon.awssdk.services.ec2.model.AllocateAddressRequest;
import software.amazon.awssdk.services.ec2.model.AssociateAddressRequest;import software.amazon.awssdk.services.ec2.model.IamInstanceProfileSpecification;
import software.amazon.awssdk.services.ec2.model.InstanceMetadataOptionsRequest;
import software.amazon.awssdk.services.ec2.model.LaunchTemplateSpecification;
import software.amazon.awssdk.services.ec2.model.ResourceType;
import software.amazon.awssdk.services.ec2.model.RunInstancesRequest;
import software.amazon.awssdk.services.ec2.model.RunInstancesResponse;
import software.amazon.awssdk.services.ec2.model.Tag;
import software.amazon.awssdk.services.ec2.model.TagSpecification;
import software.amazon.awssdk.services.ssm.SsmClient;
import software.amazon.awssdk.services.ssm.model.GetParameterRequest;

import java.util.Base64;

/**
 * Launches the tenant EC2 instance with user data, tags, and optional Elastic IP.
 */
@ApplicationScoped
public class TenantEc2Service {

    private static final Logger LOG = Logger.getLogger(TenantEc2Service.class);

    private final Ec2Client ec2 = Ec2Client.create();
    private final SsmClient ssm = SsmClient.create();

    @jakarta.inject.Inject
    PersonalizationService personalizationService;

    public record Ec2Result(String instanceId, String elasticIp, String eipAllocationId) {}

    public Ec2Result launchInstance(String tenantId, String clusterName, String launchTemplateId,
                                   String subnetId, String securityGroupId, String instanceProfileName,
                                   String keyName, String region, String k8sVersion,
                                   boolean assignElasticIp, int diskSizeGb, String arch,
                                   String nodePrivateIp, String apiEndpointIp,
                                   String apiNetworkInterfaceId, String accountId, String vpcCidr,
                                   String publicSubnetId, String privateSubnetId,
                                   Distribution distribution,
                                   PersonalizationDocument personalizationDocument,
                                   TenantProvisioningService.ProvisionedResources created) {

        String amiId = ssm.getParameter(GetParameterRequest.builder()
            .name(InfraNaming.ssmAmiPath(distribution, arch, k8sVersion))
            .build()).parameter().value();

        String userData = Base64.getEncoder().encodeToString(userDataScript(
            tenantId, clusterName, region, k8sVersion, nodePrivateIp, apiEndpointIp,
            accountId, arch, vpcCidr,
            publicSubnetId, privateSubnetId, securityGroupId, distribution,
            personalizationDocument).getBytes());

        var runRequest = RunInstancesRequest.builder()
            .imageId(amiId)
            .metadataOptions(InstanceMetadataOptionsRequest.builder()
                .httpEndpoint("enabled")
                .httpTokens("required")
                .httpPutResponseHopLimit(2)
                .build())
            .launchTemplate(LaunchTemplateSpecification.builder()
                .launchTemplateId(launchTemplateId).build())
            .subnetId(subnetId)
            .securityGroupIds(securityGroupId)
            .privateIpAddress(nodePrivateIp)
            .keyName(keyName)
            .iamInstanceProfile(IamInstanceProfileSpecification.builder()
                .name(instanceProfileName).build())
            .userData(userData)
            .blockDeviceMappings(BlockDeviceMapping.builder()
                .deviceName("/dev/xvda")
                .ebs(EbsBlockDevice.builder().volumeSize(diskSizeGb).build())
                .build())
            .minCount(1).maxCount(1)
            .tagSpecifications(TagSpecification.builder()
                .resourceType(ResourceType.INSTANCE)
                .tags(
                    Tag.builder().key("Name").value(clusterName).build(),
                    Tag.builder().key("ecp-tenant").value(tenantId).build(),
                    Tag.builder().key("kubernetes.io/cluster/" + clusterName).value("owned").build(),
                    Tag.builder().key("ebs.csi.aws.com/cluster-name").value(clusterName).build(),
                    Tag.builder().key(InfraNaming.PLATFORM_TAG_KEY).value(InfraNaming.PLATFORM_TAG_VALUE).build())
                .build())
            .build();

        // IAM instance profiles are eventually consistent — retry up to 30s
        RunInstancesResponse runResp = null;
        for (int attempt = 1; attempt <= 6; attempt++) {
            try {
                runResp = ec2.runInstances(runRequest);
                break;
            } catch (software.amazon.awssdk.services.ec2.model.Ec2Exception e) {
                if (attempt < 6 && e.getMessage().contains("Invalid IAM Instance Profile")) {
                    LOG.infof("Instance profile not yet propagated, retrying (%d/6)...", attempt);
                    try { Thread.sleep(5_000); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); throw e; }
                } else {
                    throw e;
                }
            }
        }

        String instanceId = runResp.instances().getFirst().instanceId();
        if (created != null) created.instanceId = instanceId;
        LOG.infof("Launched EC2 instance %s for tenant %s", instanceId, tenantId);

        if (apiNetworkInterfaceId != null) {
            ec2.waiter().waitUntilInstanceRunning(r -> r.instanceIds(instanceId));
            int apiDeviceIndex = runResp.instances().getFirst().networkInterfaces().stream()
                .filter(ni -> ni.attachment() != null)
                .mapToInt(ni -> ni.attachment().deviceIndex())
                .max().orElse(0) + 1;
            var attachment = ec2.attachNetworkInterface(r -> r
                .networkInterfaceId(apiNetworkInterfaceId)
                .instanceId(instanceId)
                .deviceIndex(apiDeviceIndex));
            ec2.modifyNetworkInterfaceAttribute(r -> r
                .networkInterfaceId(apiNetworkInterfaceId)
                .attachment(a -> a.attachmentId(attachment.attachmentId()).deleteOnTermination(false)));
            LOG.infof("Attached retained API ENI %s to instance %s", apiNetworkInterfaceId, instanceId);
        }

        // Pre-allocate EIP (association happens in stream Phase 1 after instance is running)
        var allocResp = ec2.allocateAddress(AllocateAddressRequest.builder()
            .domain("vpc")
            .tagSpecifications(TagSpecification.builder()
                .resourceType(ResourceType.ELASTIC_IP)
                .tags(Tag.builder().key("Name").value(clusterName).build(),
                      Tag.builder().key("ecp-tenant").value(tenantId).build(),
                      Tag.builder().key("ecp-eip-persistent").value(String.valueOf(assignElasticIp)).build(),
                      Tag.builder().key(InfraNaming.PLATFORM_TAG_KEY).value(InfraNaming.PLATFORM_TAG_VALUE).build())
                .build())
            .build());
        if (created != null) created.eipAllocationId = allocResp.allocationId();

        return new Ec2Result(instanceId, null, allocResp.allocationId());
    }

    /** Associates the pre-allocated EIP once the instance is running. Called from stream Phase 1. */
    public String associateEip(String instanceId, String eipAllocationId) {
        var instance = ec2.describeInstances(r -> r.instanceIds(instanceId))
            .reservations().getFirst().instances().getFirst();
        String primaryEni = instance.networkInterfaces().stream()
            .filter(ni -> ni.attachment() != null && ni.attachment().deviceIndex() == 0)
            .map(ni -> ni.networkInterfaceId())
            .findFirst()
            .orElseThrow(() -> new IllegalStateException(
                "Primary network interface not found for instance " + instanceId));
        ec2.associateAddress(AssociateAddressRequest.builder()
            .networkInterfaceId(primaryEni)
            .allocationId(eipAllocationId)
            .build());
        var addrResp = ec2.describeAddresses(r -> r.allocationIds(eipAllocationId));
        String publicIp = addrResp.addresses().getFirst().publicIp();
        LOG.infof("Associated EIP %s to instance %s", publicIp, instanceId);
        return publicIp;
    }

    private String userDataScript(String tenantId, String clusterName,
                                  String region, String k8sVersion, String nodeIp,
                                  String apiEndpointIp, String accountId, String arch, String vpcCidr,
                                  String publicSubnetId, String privateSubnetId,
                                  String securityGroupId, Distribution distribution,
                                  PersonalizationDocument personalizationDocument) {
        String nodeRoleArn = "arn:aws:iam::" + accountId + ":role/" + TenantNaming.roleName(tenantId);
        String progressQueueUrl = "https://sqs." + region + ".amazonaws.com/" + accountId + "/"
            + TenantNaming.progressQueueName(tenantId);

        String stateDir = distribution.stateDir();
        String envFile = distribution.clusterEnvPath();
        String personalizationPath = personalizationDocument == null
            ? "" : "/opt/k3s-xpress/personalization.json";
        String personalizationKeyId = personalizationDocument == null
            ? "" : personalizationDocument.signingKeyId();
        String personalizationBlock = "";
        if (personalizationDocument != null) {
            String json = personalizationService.toJson(personalizationDocument);
            personalizationBlock = """
                mkdir -p /opt/k3s-xpress
                cat > /opt/k3s-xpress/personalization.json <<'ECP_PERSONALIZATION'
                %s
                ECP_PERSONALIZATION
                chmod 600 /opt/k3s-xpress/personalization.json
                """.formatted(json);
        }

        return """
            #!/bin/bash
            mkdir -p %s
            ECP_ENDPOINT=$(aws ssm get-parameter \
              --name /express-compute/control-plane/api/endpoint \
              --region %s \
              --query Parameter.Value \
              --output text 2>/dev/null || echo "")
            cat > %s <<CONF
            TENANT_ID="%s"
            CLUSTER_NAME="%s"
            NODE_IP="%s"
            AWS_ACCOUNT_ID="%s"
            AWS_REGION="%s"
            NODE_ROLE_ARN="%s"
            # NODE_IP identifies this EC2 node. CLUSTER_ENDPOINT is the stable
            # worker-facing k3s API address backed by the retained secondary ENI.
            API_ENDPOINT_IP="%s"
            CLUSTER_ENDPOINT="https://%s:6443"
            POD_SUBNET="%s"
            PUBLIC_SUBNET_ID="%s"
            PRIVATE_SUBNET_ID="%s"
            SECURITY_GROUP_ID="%s"
            ECP_ENDPOINT="${ECP_ENDPOINT}"
            ECP_API_URL="${ECP_ENDPOINT}/clusters/%s/assets"
            K8S_VERSION="%s"
            PROGRESS_QUEUE_URL="%s"
            PERSONALIZATION_PATH="%s"
            PERSONALIZATION_KMS_KEY_ID="%s"
            CONF
            %s
            """.formatted(stateDir, region, envFile,
                         tenantId, clusterName, nodeIp, accountId, region,
                         nodeRoleArn, apiEndpointIp, apiEndpointIp, vpcCidr,
                         publicSubnetId, privateSubnetId,
                         securityGroupId, clusterName, k8sVersion, progressQueueUrl,
                         personalizationPath, personalizationKeyId, personalizationBlock);
    }
}
