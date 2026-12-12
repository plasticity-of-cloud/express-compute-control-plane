package cloud.plasticity.ecp.tenant.service;

import java.util.List;

/**
 * Allocates an available IPv4 child CIDR from a configured parent pool.
 *
 * <p>The managed infrastructure stack owns the parent pools. The tenant
 * provisioning service only chooses a free child subnet, avoiding hard-coded
 * assumptions about a particular VPC CIDR or octet layout.</p>
 */
final class SubnetCidrAllocator {

    private SubnetCidrAllocator() {}

    static void requireContained(String childCidr, String parentCidr) {
        Cidr child = Cidr.parse(childCidr);
        Cidr parent = Cidr.parse(parentCidr);
        if (!parent.contains(child)) {
            throw new IllegalArgumentException(childCidr + " is not contained by VPC CIDR " + parentCidr);
        }
    }

    static String firstAvailable(String poolCidr, int childPrefix, List<String> occupiedCidrs) {
        Cidr pool = Cidr.parse(poolCidr);
        if (childPrefix < pool.prefix || childPrefix > 30) {
            throw new IllegalArgumentException("Child prefix /" + childPrefix
                + " must be between pool prefix /" + pool.prefix + " and /30");
        }

        long blockSize = 1L << (32 - childPrefix);
        long candidates = 1L << (childPrefix - pool.prefix);
        for (long index = 0; index < candidates; index++) {
            long candidateNetwork = pool.network + (index * blockSize);
            Cidr candidate = new Cidr(candidateNetwork, childPrefix);
            boolean overlaps = occupiedCidrs.stream()
                .map(Cidr::parse)
                .anyMatch(candidate::overlaps);
            if (!overlaps) return candidate.toString();
        }
        throw new IllegalStateException("No free /" + childPrefix + " subnet remains in " + poolCidr);
    }

    static String hostAddress(String cidr, int hostOffset) {
        Cidr network = Cidr.parse(cidr);
        long hosts = (1L << (32 - network.prefix));
        if (hostOffset < 0 || hostOffset >= hosts) {
            throw new IllegalArgumentException("Host offset " + hostOffset + " is outside " + cidr);
        }
        return toIpv4(network.network + hostOffset);
    }

    private static final class Cidr {
        private final long network;
        private final int prefix;

        private Cidr(long network, int prefix) {
            this.network = network;
            this.prefix = prefix;
        }

        static Cidr parse(String value) {
            if (value == null || !value.matches("^\\d{1,3}(?:\\.\\d{1,3}){3}/\\d{1,2}$")) {
                throw new IllegalArgumentException("Invalid IPv4 CIDR: " + value);
            }
            String[] parts = value.split("/", 2);
            int prefix = Integer.parseInt(parts[1]);
            if (prefix < 0 || prefix > 32) throw new IllegalArgumentException("Invalid CIDR prefix: " + value);
            long address = parseIpv4(parts[0]);
            long mask = prefix == 0 ? 0 : (0xFFFF_FFFFL << (32 - prefix)) & 0xFFFF_FFFFL;
            return new Cidr(address & mask, prefix);
        }

        boolean contains(Cidr other) {
            return prefix <= other.prefix && overlaps(other);
        }

        boolean overlaps(Cidr other) {
            long maskPrefix = Math.min(prefix, other.prefix);
            long mask = maskPrefix == 0 ? 0 : (0xFFFF_FFFFL << (32 - maskPrefix)) & 0xFFFF_FFFFL;
            return (network & mask) == (other.network & mask);
        }

        @Override
        public String toString() {
            return toIpv4(network) + "/" + prefix;
        }
    }

    private static long parseIpv4(String value) {
        String[] octets = value.split("\\.", -1);
        long result = 0;
        for (String octet : octets) {
            int n = Integer.parseInt(octet);
            if (n < 0 || n > 255) throw new IllegalArgumentException("Invalid IPv4 address: " + value);
            result = (result << 8) | n;
        }
        return result;
    }

    private static String toIpv4(long value) {
        return ((value >>> 24) & 0xFF) + "." + ((value >>> 16) & 0xFF) + "."
            + ((value >>> 8) & 0xFF) + "." + (value & 0xFF);
    }
}
