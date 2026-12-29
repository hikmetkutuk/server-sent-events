#!/usr/bin/env bash
# Drives the stack started with `docker compose up` from the terminal. Needs curl and Docker,
# and a JDK 25 for the client command.
set -euo pipefail

cd "$(dirname "$0")/.."

readonly CONNECT_TIMEOUT=5
readonly REQUEST_TIMEOUT=15
# An order needs 10 s to be delivered.
readonly ORDER_TIMEOUT=30
# A stopped instance has to start and Nginx has to notice it.
readonly RESTART_TIMEOUT=60
readonly POLLS_PER_SECOND=5
readonly STREAM_RETRIES=3

usage() {
  cat <<'USAGE'
Usage: scripts/demo.sh <command>

  listen [activity|dashboard|<order ID>]  print a stream as it arrives (default: activity)
  client [--slow] [<stream>]              read a stream with the Java client, which reconnects
                                          by itself, --slow reads only ten events a second
  order [item] [quantity]                 place an order (default: Keyboard 1)
  announce <text>                         send a text to every activity client, may span lines
  burst [count]                           publish many events at once (default: 300)
  stop <app1|app2>                        stop an instance, its clients move to the other one
  start <app1|app2>                       start it again
  smoke                                   check the running stack, used by CI,
                                          stops and restarts each instance once

INSTANCE=app1 or INSTANCE=app2 chooses the instance, for example:
  INSTANCE=app1 scripts/demo.sh listen
  INSTANCE=app2 scripts/demo.sh order "Desk lamp" 2

BASE_URL replaces the address, which otherwise comes from the running Nginx container.
USAGE
}

fail() {
  echo "demo.sh: $*" >&2
  exit 1
}

require_instance() {
  case "${1:-}" in
    app1 | app2) ;;
    *) fail "expected app1 or app2, got '${1:-}'" ;;
  esac
}

# Sets base_url. Asking Docker also covers an HTTP_PORT that is only set in .env.
find_base_url() {
  base_url="${BASE_URL:-}"
  if [[ -z "$base_url" ]]; then
    local address
    address="$(docker compose port nginx 80 2>/dev/null)" ||
      fail "the stack is not running, start it with: docker compose up --build --wait"
    base_url="http://$address"
  fi
}

# Prints the URL of a path, with the chosen instance if there is one.
url() {
  local path="$1" instance="${2:-${INSTANCE:-}}"
  if [[ -n "$instance" ]]; then
    require_instance "$instance"
    path="$path?instance=$instance"
  fi
  echo "$base_url$path"
}

# post <path> <JSON> [instance]
post() {
  local target
  target="$(url "$1" "${3:-}")"
  curl --silent --show-error --fail-with-body \
    --connect-timeout "$CONNECT_TIMEOUT" --max-time "$REQUEST_TIMEOUT" \
    --header "Content-Type: application/json" --data "$2" "$target"
}

# Quotes a text as a JSON string.
json_string() {
  local text="$1"
  text="${text//\\/\\\\}"
  text="${text//\"/\\\"}"
  text="${text//$'\n'/\\n}"
  text="${text//$'\r'/\\r}"
  text="${text//$'\t'/\\t}"
  printf '"%s"' "$text"
}

require_number() {
  [[ "$1" =~ ^[0-9]+$ ]] || fail "expected a number, got '$1'"
}

# Prints the URL of activity, dashboard or the stream of an order.
stream_url() {
  local stream="$1" path
  case "$stream" in
    activity | dashboard) path="/api/stream/$stream" ;;
    *[!0-9a-fA-F-]*) fail "expected activity, dashboard or an order ID, got '$stream'" ;;
    *) path="/api/orders/$stream/events" ;;
  esac
  url "$path"
}

listen() {
  local target
  target="$(stream_url "${1:-activity}")"
  curl --silent --show-error --fail-with-body --no-buffer \
    --connect-timeout "$CONNECT_TIMEOUT" "$target"
}

client() {
  local slow="" target
  if [[ "${1:-}" == --slow ]]; then
    slow="--slow "
    shift
  fi
  (($# <= 1)) || fail "usage: client [--slow] [activity|dashboard|<order ID>]"
  target="$(stream_url "${1:-activity}")"
  ./gradlew --quiet --console=plain :client:run --args="$slow$target"
}

order() {
  local item="${1:-Keyboard}" quantity="${2:-1}"
  require_number "$quantity"
  post /api/orders "{\"item\":$(json_string "$item"),\"quantity\":$quantity}"
  echo
}

announce() {
  [[ -n "${1:-}" ]] || fail "announce needs a text"
  post /api/announcements "{\"text\":$(json_string "$1")}"
}

burst() {
  local count="${1:-300}"
  require_number "$count"
  post /api/lab/burst "{\"count\":$count}"
}

# wait_for <file> <text>: waits until a stream that is written to the file contains the text.
wait_for() {
  local attempts=$((REQUEST_TIMEOUT * POLLS_PER_SECOND))
  while ((attempts-- > 0)); do
    if grep -qF -- "$2" "$1" 2>/dev/null; then
      return
    fi
    sleep "0.$((10 / POLLS_PER_SECOND))"
  done
  echo "--- received so far:" >&2
  cat "$1" >&2 || true
  fail "no '$2' within $REQUEST_TIMEOUT s"
}

# start_listener <instance> <file>: writes the activity stream to the file in the background.
# Retries a 502 or 504 like the page does. Nginx answers one if the DNS entry of a stopped instance
# disappears while it is still trying to connect there.
start_listener() {
  local target
  target="$(url /api/stream/activity "$1")"
  curl --silent --show-error --fail --no-buffer --connect-timeout "$CONNECT_TIMEOUT" \
    --retry "$STREAM_RETRIES" --retry-delay 1 \
    --max-time "$ORDER_TIMEOUT" "$target" >"$2" &
  listener=$!
}

stop_listener() {
  if [[ -n "${listener:-}" ]]; then
    kill "$listener" 2>/dev/null || true
    # Collects the process here, so that Bash does not report it as terminated.
    wait "$listener" 2>/dev/null || true
    listener=""
  fi
}

stop_smoke() {
  stop_listener
  if [[ -n "${stopped_instance:-}" ]]; then
    docker compose start "$stopped_instance" ||
      echo "demo.sh: could not restart $stopped_instance" >&2
  fi
  rm -rf "$smoke_dir"
}

# Waits until the instance answers its own requests again, instead of its backup.
wait_until_back() {
  local instance="$1" deadline=$((SECONDS + RESTART_TIMEOUT)) target answer
  target="$(url /api/stream/activity "$instance")"
  while ((SECONDS < deadline)); do
    # The stream stays open, so curl always ends with a timeout here.
    answer="$(curl --silent --no-buffer --max-time 1 "$target" || true)"
    if [[ "$answer" == *"\"instance\":\"$instance\""* ]]; then
      return
    fi
    sleep 1
  done
  fail "$instance did not answer again within $RESTART_TIMEOUT s"
}

# check_no_backup <instance>: automatic orders of a stopped instance are not switched on the other.
check_no_backup() {
  local instance="$1" status
  # Switches off, so that a request that reaches the other instance by mistake starts nothing.
  status="$(curl --silent --output /dev/null --write-out '%{http_code}' \
    --max-time "$REQUEST_TIMEOUT" --header "Content-Type: application/json" \
    --data '{"enabled":false}' "$(url /api/lab/auto-traffic "$instance")")" || true
  [[ "$status" == 502 || "$status" == 504 ]] ||
    fail "expected 502 or 504 for the automatic orders of the stopped $instance, got $status"
  echo "ok  automatic orders of the stopped $instance are not switched on the other instance"
}

# check_failover <instance> <backup>: a client that chooses a stopped instance gets the backup.
check_failover() {
  local instance="$1" backup="$2" stream="$smoke_dir/failover-$1"
  stopped_instance="$instance"
  docker compose stop "$instance"
  start_listener "$instance" "$stream"
  wait_for "$stream" "\"instance\":\"$backup\""
  stop_listener
  check_no_backup "$instance"
  docker compose start "$instance"
  wait_until_back "$instance"
  stopped_instance=""
  echo "ok  a client that chooses the stopped $instance is served by $backup"
}

# check_foreign_host: a website whose name points to this machine must not reach the application.
check_foreign_host() {
  local status
  status="$(curl --silent --output /dev/null --write-out '%{http_code}' \
    --max-time "$REQUEST_TIMEOUT" --header "Host: example.com" "$(url /api/orders)")" || true
  [[ "$status" == 403 ]] || fail "expected 403 for a foreign host name, got $status"
  echo "ok  a foreign host name is rejected"
}

smoke() {
  local activity order_events response order_id created last_id status
  smoke_dir="$(mktemp -d)"
  trap stop_smoke EXIT
  activity="$smoke_dir/activity"
  order_events="$smoke_dir/order"

  check_foreign_host
  start_listener app1 "$activity"
  wait_for "$activity" "event:connected"
  # Choosing an instance is only a preference, so check which one answered.
  wait_for "$activity" '"instance":"app1"'
  echo "ok  the activity stream opens on app1"

  response="$(post /api/orders '{"item":"Keyboard","quantity":1}' app2)" ||
    fail "the order was not accepted: $response"
  order_id="$(sed -n 's/.*"orderId":"\([^"]*\)".*/\1/p' <<<"$response")"
  [[ -n "$order_id" ]] || fail "no order ID in: $response"
  wait_for "$activity" "$order_id"
  created="$(grep -F "$order_id" "$activity")"
  [[ "$created" == *'"publishedBy":"app2"'* ]] || fail "the order was not published by app2"
  echo "ok  an order placed on app2 reaches the client on app1"

  # The server ends this stream after the last status, so curl returns by itself.
  curl --silent --show-error --fail --no-buffer --max-time "$ORDER_TIMEOUT" \
    "$(url "/api/orders/$order_id/events" app1)" >"$order_events" ||
    fail "the order stream did not end within $ORDER_TIMEOUT s"
  grep -qF '"status":"DELIVERED"' "$order_events" || fail "the order was not delivered"
  echo "ok  the order stream ends after DELIVERED"

  last_id="$(sed -n 's/^id: *//p' "$order_events" | tail -n 1)"
  status="$(curl --silent --show-error --output /dev/null --write-out '%{http_code}' \
    --max-time "$REQUEST_TIMEOUT" --header "Last-Event-ID: $last_id" \
    "$(url "/api/orders/$order_id/events" app2)")" ||
    fail "expected 204 after the last event, but the request failed with status $status"
  [[ "$status" == 204 ]] || fail "expected 204 after the last event, got $status"
  echo "ok  reconnecting after the last event answers 204"

  stop_listener
  check_failover app1 app2
  check_failover app2 app1
}

command="${1:-help}"
if (($# > 0)); then
  shift
fi

case "$command" in
  listen | client | order | announce | burst | smoke)
    find_base_url
    "$command" "$@"
    ;;
  stop | start)
    require_instance "${1:-}"
    docker compose "$command" "$1"
    ;;
  help | -h | --help) usage ;;
  *)
    usage >&2
    exit 2
    ;;
esac
