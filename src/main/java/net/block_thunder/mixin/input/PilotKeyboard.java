package net.block_thunder.mixin.input;

import net.block_thunder.client.FlightClient;
import net.block_thunder.client.world.ChunkRecovery;

import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import org.lwjgl.glfw.GLFW;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value=KeyboardHandler.class, priority=1200)
abstract class PilotKeyboard {
    @Inject(method="handleDebugKeys",at=@At(value="INVOKE",
        target="Lnet/minecraft/client/renderer/LevelRenderer;allChanged()V"),cancellable=true)
    private void block_thunder$reload(int key,CallbackInfoReturnable<Boolean> result) {
        if(key==GLFW.GLFW_KEY_A && ChunkRecovery.reload(Minecraft.getInstance()))result.setReturnValue(true);
    }

    @Inject(method="keyPress", at=@At("HEAD"), cancellable=true)
    private void block_thunder$key(long window, int key, int scan, int action, int mods, CallbackInfo ci) {
        Minecraft mc = Minecraft.getInstance();
        if (window != mc.getWindow().getWindow()) return;
        // Capture even vanilla global shortcuts (fullscreen, screenshot) while rebinding.
        if (FlightClient.recording(mc)) {
            if (action==GLFW.GLFW_PRESS) mc.screen.keyPressed(key,scan,mods);
            else if (action==GLFW.GLFW_RELEASE) mc.screen.keyReleased(key,scan,mods);
            ci.cancel();
            return;
        }
        if (key == GLFW.GLFW_KEY_ESCAPE) return;
        if (action==GLFW.GLFW_PRESS && FlightClient.skipReplay(key)) {
            ci.cancel();
            return;
        }
        if (!FlightClient.piloting(mc)) return;
        // Keep B as the wheel brake except for the vanilla hitbox shortcut.
        if(key==GLFW.GLFW_KEY_B && action!=GLFW.GLFW_RELEASE &&
                GLFW.glfwGetKey(window,GLFW.GLFW_KEY_F3)==GLFW.GLFW_PRESS) {
            if(action==GLFW.GLFW_PRESS) {
                var dispatcher=mc.getEntityRenderDispatcher();
                dispatcher.setRenderHitBoxes(!dispatcher.shouldRenderHitBoxes());
            }
            ci.cancel();
            return;
        }
        FlightClient.keyboard(mc,key,scan,action);
        ci.cancel();
    }
}
