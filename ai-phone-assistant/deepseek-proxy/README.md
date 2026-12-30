# AI Phone Assistant 0.18.0 proxy

POST /command uses DeepSeek. POST /vision uses the Cloudflare Workers AI binding AI and Mistral Small 3.1. Both require the same assistant bearer token. Vision accepts one reviewed inline JPEG up to 1,000,000 bytes and a question of up to 500 characters. Remote image URLs are rejected. The Worker reconstructs the model request and never forwards the bearer token. The Android app checks the returned JSON before using a control.

The numbered planner in build 44 uses a fresh X-Plan-Request UUID. The Worker echoes it with X-Plan-Revision and X-Plan-Version from the DEPLOYMENT version_metadata binding. The client checks the response and pins one deployment per navigation task. Keep that binding in deployments. For an indirect step the tagged planner makes two DeepSeek calls in parallel. Different valid selections trigger one tie-breaker within the same 14-second deadline. A refusal, malformed choice, or lack of a majority cannot authorize a click. Direct caption matches and older clients use the single prediction path.

Run node tests/planner-routes.mjs from the project directory for deterministic fixtures. No API credentials are required.

The checked-in configuration targets the live ai-phone-assistant Worker. Change the name before deploying a separate instance. The built-in Android Mistral option is restricted to the configured project host in VisionReviewActivity.kt.

Deploy with Cloudflare Workers (requires your Cloudflare account):

```sh
cd ai-phone-assistant/deepseek-proxy
npx wrangler login
npx wrangler secret put DEEPSEEK_API_KEY
npx wrangler secret put ASSISTANT_ACCESS_TOKEN
npx wrangler deploy
```

Use a random, long ASSISTANT_ACCESS_TOKEN (different from your DeepSeek API key). Enter the deployed https://...workers.dev URL and the access token into the Android app. Keep both secrets out of GitHub, APK, chat and screenshots.

Android requests approval for each image. This is a single-user MVP, not a multi-user service. For public deployment add per-user authentication, abuse prevention, quotas and server-side rate limiting. Cloudflare Worker must be deployed before AI commands can work.
