package net.block_thunder.compat.superbwarfare;

import net.block_thunder.aircraft.Airframe;

import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.context.UseOnContext;

public final class DeploymentKit extends Item {
    private final Airframe airframe;

    public DeploymentKit(Airframe airframe) {
        super(new Item.Properties().stacksTo(1));
        this.airframe = airframe;
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        var level = context.getLevel();
        var player = context.getPlayer();
        if (player == null || !level.mayInteract(player, context.getClickedPos())) {
            return InteractionResult.FAIL;
        }
        return SuperbContainers.place(context,airframe);
    }
}
