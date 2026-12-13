package cloud.plasticity.ecp.cli;

import cloud.plasticity.ecp.cli.tenant.StopTenantCommand;
import picocli.CommandLine.Command;

@Command(name = "stop-cluster", description = "Stop a managed cluster (EC2 stopped, EBS preserved)")
public class StopClusterCmd extends StopTenantCommand {}
