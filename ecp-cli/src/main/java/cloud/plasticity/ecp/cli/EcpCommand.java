package cloud.plasticity.ecp.cli;

import cloud.plasticity.ecp.cli.config.ConfigureCommand;

import io.quarkus.picocli.runtime.annotations.TopCommand;
import picocli.CommandLine.Command;

/**
 * Top-level CLI command. Core subcommands are listed statically below.
 *
 * <p>Additional commands can be contributed by implementing
 * {@link cloud.plasticity.ecp.cli.spi.CliExtensionProvider} — they are
 * discovered via CDI and registered dynamically at startup by
 * {@link cloud.plasticity.ecp.cli.spi.CliExtensionRegistrar}.
 */
@TopCommand
@Command(name = "ecp", mixinStandardHelpOptions = true,
    description = "Express Compute Control Plane Service with Workload Identity for EKS-DX, EKS-D, k3s, and microk8s clusters",
    subcommands = {
        ConfigureCommand.class,
        CreateClusterCmd.class,
        DeleteClusterCmd.class,
        StopClusterCmd.class,
        ResumeClusterCmd.class,
        DescribeClusterCmd.class,
        ListClustersCmd.class,
        UpdateClusterCmd.class,
        CreateAssociationCmd.class,
        DeleteAssociationCmd.class,
        DescribeAssociationCmd.class,
        ListAssociationsCmd.class,
        GetClusterAccessCmd.class,
    })
public class EcpCommand {}
