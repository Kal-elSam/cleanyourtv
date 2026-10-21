#!/usr/bin/env bash
# One-command setup for a new Android/Google TV: tools, ADB pairing, debloat, performance and privacy
# tweaks, launcher, "Recomendados" app (picks), Windscribe, and ADB off at the end.
# Safe to re-run: every step checks the current state first.
#
# Usage: tools/setup-tv.sh <tv-ip> [--list path] [--no-dns] [--skip-launcher] [--skip-picks] [--yes]
#   --list path       debloat list to apply (default: auto-detected from examples/ by device name)
#   --no-dns          do not set Private DNS (dns.adguard-dns.com)
#   --skip-launcher   do not build/install the launcher
#   --skip-picks      do not build/install the Recomendados app
#   --yes             answer yes to every question (installs, final ADB shutdown)
set -euo pipefail

usage() {
  cat <<'EOF'
Uso: tools/setup-tv.sh <ip-de-la-tv> [--list ruta] [--no-dns] [--skip-launcher] [--skip-picks] [--yes]

  --list ruta       lista de debloat a aplicar (por defecto se busca en examples/ segun el modelo)
  --no-dns          no configurar DNS privado (dns.adguard-dns.com)
  --skip-launcher   no compilar ni instalar el launcher
  --skip-picks      no compilar ni instalar la app Recomendados
  --yes             responder si a todo (instalaciones y apagado final de ADB)
  -h, --help        mostrar esta ayuda
EOF
}

IP=""; LIST=""; DNS=1; LAUNCHER=1; PICKS=1; YES=0
while [ $# -gt 0 ]; do
  case "$1" in
    -h|--help) usage; exit 0 ;;
    --list) [ $# -ge 2 ] || { echo "Falta la ruta despues de --list." >&2; exit 2; }; LIST="$2"; shift ;;
    --no-dns) DNS=0 ;;
    --skip-launcher) LAUNCHER=0 ;;
    --skip-picks) PICKS=0 ;;
    --yes|-y) YES=1 ;;
    -*) echo "Opcion desconocida: $1" >&2; usage >&2; exit 2 ;;
    *) if [ -z "$IP" ]; then IP="$1"; else echo "Argumento de mas: $1" >&2; usage >&2; exit 2; fi ;;
  esac
  shift
done
[ -n "$IP" ] || { usage >&2; exit 2; }
# The IP ends up in shell commands and file names: accept only a bare IPv4 address or host name.
case "$IP" in *[!A-Za-z0-9.-]*|"") echo "IP no valida: $IP" >&2; exit 2 ;; esac

cd "$(dirname "$0")/.."
TARGET="$IP:5555"
BREW_JDK=/opt/homebrew/opt/openjdk@17
SDK_ROOT=/opt/homebrew/share/android-commandlinetools

step() { printf '\n==> %s\n' "$*"; }
ok()   { printf '    [ok] %s\n' "$*"; }
warn() { printf '    [aviso] %s\n' "$*" >&2; }
die()  { printf '    [error] %s\n' "$*" >&2; exit 1; }

# ask <question>: yes with --yes, otherwise read from the terminal; no terminal means no.
ask() {
  [ "$YES" = 1 ] && return 0
  [ -t 0 ] || return 1
  local a; read -r -p "    $1 [s/N] " a || return 1
  case "$a" in s|S|si|SI|Si|y|Y|yes) return 0 ;; *) return 1 ;; esac
}

tvsh() { adb -s "$TARGET" shell "$@" | tr -d '\r'; }

# ---------------------------------------------------------------- 1. tools
step "1/8 Herramientas del Mac"
command -v brew >/dev/null 2>&1 || die "Homebrew no esta instalado (https://brew.sh). Instalalo y vuelve a correr este script."

brew_pkg() {   # brew_pkg <formula|cask> <name> <check command or path>
  local kind="$1" name="$2" check="$3"
  if [ "$kind" = cask ]; then
    brew list --cask "$name" >/dev/null 2>&1 && { ok "$name ya instalado"; return 0; }
  else
    brew list --formula "$name" >/dev/null 2>&1 && { ok "$name ya instalado"; return 0; }
  fi
  [ -e "$check" ] && { ok "$name ya disponible"; return 0; }
  ask "Falta $name. Instalarlo con brew?" || die "$name es necesario. Instalalo con: brew install $([ "$kind" = cask ] && echo --cask) $name"
  if [ "$kind" = cask ]; then brew install --cask "$name"; else brew install "$name"; fi
}
if command -v adb >/dev/null 2>&1; then ok "adb ya disponible"; else brew_pkg cask android-platform-tools /nonexistent; fi
brew_pkg formula openjdk@17 "$BREW_JDK/bin/java"
brew_pkg cask android-commandlinetools "$SDK_ROOT/cmdline-tools/latest/bin/sdkmanager"

# Always use Homebrew's JDK 17: /usr/libexec/java_home may answer another JDK (or an Intel one).
export JAVA_HOME="$BREW_JDK"
export ANDROID_HOME="${ANDROID_HOME:-$SDK_ROOT}"
[ -d "$ANDROID_HOME" ] || ANDROID_HOME="$SDK_ROOT"
SDKMANAGER="$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager"
[ -x "$SDKMANAGER" ] || SDKMANAGER="$(command -v sdkmanager || true)"

if [ -d "$ANDROID_HOME/platforms/android-34" ] && [ -d "$ANDROID_HOME/build-tools/34.0.0" ]; then
  ok "SDK de Android: platforms;android-34 y build-tools;34.0.0 presentes"
else
  [ -n "$SDKMANAGER" ] || die "No encuentro sdkmanager en $ANDROID_HOME."
  ask "Faltan paquetes del SDK (platforms;android-34, build-tools;34.0.0). Instalarlos?" || die "El SDK es necesario para compilar."
  yes | "$SDKMANAGER" --sdk_root="$ANDROID_HOME" --licenses >/dev/null 2>&1 || true
  "$SDKMANAGER" --sdk_root="$ANDROID_HOME" "platforms;android-34" "build-tools;34.0.0"
fi

if [ -x tools/venv/bin/python ] && tools/venv/bin/python -I -c 'import adb_shell' >/dev/null 2>&1; then
  ok "entorno Python tools/venv listo"
else
  command -v python3 >/dev/null 2>&1 || die "Falta python3."
  [ -x tools/venv/bin/python ] || python3 -m venv tools/venv
  tools/venv/bin/pip install -q -r tools/requirements.txt
  ok "entorno Python tools/venv creado"
fi

# ---------------------------------------------------------------- 2. adb connect
step "2/8 Conexion ADB con $TARGET"
adb start-server >/dev/null 2>&1 || true
adb connect "$TARGET" >/dev/null 2>&1 || true
STATE=""
for i in $(seq 1 30); do
  STATE="$(adb devices | awk -v t="$TARGET" '$1==t {print $2}')"
  [ "$STATE" = device ] && break
  if [ "$i" = 1 ]; then
    echo "    En la TV acepta el aviso \"Permitir depuracion USB\" (marca \"Permitir siempre\")."
    echo "    Si no aparece, revisa que la depuracion por red este activa y que la IP sea correcta."
  fi
  [ "$STATE" = offline ] && adb connect "$TARGET" >/dev/null 2>&1 || true
  sleep 4
  adb connect "$TARGET" >/dev/null 2>&1 || true
done
[ "$STATE" = device ] || die "La TV no autorizo la conexion (estado: ${STATE:-sin respuesta}). Reintenta y acepta el aviso en la pantalla."
ok "TV conectada y autorizada"
export TV_HOST="$IP"

# ---------------------------------------------------------------- 3. device + debloat
step "3/8 Modelo de la TV y lista de debloat"
DEVICE="$(tvsh getprop ro.product.device)"
MODEL="$(tvsh getprop ro.product.model)"
FINGERPRINT="$(tvsh getprop ro.build.fingerprint)"
echo "    Dispositivo: ${DEVICE:-?}   Modelo: ${MODEL:-?}"
echo "    Build: ${FINGERPRINT:-?}"

slug() { printf '%s' "$1" | tr '[:upper:]' '[:lower:]' | sed -E 's/[^a-z0-9]+/-/g; s/^-+|-+$//g'; }

if [ -z "$LIST" ]; then
  MATCHES=()
  for key in "$DEVICE" "$MODEL"; do
    s="$(slug "$key")"
    [ ${#s} -ge 4 ] || continue
    for d in examples/*/; do
      n="$(basename "$d")"
      [ -f "$d/debloat.txt" ] || continue
      case "$n" in *"$s"*) MATCHES+=("$d/debloat.txt") ;; esac
    done
  done
  UNIQ=()
  if [ ${#MATCHES[@]} -gt 0 ]; then
    while IFS= read -r m; do UNIQ+=("$m"); done < <(printf '%s\n' "${MATCHES[@]}" | sed 's#//#/#' | sort -u)
  fi
  if [ ${#UNIQ[@]} -eq 1 ]; then
    LIST="${UNIQ[0]}"; ok "lista encontrada para este modelo: $LIST"
  elif [ ${#UNIQ[@]} -gt 1 ]; then
    echo "    Hay varias listas posibles:" >&2
    printf '      %s\n' "${UNIQ[@]}" >&2
    die "Elige una y vuelve a correr con: --list <ruta>"
  else
    die "No hay lista en examples/ para \"$DEVICE\" / \"$MODEL\". Copia una parecida a examples/<modelo>/debloat.txt (ver docs/setup-tv.md) y corre con: --list <ruta>"
  fi
fi
[ -f "$LIST" ] || die "No existe la lista: $LIST"

INSTALLED="$(tvsh pm list packages | sed 's/^package://')"
LISTED="$(LC_ALL=C awk 'NR==1{sub(/^\357\273\277/,"")} {sub(/\r$/,""); print}' "$LIST" | grep -vE '^\s*(#|$)' | sed -E 's/\s+#.*$//' | awk '{print $1}')"
PRESENT="$(printf '%s\n' "$LISTED" | grep -xFf <(printf '%s\n' "$INSTALLED") || true)"
TOTAL=$(printf '%s\n' "$LISTED" | grep -c . || true)
NPRES=$(printf '%s\n' "$PRESENT" | grep -c . || true)
echo "    $NPRES de $TOTAL paquetes de la lista existen en esta TV:"
printf '%s\n' "$PRESENT" | sed 's/^/      /'
ask "Aplicar la lista $LIST?" || die "Cancelado: la lista no se aplico."
tools/disable.sh "$LIST"
ok "debloat aplicado (reversible con tools/restore.sh)"

# ---------------------------------------------------------------- 4. performance + privacy
step "4/8 Rendimiento y privacidad"
for k in window_animation_scale transition_animation_scale animator_duration_scale; do
  tvsh settings put global "$k" 0.5
done
ok "animaciones al 0.5x"
tvsh pm trim-caches 999G >/dev/null 2>&1 || warn "no se pudo limpiar la cache (no es grave)"
ok "cache de apps limpiada"
if [ "$DNS" = 1 ]; then
  tvsh settings put global private_dns_specifier dns.adguard-dns.com
  tvsh settings put global private_dns_mode hostname
  ok "DNS privado: dns.adguard-dns.com"
else
  ok "DNS privado omitido (--no-dns)"
fi

# ---------------------------------------------------------------- 5. launcher
step "5/8 Launcher"
if [ "$LAUNCHER" = 1 ]; then
  echo "    Revisa launcher/app/src/main/res/values/config.xml antes (live_tv_package, hidden_apps, greeting_name)."
  JAVA_HOME="$BREW_JDK" ANDROID_HOME="$ANDROID_HOME" TV_HOST="$IP" launcher/build-and-install.sh
  ok "launcher instalado"
else
  ok "omitido (--skip-launcher)"
fi

# ---------------------------------------------------------------- 6. picks
step "6/8 App Recomendados (picks)"
if [ "$PICKS" = 1 ]; then
  MISSING=""
  for k in TMDB_TOKEN STREAMING_AVAILABILITY_KEY OMDB_KEY; do
    # Only checks that the key has a value; the value is never printed.
    grep -Eq "^[[:space:]]*${k}[[:space:]]*=[[:space:]]*[^[:space:]]" secrets.properties 2>/dev/null || MISSING="$MISSING $k"
  done
  if [ -n "$MISSING" ]; then
    warn "En secrets.properties (raiz del repo) faltan:$MISSING"
    warn "La app se compilaria sin esas claves y no mostraria recomendaciones."
    ask "Continuar de todos modos?" || die "Agrega las claves a secrets.properties o usa --skip-picks."
  fi
  [ -f picks/local.properties ] || echo "sdk.dir=$ANDROID_HOME" > picks/local.properties
  (cd picks && JAVA_HOME="$BREW_JDK" ANDROID_HOME="$ANDROID_HOME" ./gradlew assembleRelease -q --console=plain)
  APK=picks/app/build/outputs/apk/release/app-release.apk
  [ -f "$APK" ] || die "No se genero $APK."
  OUT="$(adb -s "$TARGET" install -r "$APK" 2>&1 || true)"
  case "$OUT" in *Success*) ok "Recomendados instalada" ;; *) printf '%s\n' "$OUT" >&2; die "Fallo la instalacion de picks." ;; esac
else
  ok "omitido (--skip-picks)"
fi

# ---------------------------------------------------------------- 7. windscribe
step "7/8 Windscribe"
tvsh am start -a android.intent.action.VIEW -d "market://details?id=com.windscribe.vpn" >/dev/null
ok "Play Store abierta en la TV: toca Instalar con el control remoto"

# ---------------------------------------------------------------- 8. security
step "8/8 Seguridad: apagar ADB"
if ask "Apagar la depuracion ADB ahora? (para volver a usarla hay que activarla en la TV)"; then
  tvsh settings put global adb_enabled 0 || true
  CLOSED=0
  for _ in 1 2 3 4 5; do
    sleep 2
    if ! nc -z -G 3 "$IP" 5555 >/dev/null 2>&1; then CLOSED=1; break; fi
  done
  adb disconnect "$TARGET" >/dev/null 2>&1 || true
  if [ "$CLOSED" = 1 ]; then ok "puerto 5555 cerrado"
  else warn "el puerto 5555 sigue abierto. Desactiva la depuracion en Ajustes de la TV y reiniciala."; fi
else
  warn "ADB queda activo en $TARGET. Apagalo cuando termines: adb -s $TARGET shell settings put global adb_enabled 0"
fi

printf '\nListo. Resumen: %s (%s) configurada.\n' "${MODEL:-TV}" "$IP"
