package net.block_thunder.mixin.world;

import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.world.FlightTerrainAccess;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.CommonLevelAccessor;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.ArrayList;
import java.util.List;

/** Both Entity.move and server position validation go through this query.
 * Leave flight, vehicle/terrain collision and non-aircraft entities alone. */
@Mixin(CommonLevelAccessor.class)
interface AirframeCollision {
    @ModifyReturnValue(method="getEntityCollisions",at=@At("RETURN"))
    private List<VoxelShape> block_thunder$walk(List<VoxelShape> vanilla,Entity mover,AABB area) {
        if(!(mover instanceof Player player) || player.isPassenger() || player.isSpectator()
            || !(this instanceof Level level) || !((FlightTerrainAccess)level).block_thunder$hasAircraft()
            || area.getSize()<1e-7 || area.getSize()>32) return vanilla;

        List<VoxelShape> result=null;
        for(Aircraft craft:level.getEntitiesOfClass(Aircraft.class,area.inflate(14,7,14))) {
            if(!craft.grounded() || !player.canCollideWith(craft))continue;
            // Remove just one occurrence of this aircraft's vanilla taxi box.
            // Two different entities can have identical bounds.
            if(result==null)result=new ArrayList<>(vanilla);
            for(int i=0;i<vanilla.size();i++) {
                var shape=vanilla.get(i);
                if(shape.isEmpty() || !shape.bounds().equals(craft.getBoundingBox()))continue;
                if(result.remove(shape))break;
            }
            craft.addWalkingShapes(area,result);
        }
        return result==null?vanilla:result;
    }
}
