package net.block_thunder.mixin.world;

import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.world.PilotStream;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.network.protocol.game.ClientboundSetChunkCacheCenterPacket;
import net.minecraft.server.level.PlayerMap;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ChunkTrackingView;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ChunkMap.class)
abstract class PilotChunks implements PilotStream {
    @Shadow @Final ServerLevel level;
    @Shadow @Final private PlayerMap playerMap;
    @Shadow private boolean skipPlayer(ServerPlayer player) { throw new AssertionError(); }
    @Shadow private void updateChunkTracking(ServerPlayer player) { throw new AssertionError(); }
    @Shadow private void applyChunkTrackingView(ServerPlayer player, ChunkTrackingView view) { throw new AssertionError(); }
    @Unique private final java.util.Set<ServerPlayer> block_thunder$paused=new java.util.HashSet<>();
    @Unique private final java.util.Map<ServerPlayer,Long> block_thunder$resumed=new java.util.HashMap<>();
    @Unique private final java.util.Map<ServerPlayer,Long> block_thunder$retry=new java.util.HashMap<>();

    // Reuse vanilla's ignored-player transition. This releases only this pilot's
    // distance-manager tickets and puts them back on the next ordinary move.
    @Inject(method="skipPlayer", at=@At("HEAD"), cancellable=true)
    private void block_thunder$skip(ServerPlayer player, CallbackInfoReturnable<Boolean> result) {
        if (Aircraft.coasting(player)) result.setReturnValue(true);
    }

    @Inject(method="updateChunkTracking", at=@At("HEAD"), cancellable=true)
    private void block_thunder$stopStreaming(ServerPlayer player, CallbackInfo ci) {
        if (!Aircraft.coasting(player)) return;
        block_thunder$paused.add(player);
        if (player.getChunkTrackingView() != ChunkTrackingView.EMPTY)
            applyChunkTrackingView(player, ChunkTrackingView.EMPTY);
        ci.cancel();
    }

    @Unique private final LongOpenHashSet block_thunder$occupied=new LongOpenHashSet();
    @Unique private boolean block_thunder$indexed;

    @Inject(method="tick()V", at=@At("HEAD"))
    private void block_thunder$resetIndex(CallbackInfo ci) {
        block_thunder$indexed=false;
        // The last rider callback can precede the final dismount/teleport position.
        // Reconcile both vanilla states, even if the rider never moves again.
        for(var it=block_thunder$paused.iterator();it.hasNext();) {
            var player=it.next();
            if(!playerMap.getAllPlayers().contains(player) || player.level()!=level || player.isRemoved()) {
                it.remove();
                continue;
            }
            if(Aircraft.coasting(player)) {
                if(!playerMap.ignored(player))level.getChunkSource().move(player);
                continue;
            }
            it.remove();
            block_thunder$restore(player);
            block_thunder$resumed.put(player,level.getGameTime());
        }
        if(!block_thunder$resumed.isEmpty() && level.getGameTime()%100==0) {
            block_thunder$resumed.entrySet().removeIf(e->level.getGameTime()-e.getValue()>600);
            block_thunder$retry.keySet().retainAll(block_thunder$resumed.keySet());
        }
    }

    @Unique private void block_thunder$restore(ServerPlayer player) {
        // A teleport can change the destination after the old seat has restored
        // its own section. The tickets must move even if the ignored flag is clear.
        if(playerMap.ignored(player)!=skipPlayer(player) ||
                !player.getLastSectionPos().equals(SectionPos.of(player)))
            level.getChunkSource().move(player);
        updateChunkTracking(player);
    }

    @Inject(method="updatePlayerStatus",at=@At("HEAD"))
    private void block_thunder$untrack(ServerPlayer player,boolean track,CallbackInfo ci) {
        if(track)return;
        block_thunder$paused.remove(player);
        block_thunder$resumed.remove(player);
        block_thunder$retry.remove(player);
    }

    @Override public void block_thunder$recover(ServerPlayer player,int missing) {
        long now=level.getGameTime();
        if(player.level()!=level || player.isRemoved() || Aircraft.coasting(player) || (missing&511)==0
                || now-block_thunder$resumed.getOrDefault(player,now-601)>600
                || now-block_thunder$retry.getOrDefault(player,now-40)<40)return;
        block_thunder$retry.put(player,now);
        block_thunder$restore(player);
        var center=player.chunkPosition();
        player.connection.send(new ClientboundSetChunkCacheCenterPacket(center.x,center.z));
        // Only retry ready, watched chunks through the ordinary rate-limited sender.
        // Newly generated chunks will be queued by onChunkReadyToSend.
        for(int i=0;i<9;i++)if((missing&(1<<i))!=0) {
            var pos=new ChunkPos(center.x+i%3-1,center.z+i/3-1);
            if(!player.getChunkTrackingView().contains(pos))continue;
            var chunk=level.getChunkSource().chunkMap.getChunkToSend(pos.toLong());
            if(chunk!=null)player.connection.chunkSender.markChunkPendingToSend(chunk);
        }
    }

    // The tracker normally skips packets on ticks where the section hasn't
    // changed and the chunk isn't simulated. Keep passengers interpolating.
    @ModifyExpressionValue(method="tick()V", at=@At(value="INVOKE",
        target="Lnet/minecraft/server/level/ChunkMap$DistanceManager;inEntityTickingRange(J)Z"))
    private boolean block_thunder$sendChanges(boolean ticking, @Local(ordinal=1) SectionPos current) {
        if (ticking) return true;
        // Most ticks never reach this path. Index occupied columns once per
        // tracker pass instead of scanning every player for every idle entity.
        if(!block_thunder$indexed) {
            block_thunder$occupied.clear();
            for (ServerPlayer player : level.players())
                if (player.getVehicle() instanceof Aircraft craft)
                    block_thunder$occupied.add(craft.chunkPosition().toLong());
            block_thunder$indexed=true;
        }
        return block_thunder$occupied.contains(ChunkPos.asLong(current.x(),current.z()));
    }
}
