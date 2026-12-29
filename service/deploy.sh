#!/usr/bin/env bash
# Installe le service Cap 2027 sur le compte Cloudflare.
# Usage : CF_TOKEN=... ./deploy.sh chemin/vers/vapid.json
# vapid.json (jamais dans le dépôt) : {"priv":{...jwk...},"pub":"..."}
# Au premier passage, il faut le fichier vapid.json ; ensuite, les secrets déjà installés sont gardés.
set -euo pipefail
cd "$(dirname "$0")"
API=https://api.cloudflare.com/client/v4
AUTH="Authorization: Bearer ${CF_TOKEN:-proxy-injected}"
APP_URL=https://don-t-give-up.github.io/cap-2027/
NAME=cap2027
cf() { curl -sS -H "$AUTH" "$@"; }
ok() { python3 -c 'import json,sys;d=json.load(sys.stdin);
if not d.get("success"): sys.exit("Cloudflare: "+json.dumps(d.get("errors")))
r=d.get("result");print(eval(sys.argv[1]) if len(sys.argv)>1 else "")' "$@"; }

ACC=$(cf "$API/accounts" | ok 'r[0]["id"]')
NS=$(cf "$API/accounts/$ACC/storage/kv/namespaces?per_page=100" | ok 'next((n["id"] for n in r if n["title"]=="cap2027"),"")')
if [ -z "$NS" ]; then
  NS=$(cf -X POST "$API/accounts/$ACC/storage/kv/namespaces" -H 'content-type: application/json' -d '{"title":"cap2027"}' | ok 'r["id"]')
fi
meta() { python3 - "$NS" "$APP_URL" "${1:-}" "$2" <<'PY'
import json,sys
ns,app,vp,mig=sys.argv[1:5]
mig=mig=="1"
b=[{"type":"kv_namespace","name":"KV","namespace_id":ns},{"type":"plain_text","name":"APP_URL","text":app},{"type":"durable_object_namespace","name":"HUB","class_name":"Hub"}]
if vp:
    v=json.load(open(vp))
    b+=[{"type":"secret_text","name":"VAPID_PRIV","text":json.dumps(v["priv"])},{"type":"secret_text","name":"VAPID_PUB","text":v["pub"]}]
m={"main_module":"worker.js","compatibility_date":"2025-04-01","bindings":b,"keep_bindings":["secret_text"]}
import os
if os.environ.get("STATS_KEY"): b.append({"type":"secret_text","name":"STATS_KEY","text":os.environ["STATS_KEY"]})
if mig: m["migrations"]={"new_tag":"v1","steps":[{"new_sqlite_classes":["Hub"]}]}
print(json.dumps(m))
PY
}
put() { cf -X PUT "$API/accounts/$ACC/workers/scripts/$NAME" -F "metadata=$1;type=application/json" -F "worker.js=@worker.js;type=application/javascript+module"; }
OUT=$(put "$(meta "${1:-}" 1)")
if echo "$OUT" | grep -q '"success": *false'; then
  if echo "$OUT" | grep -qi 'migration'; then OUT=$(put "$(meta "${1:-}" 0)"); fi
fi
echo "$OUT" | ok
cf -X PUT "$API/accounts/$ACC/workers/scripts/$NAME/schedules" -H 'content-type: application/json' -d '[{"cron":"*/5 * * * *"}]' | ok
SUB=$(cf "$API/accounts/$ACC/workers/subdomain" | python3 -c 'import json,sys;d=json.load(sys.stdin);print((d.get("result") or {}).get("subdomain") or "")')
if [ -z "$SUB" ]; then
  SUB="cap2027-$(head -c4 /dev/urandom | od -An -tx1 | tr -d ' \n')"
  cf -X PUT "$API/accounts/$ACC/workers/subdomain" -H 'content-type: application/json' -d "{\"subdomain\":\"$SUB\"}" | ok
fi
cf -X POST "$API/accounts/$ACC/workers/scripts/$NAME/subdomain" -H 'content-type: application/json' -d '{"enabled":true}' | ok
echo "https://$NAME.$SUB.workers.dev"
