#!/usr/bin/env bash
# 小布记忆导出助手 —— 从 OPPO/一加/realme 的「小布记忆」(com.oplus.aimemory) 解密并导出数据
# 用法：小布记忆导出助手.sh [--out 目录] [--no-media] [--history] [--keep-temp] [--open] [--help]
set -euo pipefail

VERSION="1.0"
PKG="com.oplus.aimemory"
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
DEX_SRC="$SCRIPT_DIR/DecryptDek.dex"
PY_EXPORT="$SCRIPT_DIR/export_all.py"

OUT_ROOT="${XB_OUT:-/sdcard/Documents/小布记忆导出}"
WITH_MEDIA=1
KEEP_HISTORY=0
KEEP_TEMP=0
OPEN_AFTER=0
UID_OVERRIDE=""

say()  { printf '%s\n' "$*"; }
warn() { printf '[警告] %s\n' "$*" >&2; }
die()  { printf '[错误] %s\n' "$*" >&2; exit 1; }

usage() {
  cat <<EOF
小布记忆导出助手 v$VERSION

解密并导出「小布记忆」(com.oplus.aimemory) 的全部数据到内部存储，方便文件管理器查看/本地云同步。

用法：$(basename "$0") [选项]
  --out DIR      导出目录（默认 /sdcard/Documents/小布记忆导出）
  --no-media     不复制截图/附件原图（只导出文字数据，快很多）
  --history      额外把本次的文字导出存一份到 历史/<时间戳>/ 快照
  --keep-temp    保留 /data/local/tmp 下的临时文件（排查问题时用）
  --open         结束后用系统文件管理器打开导出目录（可选）
  -h, --help     显示本帮助
  -V, --version  显示版本

依赖：root、sqlcipher、python3、chroot（Debian 容器内一般都已具备）
EOF
}

while [ $# -gt 0 ]; do
  case "$1" in
    --out) [ $# -ge 2 ] || die "--out 需要参数"; OUT_ROOT="$2"; shift 2;;
    --no-media) WITH_MEDIA=0; shift;;
    --history) KEEP_HISTORY=1; shift;;
    --keep-temp) KEEP_TEMP=1; shift;;
    --open) OPEN_AFTER=1; shift;;
    -h|--help) usage; exit 0;;
    -V|--version) echo "小布记忆导出助手 v$VERSION"; exit 0;;
    *) die "未知参数：$1（用 --help 查看用法）";;
  esac
done

# ---------- 环境检查 ----------
[ "$(id -u)" = "0" ] || die "需要 root 权限运行（当前 uid=$(id -u)）"
for bin in sqlcipher python3 chroot cp; do
  command -v "$bin" >/dev/null 2>&1 || die "缺少依赖：$bin"
done
[ -f "$DEX_SRC" ] || die "缺少 DecryptDek.dex（应和本脚本放在同一目录）"
[ -f "$PY_EXPORT" ] || die "缺少 export_all.py（应和本脚本放在同一目录）"

HOST_ROOT=""
if [ -e /proc/1/root/system/bin/app_process64 ]; then HOST_ROOT="/proc/1/root"; fi

# 内部存储路径（优先用 FUSE 的 /sdcard，linux 下老版本是 /data/media/0）
SDCARD=""
for c in /sdcard /storage/emulated/0 /data/media/0; do
  if [ -d "$c" ] && [ -w "$c" ]; then SDCARD="$c"; break; fi
done
[ -n "$SDCARD" ] || die "找不到可写的内部存储（/sdcard）"
if [ "$SDCARD" = "/data/media/0" ]; then warn "使用 /data/media/0，部分应用可能看不到新文件，建议改用 /sdcard 路径"; fi
case "$OUT_ROOT" in /*) ;; *) OUT_ROOT="$SDCARD/$OUT_ROOT";; esac

APP_DIR="/data/data/$PKG"
[ -d "$APP_DIR/databases" ] || die "未找到小布记忆的数据目录 $APP_DIR（没装小布记忆，或包名不是 $PKG）"
APP_UID="$(stat -c '%u' "$APP_DIR")"
UID_OVERRIDE="${UID_OVERRIDE:-$APP_UID}"

START_TS="$(date +%Y%m%d-%H%M%S)"
TMP_BASE="/data/local/tmp/xiaobu-export-helper"
WORK="$TMP_BASE/$START_TS"
mkdir -p "$WORK" "$OUT_ROOT"
STAGE="$WORK/stage"; mkdir -p "$STAGE"
# 临时目录 0777，否则 uid=$APP_UID 的 chroot 进程读不到给它的密钥输入文件
chmod 0777 "$TMP_BASE" "$WORK" "$STAGE"

cleanup() {
  rm -f "$TMP_BASE/.lock" 2>/dev/null || true
  if [ "$KEEP_TEMP" = "0" ]; then
    rm -rf "$WORK" 2>/dev/null || true
  else
    say "临时文件保留在：$WORK"
  fi
}
trap cleanup EXIT

# 同一时间只跑一个实例（用普通文件 + noclobber 枷锁，避免占住 fd 影响子进程）
LOCKFILE="$TMP_BASE/.lock"
if [ -e "$LOCKFILE" ] && [ -n "$(find "$LOCKFILE" -mmin +30 2>/dev/null)" ]; then rm -f "$LOCKFILE"; fi
if ! ( set -o noclobber; : > "$LOCKFILE" ) 2>/dev/null; then die "已有另一个导出任务在运行（若确认没有，删除 $LOCKFILE 后重试）"; fi
trap 'rm -f "$LOCKFILE"; cleanup' EXIT

say "== 小布记忆导出助手 v$VERSION =="
say "应用：$PKG（uid=$APP_UID）"
say "导出到：$OUT_ROOT"

# ---------- 1. 快照数据库（含 WAL/SHM 与密钥文件） ----------
DBDIR="$APP_DIR/databases"; SPREF="$APP_DIR/shared_prefs"
cp -f "$DBDIR"/ai_memory "$DBDIR"/ai_memory-wal "$DBDIR"/ai_memory-shm "$WORK"/ 2>/dev/null || true
[ -f "$WORK/ai_memory" ] || die "没有找到数据库文件 $DBDIR/ai_memory"
cp -f "$SPREF"/oplus_db_key_keystore.xml "$WORK"/ 2>/dev/null || die "没有找到密钥文件 oplus_db_key_keystore.xml（应用版本可能已变化）"
say "[1/5] 已快照数据库与密钥文件"

# ---------- 2. 取 dek_iv / dek_cipher ----------
read -r DEK_IV DEK_CT <<EOF
$(python3 - "$WORK/oplus_db_key_keystore.xml" <<'PY'
import sys, base64, xml.etree.ElementTree as ET
root = ET.parse(sys.argv[1]).getroot()
iv = ct = None
for e in root.findall('string'):
    n = e.get('name'); v = (e.text or '').strip()
    if n == 'dek_iv': iv = v
    elif n == 'dek_cipher': ct = v
if iv and ct:
    print(base64.b64decode(iv).hex(), base64.b64decode(ct).hex())
PY
)
EOF
[ -n "$DEK_IV" ] && [ -n "$DEK_CT" ] || die "密钥文件里没有 dek_iv / dek_cipher，应用版本可能已变化"

# ---------- 3. 用应用的 Keystore 别名解密得到 DEK ----------
if [ -n "${XB_DEK:-}" ] && [ ${#XB_DEK} -eq 64 ]; then
  DEK="$XB_DEK"
  say "[2/5] 使用环境变量 XB_DEK 中给出的 DEK"
else
  cp -f "$DEX_SRC" "$STAGE/dec.dex"; chmod 0644 "$STAGE/dec.dex"
  printf '%s %s\n' "$DEK_IV" "$DEK_CT" > "$STAGE/keyin.txt"; chmod 0644 "$STAGE/keyin.txt"
  DEX_IN_CHROOT="/data/local/tmp/xiaobu-export-helper/$START_TS/stage/dec.dex"
  KEYIN_IN_CHROOT="/data/local/tmp/xiaobu-export-helper/$START_TS/stage/keyin.txt"
  RES="$(chroot --userspec="$UID_OVERRIDE:$UID_OVERRIDE" --groups="$UID_OVERRIDE" "$HOST_ROOT" /system/bin/sh -c \
      "export CLASSPATH=/system/framework/framework.jar:$DEX_IN_CHROOT; /system/bin/app_process64 /system/bin DecryptDek < '$KEYIN_IN_CHROOT'" 2>&1 | tail -n 3 || true)"
  DEK="$(printf '%s\n' "$RES" | sed -n 's/^DEK=\([0-9a-f]\{64\}\)$/\1/p' | tail -n 1)"
  if [ -z "$DEK" ]; then
    printf '%s\n' "$RES" >&2
    die "Keystore 解密失败。可能是应用已清数据/重装（密钥换了）或系统限制了访问；把上面的输出发给助手排查"
  fi
  say "[2/5] 已通过 Keystore 拿到数据库密钥"; unset RES
fi
DEK_KEEP="$DEK"

# ---------- 4. 解密并导出明文 SQLite ----------
PLAIN_DB="$WORK/ai_memory_plain.db"
sqlcipher "$WORK/ai_memory" "PRAGMA key = \"x'$DEK'\"; PRAGMA wal_checkpoint(TRUNCATE); ATTACH DATABASE '$PLAIN_DB' AS plain KEY ''; SELECT sqlcipher_export('plain'); DETACH DATABASE plain;" >/dev/null
[ -s "$PLAIN_DB" ] || die "SQLCipher 导出失败（密钥可能不对）"
say "[3/5] 已解密数据库"

# ---------- 5. 导出文字数据 ----------
export XB_SRC="$PLAIN_DB" XB_OUT="$OUT_ROOT" XB_APP_FILES="$APP_DIR/files" XB_WITH_MEDIA="$WITH_MEDIA"
SUM="$(python3 "$PY_EXPORT")"
say "[4/5] 已生成 JSON / CSV / Markdown"
printf '%s\n' "$SUM" | sed 's/^/    /'

# 明文数据库留一份在导出目录
cp -f "$PLAIN_DB" "$OUT_ROOT/ai_memory_plain.db"

# 复制脚本自身与说明，便于放进云同步后在其他地方复用
cp -f "$0" "$OUT_ROOT/小布记忆导出助手.sh" 2>/dev/null || true; chmod 0755 "$OUT_ROOT/小布记忆导出助手.sh" 2>/dev/null || true
cp -f "$DEX_SRC" "$OUT_ROOT/DecryptDek.dex" 2>/dev/null || true; chmod 0644 "$OUT_ROOT/DecryptDek.dex" 2>/dev/null || true
cp -f "$PY_EXPORT" "$OUT_ROOT/export_all.py" 2>/dev/null || true; chmod 0644 "$OUT_ROOT/export_all.py" 2>/dev/null || true
[ -f "$SCRIPT_DIR/README.md" ] && cp -f "$SCRIPT_DIR/README.md" "$OUT_ROOT/README.md" 2>/dev/null || true

# 可选：文字快照历史
if [ "$KEEP_HISTORY" = "1" ]; then
  H="$OUT_ROOT/历史/$START_TS"; mkdir -p "$H"
  for f in memories.md memories.json memories.csv collections.json bills.json bills.csv schedule_todos.json pickup_codes.json attachments.json labels.json entities.json memory_address.json insight_record.json; do
    [ -f "$OUT_ROOT/$f" ] && cp -f "$OUT_ROOT/$f" "$H/"
  done
  say "    已保存文字快照：历史/$START_TS/"
fi

unset DEK
say "[5/5] 完成！导出目录：$OUT_ROOT"
if [ "$WITH_MEDIA" = "0" ]; then say "（本次跳过了截图/附件原图；去掉 --no-media 再运行一次即可补齐）"; fi

if [ "$OPEN_AFTER" = "1" ]; then
  chroot --userspec=10194:10194 --groups=10194 "$HOST_ROOT" /system/bin/am start -a android.intent.action.VIEW -d "content://com.android.externalstorage.documents/document/primary%3ADocuments%2F%E5%B0%8F%E5%B8%83%E8%AE%B0%E5%BF%86%E5%AF%BC%E5%87%BA" >/dev/null 2>&1 || warn "无法自动打开文件管理器，请手动前往 $OUT_ROOT"
fi
