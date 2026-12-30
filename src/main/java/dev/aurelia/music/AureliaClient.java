package dev.aurelia.music;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import dev.aurelia.music.audio.AudioManager;
import dev.aurelia.music.audio.MusicService;
import dev.aurelia.music.command.RequestHandler;
import dev.aurelia.music.gui.AureliaScreen;
import dev.aurelia.music.gui.DynamicIslandHud;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;
import org.lwjgl.glfw.GLFW;
import net.minecraft.network.chat.Component;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.literal;

public final class AureliaClient implements ClientModInitializer {
    public static AudioManager audio;
    public static MusicService service;
    public static RequestHandler requests;
    public static LikedSongs liked;
    public static Config config;

    @Override
    public void onInitializeClient() {
        config = Config.load(FabricLoader.getInstance().getConfigDir().resolve("aurelia/config.properties"));
        service = new MusicService(config.url, config.token);
        audio = new AudioManager(service, () -> config.openSink(), AureliaClient::notify);
        requests = new RequestHandler(service, audio, AureliaClient::notify);
        liked = new LikedSongs(FabricLoader.getInstance().getConfigDir().resolve("aurelia/liked.json"));

        KeyMapping open = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.aurelia.open",
                InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_M,
                KeyMapping.Category.register(Identifier.fromNamespaceAndPath("aurelia-music", "main"))));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (open.consumeClick()) client.setScreen(new AureliaScreen());
        });

        DynamicIslandHud.register();
        StreamMode.load(FabricLoader.getInstance().getConfigDir().resolve("aurelia/stream_mode"));
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> audio.stop());

        // Perintah /am
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) -> dispatcher.register(literal("am")
                .then(literal("play").then(argument("query", StringArgumentType.greedyString()).executes(c -> {
                    requests.request("local", StringArgumentType.getString(c, "query"));
                    return 1;
                })))
                .then(literal("hud").executes(c -> { config.hud = !config.hud; config.save(); return 1; }))
                .then(literal("ui").then(argument("persen", IntegerArgumentType.integer(50, 100)).executes(c -> {
                    config.uiScale = IntegerArgumentType.getInteger(c, "persen");
                    config.save();
                    return 1;
                })))
                .then(literal("hudscale").then(argument("persen", IntegerArgumentType.integer(40, 200)).executes(c -> {
                    config.hudScale = IntegerArgumentType.getInteger(c, "persen");
                    config.save();
                    return 1;
                })))
                .then(literal("hudpos").then(argument("x", IntegerArgumentType.integer(-600, 600))
                        .then(argument("y", IntegerArgumentType.integer(0, 400)).executes(c -> {
                            config.hudX = IntegerArgumentType.getInteger(c, "x");
                            config.hudY = IntegerArgumentType.getInteger(c, "y");
                            config.save();
                            return 1;
                        }))))
                .then(literal("server").then(argument("url", StringArgumentType.greedyString()).executes(c -> {
                    if (service.setUrl(StringArgumentType.getString(c, "url"))) {
                        config.url = service.url();
                        config.save();
                        status();
                    } else notify("URL tidak valid. Contoh: http://192.168.1.5:8765");
                    return 1;
                })))
                .then(literal("token").then(argument("token", StringArgumentType.greedyString()).executes(c -> {
                    String value = StringArgumentType.getString(c, "token").strip();
                    if (service.setToken(value)) {
                        config.token = value;
                        config.save();
                        status();
                    } else notify("Token tidak valid");
                    return 1;
                })))
                .then(literal("reload").executes(c -> {
                    config = Config.load(FabricLoader.getInstance().getConfigDir().resolve("aurelia/config.properties"));
                    service.setUrl(config.url);
                    service.setToken(config.token);
                    status();
                    return 1;
                }))
                .then(literal("status").executes(c -> { status(); return 1; }))
                .then(literal("stream").executes(c -> { StreamMode.toggle(); return 1; }))
                .then(literal("ask").then(argument("tanya", StringArgumentType.greedyString()).executes(c -> {
                    AiAssistant.ask(StringArgumentType.getString(c, "tanya"), true);
                    return 1;
                })))
                .then(literal("pause").executes(c -> { audio.togglePause(); return 1; }))
                .then(literal("skip").executes(c -> { audio.skip(); return 1; }))
                .then(literal("stop").executes(c -> { audio.stop(); return 1; }))
                .then(literal("loop").executes(c -> { notify("Loop: " + audio.cycleLoop()); return 1; }))
                .then(literal("seek").then(argument("detik", IntegerArgumentType.integer(-600, 600)).executes(c -> {
                    audio.seek(IntegerArgumentType.getInteger(c, "detik"));
                    return 1;
                })))
                .then(literal("vol").then(argument("persen", IntegerArgumentType.integer(0, 100)).executes(c -> {
                    audio.setVolume(IntegerArgumentType.getInteger(c, "persen"));
                    return 1;
                })))));
    }

    private static void status() {
        service.health().whenComplete((text, error) ->
                notify(error == null ? text : MusicService.reason(error)));
    }

    public static void notify(String message) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            if (StreamMode.active()) return; // chat ikut terekam saat live
            if (mc.player != null) mc.player.displayClientMessage(Component.literal("[AURELIA] " + message), false);
        });
    }
}
