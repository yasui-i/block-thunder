package net.block_thunder.combat;

import net.block_thunder.BlockThunder;
import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.network.FlightNetwork;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;

/** A redstone-powered, non-firing emitter for ground warning contacts. */
public final class GroundRadar extends BaseEntityBlock {
    private static final MapCodec<GroundRadar> CODEC = simpleCodec(GroundRadar::new);

    public GroundRadar(Properties properties) { super(properties); }
    @Override protected MapCodec<GroundRadar> codec() { return CODEC; }
    @Override protected RenderShape getRenderShape(BlockState state) { return RenderShape.MODEL; }
    @Override public BlockEntity newBlockEntity(BlockPos pos, BlockState state) { return new Receiver(pos, state); }

    public static final class Receiver extends BlockEntity {
        private final UUID id = UUID.randomUUID();

        public Receiver(BlockPos pos, BlockState state) { super(BlockThunder.STATION_TYPE.get(), pos, state); }

        @Override public void onLoad() {
            super.onLoad();
            if (level instanceof ServerLevel world) Combat.station(world, this, true);
        }
        @Override public void setRemoved() {
            if (level instanceof ServerLevel world) Combat.station(world, this, false);
            super.setRemoved();
        }
        @Override public void onChunkUnloaded() {
            if (level instanceof ServerLevel world) Combat.station(world, this, false);
            super.onChunkUnloaded();
        }

        void detect(ServerLevel world, Aircraft aircraft) {
            Vec3 origin = Vec3.atCenterOf(worldPosition).add(0,.6,0);
            Vec3 point = aircraft.sensorPosition();
            if (isRemoved() || point.y < origin.y || point.distanceToSqr(origin) > 1600 * 1600) return;
            if (world.hasNeighborSignal(worldPosition) && Combat.clearTerrain(world, origin, point)) {
                aircraft.radar.warn(aircraft, id, FlightNetwork.Source.AAA, origin, false);
            }
        }
    }
}
