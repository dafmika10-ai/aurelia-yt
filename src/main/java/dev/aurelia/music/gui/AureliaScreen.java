package dev.aurelia.music.gui;

import dev.aurelia.music.AiAssistant;
import dev.aurelia.music.AureliaClient;
import dev.aurelia.music.Config;
import dev.aurelia.music.audio.MusicService;
import dev.aurelia.music.StreamMode;
import dev.aurelia.music.audio.AudioManager;
import dev.aurelia.music.audio.Track;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/** Digambar pada kanvas virtual 960x550 lalu diskalakan ke layar. */
public final class AureliaScreen extends Screen {
    private enum Tab { HOME, SEARCH, LIBRARY, LIKED, AI, SETTINGS }

    private record Hit(int x, int y, int w, int h, Runnable action) {
        boolean has(double mx, double my) { return mx >= x && my >= y && mx < x + w && my < y + h; }
    }

    private static final int W = 960, H = 550, ROWS = 8;
    private static final int WHITE = 0xFFF6F7FA, MUTED = 0xB3E4E6F0, GREEN = 0xFF2EDB7C, INK = 0xFF11131F;
    private static final int[] DEFAULT_PALETTE = defaultPalette();

    private static Tab tab = Tab.HOME;
    private final List<Hit> hits = new ArrayList<>();
    private float scale;
    private int ox, oy, scroll, lastVolume = 60;
    private EditBox search, prompt, urlBox, tokenBox;
    private String urlDraft = AureliaClient.config.url, tokenDraft = AureliaClient.config.token;
    private String draft = "", connection = "Belum dites";
    private int chatScroll, seen;
    private String query = "", sentQuery = "", searchStatus = "Ketik judul atau tempel link";
    private long typedAt;
    private int sequence;
    private List<Track> results = List.of();
    private int dragging; // 0 tidak, 1 progress, 2 volume
    private double seekPreview;

    public AureliaScreen() {
        super(Component.literal("AURELIA Music"));
    }

    @Override
    protected void init() {
        scale = Math.min(width / (float) W, height / (float) H) * 0.96f * AureliaClient.config.uiScale / 100f;
        ox = (int) ((width - W * scale) / 2);
        oy = (int) ((height - H * scale) / 2);
        Draw.reset(scale * (float) minecraft.getWindow().getGuiScale());
        // Tidak digambar vanilla (font piksel); teksnya digambar sendiri dengan Inter.
        search = new EditBox(font, 0, 0, 10, 10, Component.literal("Cari lagu"));
        search.setMaxLength(500);
        search.setValue(query);
        search.setResponder(value -> {
            query = value;
            typedAt = System.currentTimeMillis();
        });
        addWidget(search);
        prompt = new EditBox(font, 0, 0, 10, 10, Component.literal("Tanya asisten"));
        prompt.setMaxLength(500);
        prompt.setValue(draft);
        prompt.setResponder(value -> draft = value);
        addWidget(prompt);
        urlBox = input(urlDraft, value -> urlDraft = value);
        tokenBox = input(tokenDraft, value -> tokenDraft = value);
        focusInput();
        testConnection();
    }

    private EditBox input(String value, java.util.function.Consumer<String> responder) {
        EditBox box = new EditBox(font, 0, 0, 10, 10, Component.literal("Input"));
        box.setMaxLength(500);
        box.setValue(value);
        box.setResponder(responder);
        addWidget(box); // input saja; tampilannya digambar oleh field()
        return box;
    }

    /** Input yang menerima ketikan walau belum diketuk. */
    private EditBox activeInput() {
        if (tab == Tab.SEARCH) return search;
        if (tab == Tab.AI) return prompt;
        if (tab == Tab.SETTINGS) return getFocused() == tokenBox ? tokenBox : urlBox;
        return null;
    }

    private void field(GuiGraphics g, EditBox box, int x, int y, int w, int h, String placeholder, boolean masked) {
        // hitbox widget disamakan dengan gambar (untuk sentuhan/IME)
        box.setX((int) (ox + x * scale));
        box.setY((int) (oy + y * scale));
        box.setWidth((int) (w * scale));
        box.setHeight((int) (h * scale));
        boolean focused = getFocused() == box;
        if (focused) Draw.round(g, x - 2, y - 2, w + 4, h + 4, (h + 4) / 2, GREEN, GREEN);
        Draw.glass(g, x, y, w, h, h / 2, 0xF0141828, 0xF0101320, 110, 25);
        String value = box.getValue();
        String shown = masked ? "•".repeat(Math.min(value.length(), 40)) : value;
        while (Draw.width(font, shown, Draw.BODY) > w - 44) shown = shown.substring(1);
        int base = y + h / 2 + 5;
        if (value.isEmpty()) {
            Draw.text(g, font, Draw.fit(font, placeholder, Draw.BODY, w - 44), x + 22, base, Draw.BODY, MUTED);
        } else Draw.text(g, font, shown, x + 20, base, Draw.BODY, WHITE);
        if (focused && System.currentTimeMillis() / 500 % 2 == 0) {
            int at = x + 21 + (value.isEmpty() ? 0 : Draw.width(font, shown, Draw.BODY));
            Draw.round(g, at, y + h / 2 - 9, 2, 18, 1, GREEN, GREEN);
        }
        button(x, y, w, h, () -> setFocused(box));
    }

    private void pill(GuiGraphics g, int x, int y, int w, int h, String label, Runnable action) {
        Draw.glass(g, x, y, w, h, h / 2, 0x50FFFFFF, 0x28FFFFFF, 130, 30);
        Draw.centered(g, font, label, x + w / 2, y + h / 2 + 5, Draw.SMALL, WHITE);
        button(x, y, w, h, action);
    }

    private void paste(EditBox box) {
        setFocused(box);
        box.insertText(minecraft.keyboardHandler.getClipboard().replaceAll("[\\r\\n]", " ").strip());
    }

    private void saveServer() {
        Config c = AureliaClient.config;
        if (!AureliaClient.service.setUrl(urlDraft)) {
            connection = "URL tidak valid. Contoh: http://192.168.1.5:8765";
        } else if (!AureliaClient.service.setToken(tokenDraft.strip())) {
            connection = "Token tidak valid";
        } else {
            c.url = AureliaClient.service.url();
            c.token = tokenDraft.strip();
            c.save();
            urlBox.setValue(c.url);
            testConnection();
        }
    }

    @Override
    public boolean charTyped(CharacterEvent event) {
        EditBox box = activeInput();
        if (box != null && getFocused() != box) setFocused(box);
        return super.charTyped(event);
    }

    private void focusInput() {
        setFocused(tab == Tab.SEARCH ? search : tab == Tab.AI ? prompt : null);
    }

    @Override
    public void removed() {
        Draw.clear();
    }

    private static int[] defaultPalette() {
        int[] base = {0xFF17304A, 0xFF2A2350, 0xFF4A2A55, 0xFF23306A, 0xFF101A30};
        int[] p = new int[25];
        for (int i = 0; i < 25; i++) p[i] = base[(i + i / 5) % base.length];
        return p;
    }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    public void tick() {
        String q = query.strip();
        if (q.length() < 2 || q.equals(sentQuery) || System.currentTimeMillis() - typedAt < 500) return;
        sentQuery = q;
        searchStatus = "Mencari...";
        int mine = ++sequence;
        AureliaClient.service.search(q, ROWS).whenComplete((found, error) -> minecraft.execute(() -> {
            if (mine != sequence) return;
            results = error == null ? found : List.of();
            searchStatus = error == null ? "Klik lagu untuk memutar, + untuk antrean"
                    : MusicService.reason(error) + " (Enter untuk coba lagi)";
            scroll = 0;
        }));
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float delta) {
        AudioManager.NowPlaying now = AureliaClient.audio.nowPlaying();
        Covers.Art art = now == null ? null : Covers.get(now.track().id());
        int[] palette = art == null ? DEFAULT_PALETTE : art.palette();
        String key = art == null ? "default" : now.track().id();
        Draw.backdrop(g, key, palette, 0, 0, width, height);
        double time = System.currentTimeMillis() / 4000.0;
        int r = Math.max(width, height) / 2;
        Draw.glow(g, (int) (width * (0.25 + 0.08 * Math.sin(time))), height / 3, r, palette[6] & 0x70FFFFFF);
        Draw.glow(g, (int) (width * (0.8 + 0.06 * Math.cos(time * 0.7))), height * 2 / 3, r, palette[18] & 0x70FFFFFF);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        hits.clear();
        g.pose().pushMatrix();
        g.pose().translate((float) ox, (float) oy);
        g.pose().scale(scale, scale);
        sidebar(g);
        topBar(g);
        switch (tab) {
            case HOME -> player(g);
            case SEARCH -> searchTab(g);
            case AI -> aiTab(g);
            case SETTINGS -> settingsTab(g);
            case LIBRARY -> library(g);
            case LIKED -> {
                Draw.text(g, font, "Liked Songs", 150, 112, Draw.TITLE, WHITE);
                list(g, AureliaClient.liked.all(), 140);
            }
        }
        g.pose().popMatrix();
        super.render(g, mouseX, mouseY, delta);
    }

    private void searchTab(GuiGraphics g) {
        field(g, search, 150, 88, 690, 44, "Cari judul, artis, atau tempel link", StreamMode.active());
        pill(g, 852, 92, 84, 36, "Tempel", () -> paste(search));
        String status = query.strip().length() < 2 ? connection : searchStatus;
        Draw.text(g, font, Draw.fit(font, status, Draw.SMALL, 780), 154, 154, Draw.SMALL, MUTED);
        list(g, results, 166);
    }

    private void aiTab(GuiGraphics g) {
        Draw.text(g, font, "Luxy", 150, 112, Draw.TITLE, WHITE);
        Draw.glass(g, 280, 90, 110, 30, 15, 0x30FFFFFF, 0x14FFFFFF, 120, 30);
        Draw.centered(g, font, "Hapus chat", 335, 110, Draw.SMALL, MUTED);
        button(280, 90, 110, 30, AiAssistant::clear);
        Draw.glass(g, 150, 188, 786, 344, 26, 0x6A202540, 0x8A0E101C, 130, 24);

        List<String> lines = new ArrayList<>();
        List<Integer> colors = new ArrayList<>();
        List<AiAssistant.Msg> history = AiAssistant.history();
        if (history.isEmpty()) {
            for (String line : wrap("Hai, aku Luxy. Coba: putar <judul>, pause, skip, volume 40, "
                    + "koordinat, cara mencari stronghold, atau tanya apa saja soal gameplay.", 710)) {
                lines.add(line);
                colors.add(WHITE);
            }
        }
        for (AiAssistant.Msg m : history) {
            String text = m.user() && StreamMode.active() ? "(pesan disembunyikan)" : m.text();
            for (String line : wrap((m.user() ? "Kamu: " : "Luxy: ") + text, 710)) {
                lines.add(line);
                colors.add(m.user() ? GREEN : WHITE);
            }
        }
        if (AiAssistant.pending()) {
            lines.add("Luxy sedang mengetik...");
            colors.add(MUTED);
        }
        if (lines.size() != seen) {
            seen = lines.size();
            chatScroll = 0; // pesan baru: lompat ke bawah
        }
        int visible = 14;
        chatScroll = Math.max(0, Math.min(chatScroll, lines.size() - visible));
        int start = Math.max(0, lines.size() - visible - chatScroll);
        for (int i = start; i < Math.min(lines.size(), start + visible); i++) {
            Draw.text(g, font, lines.get(i), 170, 218 + (i - start) * 23, Draw.BODY, colors.get(i));
        }
        stepper(g, 898, 198, "▲", () -> chatScroll += 4);
        stepper(g, 898, 492, "▼", () -> chatScroll -= 4);

        field(g, prompt, 150, 130, 624, 46, "Tulis pesan untuk Luxy", StreamMode.active());
        pill(g, 784, 135, 84, 36, "Tempel", () -> paste(prompt));
        Draw.circle(g, 906, 153, 23, GREEN);
        Draw.icon(g, "play", 909, 153, 22, INK);
        button(883, 130, 46, 46, this::send);
    }

    private void stepper(GuiGraphics g, int x, int y, String label, Runnable action) {
        Draw.glass(g, x, y, 32, 30, 10, 0x40FFFFFF, 0x1AFFFFFF, 110, 25);
        Draw.centered(g, font, label, x + 16, y + 20, Draw.BODY, WHITE);
        button(x, y, 32, 30, action);
    }

    private void row(GuiGraphics g, int y, String label, String value, Runnable minus, Runnable plus) {
        Draw.glass(g, 150, y, 786, 40, 14, 0x4A1C2036, 0x60121522, 70, 12);
        Draw.text(g, font, label, 170, y + 25, Draw.BODY, WHITE);
        Draw.centered(g, font, value, 820, y + 25, Draw.BODY, GREEN);
        if (minus != null) stepper(g, 734, y + 5, "-", minus);
        stepper(g, 876, y + 5, "+", plus);
    }

    private void change(Runnable edit) {
        edit.run();
        AureliaClient.config.save();
    }

    private void resizeUi(int delta) {
        change(() -> AureliaClient.config.uiScale += delta);
        rebuildWidgets();
    }

    private void testConnection() {
        connection = "Menghubungi...";
        AureliaClient.service.health().whenComplete((text, error) -> minecraft.execute(() ->
                connection = error == null ? text : MusicService.reason(error)));
    }

    private void settingsTab(GuiGraphics g) {
        Config c = AureliaClient.config;
        boolean live = StreamMode.active();
        Draw.text(g, font, "Setelan", 150, 112, Draw.TITLE, WHITE);
        // koneksi di atas: tidak tertutup keyboard layar
        field(g, urlBox, 150, 128, 596, 40, "URL service, mis. http://192.168.1.5:8765", live);
        pill(g, 756, 130, 84, 36, "Tempel", () -> paste(urlBox));
        pill(g, 848, 130, 88, 36, "Simpan", this::saveServer);
        field(g, tokenBox, 150, 176, 596, 40, "Token (kosong jika service di HP ini)", true);
        pill(g, 756, 178, 84, 36, "Tempel", () -> paste(tokenBox));
        pill(g, 848, 178, 88, 36, "Tes", this::testConnection);
        Draw.text(g, font, Draw.fit(font, connection, Draw.SMALL, 780), 154, 238, Draw.SMALL,
                connection.startsWith("Tersambung") ? GREEN : MUTED);
        Draw.text(g, font, "YouTube Music butuh aurelia_service.py yang sedang berjalan (di HP, PC, atau VPS).",
                154, 258, Draw.SMALL, MUTED);
        row(g, 272, "Ukuran menu", c.uiScale + "%", () -> resizeUi(-5), () -> resizeUi(5));
        row(g, 316, "Ukuran HUD", c.hudScale + "%", () -> change(() -> c.hudScale -= 10), () -> change(() -> c.hudScale += 10));
        row(g, 360, "Posisi HUD kiri / kanan", "" + c.hudX, () -> change(() -> c.hudX -= 10), () -> change(() -> c.hudX += 10));
        row(g, 404, "Posisi HUD atas / bawah", "" + c.hudY, () -> change(() -> c.hudY -= 4), () -> change(() -> c.hudY += 4));
        row(g, 448, "Tampilkan HUD", c.hud ? "Ya" : "Tidak", null, () -> change(() -> c.hud = !c.hud));
        row(g, 492, "Output audio (lagu berikutnya)", c.audio, null, c::cycleAudio);
    }

    private void send() {
        if (draft.isBlank()) return;
        if (AiAssistant.pending()) return;
        AiAssistant.ask(draft, false);
        prompt.setValue("");
    }

    private List<String> wrap(String text, int max) {
        List<String> lines = new ArrayList<>();
        for (String paragraph : text.split("\n")) {
            String line = "";
            for (String word : paragraph.split(" ")) {
                String next = line.isEmpty() ? word : line + " " + word;
                if (!line.isEmpty() && Draw.width(font, next, Draw.BODY) > max) {
                    lines.add(line);
                    line = word;
                } else line = next;
            }
            lines.add(Draw.fit(font, line, Draw.BODY, max));
        }
        return lines;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (tab == Tab.SEARCH && (event.key() == 257 || event.key() == 335)) {
            sentQuery = "";
            typedAt = 0;
            return true;
        }
        if (tab == Tab.SETTINGS && (event.key() == 257 || event.key() == 335)) {
            saveServer();
            return true;
        }
        if (activeInput() != null && getFocused() != activeInput() && event.key() == 259) setFocused(activeInput());
        if (tab == Tab.AI && (event.key() == 257 || event.key() == 335)) { // Enter
            send();
            return true;
        }
        return super.keyPressed(event);
    }

    private void sidebar(GuiGraphics g) {
        Draw.glass(g, 4, 8, 118, 534, 26, 0x5A0C1018, 0x70080A10, 70, 12);
        Draw.circle(g, 63, 50, 19, GREEN);
        Draw.centered(g, font, "A", 63, 56, Draw.ARTIST, INK);
        nav(g, Tab.HOME, "Home", "home", 92);
        nav(g, Tab.SEARCH, "Search", "search", 162);
        nav(g, Tab.LIBRARY, "Your Library", "library", 232);
        nav(g, Tab.LIKED, "Liked Songs", "heart", 302);
        nav(g, Tab.AI, "Luxy AI", "spark", 372);
        Draw.round(g, 32, 442, 62, 1, 0, 0x44FFFFFF, 0x44FFFFFF);
        String name = StreamMode.active() ? "Streamer" : minecraft.getUser().getName();
        Draw.glass(g, 43, 448, 40, 40, 22, 0xFF5A4C86, 0xFF2D2747, 120, 30);
        Draw.centered(g, font, name.substring(0, 1).toUpperCase(), 63, 474, Draw.ARTIST, WHITE);
        Draw.centered(g, font, Draw.fit(font, name, Draw.SMALL, 102), 63, 506, Draw.SMALL, WHITE);
        Draw.centered(g, font, "@daffa__", 63, 524, Draw.SMALL, MUTED);
    }

    private void nav(GuiGraphics g, Tab target, String label, String icon, int y) {
        boolean active = tab == target;
        if (active) {
            Draw.glass(g, 13, y, 100, 62, 18, 0x40FFFFFF, 0x1EFFFFFF, 90, 15);
            Draw.round(g, 13, y + 18, 3, 26, 2, GREEN, GREEN);
        }
        Draw.icon(g, icon, 63, y + 23, 26, active ? GREEN : WHITE);
        Draw.centered(g, font, label, 63, y + 52, Draw.SMALL, active ? GREEN : MUTED);
        hits.add(new Hit(13, y, 100, 62, () -> {
            tab = target;
            scroll = 0;
            focusInput();
        }));
    }

    private void topBar(GuiGraphics g) {
        boolean live = StreamMode.active();
        Draw.glass(g, 594, 28, 148, 34, 17, live ? 0x66FF4D6A : 0x30FFFFFF, live ? 0x40FF4D6A : 0x14FFFFFF, 140, 40);
        Draw.centered(g, font, live ? "Stream Mode: ON" : "Stream Mode: OFF", 668, 50, Draw.SMALL, WHITE);
        button(594, 28, 148, 34, StreamMode::toggle);
        Draw.glass(g, 754, 28, 112, 34, 17, 0x30FFFFFF, 0x14FFFFFF, 140, 40);
        Draw.centered(g, font, "@daffa__", 810, 50, Draw.BODY, WHITE);
        Draw.icon(g, "bell", 896, 45, 22, WHITE);
        button(880, 28, 32, 34, () -> tab = Tab.LIBRARY);
        Draw.icon(g, "gear", 932, 45, 24, tab == Tab.SETTINGS ? GREEN : WHITE);
        button(916, 28, 32, 34, () -> {
            tab = Tab.SETTINGS;
            focusInput();
            testConnection();
        });
    }

    private void button(int x, int y, int w, int h, Runnable action) {
        hits.add(new Hit(x, y, w, h, action));
    }

    private void player(GuiGraphics g) {
        AudioManager audio = AureliaClient.audio;
        AudioManager.NowPlaying now = audio.nowPlaying();
        Track track = now == null ? null : now.track();

        Draw.glow(g, 538, 300, 440, 0x66000000);
        Draw.glass(g, 138, 90, 808, 404, 34, 0x6A202540, 0x8A0E101C, 150, 24);
        Covers.Art art = track == null ? null : Covers.get(track.id());
        if (art == null) {
            Draw.glass(g, 144, 96, 320, 392, 29, 0xFF2C3558, 0xFF151829, 100, 20);
            Draw.circle(g, 304, 292, 72, 0xC010131F);
            Draw.circle(g, 304, 292, 26, 0xFF7656C9);
            Draw.circle(g, 304, 292, 6, 0xFF10131F);
        } else {
            Draw.art(g, track.id(), art.pixels(), art.size(), 144, 96, 320, 392, 29);
            Draw.glass(g, 144, 96, 320, 392, 29, 0x00000000, 0x30000000, 110, 20);
        }

        float level = audio.level();
        for (int i = 0; i < 4; i++) {
            int bar = 5 + (int) (level * (8 + (i * 7) % 11));
            Draw.round(g, 500 + i * 7, 145 - bar, 4, bar, 2, GREEN, GREEN);
        }
        Draw.spaced(g, font, track == null ? "TIDAK ADA LAGU" : now.paused() ? "DIJEDA" : "SEDANG DIPUTAR",
                536, 144, Draw.SMALL, MUTED, 1.4f);
        Draw.text(g, font, Draw.fit(font, track == null ? "AURELIA Music" : track.title(), Draw.TITLE, 306),
                500, 186, Draw.TITLE, WHITE);
        String artist = Draw.fit(font, track == null ? "Cari lagu di tab Search" : track.artist(), Draw.ARTIST, 280);
        Draw.text(g, font, artist, 500, 218, Draw.ARTIST, MUTED);
        if (track != null) {
            Draw.icon(g, "check", 516 + Draw.width(font, artist, Draw.ARTIST), 212, 18, GREEN);
            boolean liked = AureliaClient.liked.contains(track);
            Draw.glass(g, 830, 162, 42, 42, 21, 0x38FFFFFF, 0x18FFFFFF, 110, 20);
            Draw.icon(g, liked ? "heart_fill" : "heart", 851, 184, 22, liked ? GREEN : WHITE);
            button(830, 162, 42, 42, () -> AureliaClient.liked.toggle(track));
        }
        Draw.glass(g, 882, 162, 42, 42, 21, 0x28FFFFFF, 0x10FFFFFF, 90, 18);
        Draw.icon(g, "more", 903, 183, 20, WHITE);
        button(882, 162, 42, 42, () -> tab = Tab.LIBRARY);

        int duration = track == null ? 0 : track.durationSec();
        double position = dragging == 1 ? seekPreview : now == null ? 0 : now.position();
        double progress = duration > 0 ? Math.min(1, position / duration) : 0;
        slider(g, 500, 252, 424, progress, GREEN);
        Draw.text(g, font, time(position), 500, 282, Draw.SMALL, WHITE);
        String total = time(duration);
        Draw.text(g, font, total, 924 - Draw.width(font, total, Draw.SMALL), 282, Draw.SMALL, WHITE);
        if (duration > 0) button(494, 240, 436, 28, () -> dragging = 1);
        if (now != null) {
            String line = now.lyrics().at(now.position());
            Draw.centered(g, font, Draw.fit(font, line, Draw.SMALL, 320), 712, 302, Draw.SMALL, MUTED);
        }

        int cy = 356;
        Draw.icon(g, "shuffle", 520, cy, 30, audio.shuffle() ? GREEN : WHITE);
        if (audio.shuffle()) Draw.circle(g, 520, cy + 24, 3, GREEN);
        button(500, cy - 20, 40, 40, audio::toggleShuffle);
        Draw.icon(g, "prev", 608, cy, 36, WHITE);
        button(588, cy - 20, 40, 40, audio::previous);
        Draw.glow(g, 712, cy, 66, 0x66FFFFFF);
        Draw.circle(g, 712, cy, 39, 0xFFFFFFFF);
        boolean playing = track != null && !now.paused();
        Draw.icon(g, playing ? "pause" : "play", playing ? 712 : 715, cy, 34, INK);
        button(673, cy - 39, 78, 78, audio::togglePause);
        Draw.icon(g, "next", 816, cy, 36, WHITE);
        button(796, cy - 20, 40, 40, audio::skip);
        AudioManager.Loop loop = audio.loop();
        Draw.icon(g, "repeat", 904, cy, 30, loop == AudioManager.Loop.OFF ? WHITE : GREEN);
        if (loop == AudioManager.Loop.ONE) Draw.centered(g, font, "1", 904, cy + 29, Draw.SMALL, GREEN);
        else if (loop == AudioManager.Loop.ALL) Draw.circle(g, 904, cy + 24, 3, GREEN);
        button(884, cy - 20, 40, 40, audio::cycleLoop);

        Draw.glass(g, 484, 416, 454, 68, 34, 0x40FFFFFF, 0x1AFFFFFF, 140, 24);
        Draw.icon(g, audio.volume() == 0 ? "mute" : "volume", 522, 450, 26, WHITE);
        button(506, 434, 32, 32, () -> {
            if (audio.volume() > 0) {
                lastVolume = audio.volume();
                audio.setVolume(0);
            } else audio.setVolume(lastVolume);
        });
        slider(g, 550, 448, 214, audio.volume() / 100.0, WHITE);
        button(544, 436, 226, 28, () -> dragging = 2);
        Draw.icon(g, "stop", 806, 450, 22, WHITE);
        button(790, 434, 32, 32, audio::stop);
        Draw.icon(g, "library", 854, 450, 22, WHITE);
        button(838, 434, 32, 32, () -> tab = Tab.LIBRARY);
        Draw.icon(g, "close", 902, 450, 22, WHITE);
        button(886, 434, 32, 32, this::onClose);
    }

    private void slider(GuiGraphics g, int x, int y, int w, double value, int color) {
        Draw.round(g, x, y, w, 6, 3, 0x48FFFFFF, 0x48FFFFFF);
        int fill = (int) Math.round(w * value);
        if (fill > 0) Draw.round(g, x, y, Math.max(6, fill), 6, 3, color, color);
        Draw.glow(g, x + fill, y + 3, 18, color & 0x66FFFFFF);
        Draw.circle(g, x + fill, y + 3, 8, color);
    }

    private void library(GuiGraphics g) {
        List<Track> queue = AureliaClient.audio.queue();
        List<Track> all = new ArrayList<>(queue);
        all.addAll(AureliaClient.audio.history());
        Draw.text(g, font, "Antrean (" + queue.size() + ") lalu Riwayat", 150, 112, Draw.TITLE, WHITE);
        list(g, all, 140);
    }

    private void list(GuiGraphics g, List<Track> tracks, int top) {
        if (tracks.isEmpty()) {
            Draw.text(g, font, "Belum ada lagu", 154, top + 30, Draw.BODY, MUTED);
            return;
        }
        int rows = (540 - top) / 48;
        scroll = Math.max(0, Math.min(scroll, tracks.size() - rows));
        for (int i = scroll; i < Math.min(tracks.size(), scroll + rows); i++) {
            Track t = tracks.get(i);
            int y = top + (i - scroll) * 48;
            Draw.glass(g, 150, y, 786, 42, 15, 0x4A1C2036, 0x60121522, 70, 12);
            Draw.text(g, font, Draw.fit(font, t.title(), Draw.BODY, 590), 168, y + 18, Draw.BODY, WHITE);
            Draw.text(g, font, Draw.fit(font, t.artist(), Draw.SMALL, 590), 168, y + 34, Draw.SMALL, MUTED);
            Draw.text(g, font, time(t.durationSec()), 820, y + 26, Draw.SMALL, MUTED);
            Draw.centered(g, font, "+", 908, y + 28, Draw.ARTIST, GREEN);
            button(888, y, 40, 42, () -> AureliaClient.audio.enqueue(t));
            button(150, y, 738, 42, () -> {
                AureliaClient.audio.playNow(t);
                tab = Tab.HOME;
            });
        }
    }

    private static String time(double seconds) {
        int s = (int) seconds;
        return s / 60 + ":" + String.format("%02d", s % 60);
    }

    private double vx(double x) { return (x - ox) / scale; }
    private double vy(double y) { return (y - oy) / scale; }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() == 0) {
            double x = vx(event.x()), y = vy(event.y());
            for (Hit hit : hits) {
                if (hit.has(x, y)) {
                    hit.action().run();
                    drag(x);
                    return true;
                }
            }
        }
        return super.mouseClicked(event, doubleClick);
    }

    private void drag(double x) {
        AudioManager.NowPlaying now = AureliaClient.audio.nowPlaying();
        if (dragging == 1 && now != null) {
            seekPreview = Math.max(0, Math.min(1, (x - 500) / 424)) * now.track().durationSec();
        } else if (dragging == 2) {
            AureliaClient.audio.setVolume((int) Math.round((x - 550) / 214 * 100));
        }
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (dragging == 0) return super.mouseDragged(event, dx, dy);
        drag(vx(event.x()));
        return true;
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (dragging == 1) AureliaClient.audio.seekTo(seekPreview);
        dragging = 0;
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (tab == Tab.AI) chatScroll += (int) Math.signum(vertical) * 2;
        else scroll = Math.max(0, scroll - (int) Math.signum(vertical));
        return true;
    }
}
