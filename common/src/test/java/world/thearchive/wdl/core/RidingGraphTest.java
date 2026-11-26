// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class RidingGraphTest {
    private static final int VEHICLE = 10;
    private static final int OTHER_VEHICLE = 11;
    private static final int RIDER = 20;
    private static final int OTHER_RIDER = 21;

    private final RidingGraph graph = new RidingGraph();

    @Test
    void aNamedRiderRides() {
        assertFalse(graph.riding(RIDER));

        graph.passengers(VEHICLE, new int[] { RIDER });

        assertTrue(graph.riding(RIDER));
        assertFalse(graph.riding(VEHICLE));
    }

    @Test
    void aRiderNoLongerNamedRidesNothing() {
        graph.passengers(VEHICLE, new int[] { RIDER, OTHER_RIDER });

        graph.passengers(VEHICLE, new int[] { OTHER_RIDER });

        assertFalse(graph.riding(RIDER));
        assertTrue(graph.riding(OTHER_RIDER));
    }

    @Test
    void aRemovedRiderIsForgotten() {
        graph.passengers(VEHICLE, new int[] { RIDER });
        assertTrue(graph.riding(RIDER));

        graph.removed(RIDER);

        assertFalse(graph.riding(RIDER));
    }

    @Test
    void aRiderRemovedWithItsVehicleKeepsItsSignInEitherOrder() {
        graph.passengers(VEHICLE, new int[] { RIDER });
        graph.removed(VEHICLE);
        assertTrue(graph.riding(RIDER));
        graph.removed(RIDER);

        RidingGraph riderFirst = new RidingGraph();
        riderFirst.passengers(VEHICLE, new int[] { RIDER });
        assertTrue(riderFirst.riding(RIDER));
        riderFirst.removed(RIDER);
        assertFalse(riderFirst.riding(RIDER));
        riderFirst.removed(VEHICLE);
        assertFalse(riderFirst.riding(RIDER));
    }

    @Test
    void aRiderStillInViewLosesItsSignAtTheSecondTimePacket() {
        graph.passengers(VEHICLE, new int[] { RIDER });
        graph.time(980L);
        graph.removed(VEHICLE);

        graph.time(1_000L);
        assertTrue(graph.riding(RIDER));
        graph.time(1_010L);
        assertTrue(graph.riding(RIDER));
        graph.time(1_019L);
        assertTrue(graph.riding(RIDER));
        graph.time(1_020L);
        assertFalse(graph.riding(RIDER));
    }

    @Test
    void aPassengersPacketAfterTheVehiclesRemovalCancelsTheClear() {
        graph.passengers(VEHICLE, new int[] { RIDER });
        graph.removed(VEHICLE);

        graph.passengers(VEHICLE, new int[] { RIDER });
        graph.time(1_020L);
        graph.time(1_040L);

        assertTrue(graph.riding(RIDER));
    }

    @Test
    void aPacketFromTheVehicleTheRiderLeftClearsNothing() {
        graph.passengers(VEHICLE, new int[] { RIDER });
        graph.passengers(OTHER_VEHICLE, new int[] { RIDER });

        graph.passengers(VEHICLE, new int[0]);

        assertTrue(graph.riding(RIDER));
    }
}
