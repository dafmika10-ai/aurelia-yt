package dev.aurelia.music;

import dev.aurelia.music.audio.AudioManager;
import net.minecraft.client.Minecraft;

/** Asisten dalam game. API key hanya ada di service, tidak pernah di mod. */
public final class AiAssistant {
    public static final String HELP = "Kontrol: M membuka menu. /am play <judul>, pause, skip, stop, loop, "
            + "seek <detik>, vol <0-100>, hud, stream, ask <pertanyaan>.";

    private static String question = "";
    private static String answer = HELP;
    private static boolean pending;

    public static String question() { return question; }
    public static String answer() { return pending ? "Sedang berpikir..." : answer; }

    /** Dipanggil dari render/client thread. */
    public static void ask(String text, boolean toChat) {
        String q = text.strip();
        if (q.isEmpty() || pending) return;
        if (q.length() > 500) q = q.substring(0, 500);
        question = q;
        pending = true;
        AureliaClient.service.ask(q, context()).whenComplete((reply, error) -> Minecraft.getInstance().execute(() -> {
            pending = false;
            answer = error == null ? reply : "Asisten tidak tersedia (cek service).\n" + HELP;
            if (toChat) AureliaClient.notify(answer);
        }));
    }

    /** Tanpa nama akun atau data pribadi. */
    private static String context() {
        AudioManager.NowPlaying now = AureliaClient.audio.nowPlaying();
        String song = now == null ? "tidak ada" : now.track().title() + " - " + now.track().artist();
        return "Lagu: " + song + "; volume: " + AureliaClient.audio.volume()
                + "; stream mode: " + (StreamMode.active() ? "aktif" : "nonaktif");
    }
}
