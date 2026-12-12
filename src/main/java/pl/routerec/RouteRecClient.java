package pl.routerec;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.GameOptions;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;

/**
 * F8 - dojdź na punkt startu nagrywania (X4.303 Z-7.434) i nagrywaj
 * F9 - koniec nagrywania
 * F6 - dojdź na punkt startu odtwarzania (X11.700 Z-11.300) i odtwórz trasę
 * F7 - stop (potem trzeba znów F6)
 * Bez cheatów, bez /tp - gracz dochodzi pieszo.
 */
public class RouteRecClient implements ClientModInitializer {

	// Domyślne punkty (można zmienić w config/routerec.properties bez rrekompilacji)
	double recStartX = 4.303, recStartZ = -7.434;     // Y104
	double playStartX = 11.700, playStartZ = -11.300; // Y104

	static final double ARRIVE_DIST = 0.30;
	static final int WALK_TIMEOUT_TICKS = 20 * 45;
	static final int SETTLE_TICKS = 6;

	static final int F_FORWARD = 1, F_BACK = 1 << 1, F_LEFT = 1 << 2, F_RIGHT = 1 << 3,
			F_JUMP = 1 << 4, F_SNEAK = 1 << 5, F_SPRINT = 1 << 6,
			F_USE_HELD = 1 << 7, F_USE_CLICK = 1 << 8, F_ATTACK_HELD = 1 << 9;

	record Frame(float yaw, float pitch, int flags, int slot) {}

	enum State { IDLE, WALK_REC, RECORDING, WALK_PLAY, PLAYING }

	private State state = State.IDLE;
	private final List<Frame> frames = new ArrayList<>();
	private int playIndex = 0;
	private int walkTicks = 0;
	private int settleTicks = -1;
	private boolean clickFlag = false;
	private int clickCount = 0;

	private KeyBinding keyRecord, keyStopRecord, keyPlay, keyStop;
	private Path saveFile;

	@Override
	public void onInitializeClient() {
		Path dir = FabricLoader.getInstance().getConfigDir();
		saveFile = dir.resolve("routerec_route.txt");
		loadConfig(dir.resolve("routerec.properties"));
		loadRoute();

		keyRecord = reg("key.routerec.record", GLFW.GLFW_KEY_F8);
		keyStopRecord = reg("key.routerec.stoprecord", GLFW.GLFW_KEY_F9);
		keyPlay = reg("key.routerec.play", GLFW.GLFW_KEY_F6);
		keyStop = reg("key.routerec.stop", GLFW.GLFW_KEY_F7);

		UseBlockCallback.EVENT.register((p, w, h, hit) -> { markClick(w.isClient); return ActionResult.PASS; });
		UseItemCallback.EVENT.register((p, w, h) -> { markClick(w.isClient); return ActionResult.PASS; });
		UseEntityCallback.EVENT.register((p, w, h, e, hit) -> { markClick(w.isClient); return ActionResult.PASS; });

		ClientTickEvents.START_CLIENT_TICK.register(this::onStartTick);
		ClientTickEvents.END_CLIENT_TICK.register(this::onEndTick);
	}

	private void markClick(boolean client) {
		if (client && state == State.RECORDING) clickFlag = true;
	}

	private KeyBinding reg(String name, int key) {
		return KeyBindingHelper.registerKeyBinding(new KeyBinding(name, InputUtil.Type.KEYSYM, key, "category.routerec"));
	}

	// ---------- początek ticku: chodzenie do punktu i odtwarzanie ----------
	private void onStartTick(MinecraftClient mc) {
		ClientPlayerEntity p = mc.player;
		if (p == null) { state = State.IDLE; return; }

		switch (state) {
			case WALK_REC -> {
				if (walkStep(mc, p, recStartX, recStartZ)) {
					frames.clear();
					clickFlag = false;
					clickCount = 0;
					state = State.RECORDING;
					msg(p, "● NAGRYWANIE (F9 = koniec)");
				}
			}
			case WALK_PLAY -> {
				if (walkStep(mc, p, playStartX, playStartZ)) {
					playIndex = 0;
					state = State.PLAYING;
					msg(p, "▶ ODTWARZANIE (F7 = stop)");
				}
			}
			case PLAYING -> playStep(mc, p);
			default -> {}
		}
	}

	/** Zwraca true gdy gracz dotarł i się uspokoił. */
	private boolean walkStep(MinecraftClient mc, ClientPlayerEntity p, double tx, double tz) {
		GameOptions o = mc.options;

		if (settleTicks >= 0) { // czekamy aż wyhamuje
			if (--settleTicks < 0) return true;
			return false;
		}

		if (++walkTicks > WALK_TIMEOUT_TICKS) {
			stopAll(mc, "Nie mogę dojść do punktu startowego (przeszkoda?). Zatrzymano.");
			return false;
		}

		double dx = tx - p.getX(), dz = tz - p.getZ();
		double dist = Math.sqrt(dx * dx + dz * dz);

		if (dist < ARRIVE_DIST) {
			KeyBinding.updatePressedStates();
			releaseAll(o);
			settleTicks = SETTLE_TICKS;
			return false;
		}

		p.setYaw((float) Math.toDegrees(Math.atan2(-dx, dz)));
		p.setPitch(0f);
		o.forwardKey.setPressed(true);
		o.backKey.setPressed(false);
		o.leftKey.setPressed(false);
		o.rightKey.setPressed(false);
		o.sprintKey.setPressed(dist > 2.5);
		o.jumpKey.setPressed(p.horizontalCollision && p.isOnGround());
		return false;
	}

	private void playStep(MinecraftClient mc, ClientPlayerEntity p) {
		if (playIndex >= frames.size()) { stopAll(mc, "Odtwarzanie zakończone"); return; }

		Frame f = frames.get(playIndex++);
		GameOptions o = mc.options;
		int fl = f.flags();

		o.forwardKey.setPressed((fl & F_FORWARD) != 0);
		o.backKey.setPressed((fl & F_BACK) != 0);
		o.leftKey.setPressed((fl & F_LEFT) != 0);
		o.rightKey.setPressed((fl & F_RIGHT) != 0);
		o.jumpKey.setPressed((fl & F_JUMP) != 0);
		o.sneakKey.setPressed((fl & F_SNEAK) != 0);
		o.sprintKey.setPressed((fl & F_SPRINT) != 0);
		boolean useHeld = (fl & F_USE_HELD) != 0;
		o.useKey.setPressed(useHeld);
		o.attackKey.setPressed((fl & F_ATTACK_HELD) != 0);

		if ((fl & F_USE_CLICK) != 0 && !useHeld) {
			KeyBinding.onKeyPressed(KeyBindingHelper.getBoundKeyOf(o.useKey));
		}

		p.setYaw(f.yaw());
		p.setPitch(f.pitch());
		p.getInventory().selectedSlot = f.slot();
	}

	// ---------- koniec ticku: klawisze i nagrywanie ----------
	private void onEndTick(MinecraftClient mc) {
		ClientPlayerEntity p = mc.player;
		if (p == null) return;

		while (keyRecord.wasPressed()) {
			if (state == State.IDLE) {
				walkTicks = 0; settleTicks = -1;
				state = State.WALK_REC;
				msg(p, "Idę na punkt startowy nagrywania...");
			}
		}
		while (keyStopRecord.wasPressed()) {
			if (state == State.RECORDING) {
				state = State.IDLE;
				saveRoute();
				msg(p, "■ Zapisano trasę: " + frames.size() + " ticków, kliknięć PPM: " + clickCount);
			} else if (state == State.WALK_REC) {
				stopAll(mc, "Anulowano nagrywanie");
			}
		}
		while (keyPlay.wasPressed()) {
			if (state == State.IDLE) {
				if (frames.isEmpty()) { msg(p, "Brak nagranej trasy (najpierw F8)."); continue; }
				walkTicks = 0; settleTicks = -1;
				state = State.WALK_PLAY;
				msg(p, "Idę na punkt startowy odtwarzania...");
			}
		}
		while (keyStop.wasPressed()) {
			if (state == State.PLAYING || state == State.WALK_PLAY || state == State.WALK_REC) {
				stopAll(mc, "Zatrzymano (F6 = start od początku)");
			} else if (state == State.RECORDING) {
				msg(p, "Trwa nagrywanie - zakończ klawiszem F9");
			}
		}

		if (state == State.RECORDING) recordFrame(mc, p);
	}

	private void recordFrame(MinecraftClient mc, ClientPlayerEntity p) {
		GameOptions o = mc.options;
		int fl = 0;
		if (o.forwardKey.isPressed()) fl |= F_FORWARD;
		if (o.backKey.isPressed()) fl |= F_BACK;
		if (o.leftKey.isPressed()) fl |= F_LEFT;
		if (o.rightKey.isPressed()) fl |= F_RIGHT;
		if (o.jumpKey.isPressed()) fl |= F_JUMP;
		if (o.sneakKey.isPressed()) fl |= F_SNEAK;
		if (p.isSprinting() || o.sprintKey.isPressed()) fl |= F_SPRINT;
		if (o.useKey.isPressed()) fl |= F_USE_HELD;
		if (clickFlag) { fl |= F_USE_CLICK; clickCount++; }
		if (o.attackKey.isPressed()) fl |= F_ATTACK_HELD;
		clickFlag = false;
		frames.add(new Frame(p.getYaw(), p.getPitch(), fl, p.getInventory().selectedSlot));
	}

	// ---------- pomocnicze ----------
	private void stopAll(MinecraftClient mc, String message) {
		state = State.IDLE;
		settleTicks = -1;
		KeyBinding.updatePressedStates();
		if (mc.player != null) {
			releaseAll(mc.options);
			if (message != null) msg(mc.player, message);
		}
	}

	private void releaseAll(GameOptions o) {
		o.forwardKey.setPressed(false);
		o.backKey.setPressed(false);
		o.leftKey.setPressed(false);
		o.rightKey.setPressed(false);
		o.jumpKey.setPressed(false);
		o.sneakKey.setPressed(false);
		o.sprintKey.setPressed(false);
		o.useKey.setPressed(false);
		o.attackKey.setPressed(false);
		KeyBinding.updatePressedStates(); // oddaj stan prawdziwej klawiaturze
	}

	private void msg(ClientPlayerEntity p, String s) {
		p.sendMessage(Text.literal(s), true);
	}

	private void loadConfig(Path file) {
		Properties pr = new Properties();
		try {
			if (!Files.exists(file)) {
				String def = String.format(Locale.ROOT,
						"# Punkty startowe (Y jest ignorowane - gracz idzie po ziemi)%n"
								+ "record_start_x=%s%nrecord_start_z=%s%nplay_start_x=%s%nplay_start_z=%s%n",
						recStartX, recStartZ, playStartX, playStartZ);
				Files.writeString(file, def);
				return;
			}
			pr.load(Files.newBufferedReader(file));
			recStartX = Double.parseDouble(pr.getProperty("record_start_x", "" + recStartX));
			recStartZ = Double.parseDouble(pr.getProperty("record_start_z", "" + recStartZ));
			playStartX = Double.parseDouble(pr.getProperty("play_start_x", "" + playStartX));
			playStartZ = Double.parseDouble(pr.getProperty("play_start_z", "" + playStartZ));
		} catch (Exception ignored) {}
	}

	private void saveRoute() {
		try {
			List<String> lines = new ArrayList<>(frames.size());
			for (Frame f : frames) {
				lines.add(String.format(Locale.ROOT, "%.3f %.3f %d %d", f.yaw(), f.pitch(), f.flags(), f.slot()));
			}
			Files.write(saveFile, lines);
		} catch (IOException ignored) {}
	}

	private void loadRoute() {
		frames.clear();
		if (!Files.exists(saveFile)) return;
		try {
			for (String line : Files.readAllLines(saveFile)) {
				String[] s = line.trim().split(" ");
				if (s.length < 4) continue;
				frames.add(new Frame(Float.parseFloat(s[0]), Float.parseFloat(s[1]), Integer.parseInt(s[2]), Integer.parseInt(s[3])));
			}
		} catch (Exception e) {
			frames.clear();
		}
	}
}
