package cloud.plasticity.ecp.cli;

import cloud.plasticity.ecp.cli.association.ListAssociationsCommand;
import picocli.CommandLine.Command;

@Command(name = "list-associations", aliases = "list-workload-identities",
    description = "List workload identitys for a cluster")
public class ListAssociationsCmd extends ListAssociationsCommand {}
