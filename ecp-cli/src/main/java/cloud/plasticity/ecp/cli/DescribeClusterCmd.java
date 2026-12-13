package cloud.plasticity.ecp.cli;

import cloud.plasticity.ecp.cli.cluster.DescribeClusterCommand;
import picocli.CommandLine.Command;

@Command(name = "describe-cluster", description = "Show details of a registered cluster")
public class DescribeClusterCmd extends DescribeClusterCommand {}
