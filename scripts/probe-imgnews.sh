#!/usr/bin/env bash
# 在 Termux 里跑：判定「这台手机的出口网络」能不能直连 imgnews.cn。
# 沙盒/服务器 IP 会被站点策略层 403；手机 4G/WiFi 出口未必，必须真机验一次。
# 用法：bash scripts/probe-imgnews.sh
set -uo pipefail

UA='NewsPulseClassic/2.0 (Android news reader; contact: you@example.com)'
TMP="$HOME/.imgprobe.tmp"

echo "========== IMG团队网站 连通性探测 =========="

for u in \
  "https://imgnews.cn/news.php" \
  "https://imgnews.cn/article.php?id=7" \
  "https://imgnews.cn/article.php?id=3" \
  "https://imgnews.cn/article.php?id=1"
do
  code=$(curl -s -o "$TMP" -w '%{http_code}' \
    -A "$UA" --max-time 15 --connect-timeout 8 "$u" 2>/dev/null || echo "000")
  size=$(wc -c < "$TMP" 2>/dev/null || echo 0)
  echo ""
  echo "$u"
  echo "  状态码: $code   字节: $size"
  if [ "$code" = "200" ]; then
    echo "  前 180 字："
    head -c 180 "$TMP" | tr '\n' ' ' | sed 's/  */ /g'
    echo ""
  else
    echo "  返回：$(head -c 160 "$TMP" 2>/dev/null | tr '\n' ' ')"
  fi
done

rm -f "$TMP"

echo ""
echo "========== 结论 =========="
echo "  200  → 手机能直连，App 里 ImgHub 会实时抓正文，虚拟栏自动更新"
echo "  403  → 站点策略层拒绝，App 自动回退内置快照（3 篇全文已打包）"
echo "  000  → 网络不通/DNS 失败，同样回退快照"
echo ""
echo "  把这个输出贴给我，我按真实状态码把适配器定稿。"
