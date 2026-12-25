package net.block_thunder.client.world;

import net.block_thunder.aircraft.Aircraft;

import net.block_thunder.network.FlightNetwork.ResumeChunks;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.network.PacketDistributor;

/** Short-lived check of actual chunk data, independent of Voxy's LOD meshes. */
public final class ChunkRecovery {
    private static ClientLevel world;
    private static boolean paused, aboard, missingCenter;
    private static int remaining, waiting, attempts;

    public static void reset() {
        world=null;
        paused=aboard=missingCenter=false;
        remaining=waiting=attempts=0;
    }

    public static void tick(Minecraft mc,Aircraft plane) {
        if(world!=mc.level) {
            reset();
            world=mc.level;
        }
        if(world==null || mc.player==null || mc.isPaused())return;
        boolean fast=plane!=null && plane.streamingPaused();
        if((paused && !fast) || (aboard && plane==null)) {
            remaining=600;
            waiting=attempts=0;
        }
        paused=fast;
        aboard=plane!=null;
        if(fast || (remaining<=0 && !missingCenter))return;
        if(remaining>0)remaining--;
        int mask=missing(mc);
        missingCenter=(mask&16)!=0;
        if(mask==0) {
            waiting=0;
            return;
        }
        if(remaining>0 && attempts<3 && ++waiting>=(attempts==0?40:100))request(mc,mask);
    }

    private static int missing(Minecraft mc) {
        var p=mc.player.chunkPosition();
        var source=mc.level.getChunkSource();
        int mask=0;
        for(int i=0;i<9;i++)
            if(source.getChunkNow(p.x+i%3-1,p.z+i/3-1)==null)mask|=1<<i;
        return mask;
    }

    private static void request(Minecraft mc,int mask) {
        waiting=0;
        var connection=mc.getConnection();
        if(attempts>=3 || connection==null || !connection.hasChannel(ResumeChunks.TYPE))return;
        attempts++;
        PacketDistributor.sendToServer(new ResumeChunks(mask));
    }

    // Reloading the entire renderer cannot supply absent server data. Limit this
    // compatibility path to a missing center chunk immediately after flight.
    public static boolean reload(Minecraft mc) {
        if(world==null || world!=mc.level || mc.player==null || mc.player.isPassenger()
                || !ModList.get().isLoaded("voxy"))return false;
        // Also cover a key press in the same tick as the dismount packet.
        if(aboard)tick(mc,null);
        if(remaining<=0 && !missingCenter)return false;
        int mask=missing(mc);
        if((mask&16)==0)return false;
        if(remaining>0 && (attempts==0 || waiting>=40))request(mc,mask);
        mc.levelRenderer.needsUpdate();
        mc.player.displayClientMessage(Component.translatable("hud.block_thunder.waiting_chunks"),true);
        return true;
    }
}
