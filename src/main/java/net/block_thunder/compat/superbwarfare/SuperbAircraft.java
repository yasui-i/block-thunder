package net.block_thunder.compat.superbwarfare;

import net.block_thunder.aircraft.Aircraft;
import net.block_thunder.aircraft.Airframe;
import net.block_thunder.aircraft.AirframeDamage;
import net.block_thunder.aircraft.Attitude;

import com.atsuishio.superbwarfare.entity.OBBEntity;
import com.atsuishio.superbwarfare.tools.OBB;
import com.atsuishio.superbwarfare.init.ModTags;
import com.atsuishio.superbwarfare.item.container.ContainerBlockItem;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.neoforged.neoforge.items.ItemHandlerHelper;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaterniond;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;

/** Uses the same mesh space and
 * surviving parts as Block Thunder rounds. Never enlarge the vanilla taxi box. */
public final class SuperbAircraft extends Aircraft implements OBBEntity {
    private List<OBB> boxes;
    private Vec3 origin;
    private Attitude pose;
    private int damage;
    private boolean occupied;

    public static Aircraft spawn(EntityType<?> type,Level level,Airframe frame) {
        return new SuperbAircraft(type,level,frame);
    }

    private SuperbAircraft(EntityType<?> type,Level level,Airframe frame) {
        super(type,level,frame);
    }

    // SBW dispatches crowbar use only for its own VehicleEntity subclasses.
    // Serialize this instance so opening the box cannot repair or refill it.
    @Override public InteractionResult interact(Player player, InteractionHand hand) {
        if (!player.isShiftKeyDown() || !player.getItemInHand(hand).is(ModTags.Items.TOOLS_CROWBAR))
            return super.interact(player,hand);
        if (!isAlive() || isTrainingTarget() || isVehicle() || player.isSpectator()) return InteractionResult.FAIL;
        if (!level().isClientSide) {
            var box=ContainerBlockItem.createInstance(this);
            if (box.isEmpty()) return InteractionResult.FAIL;
            discard();
            ItemHandlerHelper.giveItemToPlayer(player,box);
        }
        return InteractionResult.sidedSuccess(level().isClientSide);
    }

    @Override public List<OBB> getOBBs() {
        var current=attitude(1);
        if (boxes!=null && position().equals(origin) && current.equals(pose)
                && damageMask()==damage && occupied==isVehicle()) return boxes;
        origin=position();
        pose=current;
        damage=damageMask();
        occupied=isVehicle();
        Quaterniond rotation=new Quaterniond().rotationYXZ(-Math.toRadians(pose.yaw()),
            Math.toRadians(pose.pitch()),Math.toRadians(pose.bank())).rotateY(Math.PI);
        var out=new ArrayList<OBB>();
        for (var zone:AirframeDamage.zones(this)) {
            if (!AirframeDamage.present(this,zone)) continue;
            var b=zone.bounds();
            Vec3 c=b.getCenter();
            Vector3d center=rotation.transform(new Vector3d(c.x,c.y,c.z).mul(SCALE)).add(origin.x,origin.y,origin.z);
            Vector3d half=new Vector3d(b.getXsize(),b.getYsize(),b.getZsize()).mul(SCALE*.5);
            var part=switch(zone.bit()) {
                case AirframeDamage.MOTOR_L -> OBB.Part.MAIN_ENGINE;
                case AirframeDamage.MOTOR_R -> OBB.Part.SUB_ENGINE;
                default -> OBB.Part.BODY;
            };
            out.add(new OBB(center,half,new Quaterniond(rotation),part));
        }
        return boxes=out;
    }
    @Override public boolean enableAABB() { return false; }
    @Override public boolean isInObb(BlockPos block,Vec3 offset) {
        return OBBEntity.DefaultImpls.isInObb(this,block,offset);
    }
    @Override public boolean isInObb(Entity other,Vec3 offset) {
        return OBBEntity.DefaultImpls.isInObb(this,other,offset);
    }
}
