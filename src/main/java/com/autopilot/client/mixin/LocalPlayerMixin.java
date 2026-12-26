package com.autopilot.client.mixin;

import com.autopilot.client.AutopilotClient;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.At.Shift;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin({LocalPlayer.class})
public abstract class LocalPlayerMixin {
   @Inject(
      method = {"aiStep"},
      at = {@At(
         value = "INVOKE",
         target = "Lnet/minecraft/client/player/ClientInput;tick()V",
         shift = Shift.AFTER
      )}
   )
   private void autopilot$afterInputTick(CallbackInfo ci) {
      AutopilotClient.onPlayerAiStep((LocalPlayer) (Object) this);
   }
}
