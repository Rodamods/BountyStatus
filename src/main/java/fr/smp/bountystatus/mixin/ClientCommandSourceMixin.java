package fr.smp.bountystatus.mixin;

import com.mojang.brigadier.suggestion.Suggestions;
import fr.smp.bountystatus.BountyStatus;
import net.minecraft.client.network.ClientCommandSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientCommandSource.class)
public class ClientCommandSourceMixin {
	@Inject(method = "onCommandSuggestions", at = @At("HEAD"), cancellable = true)
	private void bountystatus$receive(int completionId, Suggestions suggestions, CallbackInfo ci) {
		if (BountyStatus.onSuggestions(completionId, suggestions)) ci.cancel();
	}
}
