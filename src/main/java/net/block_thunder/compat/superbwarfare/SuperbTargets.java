package net.block_thunder.compat.superbwarfare;

import net.block_thunder.aircraft.Aircraft;

import java.util.List;
import java.util.function.Predicate;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;

/** Shared by the two SBW projectile query implementations. */
public final class SuperbTargets {
    private SuperbTargets() {}

    public static List<Entity> includeWings(Level level, AABB area,
            Predicate<? super Entity> filter, List<Entity> targets) {
        for (Aircraft plane:level.getEntitiesOfClass(Aircraft.class,area.inflate(16))) {
            if (!targets.contains(plane) && filter.test(plane)) targets.add(plane);
        }
        return targets;
    }
}
