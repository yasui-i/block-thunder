package net.block_thunder.mixin.render;

import net.block_thunder.client.FlightClient;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/** YSM 2.6.5's first-person integration already knows the active model's
 * head hierarchy. Enable its native hide / restore pair only for the local
 * seat draw. No first-person mod, model file or YSM setting is required. */
@Pseudo
@Mixin(targets="com.elfmcys.yesstevemodel.OoooO0OO0000O00oo0Oo00OO",remap=false)
abstract class YsmCockpit {
    private static final String PREPARE="oOo0OO0O0o000OO0O000oo0o(Lcom/elfmcys/yesstevemodel/Oo0Oo0O0OoOoO0oooO00O0o0;Z)V";
    private static final String BRIDGE="Lcom/elfmcys/yesstevemodel/Oo00oOOooo0OO0oOooOO0000;";

    @ModifyExpressionValue(method={PREPARE,"a_(Z)V"},require=0,at=@At(value="INVOKE",
        target=BRIDGE+"oOoo00O0o0oO0o0oO00OO0O0()Z"))
    private boolean block_thunder$seatBody(boolean enabled) {
        return enabled || FlightClient.cockpitPass();
    }

    @ModifyExpressionValue(method=PREPARE,require=0,at=@At(value="INVOKE",
        target=BRIDGE+"OOo0o0000Ooo0o00OO0oOOoO()Z"))
    private boolean block_thunder$hideHead(boolean firstPerson) {
        return FlightClient.hidePilotHead() || firstPerson;
    }
}
