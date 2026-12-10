# AI Phone Assistant 0.9.12 (24)

Optional local Russian/English speech recognition via GigaAM v4 CTC E2E (sherpa-onnx 2.0.3, INT8). The existing Vosk recognizer remains the default until the separately downloaded model has been verified and selected. In GigaAM mode, Vosk still detects phrase boundaries and the wake word. The app can show both transcriptions from the same command audio. No recording is saved or sent; DeepSeek receives text and catalog context as before.

Open Settings → Speech recognition to download the approximately 242 MB model, then start a new dialogue. The APK upgrades with the same signing key. If the model is unavailable, empty or times out, the command can use Vosk. The standby and speech interruption paths keep using Vosk. The Cloudflare Worker does not change.

Review both ASR outputs on real device recordings, especially app names, abbreviated words and street/house numbers; tests on synthetic audio and emulator do not establish phone-side accuracy or speed.
