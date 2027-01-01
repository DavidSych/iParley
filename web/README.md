# Parley (web)

The Parley tutor as a website: a shared password, then profiles, then languages, then the chat.
Each profile has its own notes (a master file plus one per language) and chat history, stored in Redis.

## Deploy on Vercel

1. Push this repo to GitHub.
2. On vercel.com: Add New → Project → import the repo. Set **Root Directory** to `web`.
3. In the project: Storage → connect **Upstash for Redis** (free plan). It adds `KV_REST_API_URL` and `KV_REST_API_TOKEN`.
4. Settings → Environment Variables:
   - `APP_PASSWORD` — the password people type to get in.
   - The tutor, one of:
     - `NVIDIA_API_KEY` — a key from build.nvidia.com (NVIDIA NIM). Optional `NVIDIA_MODEL`
       (default `moonshotai/kimi-k3.1-pro`). When this is set, it's used instead of OpenAI.
     - `OPENAI_API_KEY` — a key from platform.openai.com. Optional `OPENAI_MODEL`.
   - Never put a key in the code.
5. Deployments → Redeploy.

If you use OpenAI, add some credit on platform.openai.com and set a monthly budget limit.

On an iPhone: open the site in Safari → Share → Add to Home Screen.

## Run locally

```
npm install
cp .env.example .env.local   # then fill it in
npm run dev
```
