# AI Phone Assistant 0.15.0 — multimodal analysis
Based on the 0.14.0 signed navigation-goals release. The existing local navigation and speech paths remain available.
- Open «Анализ экрана» to select one saved screenshot, or explicitly ask «Проанализируй экран через нейросеть» for one current third-party window (Android 14+).
- Review the exact compressed picture, question, model and user-supplied HTTPS chat-completions endpoint. Enter the key for this request and confirm the transfer explicitly. Changing or closing the screen invalidates the request. No automatic snapshot transfer, persistence of the image/key, or repeat requests.
- The provider can return structured descriptions of visible text, controls, images/graphs, tables and cards, including uncertainty. Results are read-only and never drive clicks, coordinates, transactions or external actions.
- The user must supply a compatible vision provider/model and key. Provider quality and real-device microphone/camera/Android 17 behavior are unverified.
- CI gates: local synthetic HTTPS client regression, real Android preview/cancel/reopen replay, existing screen replay, signed upgrade from 0.14.0, unchanged Worker.
