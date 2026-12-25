package net.block_thunder.mixin.world;

import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.world.FlightTerrainAccess;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Level.class)
abstract class FlightTerrain implements FlightTerrainAccess {
    @Unique private Aircraft block_thunder$reader;
    @Unique private int block_thunder$aircraft;

    @Override public void block_thunder$aircraftAdded(int delta) { block_thunder$aircraft+=delta; }
    @Override public boolean block_thunder$hasAircraft() { return block_thunder$aircraft>0; }

    @Override public Aircraft block_thunder$swapReader(Aircraft reader) {
        Aircraft old = block_thunder$reader;
        block_thunder$reader = reader;
        return old;
    }

    // Block/fluid reads from baseTick, movement and rider survival ticks must
    // not ask for FULL terrain. Writes and ordinary player ticks stay vanilla.
    @Unique private boolean block_thunder$near(BlockPos pos) {
        Aircraft reader = block_thunder$reader;
        return reader != null && reader.level().getServer().isSameThread() && Aircraft.coasting(reader)
            && Math.abs(reader.getX()-pos.getX()) <= 48 && Math.abs(reader.getZ()-pos.getZ()) <= 48
            && Math.abs(reader.getY()-pos.getY()) <= 48;
    }

    @Inject(method="getBlockState", at=@At("HEAD"), cancellable=true)
    private void block_thunder$block(BlockPos pos, CallbackInfoReturnable<BlockState> result) {
        if (block_thunder$near(pos)) {
            var chunk = block_thunder$reader.level().getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
            result.setReturnValue(chunk == null ? Blocks.VOID_AIR.defaultBlockState() : chunk.getBlockState(pos));
        }
    }

    @Inject(method="getFluidState", at=@At("HEAD"), cancellable=true)
    private void block_thunder$fluid(BlockPos pos, CallbackInfoReturnable<FluidState> result) {
        if (block_thunder$near(pos)) {
            var chunk = block_thunder$reader.level().getChunkSource().getChunkNow(pos.getX()>>4,pos.getZ()>>4);
            result.setReturnValue(chunk == null ? Fluids.EMPTY.defaultFluidState() : chunk.getFluidState(pos));
        }
    }

    // FULL,false may still wait for a holder that is mid-generation. Preserve
    // live collision shapes, and let TerrainProfile handle missing columns.
    @Inject(method="getChunkForCollisions", at=@At("HEAD"), cancellable=true)
    private void block_thunder$collision(int x,int z,CallbackInfoReturnable<BlockGetter> result) {
        Aircraft reader=block_thunder$reader;
        if(reader!=null && reader.level().getServer().isSameThread() && Aircraft.coasting(reader)
                && Math.abs(reader.chunkPosition().x-x)<=3 && Math.abs(reader.chunkPosition().z-z)<=3)
            result.setReturnValue(reader.level().getChunkSource().getChunkNow(x,z));
    }
}
