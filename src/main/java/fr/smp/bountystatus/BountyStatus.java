package fr.smp.bountystatus;

import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.suggestion.Suggestions;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.Items;
import net.minecraft.network.packet.c2s.play.RequestCommandCompletionsC2SPacket;
import net.minecraft.screen.slot.Slot;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

public class BountyStatus implements ClientModInitializer {
	private static final int TICKS_BETWEEN_REQUESTS = 4;   // 5 demandes par seconde au maximum
	private static final long CACHE_MS = 60_000;
	private static final long TIMEOUT_MS = 3_000;
	// Pseudo Java, ou pseudo Bedrock commencant par un point
	private static final Pattern NAME = Pattern.compile("\\.?[A-Za-z0-9_]{3,16}");

	private record Result(boolean online, long time) {}

	private static final Map<String, Result> CACHE = new HashMap<>();
	private static int nextId = -1000;          // negatif : ne se melange pas avec le chat
	private static int pendingId;
	private static String pendingName;          // null = aucune demande en cours
	private static long pendingSince;
	private static int cooldown;
	private static boolean methodWorks;         // vrai des que /msg a propose au moins un pseudo
	private static Object connection;

	@Override
	public void onInitializeClient() {
		ClientTickEvents.END_CLIENT_TICK.register(BountyStatus::tick);
	}

	public static boolean isBountyScreen(Screen screen) {
		if (screen == null) return false;
		String title = screen.getTitle().getString().toLowerCase(Locale.ROOT);
		return title.startsWith("primes") || title.startsWith("bount");
	}

	/** Pseudo de la tete dans cette case, ou null si ce n'est pas la tete d'un joueur. */
	private static String nameIn(Slot slot) {
		if (slot.inventory instanceof PlayerInventory || !slot.getStack().isOf(Items.PLAYER_HEAD)) return null;
		String name = slot.getStack().getName().getString().trim();
		return NAME.matcher(name).matches() ? name : null;
	}

	/** Couleur ARGB du fond de la case, ou 0 pour ne rien dessiner. */
	public static int colorFor(Slot slot) {
		String name = nameIn(slot);
		if (name == null) return 0;
		Result result = CACHE.get(name.toLowerCase(Locale.ROOT));
		if (name.equalsIgnoreCase(MinecraftClient.getInstance().getSession().getUsername())) return 0xB000C800;
		if (result == null || !methodWorks) return 0x80808080;   // gris : inconnu
		return result.online() ? 0xB000C800 : 0xB0D00000;        // vert / rouge
	}

	private static void tick(MinecraftClient client) {
		if (client.getNetworkHandler() != connection) {          // changement de serveur
			connection = client.getNetworkHandler();
			CACHE.clear();
			pendingName = null;
			methodWorks = false;
		}
		if (connection == null || client.player == null) return;
		if (cooldown > 0) cooldown--;

		long now = System.currentTimeMillis();
		if (pendingName != null) {
			if (now - pendingSince < TIMEOUT_MS) return;
			pendingName = null;                                  // pas de reponse : reste gris
		}
		if (cooldown > 0 || !(client.currentScreen instanceof HandledScreen<?> screen) || !isBountyScreen(screen)) return;

		for (Slot slot : screen.getScreenHandler().slots) {
			String name = nameIn(slot);
			if (name == null) continue;
			if (name.equalsIgnoreCase(client.getSession().getUsername())) {
				CACHE.put(name.toLowerCase(Locale.ROOT), new Result(true, now));   // toi : forcement connecte
				continue;
			}
			Result result = CACHE.get(name.toLowerCase(Locale.ROOT));
			if (result == null || now - result.time() > CACHE_MS) {
				request(client, name, now);
				return;
			}
		}
	}

	private static void request(MinecraftClient client, String name, long now) {
		pendingName = name;
		pendingId = nextId--;
		pendingSince = now;
		cooldown = TICKS_BETWEEN_REQUESTS;
		// On enleve la derniere lettre : le serveur doit proposer le pseudo complet
		String prefix = name.substring(0, name.length() - 1);
		client.getNetworkHandler().sendPacket(new RequestCommandCompletionsC2SPacket(pendingId, "/msg " + prefix));
	}

	/** Renvoie true si la reponse repondait a une demande du mod. */
	public static boolean onSuggestions(int id, Suggestions suggestions) {
		if (id > -1000) return false;
		if (pendingName == null || id != pendingId) return true;   // reponse arrivee trop tard

		boolean found = false;
		for (Suggestion suggestion : suggestions.getList()) {
			if (suggestion.getText().equalsIgnoreCase(pendingName)) {
				found = true;
				break;
			}
		}
		// Rouge seulement apres au moins un pseudo trouve : prouve que /msg repond bien
		if (found) methodWorks = true;
		CACHE.put(pendingName.toLowerCase(Locale.ROOT), new Result(found, System.currentTimeMillis()));
		pendingName = null;
		return true;
	}
}
