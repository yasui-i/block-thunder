package net.block_thunder.mixin.compat;

import net.block_thunder.compat.superbwarfare.SuperbTargets;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;
import java.util.function.Predicate;

/** SBW's one-block broad phase misses wingtips outside the landing-gear box.
 * Only expand the aircraft lookup, leaving all other projectile targets unchanged.
 * SBW then performs its usual owner filtering and exact OBB clip. */
@Pseudo
@Mixin(targets="com.atsuishio.superbwarfare.entity.projectile.IAdvancedHitDetection$DefaultImpls",remap=false)
abstract class SuperbProjectile {
    @WrapOperation(method="findEntitiesOnPath",at=@At(value="INVOKE",
        target="Lnet/minecraft/world/level/Level;getEntities(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;)Ljava/util/List;"))
    private static List<Entity> block_thunder$wings(Level level, Entity shot, AABB area,
            Predicate<? super Entity> filter, Operation<List<Entity>> original) {
        var targets=original.call(level,shot,area,filter);
        return SuperbTargets.includeWings(level,area,filter,targets);
    }
}
