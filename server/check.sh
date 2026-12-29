#!/usr/bin/env bash
# 对正在运行的中转服务做一遍冒烟测试（会放进几条假验证码，10 分钟后自动消失）
U=$(tr -d '\r\n' < "$(dirname "$0")/../../secrets/relay-url.txt")
BASE=${U%/*}
fail=0
ok() { if [[ "$2" == *"$3"* ]]; then echo "OK   $1"; else echo "FAIL $1: 得到 $2"; fail=1; fi; }
push() { curl -s -m 8 --data-urlencode "id=$1" --data-urlencode "code=$2" --data-urlencode "from=$3" --data-urlencode "text=$4" "$U/push"; }
R=t$RANDOM$RANDOM
( sleep 2; push "$R-a" 135790 10690001 "【测试$R】验证码 135790" >/dev/null ) &
s=$(date +%s%N); out=$(curl -s -m 20 "$U/wait?timeout=15&lookback=0&match=$R"); e=$(( ($(date +%s%N)-s)/1000000 ))
wait
ok "先等后发，等到新验证码（${e} ms）" "$out" '"code": "135790"'
ok "中文原文没乱码" "$out" "【测试$R】验证码"
id1=$(push "$R-a" 135790 10690001 "【测试$R】验证码 135790"); id=$(sed -E 's/.*"id": ([0-9]+).*/\1/' <<<"$out")
ok "同一条重发不会重复" "$id1" "$id"
ok "after 跳过用过的，超时返回 408" "$(curl -s -m 8 -w '%{http_code}' "$U/wait?timeout=1&after=$id&match=$R")" 408
push "$R-b" 246802 GitHub "$R GitHub code 246802" >/dev/null
ok "取最新一条" "$(curl -s -m 8 "$U/wait?timeout=1&match=$R")" 246802
ok "按来源过滤" "$(curl -s -m 8 "$U/wait?timeout=1&match=10690001")" 135790
ok "随机串不对返回 404" "$(curl -s -m 8 -o /dev/null -w '%{http_code}' "$BASE/AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA/list")" 404
ok "根路径返回 404" "$(curl -s -m 8 -o /dev/null -w '%{http_code}' "$BASE/")" 404
ok "没有 code 返回 400" "$(curl -s -m 8 -o /dev/null -w '%{http_code}' -d from=x "$U/push")" 400
exit $fail
