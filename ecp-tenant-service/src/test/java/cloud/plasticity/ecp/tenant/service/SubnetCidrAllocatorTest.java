package cloud.plasticity.ecp.tenant.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class SubnetCidrAllocatorTest {

    @Test
    void allocatesFirstFreeChildFromConfiguredPool() {
        assertEquals("10.42.64.0/24", SubnetCidrAllocator.firstAvailable(
            "10.42.64.0/19", 24, List.of()));
    }

    @Test
    void skipsExistingOverlappingSubnets() {
        assertEquals("10.42.66.0/24", SubnetCidrAllocator.firstAvailable(
            "10.42.64.0/19", 24,
            List.of("10.42.64.0/24", "10.42.65.0/24")));
    }

    @Test
    void rejectsPoolExhaustion() {
        assertThrows(IllegalStateException.class, () -> SubnetCidrAllocator.firstAvailable(
            "10.42.64.0/30", 30, List.of("10.42.64.0/30")));
    }

    @Test
    void derivesStableHostAddressWithoutAssumingTenPrefix() {
        assertEquals("172.20.64.5", SubnetCidrAllocator.hostAddress("172.20.64.0/24", 5));
    }

    @Test
    void rejectsPoolOutsideVpcCidr() {
        assertThrows(IllegalArgumentException.class, () ->
            SubnetCidrAllocator.requireContained("10.42.64.0/19", "10.43.0.0/16"));
    }
}
