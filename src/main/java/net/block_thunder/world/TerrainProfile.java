package net.block_thunder.world;

import net.minecraft.Util;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.visitors.CollectFields;
import net.minecraft.nbt.visitors.FieldSelector;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.util.SimpleBitStorage;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.concurrent.CompletableFuture;

/** A small per-flight cache of already saved heightmaps. No chunk requests,
 * no blocking disk waits and no dependency on the pilot's visual LOD cache. */
public final class TerrainProfile {
    public static final int UNKNOWN = Integer.MIN_VALUE;
    private static final String SURFACE = "MOTION_BLOCKING";
    private final LinkedHashMap<Long,Sample> cache = new LinkedHashMap<>();
    private record Sample(long tick, CompletableFuture<SimpleBitStorage> data, boolean live) {}
    private Path folder;
    private int pending;

    private static SimpleBitStorage decode(CollectFields scan, int height) {
        if (!(scan.getResult() instanceof CompoundTag tag) || !"minecraft:full".equals(tag.getString("Status"))) return null;
        long[] packed = tag.getCompound("Heightmaps").getLongArray(SURFACE);
        int bits = Mth.ceillog2(height + 1), per = 64/bits;
        if (packed.length != (256 + per - 1) / per) return null;
        return new SimpleBitStorage(bits,256,packed);
    }

    private void request(ServerLevel level, int x, int z) {
        int cx = x >> 4, cz = z >> 4;
        long key = ChunkPos.asLong(cx,cz);
        var source = level.getChunkSource();
        var old = cache.get(key);
        long now = level.getGameTime();
        var live = source.getChunkNow(cx,cz);
        if (live != null) {
            if (old != null && old.live && now - old.tick < 10) return;
            var packed = live.getOrCreateHeightmapUnprimed(Heightmap.Types.MOTION_BLOCKING).getRawData().clone();
            var snapshot = new SimpleBitStorage(Mth.ceillog2(level.getHeight()+1),256,packed);
            save(key,new Sample(now,CompletableFuture.completedFuture(snapshot),true));
            return;
        }
        if (old != null && (now-old.tick < 200 || !old.data.isDone())) return;
        if (pending >= 20) return;
        if (folder == null) folder = DimensionType.getStorageFolder(level.dimension(),
            level.getServer().getWorldPath(LevelResource.ROOT)).resolve("region");
        var pos = new ChunkPos(cx,cz);
        var file = folder.resolve("r."+pos.getRegionX()+"."+pos.getRegionZ()+".mca");
        var scan = new CollectFields(new FieldSelector(StringTag.TYPE,"Status"),
            new FieldSelector("Heightmaps",LongArrayTag.TYPE,SURFACE));
        var scanner = source.chunkScanner();
        int height = level.getHeight();
        // Vanilla would create an empty region file even on a read miss.
        var data = CompletableFuture.supplyAsync(() -> Files.isRegularFile(file), Util.backgroundExecutor())
            .thenCompose(exists -> exists ? scanner.scanChunk(pos,scan).thenApply(v -> decode(scan,height))
                : CompletableFuture.<SimpleBitStorage>completedFuture(null))
            .exceptionally(error -> null);
        pending++;
        save(key,new Sample(now,data,false));
    }

    private void save(long key, Sample sample) {
        cache.remove(key);
        cache.put(key,sample);
        if (cache.size()>96) cache.pollFirstEntry();
    }

    public void ahead(ServerLevel level, Vec3 from, Vec3 velocity) {
        pending = 0;
        for (var sample : cache.values()) if (!sample.data.isDone()) pending++;
        // Sample the predicted path at < half-chunk intervals, prioritizing
        // the next few ticks. Limit fan-out even at high altitude.
        int count = Math.min(32, (int)Math.ceil(velocity.horizontalDistance()*7/7.0));
        long last = Long.MIN_VALUE;
        for (int i=0; i<=count; i++) {
            double t = i * 7.0 / Math.max(1, count);
            int x = Mth.floor(from.x + velocity.x*t), z = Mth.floor(from.z + velocity.z*t);
            long column = ChunkPos.asLong(x>>4,z>>4);
            if (column != last) request(level,x,z);
            last = column;
        }
    }

    private int cached(ServerLevel level, int x, int z) {
        Sample sample = cache.get(ChunkPos.asLong(x>>4,z>>4));
        if (sample == null || level.getGameTime()-sample.tick > 200) return UNKNOWN;
        SimpleBitStorage data = sample.data.getNow(null);
        if (data == null) return UNKNOWN;
        int h = data.get((z&15)*16+(x&15));
        return h == 0 || h>level.getHeight() ? UNKNOWN : level.getMinBuildHeight()+h;
    }

    public int surface(ServerLevel level, int x, int z) {
        var chunk = level.getChunkSource().getChunkNow(x>>4,z>>4);
        if (chunk == null) return cached(level,x,z);
        int h = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING,x&15,z&15)+1;
        return h<=level.getMinBuildHeight() ? UNKNOWN : h;
    }

    // Live chunks use normal voxel shapes. For unloaded terrain check the
    // swept centreline against the saved surface, including narrow ridges.
    public boolean crosses(ServerLevel level, Vec3 start, Vec3 delta) {
        if (Math.min(start.y,start.y+delta.y) >= level.getMaxBuildHeight()) return false;
        int steps = (int)Math.ceil(delta.length()*2);
        for (int i=1; i<=steps; i++) {
            double t = (double)i/steps;
            int x = Mth.floor(start.x + delta.x*t), z = Mth.floor(start.z + delta.z*t);
            int y = cached(level,x,z);
            if (y != UNKNOWN && start.y + delta.y*t < y && level.getChunkSource().getChunkNow(x>>4,z>>4)==null)
                return true;
        }
        return false;
    }
}
