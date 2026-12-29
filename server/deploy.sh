#!/usr/bin/env bash
# 部署或更新到 VPS。随机串从 secrets/relay-url.txt 读，经标准输入传过去，不出现在命令行里。
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
url=$(tr -d '\r\n' < "$here/../../secrets/relay-url.txt")
rest=${url#http://}; hostport=${rest%%/*}; token=${rest#*/}
host=${hostport%%:*}; port=${hostport##*:}
ssh -o BatchMode=yes "root@$host" 'mkdir -p /opt/erictool-relay && cat > /opt/erictool-relay/relay.py' < "$here/relay.py"
ssh -o BatchMode=yes "root@$host" 'cat > /etc/systemd/system/erictool-relay.service' < "$here/erictool-relay.service"
printf 'RELAY_TOKEN=%s\nRELAY_PORT=%s\n' "$token" "$port" |
  ssh -o BatchMode=yes "root@$host" 'umask 077; cat > /etc/erictool-relay.env
    systemctl daemon-reload && systemctl enable --quiet erictool-relay && systemctl restart erictool-relay
    sleep 1; systemctl is-active erictool-relay'
