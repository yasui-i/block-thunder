package net.block_thunder.world;

import net.block_thunder.BlockThunder;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.Vec3;
import net.minecraft.util.Mth;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.level.LevelEvent;

import java.util.IdentityHashMap;

/** Sparse broad phase for the server's long sight lines. A set bit means
 * "ask getChunkNow", never "use cached terrain". Keep no chunk references. */
public @EventBusSubscriber(modid=BlockThunder.ID)
final class TerrainColumns {
    private static final IdentityHashMap<ServerLevel,TerrainColumns> LEVELS=new IdentityHashMap<>();
    private final Long2ObjectOpenHashMap<int[]> regions=new Long2ObjectOpenHashMap<>();
    private static final int SHIFT=5, MASK=31;

    @SubscribeEvent static void load(ChunkEvent.Load event) {
        if(event.getLevel() instanceof ServerLevel level && event.getChunk() instanceof LevelChunk chunk) {
            // This event can precede FULL. Only the position is safe to read.
            var pos=chunk.getPos();
            LEVELS.computeIfAbsent(level,l->new TerrainColumns()).add(pos.x,pos.z);
        }
    }

    @SubscribeEvent static void unload(ChunkEvent.Unload event) {
        if(event.getLevel() instanceof ServerLevel level && event.getChunk() instanceof LevelChunk chunk) {
            var index=LEVELS.get(level);
            var pos=chunk.getPos();
            if(index!=null)index.remove(pos.x,pos.z);
        }
    }

    @SubscribeEvent static void close(LevelEvent.Unload event) {
        if(event.getLevel() instanceof ServerLevel level)LEVELS.remove(level);
    }

    public static TerrainColumns get(ServerLevel level) { return LEVELS.get(level); }

    // Reject empty corridors in 512-block strips along the longer horizontal
    // axis. Test a conservative rectangle for each strip, including both sides
    // of grid ties and vanilla's tiny extension of the segment at both ends.
    // A possible intersection always falls back to the exact original ray.
    public boolean mayCross(Vec3 from,Vec3 to) {
        double dx=to.x-from.x,dz=to.z-from.z;
        boolean alongX=Math.abs(dx)>=Math.abs(dz);
        if(Math.max(Math.abs(dx),Math.abs(dz))<1024)return true;
        double x0=alongX?from.x:from.z, z0=alongX?from.z:from.x;
        double x1=alongX?to.x:to.z;
        double slope=alongX?dz/dx:dx/dz;
        double margin=1e-4+Math.abs(x1-x0)*1e-7;
        double start=Math.min(x0,x1)-margin, end=Math.max(x0,x1)+margin;
        int first=Mth.floor(start)>>9,last=Mth.floor(end)>>9;
        double a=start,za=z0+(a-x0)*slope;
        for(int strip=first;strip<=last;strip++) {
            double b=Math.min(end,(strip+1)*512.0),zb=z0+(b-x0)*slope;
            int low=Mth.floor(Math.min(za,zb)-margin)>>4,high=Mth.floor(Math.max(za,zb)+margin)>>4;
            int left=Math.max(strip<<SHIFT,Mth.floor(a)>>4);
            int right=Math.min((strip<<SHIFT)+MASK,Mth.floor(b)>>4);
            if(alongX?occupied(left,right,low,high):occupied(low,high,left,right))return true;
            a=b;
            za=zb;
        }
        return false;
    }

    private boolean occupied(int x0,int x1,int z0,int z1) {
        for(int rz=z0>>SHIFT;rz<=z1>>SHIFT;rz++) {
            int first=Math.max(0,z0-(rz<<SHIFT)),last=Math.min(MASK,z1-(rz<<SHIFT));
            for(int rx=x0>>SHIFT;rx<=x1>>SHIFT;rx++) {
                var rows=regions.get(ChunkPos.asLong(rx,rz));
                if(rows==null)continue;
                int left=Math.max(0,x0-(rx<<SHIFT)),right=Math.min(MASK,x1-(rx<<SHIFT));
                int mask=(-1<<left) & (-1>>>(MASK-right));
                for(int row=first;row<=last;row++)if((rows[row]&mask)!=0)return true;
            }
        }
        return false;
    }

    private void add(int x,int z) {
        long key=ChunkPos.asLong(x>>SHIFT,z>>SHIFT);
        var rows=regions.get(key);
        if(rows==null)regions.put(key,rows=new int[32]);
        rows[z&MASK]|=1<<(x&MASK);
    }

    private void remove(int x,int z) {
        long key=ChunkPos.asLong(x>>SHIFT,z>>SHIFT);
        var rows=regions.get(key);
        if(rows==null)return;
        rows[z&MASK]&=~(1<<(x&MASK));
        for(int row:rows)if(row!=0)return;
        regions.remove(key);
    }

    // Consecutive sections normally share one 512-block region. The cursor
    // belongs to a single traversal, including when a collision shape re-enters.
    public static final class Cursor {
        private final TerrainColumns index;
        private int rx=Integer.MIN_VALUE,rz;
        private int[] rows;

        public Cursor(TerrainColumns index) { this.index=index; }
        public boolean possible(int x,int z) {
            if(rx!=(x>>SHIFT) || rz!=(z>>SHIFT)) {
                rx=x>>SHIFT;
                rz=z>>SHIFT;
                rows=index.regions.get(ChunkPos.asLong(rx,rz));
            }
            return rows!=null && (rows[z&MASK] & (1<<(x&MASK)))!=0;
        }
    }
}
