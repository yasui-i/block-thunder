package net.block_thunder.mixin.compat;

import net.block_thunder.compat.superbwarfare.SuperbTargets;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;
import java.util.function.Predicate;

/** 0.8.9 performs the query in the projectile itself. Newer builds delegate
 * to IAdvancedHitDetection, so this call site is deliberately optional. */
@Mixin(value=com.atsuishio.superbwarfare.entity.projectile.ProjectileEntity.class,remap=false)
abstract class LegacySuperbProjectile {
    @WrapOperation(method="findEntitiesOnPath",require=0,at=@At(value="INVOKE",
        target="Lnet/minecraft/world/level/Level;getEntities(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;)Ljava/util/List;"))
    private List<Entity> block_thunder$wings(Level level, Entity shot, AABB area,
            Predicate<? super Entity> filter, Operation<List<Entity>> original) {
        var targets=original.call(level,shot,area,filter);
        return SuperbTargets.includeWings(level,area,filter,targets);
    }
}
