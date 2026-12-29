#!/usr/bin/env bash
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DEVICE="${ANDROID_SERIAL:-}"
COMPOSE_ONLY=false
LOCALES="en it es"
ALLOW_EMULATOR=false
USE_APKSIM=false
APKSIM_INSTANCE="stet-marketing"
APKSIM_FRESH=false
APKSIM_SKIP_WARMUP=false
APKSIM_PID=""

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
        --apksim)
            USE_APKSIM=true
            shift
            ;;
        --apksim-instance)
            APKSIM_INSTANCE="${2:?Missing instance name after --apksim-instance}"
            shift 2
            ;;
        --fresh)
            APKSIM_FRESH=true
            shift
            ;;
        --skip-warmup)
            APKSIM_SKIP_WARMUP=true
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
    if [[ "$USE_APKSIM" == true ]]; then
        command -v android >/dev/null || {
            echo "Missing required command: android" >&2
            exit 1
        }
    else
        for command in adb android; do
            command -v "$command" >/dev/null || {
                echo "Missing required command: $command" >&2
                exit 1
            }
        done
    fi
fi

if [[ "$COMPOSE_ONLY" != true && "$USE_APKSIM" != true && -z "$DEVICE" ]]; then
    if [[ "$ALLOW_EMULATOR" == true ]]; then
        mapfile -t DEVICES < <(adb devices -l | awk '$2 == "device" { print $1 }')
    else
        mapfile -t DEVICES < <(adb devices -l | awk '$2 == "device" && $1 !~ /^emulator-/ { print $1 }')
    fi
    if ((${#DEVICES[@]} != 1)); then
        echo "Connect exactly one Android device, pass --device SERIAL (or --allow-emulator), or use --apksim." >&2
        exit 1
    fi
    DEVICE="${DEVICES[0]}"
fi

cleanup_apksim() {
    if [[ "$USE_APKSIM" == true ]]; then
        ANDROID_CLI_APKSIM=1 android apksim -- ctl "$APKSIM_INSTANCE" quit >/dev/null 2>&1 || true
        if [[ -n "$APKSIM_PID" ]]; then
            kill "$APKSIM_PID" >/dev/null 2>&1 || true
            wait "$APKSIM_PID" 2>/dev/null || true
            APKSIM_PID=""
        fi
    fi
}
trap cleanup_apksim EXIT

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
    if [[ "$USE_APKSIM" == true ]]; then
        if [[ "$APKSIM_FRESH" == true ]]; then
            ANDROID_CLI_APKSIM=1 android apksim -- reset "$APKSIM_INSTANCE" >/dev/null 2>&1 || true
        fi
        ANDROID_CLI_APKSIM=1 android apksim -- install --instance "$APKSIM_INSTANCE" "$APK" >/dev/null
    else
        adb -s "$DEVICE" install -r "$APK" >/dev/null
    fi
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

apksim_settle_seconds() {
    local scenario="$1"
    case "$scenario" in
        settings) echo 2 ;;
        detail) echo 3 ;;
        discover|plan) echo 7 ;;
        *) echo 4 ;;
    esac
}

stop_apksim_instance() {
    ANDROID_CLI_APKSIM=1 android apksim -- ctl "$APKSIM_INSTANCE" quit >/dev/null 2>&1 || true
    if [[ -n "$APKSIM_PID" ]]; then
        wait "$APKSIM_PID" 2>/dev/null || true
        APKSIM_PID=""
    fi
    for _ in {1..20}; do
        if ! ANDROID_CLI_APKSIM=1 android apksim -- ctl "$APKSIM_INSTANCE" ping >/dev/null 2>&1; then
            break
        fi
        sleep 0.25
    done
    sleep 0.3
}

run_apksim_capture() {
    local locale="$1"
    local theme="$2"
    local scenario="$3"
    local output="${4:-}"
    local settle="${5:-$(apksim_settle_seconds "$scenario")}"
    local log_file="$RAW_DIR/.apksim-last.log"

    local attempt
    for attempt in 1 2; do
        stop_apksim_instance
        ANDROID_CLI_APKSIM=1 android apksim -- run it.rfmariano.stet \
            --headless \
            --profile phone \
            --instance "$APKSIM_INSTANCE" \
            --activity .debug.MarketingCaptureActivity \
            --timeout 60 \
            -- \
            --es locale "$locale" \
            --es theme "$theme" \
            --es scenario "$scenario" >"$log_file" 2>&1 &
        APKSIM_PID=$!

        local ready=false
        for _ in {1..120}; do
            if ! kill -0 "$APKSIM_PID" 2>/dev/null; then
                wait "$APKSIM_PID" 2>/dev/null || true
                APKSIM_PID=""
                break
            fi
            if grep -Fq "DROIDSIM-RUN idle" "$log_file" 2>/dev/null \
                && ANDROID_CLI_APKSIM=1 android apksim -- ctl "$APKSIM_INSTANCE" ping >/dev/null 2>&1; then
                ready=true
                break
            fi
            sleep 0.25
        done

        if [[ "$ready" == true ]]; then
            sleep "$settle"
            if [[ -n "$output" ]]; then
                ANDROID_CLI_APKSIM=1 android apksim -- screenshot "$APKSIM_INSTANCE" "$output" >/dev/null
            fi
            stop_apksim_instance
            return 0
        fi

        stop_apksim_instance
        if ((attempt == 1)); then
            echo "Retrying apksim capture for $locale/$theme/$scenario..." >&2
            sleep 1
        fi
    done

    echo "Failed apksim capture for $locale/$theme/$scenario. Last log lines:" >&2
    tail -n 30 "$log_file" >&2 || true
    exit 1
}

capture() {
    local locale="$1"
    local theme="$2"
    local scenario="$3"
    local output="$RAW_DIR/${locale}-${scenario}-${theme}.png"

    if [[ "$USE_APKSIM" == true ]]; then
        echo "Capturing (apksim): ${locale}/${theme}/${scenario}"
        run_apksim_capture "$locale" "$theme" "$scenario" "$output"
        return
    fi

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
    if [[ "$USE_APKSIM" == true && "$APKSIM_SKIP_WARMUP" != true ]]; then
        echo "Warming up apksim cover cache in instance '$APKSIM_INSTANCE'..."
        run_apksim_capture "en" "light" "shelf" "" 6
        run_apksim_capture "en" "light" "duel" "" 5
        run_apksim_capture "en" "light" "discover" "" 8
        run_apksim_capture "en" "dark" "plan" "" 8
    fi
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
