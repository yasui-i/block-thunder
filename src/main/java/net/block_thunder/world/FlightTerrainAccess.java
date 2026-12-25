package net.block_thunder.world;

import net.block_thunder.aircraft.Aircraft;

/** Main-thread scope for the two entities' environmental reads during unloaded flight. */
public interface FlightTerrainAccess {
    void block_thunder$aircraftAdded(int delta);
    boolean block_thunder$hasAircraft();
    Aircraft block_thunder$swapReader(Aircraft reader);
}
