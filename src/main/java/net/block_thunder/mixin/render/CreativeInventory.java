package net.block_thunder.mixin.render;

import net.block_thunder.BlockThunder;
import net.block_thunder.client.screen.AircraftCatalog;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Collection;

@Mixin(CreativeModeInventoryScreen.class)
abstract class CreativeInventory {
    @Shadow private static CreativeModeTab selectedTab;
    @Shadow private float scrollOffs;
    @Unique private final AircraftCatalog block_thunder$catalog=new AircraftCatalog();
    @Unique private boolean block_thunder$active;
    @Unique private int block_thunder$row;

    @Inject(method="selectTab",at=@At("TAIL"))
    private void block_thunder$select(CreativeModeTab tab,CallbackInfo ci) {
        block_thunder$active=selectedTab==BuiltInRegistries.CREATIVE_MODE_TAB.get(BlockThunder.id(BlockThunder.ID));
        if(block_thunder$active)
            scrollOffs=block_thunder$catalog.load(((CreativeModeInventoryScreen)(Object)this).getMenu(),0);
    }

    @Inject(method="refreshCurrentTabContents",at=@At("HEAD"))
    private void block_thunder$remember(Collection<ItemStack> items,CallbackInfo ci) {
        if(block_thunder$active)
            block_thunder$row=AircraftCatalog.top(((CreativeModeInventoryScreen)(Object)this).getMenu(),scrollOffs);
    }

    @Inject(method="refreshCurrentTabContents",at=@At("TAIL"))
    private void block_thunder$refresh(Collection<ItemStack> items,CallbackInfo ci) {
        if(block_thunder$active)
            scrollOffs=block_thunder$catalog.load(((CreativeModeInventoryScreen)(Object)this).getMenu(),block_thunder$row);
    }

    @Inject(method="renderLabels",at=@At("TAIL"))
    private void block_thunder$headers(GuiGraphics graphics,int x,int y,CallbackInfo ci) {
        if(block_thunder$active)
            block_thunder$catalog.draw(graphics,((CreativeModeInventoryScreen)(Object)this).getMenu(),scrollOffs);
    }

    @Inject(method="render",at=@At("TAIL"))
    private void block_thunder$flagTooltip(GuiGraphics graphics,int x,int y,float partialTick,CallbackInfo ci) {
        if(!block_thunder$active)return;
        var screen=(CreativeModeInventoryScreen)(Object)this;
        var tooltip=block_thunder$catalog.flagTooltip(screen.getMenu(),scrollOffs,x-screen.getGuiLeft(),y-screen.getGuiTop());
        if(tooltip!=null)graphics.renderTooltip(Minecraft.getInstance().font,tooltip,x,y);
    }

    @Inject(method="mouseClicked",at=@At("HEAD"),cancellable=true)
    private void block_thunder$fold(double x,double y,int button,CallbackInfoReturnable<Boolean> ci) {
        if(!block_thunder$active || button!=0)return;
        var screen=(CreativeModeInventoryScreen)(Object)this;
        float pos=block_thunder$catalog.click(screen.getMenu(),scrollOffs,x-screen.getGuiLeft(),y-screen.getGuiTop());
        if(pos>=0) {
            scrollOffs=pos;
            ci.setReturnValue(true);
        }
    }
}
