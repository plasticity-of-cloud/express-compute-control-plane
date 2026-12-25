package cloud.plasticity.ecp.tenant.service;

import cloud.plasticity.ecp.model.Distribution;
import cloud.plasticity.ecp.tenant.InfraNaming;
import cloud.plasticity.ecp.tenant.TenantNaming;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import jakarta.enterprise.context.ApplicationScoped;
import org.jboss.logging.Logger;
import software.amazon.awssdk.services.ec2.Ec2Client;
import software.amazon.awssdk.services.ec2.model.AssociateRouteTableRequest;
import software.amazon.awssdk.services.ec2.model.AuthorizeSecurityGroupIngressRequest;
import software.amazon.awssdk.services.ec2.model.CreateNetworkInterfaceRequest;
import software.amazon.awssdk.services.ec2.model.CreateSecurityGroupRequest;
import software.amazon.awssdk.services.ec2.model.CreateSubnetRequest;
import software.amazon.awssdk.services.ec2.model.DeleteNetworkInterfaceRequest;
import software.amazon.awssdk.services.ec2.model.CreateTagsRequest;
import software.amazon.awssdk.services.ec2.model.DescribeNetworkInterfacesRequest;
import software.amazon.awssdk.services.ec2.model.DescribeRouteTablesRequest;
import software.amazon.awssdk.services.ec2.model.DescribeSubnetsRequest;
import software.amazon.awssdk.services.ec2.model.DescribeVpcsRequest;
import software.amazon.awssdk.services.ec2.model.Filter;
import software.amazon.awssdk.services.ec2.model.IpPermission;
import software.amazon.awssdk.services.ec2.model.IpRange;
import software.amazon.awssdk.services.ec2.model.Subnet;
import software.amazon.awssdk.services.ec2.model.Tag;
import software.amazon.awssdk.services.ec2.model.UserIdGroupPair;

import java.util.ArrayList;
import java.util.List;

/**
 * Creates per-tenant network isolation: dedicated subnets + security group.
 *
 * Subnet CIDRs are allocated from public/private pools published by the
 * managed infrastructure stack through SSM and injected into this service.
 * The allocator chooses the first non-overlapping child subnet within each
 * configured pool; it does not assume a particular VPC CIDR or octet layout.
 */
@ApplicationScoped
public class TenantNetworkService {

    private static final Logger LOG = Logger.getLogger(TenantNetworkService.class);

    private final Ec2Client ec2 = Ec2Client.create();

    @ConfigProperty(name = "express-compute.tenant.public-subnet-pool-cidr", defaultValue = "10.0.64.0/19")
    String publicSubnetPoolCidr;

    @ConfigProperty(name = "express-compute.tenant.private-subnet-pool-cidr", defaultValue = "10.0.16.0/19")
    String privateSubnetPoolCidr;

    @ConfigProperty(name = "express-compute.tenant.subnet-prefix", defaultValue = "24")
    int tenantSubnetPrefix;

    /** Whether same-account Access VPC peering was enabled by managed infrastructure. */
    @ConfigProperty(name = "express-compute.tenant.access-vpc-peering-enabled", defaultValue = "false")
    boolean accessVpcPeeringEnabled;

    /** CIDR of the optional same-account Access VPC connected by peering. */
    @ConfigProperty(name = "express-compute.tenant.access-vpc-cidr", defaultValue = "disabled")
    String accessVpcCidr;

    public record NetworkResult(String publicSubnetId, String privateSubnetId,
                                String securityGroupId, String nodeIp,
                                String apiEndpointIp, String apiNetworkInterfaceId,
                                String vpcCidr) {}

    /**
     * Subnet IP layout (per /24 tenant subnet):
     *   .0-.3  — AWS reserved (network, router, DNS, future)
     *   .4     — k3s control-plane node primary ENI; may change on replacement
     *   .5     — retained k3s API ENI; stable worker-facing endpoint address
     *   .6+    — DHCP pool (VPC CNI secondary IPs and worker nodes)
     *
     * EKS-D retains its existing single-address layout at .5 until its separate
     * static-pod/etcd certificate materializer is implemented.
     */
    private static final int K3S_NODE_HOST_OFFSET = 4;
    private static final int API_ENDPOINT_HOST_OFFSET = 5;

    /**
     * Creates per-tenant public subnet, private subnet, and security group.
     * On partial failure, cleans up any resources created before the error.
     */
    public NetworkResult createTenantNetwork(String tenantId, String clusterName, String vpcId,
                                             String availabilityZone, String sshCidr,
                                             Distribution distribution) {
        String vpcCidr = ec2.describeVpcs(DescribeVpcsRequest.builder()
            .vpcIds(vpcId).build()).vpcs().getFirst().cidrBlock();

        SubnetCidrAllocator.requireContained(publicSubnetPoolCidr, vpcCidr);
        SubnetCidrAllocator.requireContained(privateSubnetPoolCidr, vpcCidr);
        List<String> occupiedSubnetCidrs = existingSubnetCidrs(vpcId);
        String publicCidr = SubnetCidrAllocator.firstAvailable(
            publicSubnetPoolCidr, tenantSubnetPrefix, occupiedSubnetCidrs);
        occupiedSubnetCidrs.add(publicCidr);
        String privateCidr = SubnetCidrAllocator.firstAvailable(
            privateSubnetPoolCidr, tenantSubnetPrefix, occupiedSubnetCidrs);
        occupiedSubnetCidrs.add(privateCidr);

        String publicSubnetId = null;
        String privateSubnetId = null;
        String sgId = null;
        String apiNetworkInterfaceId = null;

        try {
            // Public subnet
            publicSubnetId = ec2.createSubnet(CreateSubnetRequest.builder()
                .vpcId(vpcId)
                .cidrBlock(publicCidr)
                .availabilityZone(availabilityZone)
                .tagSpecifications(software.amazon.awssdk.services.ec2.model.TagSpecification.builder()
                    .resourceType(software.amazon.awssdk.services.ec2.model.ResourceType.SUBNET)
                    .tags(
                        Tag.builder().key("Name").value(tenantId + "-public-subnet").build(),
                        Tag.builder().key("TenantSubnetPool").value("public").build(),
                        Tag.builder().key("SubnetType").value("Public").build(),
                        Tag.builder().key("ecp-tenant").value(tenantId).build(),
                        Tag.builder().key("kubernetes.io/cluster/" + clusterName).value("owned").build(),
                        Tag.builder().key("kubernetes.io/role/elb").value("1").build(),
                        Tag.builder().key("Platform").value(InfraNaming.PLATFORM_TAG_VALUE).build())
                    .build())
                .build()).subnet().subnetId();
            LOG.infof("Created public subnet %s (%s) for tenant %s", publicSubnetId, publicCidr, tenantId);

            // Private subnet
            privateSubnetId = ec2.createSubnet(CreateSubnetRequest.builder()
                .vpcId(vpcId)
                .cidrBlock(privateCidr)
                .availabilityZone(availabilityZone)
                .tagSpecifications(software.amazon.awssdk.services.ec2.model.TagSpecification.builder()
                    .resourceType(software.amazon.awssdk.services.ec2.model.ResourceType.SUBNET)
                    .tags(
                        Tag.builder().key("Name").value(tenantId + "-private-subnet").build(),
                        Tag.builder().key("TenantSubnetPool").value("private").build(),
                        Tag.builder().key("SubnetType").value("Private").build(),
                        Tag.builder().key("ecp-tenant").value(tenantId).build(),
                        Tag.builder().key("kubernetes.io/cluster/" + clusterName).value("owned").build(),
                        Tag.builder().key("kubernetes.io/role/internal-elb").value("1").build(),
                        Tag.builder().key("Platform").value(InfraNaming.PLATFORM_TAG_VALUE).build())
                    .build())
                .build()).subnet().subnetId();
            LOG.infof("Created private subnet %s (%s) for tenant %s", privateSubnetId, privateCidr, tenantId);

            // Route table associations
            String publicRtId = findRouteTable(vpcId, InfraNaming.publicRouteTableName());
            String privateRtId = findRouteTable(vpcId, InfraNaming.privateRouteTableName());
            ec2.associateRouteTable(AssociateRouteTableRequest.builder()
                .subnetId(publicSubnetId).routeTableId(publicRtId).build());
            ec2.associateRouteTable(AssociateRouteTableRequest.builder()
                .subnetId(privateSubnetId).routeTableId(privateRtId).build());
            LOG.infof("Associated route tables for tenant %s", tenantId);

            // Security group
            sgId = createTenantSecurityGroup(tenantId, clusterName, vpcId, vpcCidr, sshCidr);

            String nodeIp = distribution == Distribution.K3S
                ? SubnetCidrAllocator.hostAddress(publicCidr, K3S_NODE_HOST_OFFSET)
                : SubnetCidrAllocator.hostAddress(publicCidr, API_ENDPOINT_HOST_OFFSET);
            String apiEndpointIp = SubnetCidrAllocator.hostAddress(publicCidr, API_ENDPOINT_HOST_OFFSET);

            // k3s uses a retained secondary ENI for the worker-facing API
            // address. The primary node ENI may change when a control-plane
            // instance is replaced; workers continue using the API ENI address.
            if (distribution == Distribution.K3S) {
                apiNetworkInterfaceId = createApiNetworkInterface(
                    tenantId, clusterName, publicSubnetId, sgId, apiEndpointIp);
            }

            return new NetworkResult(publicSubnetId, privateSubnetId, sgId,
                nodeIp, apiEndpointIp, apiNetworkInterfaceId, vpcCidr);
        } catch (Exception e) {
            // Clean up partially created resources
            LOG.warnf("Network creation failed for tenant %s, cleaning up: %s", tenantId, e.getMessage());
            if (apiNetworkInterfaceId != null) {
                String eni = apiNetworkInterfaceId;
                try { ec2.deleteNetworkInterface(DeleteNetworkInterfaceRequest.builder().networkInterfaceId(eni).build()); }
                catch (Exception ex) { /* best effort */ }
            }
            if (sgId != null) {
                String sg = sgId;
                try { ec2.deleteSecurityGroup(r -> r.groupId(sg)); } catch (Exception ex) { /* best effort */ }
            }
            if (privateSubnetId != null) {
                String priv = privateSubnetId;
                try { ec2.deleteSubnet(r -> r.subnetId(priv)); } catch (Exception ex) { /* best effort */ }
            }
            if (publicSubnetId != null) {
                String pub = publicSubnetId;
                try { ec2.deleteSubnet(r -> r.subnetId(pub)); } catch (Exception ex) { /* best effort */ }
            }
            throw e;
        }
    }

    private String createTenantSecurityGroup(String tenantId, String clusterName, String vpcId, String vpcCidr, String sshCidr) {
        String sgName = TenantNaming.securityGroupName(tenantId);
        String sgId = ec2.createSecurityGroup(CreateSecurityGroupRequest.builder()
            .groupName(sgName)
            .description("EKS-D tenant: SSH, Kubernetes API, kubelet, pod networking")
            .vpcId(vpcId)
            .tagSpecifications(software.amazon.awssdk.services.ec2.model.TagSpecification.builder()
                .resourceType(software.amazon.awssdk.services.ec2.model.ResourceType.SECURITY_GROUP)
                .tags(
                    Tag.builder().key("Name").value(sgName).build(),
                    Tag.builder().key("ecp-tenant").value(tenantId).build(),
                    Tag.builder().key("kubernetes.io/cluster/" + clusterName).value("owned").build(),
                    Tag.builder().key("Platform").value(InfraNaming.PLATFORM_TAG_VALUE).build())
                .build())
            .build()).groupId();

        var ingress = new ArrayList<IpPermission>();
        ingress.add(IpPermission.builder()
            .ipProtocol("tcp").fromPort(22).toPort(22)
            .ipRanges(IpRange.builder().cidrIp(sshCidr).description("SSH").build())
            .build());
        ingress.add(IpPermission.builder()
            .ipProtocol("tcp").fromPort(6443).toPort(6443)
            .ipRanges(IpRange.builder().cidrIp(vpcCidr).description("Kubernetes API from cluster VPC").build())
            .build());
        if (isEnabledAccessVpc()) {
            ingress.add(IpPermission.builder()
                .ipProtocol("tcp").fromPort(6443).toPort(6443)
                .ipRanges(IpRange.builder().cidrIp(accessVpcCidr).description("Kubernetes API from peered Access VPC").build())
                .build());
        }
        ingress.add(IpPermission.builder()
            .ipProtocol("tcp").fromPort(10250).toPort(10250)
            .ipRanges(IpRange.builder().cidrIp(vpcCidr).description("Kubelet API from cluster VPC").build())
            .build());
        ingress.add(IpPermission.builder()
            .ipProtocol("-1")
            .userIdGroupPairs(UserIdGroupPair.builder().groupId(sgId).description("Pod networking").build())
            .build());

        ec2.authorizeSecurityGroupIngress(AuthorizeSecurityGroupIngressRequest.builder()
            .groupId(sgId)
            .ipPermissions(ingress)
            .build());

        LOG.infof("Created security group %s (%s) for tenant %s", sgId, sgName, tenantId);
        return sgId;
    }

    private boolean isEnabledAccessVpc() {
        return accessVpcPeeringEnabled && accessVpcCidr != null && !accessVpcCidr.isBlank()
            && !"0.0.0.0/32".equals(accessVpcCidr);
    }

    private String createApiNetworkInterface(String tenantId, String clusterName,
                                             String subnetId, String securityGroupId,
                                             String apiEndpointIp) {
        var response = ec2.createNetworkInterface(CreateNetworkInterfaceRequest.builder()
            .subnetId(subnetId)
            .privateIpAddress(apiEndpointIp)
            .groups(securityGroupId)
            .description("Express Compute retained k3s API endpoint for " + clusterName)
            .tagSpecifications(software.amazon.awssdk.services.ec2.model.TagSpecification.builder()
                .resourceType(software.amazon.awssdk.services.ec2.model.ResourceType.NETWORK_INTERFACE)
                .tags(
                    Tag.builder().key("Name").value(clusterName + "-api").build(),
                    Tag.builder().key("ecp-tenant").value(tenantId).build(),
                    Tag.builder().key("ecp-purpose").value("k3s-api-endpoint").build(),
                    Tag.builder().key("kubernetes.io/cluster/" + clusterName).value("owned").build(),
                    Tag.builder().key("Platform").value(InfraNaming.PLATFORM_TAG_VALUE).build())
                .build())
            .build());
        String eniId = response.networkInterface().networkInterfaceId();
        LOG.infof("Created retained k3s API ENI %s (%s) for tenant %s", eniId, apiEndpointIp, tenantId);
        return eniId;
    }

    private String findRouteTable(String vpcId, String nameTag) {
        var tables = ec2.describeRouteTables(DescribeRouteTablesRequest.builder()
            .filters(
                Filter.builder().name("vpc-id").values(vpcId).build(),
                Filter.builder().name("tag:Name").values(nameTag).build())
            .build()).routeTables();
        if (tables.isEmpty()) {
            throw new IllegalStateException("Route table not found: " + nameTag + " in VPC " + vpcId);
        }
        return tables.getFirst().routeTableId();
    }

    /** Returns every existing VPC subnet CIDR so configured pools never overlap. */
    private List<String> existingSubnetCidrs(String vpcId) {
        return new ArrayList<>(ec2.describeSubnets(DescribeSubnetsRequest.builder()
            .filters(Filter.builder().name("vpc-id").values(vpcId).build())
            .build()).subnets().stream().map(Subnet::cidrBlock).toList());
    }

    /** Deletes retained k3s API ENIs after their control-plane instance is terminated. */
    public void deleteRetainedApiNetworkInterfaces(String tenantId) {
        var interfaces = ec2.describeNetworkInterfaces(DescribeNetworkInterfacesRequest.builder()
            .filters(
                Filter.builder().name("tag:ecp-tenant").values(tenantId).build(),
                Filter.builder().name("tag:ecp-purpose").values("k3s-api-endpoint").build())
            .build()).networkInterfaces();
        for (var networkInterface : interfaces) {
            try {
                ec2.deleteNetworkInterface(DeleteNetworkInterfaceRequest.builder()
                    .networkInterfaceId(networkInterface.networkInterfaceId()).build());
                LOG.infof("Deleted retained k3s API ENI %s for tenant %s",
                    networkInterface.networkInterfaceId(), tenantId);
            } catch (Exception e) {
                LOG.warnf("Could not delete retained API ENI %s for tenant %s: %s",
                    networkInterface.networkInterfaceId(), tenantId, e.getMessage());
            }
        }
    }

    /**
     * Best-effort cleanup of tenant network resources.
     */
    public void deleteTenantNetwork(NetworkResult network) {
        if (network.apiNetworkInterfaceId() != null) {
            ec2.deleteNetworkInterface(DeleteNetworkInterfaceRequest.builder()
                .networkInterfaceId(network.apiNetworkInterfaceId()).build());
        }
        if (network.securityGroupId() != null) {
            ec2.deleteSecurityGroup(software.amazon.awssdk.services.ec2.model.DeleteSecurityGroupRequest.builder()
                .groupId(network.securityGroupId()).build());
        }
        if (network.publicSubnetId() != null) {
            ec2.deleteSubnet(software.amazon.awssdk.services.ec2.model.DeleteSubnetRequest.builder()
                .subnetId(network.publicSubnetId()).build());
        }
        if (network.privateSubnetId() != null) {
            ec2.deleteSubnet(software.amazon.awssdk.services.ec2.model.DeleteSubnetRequest.builder()
                .subnetId(network.privateSubnetId()).build());
        }
    }
}
