#!/usr/bin/env bash
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DEVICE="${ANDROID_SERIAL:-}"
COMPOSE_ONLY=false
LOCALES="en it es"
ALLOW_EMULATOR=false

while (($#)); do
    case "$1" in
        --device)
            DEVICE="${2:?Missing serial after --device}"
            shift 2
            ;;
        --locales)
            LOCALES="${2:?Missing space-separated locales after --locales}"
            shift 2
            ;;
        --compose-only)
            COMPOSE_ONLY=true
            shift
            ;;
        --allow-emulator)
            ALLOW_EMULATOR=true
            shift
            ;;
        *)
            echo "Unknown argument: $1" >&2
            exit 2
            ;;
    esac
done

PYTHON_BIN="$PROJECT_DIR/tools/.venv/bin/python"
if [[ ! -x "$PYTHON_BIN" ]]; then
    PYTHON_BIN="python3"
fi

if [[ "$COMPOSE_ONLY" != true ]]; then
    for command in adb android; do
        command -v "$command" >/dev/null || {
            echo "Missing required command: $command" >&2
            exit 1
        }
    done
fi

if [[ "$COMPOSE_ONLY" != true && -z "$DEVICE" ]]; then
    if [[ "$ALLOW_EMULATOR" == true ]]; then
        mapfile -t DEVICES < <(adb devices -l | awk '$2 == "device" { print $1 }')
    else
        mapfile -t DEVICES < <(adb devices -l | awk '$2 == "device" && $1 !~ /^emulator-/ { print $1 }')
    fi
    if ((${#DEVICES[@]} != 1)); then
        echo "Connect exactly one Android device or pass --device SERIAL (or --allow-emulator)." >&2
        exit 1
    fi
    DEVICE="${DEVICES[0]}"
fi

RAW_DIR="$PROJECT_DIR/build/marketing-assets/raw"
README_DIR="$PROJECT_DIR/docs/assets/readme"
PLAY_DIR="$PROJECT_DIR/app/src/main/play/listings"
APK="$PROJECT_DIR/app/build/outputs/apk/debug/app-debug.apk"
COMPONENT="it.rfmariano.stet/.debug.MarketingCaptureActivity"
mkdir -p \
    "$RAW_DIR" \
    "$README_DIR" \
    "$PLAY_DIR/en-US/graphics/icon" \
    "$PLAY_DIR/en-US/graphics/phone-screenshots" \
    "$PLAY_DIR/it-IT/graphics/icon" \
    "$PLAY_DIR/it-IT/graphics/phone-screenshots" \
    "$PLAY_DIR/es-ES/graphics/icon" \
    "$PLAY_DIR/es-ES/graphics/phone-screenshots"

if [[ "$COMPOSE_ONLY" != true ]]; then
    "$PROJECT_DIR/gradlew" :app:assembleDebug
    adb -s "$DEVICE" install -r "$APK" >/dev/null
fi

expected_text() {
    local locale="$1"
    local scenario="$2"
    case "$locale:$scenario" in
        en:shelf) echo "Your Shelf" ;;
        it:shelf) echo "La tua libreria" ;;
        es:shelf) echo "Tu estantería" ;;
        en:duel) echo "Pairwise Arena" ;;
        it:duel) echo "Arena dei duelli" ;;
        es:duel) echo "Arena de duelos" ;;
        en:discover) echo "Taste DNA" ;;
        it:discover) echo "DNA letterario" ;;
        es:discover) echo "ADN lector" ;;
        en:plan) echo "Reading Plan Builder" ;;
        it:plan) echo "Piano di lettura" ;;
        es:plan) echo "Plan de lectura" ;;
        en:detail) echo "Book Details" ;;
        it:detail) echo "Dettagli libro" ;;
        es:detail) echo "Detalle del libro" ;;
        en:settings) echo "Settings" ;;
        it:settings) echo "Impostazioni" ;;
        es:settings) echo "Ajustes" ;;
    esac
}

capture() {
    local locale="$1"
    local theme="$2"
    local scenario="$3"
    local output="$RAW_DIR/${locale}-${scenario}-${theme}.png"
    local expected
    expected="$(expected_text "$locale" "$scenario")"

    adb -s "$DEVICE" shell am force-stop it.rfmariano.stet
    adb -s "$DEVICE" shell am start -W -n "$COMPONENT" \
        --es locale "$locale" \
        --es theme "$theme" \
        --es scenario "$scenario" >/dev/null

    local ready=false
    for _ in {1..30}; do
        if android layout --device="$DEVICE" | grep -Fq "$expected"; then
            ready=true
            break
        fi
        sleep 0.5
    done
    if [[ "$ready" != true ]]; then
        echo "Timed out waiting for $locale/$theme/$scenario ($expected)." >&2
        exit 1
    fi
    local settle_seconds=4
    if [[ "$scenario" == "settings" ]]; then
        settle_seconds=1
    fi
    sleep "$settle_seconds"
    android screen capture --device="$DEVICE" -o "$output"
}

if [[ "$COMPOSE_ONLY" != true ]]; then
    mapfile -t CAPTURES < <("$PYTHON_BIN" "$PROJECT_DIR/tools/render-marketing-assets.py" --list-captures $LOCALES)
    for entry in "${CAPTURES[@]}"; do
        read -r locale theme scenario <<< "$entry"
        capture "$locale" "$theme" "$scenario"
    done
fi

"$PYTHON_BIN" "$PROJECT_DIR/tools/render-marketing-assets.py" \
    --raw-dir "$RAW_DIR" \
    --readme-dir "$README_DIR" \
    --play-dir "$PLAY_DIR"

for locale in en-US it-IT es-ES; do
    cp "$PROJECT_DIR/app/src/main/ic_launcher-playstore.png" \
        "$PLAY_DIR/$locale/graphics/icon/icon.png"
done

echo "Marketing assets updated in docs/assets/readme and app/src/main/play."
