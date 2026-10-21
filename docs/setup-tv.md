# Configurar una TV nueva en un solo comando

`tools/setup-tv.sh` repite en otra Android/Google TV todo lo que se hizo a mano en la Sony BRAVIA VH21: debloat, ajustes de rendimiento y privacidad, launcher, app Recomendados, Windscribe y apagado de ADB.

## Antes de empezar

1. En la TV: Ajustes > Sistema > Acerca de > toca **Compilacion** (Build) 7 veces para activar las Opciones de desarrollador.
2. En Opciones de desarrollador activa **Depuracion USB** (y **Depuracion por red / ADB por Wi-Fi** si existe).
3. Busca la IP: Ajustes > Red e Internet > tu Wi-Fi (o Acerca de > Estado).
4. En el Mac: Homebrew instalado. El script instala el resto (adb, openjdk@17, SDK de Android, entorno Python) y pregunta antes.
5. Para la app Recomendados, `secrets.properties` en la raiz del repo (excluido de git) con `TMDB_TOKEN`, `STREAMING_AVAILABILITY_KEY` y `OMDB_KEY`. El script avisa si falta alguna y nunca imprime los valores.

## El comando

```bash
tools/setup-tv.sh <ip-de-la-tv> [--list ruta] [--no-dns] [--skip-launcher] [--skip-picks] [--yes]
```

Ejemplo: `tools/setup-tv.sh 192.168.1.50`

Cuando el script conecte, acepta en la TV el aviso "Permitir depuracion USB". Se puede volver a correr sin problema: cada paso revisa el estado actual.

| Opcion | Efecto |
| --- | --- |
| `--list ruta` | Lista de debloat a usar (si no, se busca en `examples/` por el modelo) |
| `--no-dns` | No configura DNS privado |
| `--skip-launcher` | No compila ni instala el launcher |
| `--skip-picks` | No compila ni instala Recomendados |
| `--yes` | Responde si a todo (instalaciones, aplicar lista, apagar ADB) |

## Que hace cada paso

1. **Herramientas**: verifica/instala adb, openjdk@17, android-commandlinetools con `platforms;android-34` y `build-tools;34.0.0`, y el entorno `tools/venv`. Usa siempre el JDK 17 de Homebrew (`/usr/libexec/java_home` puede devolver otro JDK).
2. **ADB**: `adb connect <ip>:5555` y espera hasta que `adb devices` muestre `device`.
3. **Debloat**: lee modelo y build, busca una lista en `examples/` que coincida, muestra cuales paquetes de la lista existen en esta TV, pide confirmacion y corre `tools/disable.sh`.
4. **Rendimiento y privacidad**: animaciones a 0.5x, `pm trim-caches 999G`, DNS privado `dns.adguard-dns.com` (salvo `--no-dns`).
5. **Launcher**: `launcher/build-and-install.sh`. No edita `config.xml`.
6. **Recomendados**: compila `picks` (release) e instala el APK.
7. **Windscribe**: abre la ficha en Play Store en la TV; toca Instalar con el control.
8. **Seguridad**: pide confirmacion, apaga `adb_enabled` y comprueba que el puerto 5555 quede cerrado.

## Revisar por cada TV

Archivo: `launcher/app/src/main/res/values/config.xml` (hoy esta ajustado a la Sony). Revisalo **antes** de correr el script:

- `live_tv_package`: cambia por marca.
- `hidden_apps`: apps de marca que no quieres ver; cambia por marca.
- `greeting_name`: nombre del hogar.
- `dock_apps`, `pinned_app` (`com.gathin.picks`), `sort_by_usage`, `cinematic_home`, `home_idle_clock_minutes`, `vpn_app`: segun gusto.

### Lista de debloat para un modelo nuevo

Si el script no encuentra lista, mostrara el codename (`ro.product.device`) y el modelo. Crea una a partir de una parecida:

```bash
mkdir examples/<marca-modelo>
cp examples/sony-bravia-4k-vh21/debloat.txt examples/<marca-modelo>/debloat.txt
# Revisa paquetes con:  adb shell pm list packages
```

Un paquete por linea, `#` para comentarios. Los paquetes que no existan en la TV se ignoran. Luego: `tools/setup-tv.sh <ip> --list examples/<marca-modelo>/debloat.txt`.

## Deshacer

- Debloat y launcher: `TV_HOST=<ip> tools/restore.sh <lista> [paquete.del.launcher.original]`, por ejemplo `com.google.android.apps.tv.launcherx`.
- DNS privado: `adb shell settings put global private_dns_mode off`.
- Animaciones: `restore.sh` las devuelve a su valor guardado.
- ADB apagado: vuelve a activar Depuracion USB / por red en Opciones de desarrollador de la TV.

## Deep links conocidos

- Netflix, Prime Video y Disney+ funcionan con paquete + `source=30` + tarea nueva (fresh task).
- Crunchyroll necesita `crunchyroll://series/<id>`.
- Max, Paramount+ y Apple TV+: sin verificar.
