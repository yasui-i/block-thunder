package net.block_thunder.compat.superbwarfare;

import net.block_thunder.BlockThunder;
import net.block_thunder.aircraft.Airframe;

import com.atsuishio.superbwarfare.api.event.RegisterContainersEvent;
import com.atsuishio.superbwarfare.item.container.ContainerBlockItem;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.bus.api.IEventBus;

/** SBW owns the placed block,
 * its data component, clearance check, crowbar tag and opening animation. */
public final class SuperbContainers {
    public static void register(IEventBus bus) {
        bus.addListener(RegisterContainersEvent.class, event->{
            for (var frame:Airframe.AVAILABLE) event.add(BlockThunder.type(frame));
        });
    }

    public static net.minecraft.world.item.ItemStack stack(Airframe frame) {
        return ContainerBlockItem.createInstance(BlockThunder.type(frame));
    }

    static InteractionResult place(UseOnContext use,Airframe frame) {
        var player=use.getPlayer();
        if(!use.getLevel().getBlockState(use.getClickedPos().above()).canBeReplaced())return InteractionResult.FAIL;
        var stack=stack(frame);
        var hit=new BlockHitResult(use.getClickLocation(),use.getClickedFace(),use.getClickedPos().above(),use.isInside());
        var place=new BlockPlaceContext(player,use.getHand(),stack,hit);
        if(!player.mayUseItemAt(place.getClickedPos(),use.getClickedFace(),stack)
            || !use.getLevel().mayInteract(player,place.getClickedPos()))return InteractionResult.FAIL;
        var result=((ContainerBlockItem)stack.getItem()).place(place);
        if(result.consumesAction() && !use.getLevel().isClientSide && !player.getAbilities().instabuild)
            use.getItemInHand().shrink(1);
        return result;
    }
}
