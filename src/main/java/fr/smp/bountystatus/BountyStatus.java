package fr.smp.bountystatus;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.suggestion.Suggestions;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.Items;
import net.minecraft.screen.slot.Slot;
import net.minecraft.text.Text;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

public class BountyStatus implements ClientModInitializer {
	private static final int TICKS_BETWEEN_REQUESTS = 4;   // 5 demandes par seconde au maximum
	private static final long CACHE_MS = 60_000;
	private static final long TIMEOUT_MS = 6_000;
	// Pseudo Java, ou pseudo Bedrock commencant par un point
	private static final Pattern NAME = Pattern.compile("\\.?[A-Za-z0-9_]{3,16}");

	private record Result(boolean online, long time) {}

	private static final Map<String, Result> CACHE = new HashMap<>();
	private static final java.util.Set<String> UNKNOWN = new java.util.HashSet<>();   // sans reponse : reste gris
	private static int debugLeft = 6;           // nombre de reponses affichees dans le chat
	private static String pendingName;          // null = aucune demande en cours
	private static long pendingSince;
	private static int cooldown;
	private static boolean methodWorks;         // vrai des que /msg a propose au moins un pseudo
	private static Object connection;
	private static String pendingInput;         // texte envoye au serveur
	private static int responses;               // reponses de completion recues du serveur
	private static final java.util.Set<String> RETRY = new java.util.HashSet<>();   // a redemander avec plus de lettres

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
		if (result == null || !methodWorks || UNKNOWN.contains(name.toLowerCase(Locale.ROOT))) return 0x80808080;   // gris : inconnu
		return result.online() ? 0xB000C800 : 0xB0D00000;        // vert / rouge
	}

	private static void tick(MinecraftClient client) {
		if (client.getNetworkHandler() != connection) {          // changement de serveur
			connection = client.getNetworkHandler();
			CACHE.clear();
			UNKNOWN.clear();
			pendingName = null;
			methodWorks = false;
			debugLeft = 6;
			RETRY.clear();
		}
		if (connection == null || client.player == null) return;
		if (cooldown > 0) cooldown--;

		long now = System.currentTimeMillis();
		if (pendingName != null) {
			if (now - pendingSince < TIMEOUT_MS) return;
			debug(client, pendingName + " : pas de reponse a '" + pendingInput + "' (reponses recues : " + responses + ")");
			CACHE.put(pendingName.toLowerCase(Locale.ROOT), new Result(false, now - CACHE_MS / 2));   // passe au suivant
			UNKNOWN.add(pendingName.toLowerCase(Locale.ROOT));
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
			if (inTabList(client, name)) {                       // deja connu du jeu : connecte
				methodWorks = true;
				CACHE.put(name.toLowerCase(Locale.ROOT), new Result(true, now));
				continue;
			}
			Result result = CACHE.get(name.toLowerCase(Locale.ROOT));
			if (result == null || now - result.time() > CACHE_MS) {
				request(client, name, now);
				return;
			}
		}
	}

	private static boolean inTabList(MinecraftClient client, String name) {
		for (PlayerListEntry entry : client.getNetworkHandler().getPlayerList()) {
			if (entry.getProfile().name().equalsIgnoreCase(name)) return true;
		}
		return false;
	}

	/** Demande les propositions exactement comme le fait le chat quand tu tapes /msg. */
	private static void request(MinecraftClient client, String name, long now) {
		pendingName = name;
		pendingSince = now;
		cooldown = TICKS_BETWEEN_REQUESTS;
		// D'abord 3 lettres (comme quand tu tapes), puis tout sauf la derniere si besoin
		int letters = (name.startsWith(".") ? 1 : 0) + 3;
		if (RETRY.contains(name.toLowerCase(Locale.ROOT))) letters = name.length() - 1;
		pendingInput = "/msg " + name.substring(0, Math.min(letters, name.length() - 1));
		StringReader reader = new StringReader(pendingInput);
		reader.skip();                                           // saute le "/"
		var handler = client.getNetworkHandler();
		var dispatcher = handler.getCommandDispatcher();
		var parsed = dispatcher.parse(reader, handler.getCommandSource());
		dispatcher.getCompletionSuggestions(parsed).thenAccept(
				suggestions -> client.execute(() -> receive(client, name, suggestions)));
	}

	private static void receive(MinecraftClient client, String name, Suggestions suggestions) {
		if (!name.equals(pendingName)) return;                   // reponse arrivee trop tard
		long now = System.currentTimeMillis();
		boolean found = false;
		StringBuilder sample = new StringBuilder();
		int shown = 0;
		for (Suggestion suggestion : suggestions.getList()) {
			String online = suggestion.getText().trim();
			if (shown++ < 3) sample.append(' ').append(online);
			if (!NAME.matcher(online).matches()) continue;
			// Chaque pseudo propose est connecte : on le retient, meme pour d'autres tetes
			CACHE.put(online.toLowerCase(Locale.ROOT), new Result(true, now));
			UNKNOWN.remove(online.toLowerCase(Locale.ROOT));
			if (online.equalsIgnoreCase(name)) found = true;
		}
		debug(client, "'" + pendingInput + "' en " + (now - pendingSince) + " ms : "
				+ suggestions.getList().size() + " proposition(s)" + sample);
		String key = name.toLowerCase(Locale.ROOT);
		if (found) {
			methodWorks = true;
			UNKNOWN.remove(key);
		} else if (!RETRY.contains(key) && pendingInput.length() - 5 < name.length() - 1) {
			RETRY.add(key);                                      // liste peut-etre coupee : on precise
		} else {
			CACHE.put(key, new Result(false, now));
			UNKNOWN.remove(key);
		}
		pendingName = null;
	}

	private static void debug(MinecraftClient client, String message) {
		if (debugLeft <= 0 || client.player == null) return;
		debugLeft--;
		client.player.sendMessage(Text.literal("[BountyStatus] " + message), false);
	}

	/** Appele par le mixin a chaque reponse du serveur, pour le diagnostic. */
	public static boolean onSuggestions(int id, Suggestions suggestions) {
		responses++;
		return false;
	}
}
