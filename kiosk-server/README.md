# CBC kiosk server

The admin page and content feed for the Cinema Baptist Church hallway TVs.

- **Admin page** (`/`): upload announcement slides, upload the signage template and edit its room list, set the Sunday stream window, stream address and slide timings, and see which TVs are checking in.
- **Feed for the TVs** (`/api/manifest`, `/media/*`): each TV downloads this every couple of minutes and caches it. Only small images cross the internet; the live video stays on the church network (`http://192.168.8.164:8090/cbc.ts`).

Data (one `db.json` and the uploaded images) lives on a Fly volume at `/data`.

## Deploy to Fly.io (first time)

```sh
cd kiosk-server
fly launch --no-deploy --copy-config      # accept the fly.toml; change the app name if it's taken
fly volumes create cbc_kiosk_data --size 1 --region atl   # same region as fly.toml
fly secrets set ADMIN_PASSWORD='pick-a-strong-one' \
                SESSION_SECRET="$(openssl rand -hex 32)" \
                KIOSK_KEY="$(openssl rand -hex 16)"
fly deploy
```

Keep the `KIOSK_KEY` value: `provision.sh` gives it to each TV. Without it, anyone who finds the URL could read the feed.

Later updates: `fly deploy`.

## Settings (environment)

| Variable | Purpose |
| --- | --- |
| `ADMIN_PASSWORD` | Password for the admin page. Required. |
| `SESSION_SECRET` | Signs admin login cookies. Set it, or everyone is signed out on each restart. |
| `KIOSK_KEY` | Shared key the TVs send. If unset, the feed is open. |
| `DATA_DIR` | Where data is stored (`/data` on Fly). |

## Run locally

```sh
npm install
npm run dev        # http://localhost:8080, password "changeme", data in ./.data
npm test
```
