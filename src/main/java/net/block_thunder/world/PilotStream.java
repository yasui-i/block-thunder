package net.block_thunder.world;

import net.minecraft.server.level.ServerPlayer;

/** Implemented by the active level's ChunkMap. The client supplies no world coordinates. */
public interface PilotStream {
    void block_thunder$recover(ServerPlayer player,int missing);
}
