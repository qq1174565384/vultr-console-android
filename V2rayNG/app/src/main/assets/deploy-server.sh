#!/usr/bin/env bash
#
# deploy-server.sh
# 用途：在一台全新的 Debian / Ubuntu / AlmaLinux / Rocky VPS 上，一键部署
#      Xray-core + VLESS + REALITY + Vision（不需要域名，不需要 TLS 证书），
#      并把 Windows 客户端所需的文件打包到 /root/proxy-client/。
#
# 用法：上传到 VPS 后，以 root 执行
#      bash deploy-server.sh
#
# 说明：REALITY 会让你的连接在外部看来就是访问某个真实大站（默认 www.microsoft.com），
#      不产生自签证书指纹，因此比裸 VMess/Trojan 更难被识别。
#
set -euo pipefail

C_B=$'\033[36m'; C_G=$'\033[32m'; C_Y=$'\033[33m'; C_R=$'\033[31m'; C_N=$'\033[0m'
info() { printf '%s[*]%s %s\n' "$C_B" "$C_N" "$*"; }
ok()   { printf '%s[+]%s %s\n' "$C_G" "$C_N" "$*"; }
warn() { printf '%s[!]%s %s\n' "$C_Y" "$C_N" "$*"; }
die()  { printf '%s[x]%s %s\n' "$C_R" "$C_N" "$*" >&2; exit 1; }

[[ ${EUID} -eq 0 ]] || die "请用 root 运行：sudo bash $0"

have() { command -v "$1" >/dev/null 2>&1; }

# ---------------------------------------------------------------- 0. 依赖
info "检查基础依赖"
PKGS=()
have curl    || PKGS+=(curl)
have unzip   || PKGS+=(unzip)
have openssl || PKGS+=(openssl)
if ! have ss; then
  if have apt-get; then PKGS+=(iproute2); else PKGS+=(iproute); fi
fi
if ((${#PKGS[@]})); then
  info "安装：${PKGS[*]}"
  if have apt-get; then
    apt-get update -qq && apt-get install -y -qq "${PKGS[@]}" >/dev/null
  elif have dnf; then
    dnf install -y -q "${PKGS[@]}" >/dev/null
  elif have yum; then
    yum install -y -q "${PKGS[@]}" >/dev/null
  else
    die "无法识别包管理器，请手动安装：${PKGS[*]}"
  fi
fi
ok "依赖就绪"

# ---------------------------------------------------------------- 1. 端口
PORT=443
if ss -lnt 2>/dev/null | grep -qE ":${PORT}[[:space:]]"; then
  PORT=8443
  warn "443 已被其它服务占用，改用 ${PORT}"
fi
ok "监听端口：${PORT}"

# ---------------------------------------------------------------- 2. Xray
info "安装 Xray-core（官方脚本，需要 VPS 能访问 GitHub）"
bash -c "$(curl -fsSL https://github.com/XTLS/Xray-install/raw/main/install-release.sh)" @ install >/tmp/xray-install.log 2>&1 \
  || { tail -20 /tmp/xray-install.log; die "Xray 安装失败，日志：/tmp/xray-install.log"; }
XRAY_BIN=/usr/local/bin/xray
[[ -x $XRAY_BIN ]] || die "未找到 ${XRAY_BIN}"
ok "Xray 版本：$($XRAY_BIN version | head -1)"

# ---------------------------------------------------------------- 3. 密钥
info "生成 UUID / x25519 密钥 / ShortID"
UUID="$($XRAY_BIN uuid 2>/dev/null || cat /proc/sys/kernel/random/uuid)"
KEYOUT="$($XRAY_BIN x25519)"
PRIV="$(printf '%s\n' "$KEYOUT" | sed -n 's/^[[:space:]]*[Pp]rivate[^:]*:[[:space:]]*//p' | head -1)"
PUB="$(printf '%s\n' "$KEYOUT" | sed -n 's/^[[:space:]]*\([Pp]ublic\|[Pp]assword\)[^:]*:[[:space:]]*//p' | head -1)"
if [[ -z $PRIV || -z $PUB ]]; then
  printf '%s\n' "$KEYOUT"
  die "无法解析 xray x25519 的输出，请把上面的内容发给我"
fi
SHORT_ID="$(openssl rand -hex 8)"
ok "密钥已生成"

# ---------------------------------------------------------------- 4. 伪装目标
info "探测 REALITY 伪装目标站"
DEST=""
for h in www.microsoft.com dl.google.com www.cloudflare.com addons.mozilla.org; do
  if curl -sI --max-time 6 "https://$h" >/dev/null 2>&1; then DEST="$h"; break; fi
done
[[ -n $DEST ]] || die "候选目标站全部不可达，请手动修改脚本里的 DEST"
ok "伪装目标：${DEST}:443"

# ---------------------------------------------------------------- 5. 服务端配置
info "写入 Xray 服务端配置"
cat > /usr/local/etc/xray/config.json <<EOF
{
  "log": { "loglevel": "warning" },
  "inbounds": [
    {
      "listen": "0.0.0.0",
      "port": ${PORT},
      "protocol": "vless",
      "settings": {
        "clients": [
          { "id": "${UUID}", "flow": "xtls-rprx-vision" }
        ],
        "decryption": "none"
      },
      "streamSettings": {
        "network": "tcp",
        "security": "reality",
        "realitySettings": {
          "show": false,
          "dest": "${DEST}:443",
          "xver": 0,
          "serverNames": [ "${DEST}" ],
          "privateKey": "${PRIV}",
          "shortIds": [ "${SHORT_ID}" ]
        }
      },
      "sniffing": {
        "enabled": true,
        "destOverride": [ "http", "tls", "quic" ]
      }
    }
  ],
  "outbounds": [
    { "protocol": "freedom", "tag": "direct" },
    { "protocol": "blackhole", "tag": "block" }
  ]
}
EOF

systemctl enable xray >/dev/null 2>&1 || true
systemctl restart xray
sleep 1
if ! systemctl is-active --quiet xray; then
  journalctl -u xray -n 30 --no-pager
  die "Xray 启动失败，见上面的日志"
fi
ok "Xray 已运行，端口 ${PORT}"

# ---------------------------------------------------------------- 6. 本机防火墙
if have ufw && ufw status 2>/dev/null | grep -q "Status: active"; then
  ufw allow "${PORT}/tcp" >/dev/null && ok "ufw 已放行 ${PORT}/tcp"
elif have firewall-cmd && firewall-cmd --state >/dev/null 2>&1; then
  firewall-cmd --permanent --add-port="${PORT}/tcp" >/dev/null
  firewall-cmd --reload >/dev/null
  ok "firewalld 已放行 ${PORT}/tcp"
else
  warn "未检测到启用的本机防火墙"
fi
warn "如果云厂商有安全组 / 网络 ACL，请手动放行 ${PORT}/tcp（Oracle Cloud 必须去控制台加规则）"

# ---------------------------------------------------------------- 7. 客户端文件
CLIENT_DIR=/root/proxy-client
rm -rf "$CLIENT_DIR"
mkdir -p "$CLIENT_DIR"

info "下载 Xray Windows 客户端内核"
if [[ ${SKIP_WINDOWS_CLIENT:-0} != 1 ]]; then
  XRAY_WIN_ZIP="https://github.com/XTLS/Xray-core/releases/latest/download/Xray-windows-64.zip"
  curl -fsSL --retry 3 --max-time 300 "$XRAY_WIN_ZIP" -o /tmp/xray-win.zip || die "Xray Windows 客户端下载失败"
  rm -rf /tmp/xray-win && mkdir -p /tmp/xray-win
  unzip -oq /tmp/xray-win.zip -d /tmp/xray-win
  for f in xray.exe geosite.dat geoip.dat; do
    [[ -f /tmp/xray-win/$f ]] || die "压缩包里缺 $f"
    cp "/tmp/xray-win/$f" "$CLIENT_DIR/$f"
  done
  ok "客户端内核就绪：xray.exe / geosite.dat / geoip.dat"
else
  info "SKIP_WINDOWS_CLIENT=1，跳过 Windows 客户端内核下载"
fi

SERVER_IP="$(curl -fsSL --max-time 6 https://api.ipify.org 2>/dev/null \
             || curl -fsSL --max-time 6 https://ifconfig.me 2>/dev/null \
             || hostname -I | awk '{print $1}' || true)"
SERVER_IP="$(printf '%s' "$SERVER_IP" | tr -d '\r\n')"
[[ -n $SERVER_IP ]] || SERVER_IP="$(hostname -I | awk '{print $1}')"
[[ -n $SERVER_IP ]] || die "无法获取本机公网 IP，请手动填写"

info "生成客户端配置"
cat > "$CLIENT_DIR/xray-config.json" <<EOF
{
  "log": { "loglevel": "warning" },
  "inbounds": [
    { "listen": "127.0.0.1", "port": 7890, "protocol": "http" },
    { "listen": "127.0.0.1", "port": 10808, "protocol": "socks", "settings": { "udp": true } }
  ],
  "outbounds": [
    {
      "tag": "proxy",
      "protocol": "vless",
      "settings": {
        "vnext": [
          {
            "address": "${SERVER_IP}",
            "port": ${PORT},
            "users": [
              { "id": "${UUID}", "encryption": "none", "flow": "xtls-rprx-vision" }
            ]
          }
        ]
      },
      "streamSettings": {
        "network": "tcp",
        "security": "reality",
        "realitySettings": {
          "serverName": "${DEST}",
          "fingerprint": "chrome",
          "publicKey": "${PUB}",
          "shortId": "${SHORT_ID}"
        }
      }
    },
    { "tag": "direct", "protocol": "freedom" },
    { "tag": "block", "protocol": "blackhole" }
  ],
  "routing": {
    "domainStrategy": "AsIs",
    "rules": [
      { "type": "field", "domain": [ "geosite:private" ], "outboundTag": "direct" },
      { "type": "field", "domain": [ "geosite:cn" ], "outboundTag": "direct" },
      { "type": "field", "ip": [ "geoip:private" ], "outboundTag": "direct" },
      { "type": "field", "network": "tcp,udp", "outboundTag": "proxy" }
    ]
  }
}
EOF

VLESS_URI="vless://${UUID}@${SERVER_IP}:${PORT}?encryption=none&security=reality&sni=${DEST}&fp=chrome&pbk=${PUB}&sid=${SHORT_ID}&type=tcp&flow=xtls-rprx-vision#vps-${SERVER_IP}"
printf '%s\n' "$VLESS_URI" > "$CLIENT_DIR/vless-link.txt"

ok "客户端文件已生成"

# ---------------------------------------------------------------- 8. 汇总
cat <<EOF

================== 部署完成 ==================

服务端
  地址     : ${SERVER_IP}
  端口     : ${PORT}/tcp
  UUID     : ${UUID}
  公钥     : ${PUB}
  SNI      : ${DEST}
  ShortID  : ${SHORT_ID}

客户端文件（在 VPS 上）：${CLIENT_DIR}
  xray.exe  geosite.dat  geoip.dat  xray-config.json  vless-link.txt

下一步：在 Windows 上打开 PowerShell，cd 到放启动脚本的目录，执行

  scp root@${SERVER_IP}:${CLIENT_DIR}/xray.exe root@${SERVER_IP}:${CLIENT_DIR}/geosite.dat root@${SERVER_IP}:${CLIENT_DIR}/geoip.dat root@${SERVER_IP}:${CLIENT_DIR}/xray-config.json .

然后双击 start-proxy.bat。

备选：想用 v2rayN / Clash Verge 的话，直接导入下面这条链接

  ${VLESS_URI}

==============================================
EOF
