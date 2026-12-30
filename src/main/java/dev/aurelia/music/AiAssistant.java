package dev.aurelia.music;

import dev.aurelia.music.audio.AudioManager;
import dev.aurelia.music.audio.MusicService;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Luxy: kontrol musik & panduan dasar berjalan lokal; pertanyaan lain ke AI di service. */
public final class AiAssistant {
    public record Msg(boolean user, String text) {}

    private static final List<Msg> history = new ArrayList<>();
    private static boolean pending;

    private static final Pattern PLAY = Pattern.compile("(?i)^(?:putar(?:kan)?|play|mainkan|cari lagu)\\s+(?:lagu\\s+)?(.+)$");
    private static final Pattern QUEUE = Pattern.compile("(?i)^(?:antre|antrikan|tambah(?:kan)?)\\s+(?:lagu\\s+)?(.+)$");
    private static final Pattern VOLUME = Pattern.compile("(?i)^volume\\s+(\\d{1,3})\\s*%?$");

    private static final String[][] STRUCTURES = {
            {"stronghold", "minecraft:stronghold", "Lempar Eye of Ender dan ikuti arahnya; gali saat mata turun ke tanah."},
            {"village|desa", "#minecraft:village", "Jelajahi plains, desert, savanna, taiga, atau snowy plains."},
            {"bastion", "minecraft:bastion_remnant", "Ada di Nether, selain basalt deltas. Pakai minimal satu armor emas."},
            {"end city", "minecraft:end_city", "Kalahkan Ender Dragon, lewati gateway, jelajahi pulau luar End."},
            {"fortress|benteng nether", "minecraft:fortress", "Di Nether, coba susuri sumbu Z; cari jembatan nether brick."},
            {"ancient city|kota kuno", "minecraft:ancient_city", "Di deep dark sekitar Y=-52; bergerak pelan agar Warden tidak muncul."},
            {"monument|monumen", "minecraft:monument", "Di deep ocean; bisa pakai peta penjelajah dari cartographer."},
            {"mansion", "minecraft:mansion", "Di dark forest, biasanya jauh; beli peta dari cartographer."},
            {"trial chamber", "minecraft:trial_chambers", "Di bawah tanah; cartographer menjual petanya."},
    };

    public static List<Msg> history() { return history; }
    public static boolean pending() { return pending; }

    public static void clear() {
        history.clear();
    }

    /** Dipanggil di client thread. toChat: balasan juga ke chat (diblokir saat Stream Mode). */
    public static void ask(String text, boolean toChat) {
        if (text == null) return;
        String q = text.strip().replaceFirst("(?i)^luxy[,:]?\\s+", "");
        if (q.isEmpty() || pending) return;
        if (q.length() > 500) q = q.substring(0, 500);

        String recent = recent();
        add(true, q);
        if (music(q, toChat)) return;
        String local = gameplay(q.toLowerCase(Locale.ROOT));
        if (local != null) {
            reply(local, toChat);
            return;
        }

        pending = true;
        try {
            AureliaClient.service.ask(q, context() + recent).whenComplete((answer, error) ->
                    Minecraft.getInstance().execute(() -> {
                        pending = false;
                        if (error == null && answer != null && !answer.isBlank()) {
                            reply(answer, toChat);
                        } else {
                            String reason = error != null ? MusicService.reason(error) : "respons kosong";
                            reply("Luxy belum bisa terhubung ke layanan AI (" + reason
                                    + "). Kontrol musik dan panduan struktur tetap bisa dipakai.", toChat);
                        }
                    }));
        } catch (Throwable t) {
            pending = false;
            reply("Luxy mengalami gangguan saat mengirim permintaan (" + MusicService.reason(t)
                    + "). Coba lagi atau gunakan perintah musik/struktur.", toChat);
        }
    }

    private static void add(boolean user, String text) {
        history.add(new Msg(user, text));
        while (history.size() > 40) history.remove(0);
    }

    private static void reply(String text, boolean toChat) {
        add(false, text);
        if (toChat) AureliaClient.notify("Luxy: " + text);
    }

    private static boolean music(String q, boolean toChat) {
        AudioManager audio = AureliaClient.audio;
        String s = q.toLowerCase(Locale.ROOT).replaceAll("[.!]+$", "").replaceAll(" (lagu|musik)(nya)?$", "");
        Matcher m;
        if ((m = VOLUME.matcher(s)).matches()) audio.setVolume(Integer.parseInt(m.group(1)));
        else if (s.equals("volume naik") || s.equals("keraskan")) audio.setVolume(audio.volume() + 10);
        else if (s.equals("volume turun") || s.equals("kecilkan")) audio.setVolume(audio.volume() - 10);
        if (s.startsWith("volume") || s.equals("keraskan") || s.equals("kecilkan")) {
            reply("Volume " + audio.volume() + "%.", toChat);
        } else if (s.equals("pause") || s.equals("jeda")) {
            if (!audio.paused()) audio.togglePause();
            reply("Dijeda.", toChat);
        } else if (s.equals("play") || s.equals("lanjut") || s.equals("lanjutkan") || s.equals("resume")) {
            if (audio.paused()) audio.togglePause();
            reply("Lanjut.", toChat);
        } else if (s.equals("skip") || s.equals("next") || s.equals("lewati")) {
            audio.skip();
            reply("Lagu dilewati.", toChat);
        } else if (s.equals("previous") || s.equals("sebelumnya")) {
            audio.previous();
            reply("Kembali.", toChat);
        } else if (s.equals("stop")) {
            audio.stop();
            reply("Musik dihentikan.", toChat);
        } else if (s.equals("loop")) {
            reply("Loop: " + audio.cycleLoop(), toChat);
        } else if (s.equals("shuffle") || s.equals("acak")) {
            audio.toggleShuffle();
            reply("Shuffle " + (audio.shuffle() ? "aktif." : "mati."), toChat);
        } else if ((m = PLAY.matcher(q)).matches()) {
            find(m.group(1), true, toChat);
        } else if ((m = QUEUE.matcher(q)).matches()) {
            find(m.group(1), false, toChat);
        } else {
            return false;
        }
        return true;
    }

    private static void find(String query, boolean now, boolean toChat) {
        pending = true;
        AureliaClient.service.search(query, 1).whenComplete((tracks, error) -> Minecraft.getInstance().execute(() -> {
            pending = false;
            if (error != null || tracks.isEmpty()) {
                reply(error != null ? MusicService.reason(error) : "Lagunya tidak ketemu.", toChat);
                return;
            }
            var track = tracks.get(0).requestedBy("Luxy");
            if (now) AureliaClient.audio.playNow(track);
            else AureliaClient.audio.enqueue(track);
            reply((now ? "Memutar " : "Masuk antrean: ") + track.title() + " - " + track.artist(), toChat);
        }));
    }

    private static String gameplay(String q) {
        Minecraft mc = Minecraft.getInstance();
        if (q.contains("koordinat") || q.contains("posisi saya") || q.contains("posisiku")) {
            if (StreamMode.active()) return "Koordinat disembunyikan saat Stream Mode aktif.";
            if (mc.player == null || mc.level == null) return "Masuk ke dunia dulu.";
            BlockPos p = mc.player.blockPosition();
            String out = "Posisimu X " + p.getX() + ", Y " + p.getY() + ", Z " + p.getZ() + ".";
            if (mc.level.dimension() == Level.NETHER) out += " Di Overworld sekitar X " + p.getX() * 8 + ", Z " + p.getZ() * 8 + ".";
            else if (mc.level.dimension() == Level.OVERWORLD) out += " Di Nether sekitar X " + p.getX() / 8 + ", Z " + p.getZ() / 8 + ".";
            return out;
        }
        if (!q.matches("(?s).*(cari|mana|find|locate|where|cara).*")) return null;
        for (String[] s : STRUCTURES) {
            if (q.matches("(?s).*(" + s[0] + ").*")) {
                return s[2] + " Jika cheat/OP aktif: /locate structure " + s[1];
            }
        }
        return null;
    }

    /** Tanpa nama akun dan tanpa koordinat. */
    private static String context() {
        Minecraft mc = Minecraft.getInstance();
        AudioManager.NowPlaying now = AureliaClient.audio.nowPlaying();
        String song = now == null ? "tidak ada" : now.track().title() + " - " + now.track().artist();
        String world = mc.level == null ? "di menu" : mc.level.dimension() == Level.NETHER ? "Nether"
                : mc.level.dimension() == Level.END ? "End" : "Overworld";
        return "Lagu: " + song + "; dunia: " + world
                + "; " + (mc.hasSingleplayerServer() ? "singleplayer" : "multiplayer");
    }

    private static String recent() {
        StringBuilder out = new StringBuilder();
        for (int i = Math.max(0, history.size() - 6); i < history.size(); i++) {
            Msg m = history.get(i);
            out.append('\n').append(m.user() ? "Pemain: " : "Luxy: ")
                    .append(m.text(), 0, Math.min(300, m.text().length()));
        }
        return out.isEmpty() ? "" : "\nObrolan sebelumnya:" + out;
    }
}
