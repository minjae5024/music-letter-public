#!/usr/bin/env bash
# Grafana(Cloud 또는 OSS)에 대시보드·경보 규칙·디스코드 연락처를 HTTP API 로 올린다. 몇 번을 돌려도 결과가 같다
# (대시보드는 uid 고정 + overwrite, 경보는 규칙 그룹 단위로 통째로 PUT, 연락처는 uid 고정).
#
# 사용법
#   GRAFANA_URL=https://<스택>.grafana.net GRAFANA_TOKEN=<서비스 계정 토큰> deploy/grafana/apply.sh
#   deploy/grafana/apply.sh --dry-run    올릴 내용을 만들어 보여 주기만 한다(토큰 불필요)
#
# 환경 변수
#   GRAFANA_URL                  스택 주소(끝에 / 없이)
#   GRAFANA_TOKEN                서비스 계정 토큰. 역할 Admin(경보 프로비저닝·폴더 생성·데이터소스 읽기 권한이 필요하다)
#   GRAFANA_DISCORD_WEBHOOK_URL  디스코드 웹훅. 연락처를 처음 만들 때 필요하고 그 뒤에는 바꿀 때만 준다(비우면 있는 것을 둔다)
#   GRAFANA_PROM_DATASOURCE      Prometheus 데이터소스 이름(선택). 비우면 type=prometheus 중 기본(isDefault), 없으면 첫 번째
#   PYTHON                       쓸 파이썬(선택). 비우면 PyYAML 이 있는 python3 → python 순서로 찾는다
#
# 필요한 것: bash, curl, python3 + PyYAML(pip install pyyaml). 토큰·웹훅은 인자나 출력에 쓰지 않는다
# (인증 헤더는 임시 파일로 curl 에 넘기고, 웹훅은 파이썬이 환경 변수에서 읽어 본문 파일에만 쓴다).
# API 는 Grafana 문서의 것이다: POST /api/dashboards/db, /api/folders, /api/datasources,
# /api/v1/provisioning/contact-points, PUT /api/v1/provisioning/folder/{folderUid}/rule-groups/{group}.
set -euo pipefail

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
umask 077
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
# Windows Git Bash: 파이썬·curl 은 네이티브라 /tmp 같은 MSYS 경로를 모른다. C:/... 꼴로 바꾼다.
if command -v cygpath >/dev/null 2>&1; then
  HERE="$(cygpath -m "$HERE")"
  WORK="$(cygpath -m "$WORK")"
fi
DASHBOARD="$HERE/dashboards/musicletter.json"
ALERTS="$HERE/alerts/musicletter.yaml"
HELPER="$WORK/helper.py"
FOLDER_UID=musicletter
FOLDER_TITLE="Music Letter"
CONTACT_NAME=musicletter-discord
CONTACT_UID=musicletter-discord
DRY_RUN=0
if [ "${1:-}" = "--dry-run" ]; then
  DRY_RUN=1
fi

# PyYAML 이 있는 해석기를 고른다(Windows Git Bash 의 python3 는 스토어 안내일 수 있다).
pick_python() {
  local p
  for p in "${PYTHON:-}" python3 python; do
    if [ -n "$p" ] && "$p" -c 'import yaml, json' >/dev/null 2>&1; then
      echo "$p"
      return 0
    fi
  done
  return 1
}
PY="$(pick_python)" || {
  echo "python3 with PyYAML is required (pip install pyyaml)" >&2
  exit 1
}

if [ "$DRY_RUN" = 0 ]; then
  : "${GRAFANA_URL:?set GRAFANA_URL (e.g. https://<stack>.grafana.net)}"
  : "${GRAFANA_TOKEN:?set GRAFANA_TOKEN (service account token)}"
  GRAFANA_URL="${GRAFANA_URL%/}"
fi

# ── 파이썬 도우미: JSON·YAML 변환. 비밀값은 argv 로 받지 않는다. ──
cat > "$HELPER" <<'PY'
import json, os, re, sys
import yaml

# Windows 파이썬은 stdout 에 \r\n 을 쓴다. 셸이 읽는 값에 \r 이 섞이지 않게 한다.
sys.stdout.reconfigure(newline="\n")

def load(path):
    with open(path, encoding="utf-8") as f:
        return json.load(f)

def dump(obj, path):
    with open(path, "w", encoding="utf-8") as f:
        json.dump(obj, f, ensure_ascii=False, indent=2)

def seconds(text):
    total = 0
    for n, u in re.findall(r"(\d+)([smhd])", str(text)):
        total += int(n) * {"s": 1, "m": 60, "h": 3600, "d": 86400}[u]
    return total

cmd, args = sys.argv[1], sys.argv[2:]

if cmd == "ds_uid":  # <datasources.json> <name or ''>
    sources = [d for d in load(args[0]) if d.get("type") == "prometheus"]
    name = args[1]
    if name:
        sources = [d for d in sources if d.get("name") == name]
    sources.sort(key=lambda d: not d.get("isDefault", False))
    if not sources:
        sys.exit("no prometheus datasource" + (f" named {name}" if name else ""))
    print(sources[0]["uid"])

elif cmd == "folder_uid":  # <folders.json> <title>
    for f in load(args[0]):
        if f.get("title") == args[1]:
            print(f["uid"])
            break

elif cmd == "dashboard":  # <dashboard.json> <folderUid> <out.json>
    d = load(args[0])
    d["id"] = None
    dump({"dashboard": d, "folderUid": args[1], "overwrite": True, "message": "deploy/grafana/apply.sh"}, args[2])
    print(f"{d['title']} (uid {d['uid']}, {len(d['panels'])} panels)")

elif cmd == "contact_uid":  # <contact-points.json> <name>
    for c in load(args[0]):
        if c.get("name") == args[1]:
            print(c["uid"])
            break

elif cmd == "contact":  # <name> <uid> <out.json> ; 웹훅은 환경 변수에서
    url = os.environ.get("GRAFANA_DISCORD_WEBHOOK_URL", "")
    if not url.startswith("https://"):
        sys.exit("GRAFANA_DISCORD_WEBHOOK_URL must be an https URL")
    dump({"uid": args[1], "name": args[0], "type": "discord", "settings": {"url": url},
          "disableResolveMessage": False}, args[2])

elif cmd == "rules":  # <alerts.yaml> <folderUid> <dsUid> <outdir> → 그룹 이름을 한 줄씩
    with open(args[0], encoding="utf-8") as f:
        doc = yaml.safe_load(f.read().replace("${DS_PROMETHEUS_UID}", args[2]))
    for g in doc["groups"]:
        rules = []
        for r in g["rules"]:
            rule = {
                "uid": r["uid"], "title": r["title"], "ruleGroup": g["name"], "folderUID": args[1],
                "orgID": int(g.get("orgId", 1)), "condition": r["condition"], "data": r["data"],
                "noDataState": r.get("noDataState", "NoData"), "execErrState": r.get("execErrState", "Error"),
                "for": str(r.get("for", "0s")), "annotations": r.get("annotations") or {},
                "labels": r.get("labels") or {}, "isPaused": bool(r.get("isPaused", False)),
            }
            if r.get("keepFiringFor"):
                rule["keep_firing_for"] = str(r["keepFiringFor"])
            if r.get("notification_settings"):
                rule["notification_settings"] = r["notification_settings"]
            rules.append(rule)
        dump({"title": g["name"], "folderUid": args[1], "interval": seconds(g.get("interval", "1m")), "rules": rules},
             os.path.join(args[3], g["name"] + ".json"))
        print(g["name"])

elif cmd == "titles":  # <group.json>
    for r in load(args[0])["rules"]:
        print(f"  - {r['uid']}: {r['title']} (for {r['for']}, noData {r['noDataState']})")

elif cmd == "field":  # <response.json> <key>... → 값을 공백으로 이어서
    doc = load(args[0])
    print(" ".join(str(doc.get(k, "")) for k in args[1:]))

else:
    sys.exit(f"unknown command {cmd}")
PY

# api <METHOD> <경로> [본문 파일] → 응답 본문은 $WORK/response. 2xx 가 아니면 상태와 응답을 보이고 멈춘다.
api() {
  local method="$1" path="$2" body="${3:-}" code
  local args=(-sS --retry 2 --retry-connrefused -o "$WORK/response" -w '%{http_code}' -X "$method"
    -H @"$WORK/headers" -H 'Content-Type: application/json' -H 'Accept: application/json'
    -H 'X-Disable-Provenance: true')
  if [ -n "$body" ]; then
    args+=(--data-binary @"$body")
  fi
  code="$(curl "${args[@]}" "$GRAFANA_URL$path")"
  if [ "${code:0:1}" != "2" ]; then
    echo "$method $path -> HTTP $code" >&2
    cat "$WORK/response" >&2
    echo >&2
    return 1
  fi
}

if [ "$DRY_RUN" = 1 ]; then
  echo "dry run: nothing is sent"
  DS_UID='${DS_PROMETHEUS_UID}'
  FOLDER="$FOLDER_UID"
else
  printf 'Authorization: Bearer %s\n' "$GRAFANA_TOKEN" > "$WORK/headers"

  # 1. Prometheus 데이터소스 UID(경보 규칙의 datasourceUid).
  api GET /api/datasources
  DS_UID="$("$PY" "$HELPER" ds_uid "$WORK/response" "${GRAFANA_PROM_DATASOURCE:-}")"
  echo "prometheus datasource uid: $DS_UID"

  # 2. 폴더(제목으로 찾고 없으면 uid 고정으로 만든다).
  api GET "/api/folders?limit=1000"
  FOLDER="$("$PY" "$HELPER" folder_uid "$WORK/response" "$FOLDER_TITLE")"
  if [ -z "$FOLDER" ]; then
    printf '{"uid": "%s", "title": "%s"}\n' "$FOLDER_UID" "$FOLDER_TITLE" > "$WORK/folder.json"
    api POST /api/folders "$WORK/folder.json"
    FOLDER="$("$PY" "$HELPER" field "$WORK/response" uid)"
    echo "folder created: $FOLDER_TITLE ($FOLDER)"
  else
    echo "folder: $FOLDER_TITLE ($FOLDER)"
  fi
fi

# 3. 대시보드(uid 고정, overwrite).
SUMMARY="$("$PY" "$HELPER" dashboard "$DASHBOARD" "$FOLDER" "$WORK/dashboard.json")"
if [ "$DRY_RUN" = 1 ]; then
  echo "dashboard: $SUMMARY"
else
  api POST /api/dashboards/db "$WORK/dashboard.json"
  echo "dashboard: $SUMMARY -> $("$PY" "$HELPER" field "$WORK/response" status url)"
fi

# 4. 디스코드 연락처. 웹훅을 줬으면 만들거나 바꾸고, 안 줬으면 있는 것을 그대로 둔다(없으면 멈춘다: 규칙이 연락처를 가리킨다).
if [ "$DRY_RUN" = 1 ]; then
  if [ -n "${GRAFANA_DISCORD_WEBHOOK_URL:-}" ]; then
    "$PY" "$HELPER" contact "$CONTACT_NAME" "$CONTACT_UID" "$WORK/contact.json"
    echo "contact point: $CONTACT_NAME (discord, webhook from env)"
  else
    echo "contact point: $CONTACT_NAME (kept as is; set GRAFANA_DISCORD_WEBHOOK_URL to create or change)"
  fi
else
  api GET "/api/v1/provisioning/contact-points?name=$CONTACT_NAME"
  EXISTING="$("$PY" "$HELPER" contact_uid "$WORK/response" "$CONTACT_NAME")"
  if [ -n "${GRAFANA_DISCORD_WEBHOOK_URL:-}" ]; then
    "$PY" "$HELPER" contact "$CONTACT_NAME" "$CONTACT_UID" "$WORK/contact.json"
    if [ -n "$EXISTING" ]; then
      api PUT "/api/v1/provisioning/contact-points/$EXISTING" "$WORK/contact.json"
      echo "contact point updated: $CONTACT_NAME ($EXISTING)"
    else
      api POST /api/v1/provisioning/contact-points "$WORK/contact.json"
      echo "contact point created: $CONTACT_NAME"
    fi
  elif [ -n "$EXISTING" ]; then
    echo "contact point kept: $CONTACT_NAME ($EXISTING)"
  else
    echo "contact point $CONTACT_NAME does not exist; set GRAFANA_DISCORD_WEBHOOK_URL to create it" >&2
    exit 1
  fi
fi

# 5. 경보 규칙: 그룹마다 통째로 PUT(없는 규칙은 생기고, 파일에서 뺀 규칙은 지워진다).
mkdir -p "$WORK/groups"
"$PY" "$HELPER" rules "$ALERTS" "$FOLDER" "$DS_UID" "$WORK/groups" | while IFS= read -r group; do
  if [ "$DRY_RUN" = 1 ]; then
    echo "rule group: $group"
  else
    api PUT "/api/v1/provisioning/folder/$FOLDER/rule-groups/$group" "$WORK/groups/$group.json"
    echo "rule group applied: $group"
  fi
  "$PY" "$HELPER" titles "$WORK/groups/$group.json"
done

echo "done"
