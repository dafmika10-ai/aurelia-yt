# AURELIA Music (Fabric 1.21.11, Java 21)

## Build
Push ke GitHub, buka tab Actions, unduh artifact `aurelia-music`. Lokal: `gradle build` (Gradle 9.5).

## Service (wajib jalan)
Butuh Python, ffmpeg, Deno.

    pip install -r service/requirements.txt
    python service/aurelia_service.py

AI (opsional, berbayar per pemakaian): set env `ANTHROPIC_API_KEY` sebelum menjalankan service.
Model diatur lewat `AURELIA_AI_MODEL`. Jangan commit key.
Akses dari perangkat lain: `AURELIA_HOST=0.0.0.0` + `AURELIA_TOKEN` (>=16 karakter), hanya lewat LAN/VPN.

## Game
Pasang JAR + Fabric API. `M` membuka menu. `/am play|pause|skip|stop|loop|seek|vol|hud|stream|ask`.
Config: `config/aurelia/config.properties` (url, token, audio=auto|javasound|openal, hud, hud_y).
