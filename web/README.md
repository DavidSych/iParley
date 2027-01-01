# Parley (web)

The Parley tutor as a website: a shared password, then profiles, then languages, then the chat.
Each profile has its own notes (a master file plus one per language) and chat history, stored in Redis.

## Deploy on Vercel

1. Push this repo to GitHub.
2. On vercel.com: Add New → Project → import the repo. Set **Root Directory** to `web`.
3. In the project: Storage → connect **Upstash for Redis** (free plan). It adds `KV_REST_API_URL` and `KV_REST_API_TOKEN`.
4. Settings → Environment Variables:
   - `APP_PASSWORD` — the password people type to get in.
   - `OPENAI_API_KEY` — your key from platform.openai.com (never put it in the code).
   - `OPENAI_MODEL` — optional, the model to use.
5. Deployments → Redeploy.

On platform.openai.com, add some credit and set a monthly budget limit.

On an iPhone: open the site in Safari → Share → Add to Home Screen.

## Run locally

```
npm install
cp .env.example .env.local   # then fill it in
npm run dev
```
