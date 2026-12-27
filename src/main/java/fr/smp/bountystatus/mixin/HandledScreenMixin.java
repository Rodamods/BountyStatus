package fr.smp.bountystatus.mixin;

import fr.smp.bountystatus.BountyStatus;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.screen.slot.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(HandledScreen.class)
public class HandledScreenMixin {
	// Dessine le carre de couleur juste avant la tete, donc derriere elle
	@Inject(method = "drawSlot", at = @At("HEAD"))
	private void bountystatus$background(DrawContext context, Slot slot, int mouseX, int mouseY, CallbackInfo ci) {
		if (!BountyStatus.isBountyScreen((Screen) (Object) this)) return;
		int color = BountyStatus.colorFor(slot);
		if (color != 0) context.fill(slot.x - 1, slot.y - 1, slot.x + 17, slot.y + 17, color);
	}
}
